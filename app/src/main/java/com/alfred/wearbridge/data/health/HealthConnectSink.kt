package com.alfred.wearbridge.data.health

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthCategory
import com.alfred.wearbridge.core.health.HealthConnectMapper
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.core.health.HealthQueueData
import com.alfred.wearbridge.core.health.ImportWatermarks
import com.alfred.wearbridge.core.health.IncrementalFilter
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import kotlinx.coroutines.runBlocking
import java.io.File

/** Snapshot of Android Health Connect availability, granted write permissions, and last write result. */
data class HealthConnectStatus(
    val sdkStatus: Int = HealthConnectClient.SDK_UNAVAILABLE,
    val grantedPermissions: Set<String> = emptySet(),
    val totalPermissions: Int = HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
    val lastSyncAtMs: Long = 0L,
    val lastSyncOk: Boolean? = null,
    val lastSyncSummary: String? = null,
) {
    val isSdkAvailable: Boolean
        get() = sdkStatus == HealthConnectClient.SDK_AVAILABLE

    val grantedCount: Int
        get() = grantedPermissions.count { it in HealthConnectMapper.ALL_WRITE_PERMISSIONS }

    val hasAnyWritePermission: Boolean
        get() = grantedCount > 0

    val hasAllWritePermissions: Boolean
        get() = grantedPermissions.containsAll(HealthConnectMapper.ALL_WRITE_PERMISSIONS)
}

/**
 * Zero-hook official Android Health Connect write sink.
 *
 * Stages the latest Samsung Health export queue (`mihealth_queue.json`) into WearBridge's private
 * cache via Root, decodes all 21 categories via [HealthQueueCodec], maps them through
 * [HealthConnectMapper], and upserts only permission-granted record types in bounded chunks.
 */
