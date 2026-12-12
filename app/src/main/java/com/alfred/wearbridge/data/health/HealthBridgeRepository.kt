package com.alfred.wearbridge.data.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import org.json.JSONObject

/** Typed state snapshot of the Samsung Health -> Mi Health export/import bridge. */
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
) {
    val hasDump: Boolean
        get() = !lastDumpAt.isNullOrBlank() || tableCount > 0

    val totalQueueRecords: Int
        get() = queueCounts.values.sum()
}

/** Result of a health dump or Mi Health push action. */
data class HealthActionResult(
    val ok: Boolean,
    val summary: String,
    val detail: String = summary,
)

/**
 * Companion-app coordinator for the Samsung Health -> Mi Health bridge (replaces legacy
 * `extra/SHealthData.kt`). All operations use [ShellExecutor] and must run off the main thread.
 */
class HealthBridgeRepository(
    private val shell: ShellExecutor = RootShell,
) {
    /** Reads dump metadata, table counts, queue stats, and Mi Health import result in 1 `su` call. */
    fun loadSummary(): HealthBridgeState {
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
            "cat '$pubDir/${HealthBridgeContract.QUEUE_STATS_FILE_NAME}' 2>/dev/null || true",
            "echo '$MARKER_MI_RESULT'",
            "cat '$miResultPath' 2>/dev/null || true",
            timeoutSec = 20L,
        )
        if (!out.ok) {
            return HealthBridgeState(rawSummary = "读取导出状态失败：${out.text.ifBlank { "exit=${out.code}" }}")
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
        )
    }

    /** Triggers Samsung Health export broadcast and launches Samsung Health to ensure DB opens. */
    fun requestDump(): HealthActionResult {
        val broadcast = shell.exec(
            "am broadcast -a ${HealthBridgeContract.ACTION_DUMP} -p ${PackageNames.SHEALTH}",
        )
        if (!broadcast.ok) {
            val detail = "广播失败：${broadcast.text.ifBlank { "exit=${broadcast.code}" }}"
            return HealthActionResult(ok = false, summary = detail, detail = detail)
        }
        val start = shell.exec("am start -n ${HealthBridgeContract.SHEALTH_MAIN_ACTIVITY}")
        if (!start.ok) {
            val detail = "启动三星健康失败：${start.text.ifBlank { "exit=${start.code}" }}"
            return HealthActionResult(ok = false, summary = detail, detail = detail)
        }
        val detail = listOf("已请求三星健康导出数据", broadcast.text, start.text)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        return HealthActionResult(ok = true, summary = "已请求导出手表健康数据", detail = detail)
    }

    /** Copies the generated queue into Mi Health's private dir, triggers import, and awaits result. */
    fun pushToMiHealth(): HealthActionResult {
        val pubDir = HealthBridgeContract.SHEALTH_PUBLIC_DIR
        val queueSrc = "$pubDir/${HealthBridgeContract.QUEUE_FILE_NAME}"
        val miWorkDir = HealthBridgeContract.MI_WORK_DIR
        val miPkg = PackageNames.MI_HEALTH

        val checkStats = shell.exec("test -s '$queueSrc'")
        if (!checkStats.ok) {
            val msg = "还没有可写入的队列，请先执行「导出手表健康数据」"
            return HealthActionResult(ok = false, summary = msg, detail = msg)
        }

        val prep = shell.exec(
            "set -e; " +
                "SRC='$queueSrc'; test -s \"\$SRC\"; " +
                "D='$miWorkDir'; mkdir -p \"\$D\"; rm -f \"\$D/result.json\"; " +
                "cp \"\$SRC\" \"\$D/queue.json\"; " +
                "UID=\$(stat -c %u /data/data/$miPkg); GID=\$(stat -c %g /data/data/$miPkg); " +
                "chown \$UID:\$GID \"\$D\" \"\$D/queue.json\"; chmod 700 \"\$D\"; chmod 600 \"\$D/queue.json\"; " +
                "LABEL=\$(ls -Zd /data/data/$miPkg/files | awk '{print \$1}'); " +
                "chcon \"\$LABEL\" \"\$D\" \"\$D/queue.json\" 2>/dev/null || true; " +
                "ls -lZ \"\$D\"",
        )
        if (!prep.ok || prep.text.lines().none { it.trimStart().startsWith("-") && it.contains("queue.json") }) {
            val detail = "准备队列失败：${prep.text.ifBlank { "exit=${prep.code}" }}"
            return HealthActionResult(ok = false, summary = "准备导入队列失败", detail = detail)
        }

        // Bring Mi Health alive so its dynamically registered BroadcastReceiver receives the intent.
        shell.exec("monkey -p $miPkg -c android.intent.category.LAUNCHER 1")
        try {
            Thread.sleep(3_000L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return HealthActionResult(ok = false, summary = "导入已中断")
        }

        val broadcast = shell.exec(
            "am broadcast -a ${HealthBridgeContract.ACTION_IMPORT} -p $miPkg",
        )
        if (!broadcast.ok) {
            val detail = "发送导入广播失败：${broadcast.text.ifBlank { "exit=${broadcast.code}" }}"
            return HealthActionResult(ok = false, summary = "发送导入广播失败", detail = detail)
        }

        val deadline = System.currentTimeMillis() + IMPORT_POLL_TIMEOUT_MS
        var resultText: String? = null
        while (System.currentTimeMillis() < deadline) {
            resultText = readMiResult()
            if (resultText != null) break
            try {
                Thread.sleep(IMPORT_POLL_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return HealthActionResult(ok = false, summary = "等待导入结果已中断")
            }
        }

        return if (resultText != null) {
            val ok = evaluateImportResultOk(resultText)
            val summary = if (ok) "已写入小米运动健康" else "小米运动健康写入存在错误"
            HealthActionResult(ok = ok, summary = summary, detail = "导入结果：\n$resultText")
        } else {
            val detail = "等待小米运动健康写入超时。请确认 LSPosed 作用域勾选了 $miPkg，" +
                "并重新打开小米运动健康后再试。\n\n${prep.text}\n${broadcast.text}"
            HealthActionResult(ok = false, summary = "等待小米运动健康写入超时", detail = detail)
        }
    }

    private fun readMiResult(): String? {
        val out = shell.exec("cat '${HealthBridgeContract.MI_RESULT_ABS_PATH}' 2>/dev/null")
        return if (out.ok) out.text.trim().takeIf { it.isNotBlank() } else null
    }

    companion object {
        private const val IMPORT_POLL_TIMEOUT_MS = 90_000L
        private const val IMPORT_POLL_INTERVAL_MS = 1_500L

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

        private fun evaluateImportResultOk(resultJson: String): Boolean = try {
            val root = JSONObject(resultJson)
            if (root.has("error")) {
                false
            } else {
                var anyFailure = false
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val step = root.optJSONObject(key)
                    if (step != null && step.has("ok") && !step.optBoolean("ok", true)) {
                        anyFailure = true
                        break
                    }
                }
                !anyFailure
            }
        } catch (_: Throwable) {
            false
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
                return "尚未发现导出记录。请先点击「导出手表健康数据」。"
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
