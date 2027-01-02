package com.alfred.wearbridge.data.health

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.health.HealthConnectMapper
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.telemetry.EventLogStore
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/** Typed state snapshot of the Samsung Health -> Mi Health / Health Connect bridge. */
data class HealthBridgeState(
    val isLoadingSummary: Boolean = false,
    val lastDumpAt: String? = null,
    val tableCount: Int = 0,
    val totalRows: Long = 0L,
    val dumpSize: String? = null,
    val queueCounts: Map<String, Int> = emptyMap(),
    val queueBytes: Long = 0L,
    val lastImportResult: String? = null,
    val lastImportOk: Boolean? = null,
    val rawSummary: String? = null,
    val lastAutoSyncAt: Long = 0L,
    val lastAutoSyncSummary: String? = null,
    val lastAutoSyncOk: Boolean? = null,
    val healthConnectAvailable: Boolean = false,
    val healthConnectGrantedCount: Int = 0,
    val healthConnectTotalPermissions: Int = HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
    val lastHealthConnectResult: String? = null,
    val lastHealthConnectOk: Boolean? = null,
    val lastHealthConnectAt: Long = 0L,
) {
    val hasDump: Boolean
        get() = !lastDumpAt.isNullOrBlank() || tableCount > 0

    val totalQueueRecords: Int
        get() = queueCounts.values.sum()

    val hasAnyHealthConnectPermission: Boolean
        get() = healthConnectGrantedCount > 0
}

/** Result of a health dump, Mi Health push, or full silent sync action. */
data class HealthActionResult(
    val ok: Boolean,
    val summary: String,
    val detail: String = summary,
    val permanentFailure: Boolean = false,
    val dumpedAt: String? = null,
)

/**
 * Companion-app coordinator for the headless Samsung Health -> Mi Health bridge.
 *
 * Uses `content call` to atomically wake and unfreeze Samsung Health `:remote` and Mi Health
 * `:device` with zero foreground Activity launches, falling back to foreground-flagged broadcasts
 * if a provider method is not intercepted. All shell operations must run off the main thread.
 */