class HealthConnectSink(
    context: Context,
    private val shell: ShellExecutor = RootShell,
) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    suspend fun inspectStatus(): HealthConnectStatus {
        val sdkStatus = querySdkStatus()
        val granted = if (sdkStatus == HealthConnectClient.SDK_AVAILABLE) {
            try {
                HealthConnectClient.getOrCreate(appContext)
                    .permissionController
                    .getGrantedPermissions()
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "HealthConnectSink: failed to query granted permissions", t)
                emptySet()
            }
        } else {
            emptySet()
        }
        return buildStatus(sdkStatus = sdkStatus, granted = granted)
    }

    fun inspectStatusBlocking(): HealthConnectStatus {
        return runBlocking { inspectStatus() }
    }

    fun cachedStatus(): HealthConnectStatus {
        val sdkStatus = querySdkStatus()
        return buildStatus(sdkStatus = sdkStatus, granted = emptySet())
    }

    /** Clears persisted incremental import watermarks so the next sync performs a full 30-day backfill. */
    fun resetWatermarks() {
        prefs.edit()
            .remove(KEY_WATERMARKS_JSON)
            .remove(KEY_GRANTED_PERMS_SNAPSHOT)
            .commit()
    }

    /** Reads the latest exported queue and upserts granted record types into Health Connect. */
    fun pushLatestQueueBlocking(forceFullResync: Boolean = false): HealthActionResult {
        return runBlocking { pushLatestQueue(forceFullResync = forceFullResync) }
    }

    suspend fun pushLatestQueue(forceFullResync: Boolean = false): HealthActionResult {
        val sdkStatus = querySdkStatus()
        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
            val msg = if (sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
                "系统 Health Connect 需要更新后才能写入"
            } else {
                "当前系统未启用 Android Health Connect"
            }
            recordResult(ok = false, summary = msg)
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = msg,
                permanentFailure = true,
            )
        }

        val client = try {
            HealthConnectClient.getOrCreate(appContext)
        } catch (t: Throwable) {
            val msg = "初始化 Health Connect 客户端失败：${t.message ?: t.javaClass.simpleName}"
            recordResult(ok = false, summary = msg)
            return HealthActionResult(ok = false, summary = msg, detail = msg, permanentFailure = true)
        }

        val grantedPermissions = try {
            client.permissionController.getGrantedPermissions()
        } catch (t: Throwable) {
            val msg = "读取 Health Connect 权限状态失败：${t.message ?: t.javaClass.simpleName}"
            recordResult(ok = false, summary = msg)
            return HealthActionResult(ok = false, summary = msg, detail = msg)
        }

        val activeWritePerms = grantedPermissions.intersect(HealthConnectMapper.ALL_WRITE_PERMISSIONS)
        if (activeWritePerms.isEmpty()) {
            val msg = "尚未授予 Health Connect 写入权限，请先点击「授权 Health Connect」"
            recordResult(ok = false, summary = msg)
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = msg,
                permanentFailure = true,
            )
        }

        val queueJson = readLatestQueueJson()
        if (queueJson == null) {
            val msg = "尚未找到三星健康导出队列，请先执行导出"
            recordResult(ok = false, summary = msg)
            return HealthActionResult(ok = false, summary = msg, detail = msg, permanentFailure = true)
        }

        val queueData = try {
            HealthQueueCodec.decodeQueueFromString(queueJson)
        } catch (t: Throwable) {
            val msg = "解析健康导出队列失败：${t.message ?: t.javaClass.simpleName}"
            recordResult(ok = false, summary = msg)
            return HealthActionResult(ok = false, summary = msg, detail = msg)
        }

        val watermarks = if (forceFullResync) {
            ImportWatermarks()
        } else {
            loadEffectiveWatermarks(activeWritePerms)
        }
        val filteredBatch = IncrementalFilter.filter(
            queue = queueData,
            watermarks = watermarks,
            tzOffsetSec = queueData.tzOffsetSec,
        )
        val incrementalQueue = HealthQueueData(
            generatedAtSec = queueData.generatedAtSec,
            source = queueData.source,
            sid = queueData.sid,
            tzOffsetSec = queueData.tzOffsetSec,
            stageScheme = queueData.stageScheme,
            sleep = filteredBatch.sleep,
            hr = filteredBatch.hr,
            spo2 = filteredBatch.spo2,
            steps = filteredBatch.steps,
            calories = filteredBatch.calories,
            activeStages = filteredBatch.activeStages,
            mhIntensity = filteredBatch.mhIntensity,
            validStand = filteredBatch.validStand,
            floors = filteredBatch.floors,
            stress = filteredBatch.stress,
            workouts = filteredBatch.workouts,
            weight = filteredBatch.weight,
            bloodPressure = filteredBatch.bloodPressure,
            skinTemp = filteredBatch.skinTemp,
            tempTrend = filteredBatch.tempTrend,
            restHr = filteredBatch.restHr,
            trainingLoad = filteredBatch.trainingLoad,
            vo2Max = filteredBatch.vo2Max,
            energyScore = filteredBatch.energyScore,
            daytimeSleep = filteredBatch.daytimeSleep,
            abnormalAlerts = filteredBatch.abnormalAlerts,
        )

        val includeRoute = HealthConnectMapper.PERM_WRITE_EXERCISE_ROUTE in activeWritePerms
        val mappedGroups = HealthConnectMapper.mapQueue(
            queue = incrementalQueue,
            includeExerciseRoute = includeRoute,
        )

        var totalWritten = 0
        var writtenGroups = 0
        var skippedUnpermitted = 0
        val failedGroups = ArrayList<String>()
        val failedPermissions = LinkedHashSet<String>()
        val detailLines = ArrayList<String>()

        for (group in mappedGroups) {
            if (group.permission !in activeWritePerms) {
                skippedUnpermitted++
                detailLines.add("跳过 ${group.label}（未授权，共 ${group.records.size} 条）")
                continue
            }
            try {
                for (chunk in group.records.chunked(BATCH_CHUNK_SIZE)) {
                    client.insertRecords(chunk)
                }
                totalWritten += group.records.size
                writtenGroups++
                detailLines.add("已写入 ${group.label}：${group.records.size} 条")
            } catch (t: Throwable) {
                val err = t.message?.take(120) ?: t.javaClass.simpleName
                failedGroups.add("${group.label}($err)")
                failedPermissions.add(group.permission)
                detailLines.add("写入失败 ${group.label}：$err")
                Log.w(PackageNames.LOG_TAG, "HealthConnectSink: insert failed for ${group.label}", t)
            }
        }

        val succeededCategories = resolveSucceededCategories(
            activeWritePerms = activeWritePerms,
            failedPermissions = failedPermissions,
        )
        val updatedWatermarks = IncrementalFilter.advanceWatermarks(
            current = watermarks,
            queue = queueData,
            succeeded = succeededCategories,
            stageScheme = queueData.stageScheme,
        )
        saveWatermarks(updatedWatermarks, activeWritePerms)

        val ok = failedGroups.isEmpty()
        val summary = when {
            !ok -> "Health Connect 部分写入失败（${failedGroups.joinToString("、")}）"
            totalWritten > 0 -> {
                val skipSuffix = if (skippedUnpermitted > 0) "，跳过 $skippedUnpermitted 类未授权" else ""
                "已写入 Health Connect（$writtenGroups 类共 $totalWritten 条$skipSuffix）"
            }
            skippedUnpermitted > 0 -> "Health Connect 队列中有 $skippedUnpermitted 类未授权，无已授权写入项"
            else -> "Health Connect 已是最新（队列无可写入记录）"
        }

        recordResult(ok = ok, summary = summary)
        val detail = if (detailLines.isNotEmpty()) {
            "$summary\n\n${detailLines.joinToString("\n")}"
        } else {
            summary
        }
        return HealthActionResult(ok = ok, summary = summary, detail = detail)
    }

    private fun readLatestQueueJson(): String? {
        val dumpQueueSrc = "${HealthBridgeContract.SHEALTH_DUMP_DIR}/${HealthBridgeContract.QUEUE_FILE_NAME}"
        val legacyPubQueueSrc = "${HealthBridgeContract.SHEALTH_PUBLIC_DIR}/${HealthBridgeContract.QUEUE_FILE_NAME}"
        val stagedFile = File(appContext.cacheDir, ".wb_hc_queue_${System.nanoTime()}.json")
        val uid = appContext.applicationInfo.uid
        return try {
            val cmd = "set -e; " +
                "if [ -s '$dumpQueueSrc' ]; then SRC='$dumpQueueSrc'; " +
                "elif [ -s '$legacyPubQueueSrc' ]; then SRC='$legacyPubQueueSrc'; " +
                "else exit 2; fi; " +
                "cp -f \"\$SRC\" '${stagedFile.absolutePath}'; " +
                "chown $uid:$uid '${stagedFile.absolutePath}'; " +
                "chmod 0600 '${stagedFile.absolutePath}'"
            val result = shell.exec(cmd, timeoutSec = 20L)
            if (!result.ok || !stagedFile.isFile || stagedFile.length() <= 0L) {
                null
            } else {
                stagedFile.readText(Charsets.UTF_8)
            }
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "HealthConnectSink: failed to stage queue file", t)
            null
        } finally {
            stagedFile.delete()
        }
    }

    private fun querySdkStatus(): Int {
        return try {
            HealthConnectClient.getSdkStatus(appContext)
        } catch (_: Throwable) {
            HealthConnectClient.SDK_UNAVAILABLE
        }
    }

    private fun buildStatus(sdkStatus: Int, granted: Set<String>): HealthConnectStatus {
        val lastAt = prefs.getLong(KEY_LAST_SYNC_AT, 0L)
        val lastSummary = prefs.getString(KEY_LAST_SYNC_SUMMARY, null)?.takeIf { it.isNotBlank() }
        val lastOk = if (prefs.contains(KEY_LAST_SYNC_OK)) {
            prefs.getBoolean(KEY_LAST_SYNC_OK, false)
        } else {
            null
        }
        return HealthConnectStatus(
            sdkStatus = sdkStatus,
            grantedPermissions = granted,
            totalPermissions = HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
            lastSyncAtMs = lastAt,
            lastSyncOk = lastOk,
            lastSyncSummary = lastSummary,
        )
    }

    private fun loadEffectiveWatermarks(activeWritePerms: Set<String>): ImportWatermarks {
        val raw = prefs.getString(KEY_WATERMARKS_JSON, null)
        val stored = HealthQueueCodec.decodeWatermarks(raw)
        if (stored.timestamps.isEmpty()) {
            return stored
        }
        val prevPerms = prefs.getStringSet(KEY_GRANTED_PERMS_SNAPSHOT, emptySet()).orEmpty()
        val newlyGranted = activeWritePerms - prevPerms
        if (newlyGranted.isEmpty()) {
            return stored
        }
        val updated = LinkedHashMap<HealthCategory, Long>(stored.timestamps)
        for ((category, perms) in CATEGORY_PERMISSIONS) {
            if (perms.any { perm -> perm in newlyGranted }) {
                updated.remove(category)
            }
        }
        return ImportWatermarks(stageScheme = stored.stageScheme, timestamps = updated)
    }

    private fun saveWatermarks(watermarks: ImportWatermarks, activeWritePerms: Set<String>) {
        val healthyPerms = activeWritePerms.toSet()
        prefs.edit()
            .putString(KEY_WATERMARKS_JSON, HealthQueueCodec.encodeWatermarksToString(watermarks))
            .putStringSet(KEY_GRANTED_PERMS_SNAPSHOT, healthyPerms)
            .commit()
    }

    private fun resolveSucceededCategories(
        activeWritePerms: Set<String>,
        failedPermissions: Set<String>,
    ): Set<HealthCategory> {
        val succeeded = LinkedHashSet<HealthCategory>()
        for ((category, perms) in CATEGORY_PERMISSIONS) {
            val grantedSubset = perms.filter { perm -> perm in activeWritePerms }
            if (grantedSubset.isNotEmpty() && grantedSubset.none { perm -> perm in failedPermissions }) {
                succeeded.add(category)
            }
        }
        return succeeded
    }

    private fun recordResult(ok: Boolean, summary: String) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_AT, System.currentTimeMillis())
            .putBoolean(KEY_LAST_SYNC_OK, ok)
            .putString(KEY_LAST_SYNC_SUMMARY, summary)
            .commit()
    }

    companion object {
        private const val PREFS_NAME = "health_connect_sink"
        private const val KEY_LAST_SYNC_AT = "last_sync_at"
        private const val KEY_LAST_SYNC_OK = "last_sync_ok"
        private const val KEY_LAST_SYNC_SUMMARY = "last_sync_summary"
        private const val KEY_WATERMARKS_JSON = "hc_watermarks_json"
        private const val KEY_GRANTED_PERMS_SNAPSHOT = "hc_granted_perms_snapshot"
        private const val BATCH_CHUNK_SIZE = 400

        private val CATEGORY_PERMISSIONS: Map<HealthCategory, Set<String>> = linkedMapOf(
            HealthCategory.STEPS to setOf(HealthConnectMapper.PERM_WRITE_STEPS),
            HealthCategory.CALORIES to setOf(HealthConnectMapper.PERM_WRITE_ACTIVE_CALORIES),
            HealthCategory.FLOORS to setOf(HealthConnectMapper.PERM_WRITE_FLOORS),
            HealthCategory.HR to setOf(HealthConnectMapper.PERM_WRITE_HEART_RATE),
            HealthCategory.REST_HR to setOf(HealthConnectMapper.PERM_WRITE_RESTING_HR),
            HealthCategory.SPO2 to setOf(HealthConnectMapper.PERM_WRITE_SPO2),
            HealthCategory.SLEEP to setOf(
                HealthConnectMapper.PERM_WRITE_SLEEP,
                HealthConnectMapper.PERM_WRITE_HRV,
                HealthConnectMapper.PERM_WRITE_RESPIRATORY,
            ),
            HealthCategory.DAYTIME_SLEEP to setOf(HealthConnectMapper.PERM_WRITE_SLEEP),
            HealthCategory.WORKOUT to setOf(
                HealthConnectMapper.PERM_WRITE_EXERCISE,
                HealthConnectMapper.PERM_WRITE_DISTANCE,
                HealthConnectMapper.PERM_WRITE_TOTAL_CALORIES,
            ),
            HealthCategory.WEIGHT to setOf(
                HealthConnectMapper.PERM_WRITE_WEIGHT,
                HealthConnectMapper.PERM_WRITE_BODY_FAT,
                HealthConnectMapper.PERM_WRITE_LEAN_BODY_MASS,
                HealthConnectMapper.PERM_WRITE_BODY_WATER_MASS,
                HealthConnectMapper.PERM_WRITE_BMR,
            ),
            HealthCategory.BLOOD_PRESSURE to setOf(HealthConnectMapper.PERM_WRITE_BLOOD_PRESSURE),
            HealthCategory.SKIN_TEMP to setOf(
                HealthConnectMapper.PERM_WRITE_SKIN_TEMP,
                HealthConnectMapper.PERM_WRITE_BODY_TEMP,
            ),
            HealthCategory.VO2_MAX to setOf(HealthConnectMapper.PERM_WRITE_VO2_MAX),
        )
    }
}
