package com.alfred.wearbridge.data.health

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthConnectMapper
import com.alfred.wearbridge.core.health.HealthQueueCodec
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

    /** Reads the latest exported queue and upserts granted record types into Health Connect. */
    fun pushLatestQueueBlocking(): HealthActionResult {
        return runBlocking { pushLatestQueue() }
    }

    suspend fun pushLatestQueue(): HealthActionResult {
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

        val includeRoute = HealthConnectMapper.PERM_WRITE_EXERCISE_ROUTE in activeWritePerms
        val mappedGroups = HealthConnectMapper.mapQueue(
            queue = queueData,
            includeExerciseRoute = includeRoute,
        )

        var totalWritten = 0
        var writtenGroups = 0
        var skippedUnpermitted = 0
        val failedGroups = ArrayList<String>()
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
                detailLines.add("写入失败 ${group.label}：$err")
                Log.w(PackageNames.LOG_TAG, "HealthConnectSink: insert failed for ${group.label}", t)
            }
        }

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
        private const val BATCH_CHUNK_SIZE = 400
    }
}