class HealthBridgeRepository(
    private val context: Context? = null,
    private val shell: ShellExecutor = RootShell,
    private val configRepository: ConfigRepository? = null,
    private val eventLogStore: EventLogStore? = null,
    private val miHealthInstalledCheck: () -> Boolean = {
        context == null || isPackageInstalled(context, PackageNames.MI_HEALTH)
    },
    private val healthConnectSink: HealthConnectSink? = null,
    private val healthConnectEnabledCheck: () -> Boolean = {
        configRepository?.currentSyncConfig()?.healthConnectSync == true
    },
) {
    private val prefs: SharedPreferences? =
        context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val silentSyncRunning = AtomicBoolean(false)

    /** Returns an initial state seeded with persisted auto-sync telemetry (fast, no shell I/O). */
    fun cachedAutoSyncState(): HealthBridgeState {
        val persisted = readAutoSyncSnapshot()
        val hcStatus = healthConnectSink?.cachedStatus()
        return HealthBridgeState(
            lastAutoSyncAt = persisted.at,
            lastAutoSyncSummary = persisted.summary,
            lastAutoSyncOk = persisted.ok,
            healthConnectAvailable = hcStatus?.isSdkAvailable == true,
            healthConnectGrantedCount = hcStatus?.grantedCount ?: 0,
            healthConnectTotalPermissions = hcStatus?.totalPermissions ?: HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
            lastHealthConnectResult = hcStatus?.lastSyncSummary,
            lastHealthConnectOk = hcStatus?.lastSyncOk,
            lastHealthConnectAt = hcStatus?.lastSyncAtMs ?: 0L,
        )
    }

    /** Reads dump metadata, table counts, queue stats, Mi Health result, and Health Connect status. */
    fun loadSummary(): HealthBridgeState {
        val persisted = readAutoSyncSnapshot()
        val hcStatus = healthConnectSink?.inspectStatusBlocking()
        val dumpDir = HealthBridgeContract.SHEALTH_DUMP_DIR
        val pubDir = HealthBridgeContract.SHEALTH_PUBLIC_DIR
        val miResultPath = HealthBridgeContract.MI_RESULT_ABS_PATH

        val out = shell.exec(
            "echo '$MARKER_DONE'",
            "cat '$dumpDir/${HealthBridgeContract.DONE_FILE_NAME}' 2>/dev/null || true",
            "echo '$MARKER_META'",
            "cat '$dumpDir/${HealthBridgeContract.META_FILE_NAME}' 2>/dev/null || true",
            "echo '$MARKER_TABLES'",
            "cat '$dumpDir/${HealthBridgeContract.TABLES_FILE_NAME}' 2>/dev/null || true",
            "echo '$MARKER_SIZE'",
            "du -sh '$dumpDir' 2>/dev/null | awk '{print \$1}' || true",
            "echo '$MARKER_QUEUE_STATS'",
            "cat '$dumpDir/${HealthBridgeContract.QUEUE_STATS_FILE_NAME}' 2>/dev/null || " +
                "cat '$pubDir/${HealthBridgeContract.QUEUE_STATS_FILE_NAME}' 2>/dev/null || true",
            "echo '$MARKER_MI_RESULT'",
            "cat '$miResultPath' 2>/dev/null || true",
            timeoutSec = 20L,
        )
        if (!out.ok) {
            return HealthBridgeState(
                rawSummary = "读取导出状态失败：${out.text.ifBlank { "exit=${out.code}" }}",
                lastAutoSyncAt = persisted.at,
                lastAutoSyncSummary = persisted.summary,
                lastAutoSyncOk = persisted.ok,
                healthConnectAvailable = hcStatus?.isSdkAvailable == true,
                healthConnectGrantedCount = hcStatus?.grantedCount ?: 0,
                healthConnectTotalPermissions = hcStatus?.totalPermissions ?: HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
                lastHealthConnectResult = hcStatus?.lastSyncSummary,
                lastHealthConnectOk = hcStatus?.lastSyncOk,
                lastHealthConnectAt = hcStatus?.lastSyncAtMs ?: 0L,
            )
        }

        val sections = splitSections(out.text)
        val doneAt = sections[MARKER_DONE]?.trim()?.takeIf { it.isNotBlank() }
        val meta = sections[MARKER_META]?.trim()?.takeIf { it.isNotBlank() }
        val tablesRaw = sections[MARKER_TABLES].orEmpty()
        val dumpSize = sections[MARKER_SIZE]?.trim()?.takeIf { it.isNotBlank() }
        val queueStatsRaw = sections[MARKER_QUEUE_STATS]?.trim()?.takeIf { it.isNotBlank() }
        val miResultRaw = sections[MARKER_MI_RESULT]?.trim()?.takeIf { it.isNotBlank() }

        val tablePairs = parseTables(tablesRaw)
        val tableCount = tablePairs.size
        val totalRows = tablePairs.sumOf { it.second }

        val parsedStats = queueStatsRaw?.let { HealthQueueCodec.decodeStats(it) }
        val queueCounts = parsedStats?.toCountMap().orEmpty()
        val queueBytes = parsedStats?.bytes ?: 0L
        val importOk = miResultRaw?.let(::evaluateImportResultOk)

        val summaryText = buildRawSummary(
            doneAt = doneAt,
            tableCount = tableCount,
            totalRows = totalRows,
            dumpSize = dumpSize,
            meta = meta,
            queueStatsRaw = queueStatsRaw,
            miResultRaw = miResultRaw,
        )

        return HealthBridgeState(
            isLoadingSummary = false,
            lastDumpAt = doneAt,
            tableCount = tableCount,
            totalRows = totalRows,
            dumpSize = dumpSize,
            queueCounts = queueCounts,
            queueBytes = queueBytes,
            lastImportResult = miResultRaw,
            lastImportOk = importOk,
            rawSummary = summaryText,
            lastAutoSyncAt = persisted.at,
            lastAutoSyncSummary = persisted.summary,
            lastAutoSyncOk = persisted.ok,
            healthConnectAvailable = hcStatus?.isSdkAvailable == true,
            healthConnectGrantedCount = hcStatus?.grantedCount ?: 0,
            healthConnectTotalPermissions = hcStatus?.totalPermissions ?: HealthConnectMapper.ALL_WRITE_PERMISSIONS.size,
            lastHealthConnectResult = hcStatus?.lastSyncSummary,
            lastHealthConnectOk = hcStatus?.lastSyncOk,
            lastHealthConnectAt = hcStatus?.lastSyncAtMs ?: 0L,
        )
    }

    /** Pushes the latest exported queue directly into Android Health Connect (zero-hook official SDK). */
    fun pushToHealthConnect(): HealthActionResult {
        val sink = healthConnectSink ?: return HealthActionResult(
            ok = false,
            summary = "当前环境未初始化 Health Connect 写入通道",
            detail = "当前环境未初始化 Health Connect 写入通道",
            permanentFailure = true,
        )
        return sink.pushLatestQueueBlocking()
    }

    /**
     * Triggers a 100% headless Samsung Health export via `SleepDataProvider.call()`, falling back
     * to a foreground-flagged `ACTION_DUMP` broadcast + `done` timestamp polling if needed.
     */
    fun requestDump(fullDump: Boolean = false): HealthActionResult {
        val mode = if (fullDump) {
            HealthBridgeContract.DUMP_MODE_FULL
        } else {
            HealthBridgeContract.DUMP_MODE_QUEUE
        }
        val prevDoneAt = readDoneTimestamp()

        val callOut = shell.exec(
            "content call --uri ${HealthBridgeContract.SHEALTH_SLEEP_PROVIDER_URI} " +
                "--method ${HealthBridgeContract.METHOD_DUMP} --arg $mode",
            timeoutSec = CONTENT_CALL_TIMEOUT_SEC,
        )
        if (callOut.code == ROOT_UNAVAILABLE_CODE) {
            return HealthActionResult(
                ok = false,
                summary = "无法获取 Root 权限",
                detail = callOut.text.ifBlank { "无法获取 Root 权限" },
                permanentFailure = true,
            )
        }

        val bundle = parseContentCallBundle(callOut.text)
        val ok = bundle[HealthBridgeContract.BUNDLE_OK]?.equals("true", ignoreCase = true) == true
        val status = bundle[HealthBridgeContract.BUNDLE_STATUS]
        val dumpedAt = bundle[HealthBridgeContract.BUNDLE_DUMPED_AT]?.cleanBundleValue()
        val recordCount = bundle[HealthBridgeContract.BUNDLE_RECORD_COUNT]?.toIntOrNull()
        val error = bundle[HealthBridgeContract.BUNDLE_ERROR]?.cleanBundleValue()

        if (status == HealthBridgeContract.STATUS_KEY_LOCKED) {
            val msg = "三星健康已开启应用锁，请先打开三星健康解锁一次后再试"
            val detail = listOfNotNull(msg, error, callOut.text.takeIf { it.isNotBlank() })
                .joinToString("\n")
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = detail,
                permanentFailure = true,
            )
        }

        if (ok && status == HealthBridgeContract.STATUS_OK) {
            val countText = recordCount?.let { "（共 $it 条）" }.orEmpty()
            val summary = if (fullDump) "已完成完整数据导出$countText" else "已无头导出健康队列$countText"
            return HealthActionResult(
                ok = true,
                summary = summary,
                detail = callOut.text.ifBlank { summary },
                dumpedAt = dumpedAt ?: readDoneTimestamp(),
            )
        }

        if (status == HealthBridgeContract.STATUS_ERROR) {
            val msg = error?.let { "三星健康导出失败：$it" } ?: "三星健康导出失败"
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = callOut.text.ifBlank { msg },
            )
        }

        // Either STATUS_STARTED / STATUS_BUSY or provider call was not intercepted (Result: null).
        val needsFallbackBroadcast = status != HealthBridgeContract.STATUS_STARTED &&
            status != HealthBridgeContract.STATUS_BUSY
        var broadcastDetail = ""
        if (needsFallbackBroadcast) {
            if (context != null) {
                try {
                    BridgeBroadcasts.send(
                        context.applicationContext,
                        Intent(HealthBridgeContract.ACTION_DUMP).apply {
                            setPackage(PackageNames.SHEALTH)
                            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                            putExtra(HealthBridgeContract.EXTRA_DUMP_MODE, mode)
                        },
                    )
                } catch (_: Throwable) {
                }
            }
            val broadcast = shell.exec(
                "am broadcast -a ${HealthBridgeContract.ACTION_DUMP} " +
                    "-p ${PackageNames.SHEALTH} --receiver-foreground " +
                    "--es ${HealthBridgeContract.EXTRA_DUMP_MODE} $mode",
            )
            if (!broadcast.ok) {
                val detail = "发送导出广播失败：${broadcast.text.ifBlank { "exit=${broadcast.code}" }}"
                return HealthActionResult(
                    ok = false,
                    summary = "发送导出广播失败",
                    detail = detail,
                    permanentFailure = broadcast.code == ROOT_UNAVAILABLE_CODE,
                )
            }
            broadcastDetail = broadcast.text
        }

        val freshDoneAt = pollDoneTimestamp(previous = prevDoneAt)
        return if (freshDoneAt != null) {
            val summary = if (fullDump) "已完成完整数据导出" else "已无头导出健康队列"
            HealthActionResult(
                ok = true,
                summary = summary,
                detail = listOf(summary, "done=$freshDoneAt", callOut.text, broadcastDetail)
                    .filter { it.isNotBlank() }
                    .joinToString("\n"),
                dumpedAt = freshDoneAt,
            )
        } else {
            val detail = buildString {
                append("等待三星健康后台导出超时（${DUMP_POLL_TIMEOUT_MS / 1000}s）。")
                append("请确认 LSPosed 作用域已勾选 ${PackageNames.SHEALTH}，且设备已完成解锁。")
                if (callOut.text.isNotBlank()) {
                    append("\n\ncontent call:\n").append(callOut.text)
                }
                if (broadcastDetail.isNotBlank()) {
                    append("\n\nbroadcast:\n").append(broadcastDetail)
                }
            }
            HealthActionResult(
                ok = false,
                summary = "等待三星健康后台导出超时",
                detail = detail,
            )
        }
    }

    /**
     * Copies `mihealth_queue.json` into Mi Health's private directory, atomically wakes/unfreezes
     * Mi Health `:device` via `DataContentProvider.call()` (with foreground broadcast fallback),
     * and polls `result.json` until updated.
     */
    fun pushToMiHealth(): HealthActionResult {
        if (!miHealthInstalledCheck()) {
            val msg = "未安装小米运动健康，无法写入健康数据"
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = msg,
                permanentFailure = true,
            )
        }
        val dumpQueueSrc = "${HealthBridgeContract.SHEALTH_DUMP_DIR}/${HealthBridgeContract.QUEUE_FILE_NAME}"
        val legacyPubQueueSrc = "${HealthBridgeContract.SHEALTH_PUBLIC_DIR}/${HealthBridgeContract.QUEUE_FILE_NAME}"
        val miWorkDir = HealthBridgeContract.MI_WORK_DIR
        val miPkg = PackageNames.MI_HEALTH

        val checkStats = shell.exec("test -s '$dumpQueueSrc' || test -s '$legacyPubQueueSrc'")
        if (checkStats.code == ROOT_UNAVAILABLE_CODE) {
            return HealthActionResult(
                ok = false,
                summary = "无法获取 Root 权限",
                detail = checkStats.text.ifBlank { "无法获取 Root 权限" },
                permanentFailure = true,
            )
        }
        if (!checkStats.ok) {
            val msg = "还没有可写入的队列，请先执行导出"
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = msg,
                permanentFailure = true,
            )
        }

        val prep = shell.exec(
            "set -e; " +
                "if [ -s '$dumpQueueSrc' ]; then SRC='$dumpQueueSrc'; else SRC='$legacyPubQueueSrc'; fi; " +
                "test -s \"\$SRC\"; " +
                "D='$miWorkDir'; mkdir -p \"\$D\"; rm -f \"\$D/result.json\"; " +
                "cp \"\$SRC\" \"\$D/queue.json\"; " +
                "UID=\$(stat -c %u /data/data/$miPkg); GID=\$(stat -c %g /data/data/$miPkg); " +
                "chown \$UID:\$GID \"\$D\" \"\$D/queue.json\"; chmod 700 \"\$D\"; chmod 600 \"\$D/queue.json\"; " +
                "LABEL=\$(ls -Zd /data/data/$miPkg/files | awk '{print \$1}'); " +
                "chcon \"\$LABEL\" \"\$D\" \"\$D/queue.json\" 2>/dev/null || true; " +
                "ls -lZ \"\$D\"",
        )
        if (prep.code == ROOT_UNAVAILABLE_CODE) {
            return HealthActionResult(
                ok = false,
                summary = "无法获取 Root 权限",
                detail = prep.text.ifBlank { "无法获取 Root 权限" },
                permanentFailure = true,
            )
        }
        if (!prep.ok || prep.text.lines().none { it.trimStart().startsWith("-") && it.contains("queue.json") }) {
            val detail = "准备队列失败：${prep.text.ifBlank { "exit=${prep.code}" }}"
            return HealthActionResult(ok = false, summary = "准备导入队列失败", detail = detail)
        }

        val callOut = shell.exec(
            "content call --uri ${HealthBridgeContract.MI_MAIN_PROVIDER_URI} " +
                "--method ${HealthBridgeContract.METHOD_IMPORT}",
            timeoutSec = CONTENT_CALL_TIMEOUT_SEC,
        )
        if (callOut.code == ROOT_UNAVAILABLE_CODE) {
            return HealthActionResult(
                ok = false,
                summary = "无法获取 Root 权限",
                detail = callOut.text.ifBlank { "无法获取 Root 权限" },
                permanentFailure = true,
            )
        }

        val bundle = parseContentCallBundle(callOut.text)
        val status = bundle[HealthBridgeContract.BUNDLE_STATUS]
        val bundleError = bundle[HealthBridgeContract.BUNDLE_ERROR]?.cleanBundleValue()
        var broadcastDetail = ""

        if (bundle.isEmpty()) {
            if (context != null) {
                try {
                    BridgeBroadcasts.send(
                        context.applicationContext,
                        Intent(HealthBridgeContract.ACTION_IMPORT).apply {
                            setPackage(miPkg)
                            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                        },
                    )
                } catch (_: Throwable) {
                }
            }
            val broadcast = shell.exec(
                "am broadcast -a ${HealthBridgeContract.ACTION_IMPORT} -p $miPkg --receiver-foreground",
            )
            if (!broadcast.ok) {
                val detail = "发送导入广播失败：${broadcast.text.ifBlank { "exit=${broadcast.code}" }}"
                return HealthActionResult(
                    ok = false,
                    summary = "发送导入广播失败",
                    detail = detail,
                    permanentFailure = broadcast.code == ROOT_UNAVAILABLE_CODE,
                )
            }
            broadcastDetail = broadcast.text
        } else if (status == HealthBridgeContract.STATUS_ERROR) {
            val immediateResult = readMiResult()
            if (immediateResult != null) {
                val parsed = summarizeImportResult(immediateResult)
                return HealthActionResult(
                    ok = parsed.ok,
                    summary = parsed.summary,
                    detail = "导入结果：\n$immediateResult",
                    permanentFailure = parsed.permanentFailure,
                )
            }
            val permanent = bundleError != null && isMiHealthUninitializedError(bundleError)
            val msg = when {
                permanent -> MI_HEALTH_NOT_READY_SUMMARY
                bundleError != null -> "小米运动健康写入失败：$bundleError"
                else -> "小米运动健康写入失败"
            }
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = callOut.text.ifBlank { msg },
                permanentFailure = permanent,
            )
        }

        val resultText = pollMiResult()
        if (Thread.currentThread().isInterrupted) {
            return HealthActionResult(ok = false, summary = "等待导入结果已中断")
        }

        return if (resultText != null) {
            val parsed = summarizeImportResult(resultText)
            HealthActionResult(
                ok = parsed.ok,
                summary = parsed.summary,
                detail = "导入结果：\n$resultText",
                permanentFailure = parsed.permanentFailure,
            )
        } else {
            val detail = buildString {
                append("等待小米运动健康写入超时（${IMPORT_POLL_TIMEOUT_MS / 1000}s）。")
                append("请确认 LSPosed 作用域已勾选 $miPkg。")
                append("\n\n").append(prep.text)
                if (callOut.text.isNotBlank()) {
                    append("\n\ncontent call:\n").append(callOut.text)
                }
                if (broadcastDetail.isNotBlank()) {
                    append("\n\nbroadcast:\n").append(broadcastDetail)
                }
            }
            HealthActionResult(ok = false, summary = "等待小米运动健康写入超时", detail = detail)
        }
    }

    /**
     * Runs an end-to-end single-flight silent sync (optional headless queue dump + active target
     * sinks: Mi Health and/or Android Health Connect), persists last auto-sync status, and records
     * concise telemetry when enabled.
     */
    fun runSilentSync(
        trigger: String,
        expectedDumpedAt: String? = null,
        skipDump: Boolean = false,
    ): HealthActionResult {
        val miEnabled = (configRepository?.currentSyncConfig()?.miHealthSync ?: true) && miHealthInstalledCheck()
        val hcEnabled = healthConnectSink != null && healthConnectEnabledCheck()
        if (!miEnabled && !hcEnabled) {
            val msg = if (!miHealthInstalledCheck()) {
                "未安装小米运动健康且未启用 Health Connect，已跳过后台健康同步"
            } else {
                "未启用任何健康写入目标（小米运动健康 / Health Connect）"
            }
            return HealthActionResult(
                ok = false,
                summary = msg,
                detail = msg,
                permanentFailure = true,
            )
        }
        if (!silentSyncRunning.compareAndSet(false, true)) {
            return HealthActionResult(ok = true, summary = "已有后台健康同步正在执行")
        }
        try {
            if (skipDump && !expectedDumpedAt.isNullOrBlank()) {
                val lastSynced = prefs?.getString(KEY_LAST_SYNCED_DUMP_AT, null)
                if (expectedDumpedAt == lastSynced) {
                    return HealthActionResult(
                        ok = true,
                        summary = "该次导出已同步，跳过重复写入",
                        dumpedAt = expectedDumpedAt,
                    )
                }
            }

            var syncedDumpAt = expectedDumpedAt
            if (!skipDump) {
                val dumpResult = requestDump(fullDump = false)
                if (!dumpResult.ok) {
                    recordAutoSync(
                        trigger = trigger,
                        ok = false,
                        summary = dumpResult.summary,
                        dumpedAt = null,
                    )
                    return dumpResult
                }
                syncedDumpAt = dumpResult.dumpedAt ?: readDoneTimestamp()
            } else if (syncedDumpAt.isNullOrBlank()) {
                syncedDumpAt = readDoneTimestamp()
            }

            val sinkResults = ArrayList<HealthActionResult>(2)
            if (miEnabled) {
                sinkResults.add(pushToMiHealth())
            }
            if (hcEnabled) {
                sinkResults.add(pushToHealthConnect())
            }

            val combinedResult = if (sinkResults.size == 1) {
                sinkResults.first()
            } else {
                val allOk = sinkResults.all { it.ok }
                val allPermanent = sinkResults.filterNot { it.ok }.all { it.permanentFailure }
                HealthActionResult(
                    ok = allOk,
                    summary = sinkResults.joinToString("；") { it.summary },
                    detail = sinkResults.joinToString("\n\n---\n\n") { it.detail },
                    permanentFailure = !allOk && allPermanent,
                )
            }

            recordAutoSync(
                trigger = trigger,
                ok = combinedResult.ok,
                summary = combinedResult.summary,
                dumpedAt = if (combinedResult.ok) syncedDumpAt else null,
            )
            return combinedResult.copy(dumpedAt = syncedDumpAt)
        } finally {
            silentSyncRunning.set(false)
        }
    }

    private fun recordAutoSync(
        trigger: String,
        ok: Boolean,
        summary: String,
        dumpedAt: String?,
    ) {
        val now = System.currentTimeMillis()
        prefs?.edit()?.apply {
            putLong(KEY_LAST_AUTO_SYNC_AT, now)
            putString(KEY_LAST_AUTO_SYNC_SUMMARY, summary)
            putBoolean(KEY_LAST_AUTO_SYNC_OK, ok)
            if (ok && !dumpedAt.isNullOrBlank()) {
                putString(KEY_LAST_SYNCED_DUMP_AT, dumpedAt)
            }
            // commit synchronously so HyperOS freezing after JobService finishes never drops state.
            commit()
        }

        val reportEvents = configRepository?.currentSyncConfig()?.reportEvents ?: false
        if (reportEvents) {
            val triggerLabel = when (trigger) {
                "auto_event" -> "事件触发"
                "periodic" -> "定时兜底"
                "manual_silent" -> "手动静默"
                else -> trigger
            }
            val prefix = if (ok) "健康同步[$triggerLabel]" else "健康同步失败[$triggerLabel]"
            eventLogStore?.add(
                message = "$prefix：$summary",
                direction = SyncDirection.SYSTEM,
                time = now,
            )
        }
    }

    private data class AutoSyncSnapshot(
        val at: Long,
        val summary: String?,
        val ok: Boolean?,
    )

    private fun readAutoSyncSnapshot(): AutoSyncSnapshot {
        val store = prefs ?: return AutoSyncSnapshot(0L, null, null)
        val at = store.getLong(KEY_LAST_AUTO_SYNC_AT, 0L)
        val summary = store.getString(KEY_LAST_AUTO_SYNC_SUMMARY, null)?.takeIf { it.isNotBlank() }
        val ok = if (store.contains(KEY_LAST_AUTO_SYNC_OK)) {
            store.getBoolean(KEY_LAST_AUTO_SYNC_OK, false)
        } else {
            null
        }
        return AutoSyncSnapshot(at = at, summary = summary, ok = ok)
    }

    private fun readDoneTimestamp(): String? {
        val path = "${HealthBridgeContract.SHEALTH_DUMP_DIR}/${HealthBridgeContract.DONE_FILE_NAME}"
        val out = shell.exec("cat '$path' 2>/dev/null || true", timeoutSec = 10L)
        return if (out.ok) out.text.trim().takeIf { it.isNotBlank() } else null
    }

    private fun pollDoneTimestamp(previous: String?): String? {
        val deadline = System.currentTimeMillis() + DUMP_POLL_TIMEOUT_MS
        while (true) {
            val current = readDoneTimestamp()
            if (!current.isNullOrBlank() && current != previous) {
                return current
            }
            if (System.currentTimeMillis() >= deadline) {
                return null
            }
            try {
                Thread.sleep(DUMP_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
    }

    private fun readMiResult(): String? {
        val out = shell.exec("cat '${HealthBridgeContract.MI_RESULT_ABS_PATH}' 2>/dev/null")
        return if (out.ok) out.text.trim().takeIf { it.isNotBlank() } else null
    }

    private fun pollMiResult(): String? {
        val deadline = System.currentTimeMillis() + IMPORT_POLL_TIMEOUT_MS
        while (true) {
            val resultText = readMiResult()
            if (resultText != null) return resultText
            if (System.currentTimeMillis() >= deadline) return null
            try {
                Thread.sleep(IMPORT_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "health_sync"
        private const val KEY_LAST_AUTO_SYNC_AT = "last_auto_sync_at"
        private const val KEY_LAST_AUTO_SYNC_SUMMARY = "last_auto_sync_summary"
        private const val KEY_LAST_AUTO_SYNC_OK = "last_auto_sync_ok"
        private const val KEY_LAST_SYNCED_DUMP_AT = "last_synced_dump_at"

        private const val ROOT_UNAVAILABLE_CODE = -1
        private const val CONTENT_CALL_TIMEOUT_SEC = 25L
        private const val DUMP_POLL_TIMEOUT_MS = 20_000L
        private const val DUMP_POLL_INTERVAL_MS = 1_000L
        private const val IMPORT_POLL_TIMEOUT_MS = 25_000L
        private const val IMPORT_POLL_INTERVAL_MS = 1_000L

        private const val BUNDLE_PREFIX = "Bundle[{"
        private const val BUNDLE_SUFFIX = "}]"
        private val BUNDLE_ENTRY_SPLIT_REGEX = Regex(", (?=[A-Za-z_][A-Za-z0-9_.-]*=)")

        private const val MARKER_DONE = "__WB_H_DONE__"
        private const val MARKER_META = "__WB_H_META__"
        private const val MARKER_TABLES = "__WB_H_TABLES__"
        private const val MARKER_SIZE = "__WB_H_SIZE__"
        private const val MARKER_QUEUE_STATS = "__WB_H_QSTATS__"
        private const val MARKER_MI_RESULT = "__WB_H_MIRESULT__"

        private val ALL_MARKERS = setOf(
            MARKER_DONE,
            MARKER_META,
            MARKER_TABLES,
            MARKER_SIZE,
            MARKER_QUEUE_STATS,
            MARKER_MI_RESULT,
        )

        private val NON_CATEGORY_STEPS = setOf("purgeStages", "stageDays")

        private const val MI_HEALTH_NOT_READY_SUMMARY =
            "小米运动健康尚未登录或未初始化，请先打开小米运动健康完成登录"

        private fun isPackageInstalled(context: Context, packageName: String): Boolean = try {
            context.applicationContext.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: Throwable) {
            false
        }

        private data class ImportSummary(
            val ok: Boolean,
            val summary: String,
            val permanentFailure: Boolean = false,
        )

        private fun String.cleanBundleValue(): String? =
            trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

        /**
         * Detects Mi Health errors caused by the user not being signed in or not having selected a
         * region yet, so background `JobService` runs do not spin in exponential backoff retries.
         */
        internal fun isMiHealthUninitializedError(text: String): Boolean {
            val lower = text.lowercase()
            return lower.contains("after region has be selected") ||
                lower.contains("region has been selected") ||
                lower.contains("fitness_data not found") ||
                lower.contains("not login") ||
                lower.contains("not logged in")
        }

        /**
         * Parses `adb shell content call` output such as `Result: Bundle[{ok=true, status=ok}]`
         * into a flat string map. Returns an empty map for `Result: null`, empty bundles, or error
         * outputs so callers can cleanly trigger fallbacks.
         */
        fun parseContentCallBundle(output: String): Map<String, String> {
            val start = output.indexOf(BUNDLE_PREFIX)
            if (start < 0) return emptyMap()
            val bodyStart = start + BUNDLE_PREFIX.length
            val end = output.lastIndexOf(BUNDLE_SUFFIX)
            if (end <= bodyStart) return emptyMap()
            val body = output.substring(bodyStart, end).trim()
            if (body.isEmpty()) return emptyMap()

            val result = linkedMapOf<String, String>()
            for (entry in body.split(BUNDLE_ENTRY_SPLIT_REGEX)) {
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    val key = entry.substring(0, eq).trim()
                    val value = entry.substring(eq + 1).trim()
                    if (key.isNotEmpty()) {
                        result[key] = value
                    }
                }
            }
            return result
        }

        internal fun splitSections(output: String): Map<String, String> {
            val buckets = linkedMapOf<String, StringBuilder>()
            var current: StringBuilder? = null
            for (line in output.lines()) {
                val trimmed = line.trim()
                if (trimmed in ALL_MARKERS) {
                    current = buckets.getOrPut(trimmed) { StringBuilder() }
                } else {
                    current?.appendLine(line)
                }
            }
            return buckets.mapValues { it.value.toString().trim() }
        }

        internal fun parseTables(raw: String): List<Pair<String, Long>> =
            raw.lines().mapNotNull { line ->
                val name = line.substringBefore('\t').trim().takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                val count = line.substringAfter('\t', "0").trim().toLongOrNull() ?: 0L
                name to count
            }

        private fun evaluateImportResultOk(resultJson: String): Boolean =
            summarizeImportResult(resultJson).ok

        private fun summarizeImportResult(resultJson: String): ImportSummary = try {
            val root = JSONObject(resultJson)
            val uninitialized = isMiHealthUninitializedError(resultJson)
            if (root.has("error")) {
                val err = root.optString("error").trim().ifBlank { "小米运动健康写入失败" }
                if (uninitialized) {
                    ImportSummary(
                        ok = false,
                        summary = MI_HEALTH_NOT_READY_SUMMARY,
                        permanentFailure = true,
                    )
                } else {
                    ImportSummary(
                        ok = false,
                        summary = "写入失败：$err",
                        permanentFailure = err.contains("queue file not found", ignoreCase = true),
                    )
                }
            } else if (root.has("ok") && !root.optBoolean("ok", true)) {
                val msg = root.optString("msg").trim().ifBlank { "小米运动健康写入存在错误" }
                ImportSummary(
                    ok = false,
                    summary = if (uninitialized) MI_HEALTH_NOT_READY_SUMMARY else msg,
                    permanentFailure = uninitialized,
                )
            } else {
                val failedSteps = mutableListOf<String>()
                var importedCount = 0
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val step = root.optJSONObject(key) ?: continue
                    if (step.has("ok") && !step.optBoolean("ok", true)) {
                        failedSteps.add(key)
                    } else if (key !in NON_CATEGORY_STEPS && step.has("count")) {
                        importedCount += step.optInt("count", 0)
                    }
                }
                if (failedSteps.isNotEmpty()) {
                    ImportSummary(
                        ok = false,
                        summary = if (uninitialized) {
                            MI_HEALTH_NOT_READY_SUMMARY
                        } else {
                            "部分写入失败（${failedSteps.joinToString("/")}）"
                        },
                        permanentFailure = uninitialized,
                    )
                } else {
                    val explicitMsg = root.optString("msg").trim().takeIf { it.isNotEmpty() }
                    val summary = explicitMsg ?: if (importedCount > 0) {
                        "已写入小米运动健康（新增 $importedCount 条）"
                    } else {
                        "小米运动健康已是最新（无新增）"
                    }
                    ImportSummary(ok = true, summary = summary)
                }
            }
        } catch (_: Throwable) {
            ImportSummary(ok = false, summary = "解析小米运动健康导入结果失败")
        }

        private fun buildRawSummary(
            doneAt: String?,
            tableCount: Int,
            totalRows: Long,
            dumpSize: String?,
            meta: String?,
            queueStatsRaw: String?,
            miResultRaw: String?,
        ): String {
            if (meta == null && doneAt == null && queueStatsRaw == null && miResultRaw == null) {
                return "尚未发现导出记录。请先点击「立即静默同步」或「完整导出诊断数据」。"
            }
            return buildString {
                appendLine("导出时间：${doneAt ?: "未完成"}")
                if (tableCount > 0) {
                    appendLine("数据表：$tableCount 张 · 总行数：$totalRows")
                }
                if (!dumpSize.isNullOrBlank()) {
                    appendLine("导出占用：$dumpSize")
                }
                if (!meta.isNullOrBlank()) {
                    appendLine()
                    appendLine("meta.json:")
                    appendLine(meta)
                }
                if (!queueStatsRaw.isNullOrBlank()) {
                    appendLine()
                    appendLine("queue_stats.json:")
                    appendLine(queueStatsRaw)
                }
                if (!miResultRaw.isNullOrBlank()) {
                    appendLine()
                    appendLine("Mi Health result.json:")
                    append(miResultRaw)
                }
            }.trim()
        }
    }
}
