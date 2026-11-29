package com.alfred.wearbridge.extra

import com.alfred.wearbridge.core.RootShell

/** 触发并检查三星健康数据导出（导出逻辑在 SHealthDumpHook 里，运行于三星健康进程）。 */
object SHealthData {

    const val SAMSUNG_HEALTH_PKG = "com.sec.android.app.shealth"
    const val MI_HEALTH_PKG = "com.mi.health"
    const val ACTION_DUMP = "com.alfred.watchsleepdnd.ACTION_DUMP_SHEALTH"
    const val ACTION_IMPORT = MiHealthSinkHook.ACTION_IMPORT

    /** 小米运动健康进程里 Hook 写回的导入结果。 */
    private const val MI_RESULT = "/data/data/com.mi.health/files/watchsleepdnd/result.json"

    /** 三星健康主界面 Activity（用于在进程未运行时拉起它，触发数据库打开）。 */
    private const val MAIN_ACTIVITY =
        "com.sec.android.app.shealth/com.samsung.android.app.shealth.home.HomeMainActivity"

    /** Hook 把导出结果写到这里。 */
    private const val DUMP_DIR =
        "/data/data/com.sec.android.app.shealth/files/watchsleepdnd/dump"

    /** 请求一次导出：先广播给已在运行的三星健康，再拉起界面确保进程存在。 */
    fun requestDump(): String {
        val broadcast = RootShell.run("am broadcast -a $ACTION_DUMP -p $SAMSUNG_HEALTH_PKG")
            .getOrElse { return "广播失败：$it" }
        val start = RootShell.run("am start -n $MAIN_ACTIVITY")
            .getOrElse { return "启动三星健康失败：$it" }
        return "已请求导出\n$broadcast\n$start"
    }

    /** 已完成的导出时间；未完成返回 null。 */
    fun dumpDoneAt(): String? =
        RootShell.run("cat $DUMP_DIR/done 2>/dev/null")
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("No such file") }

    /** 导出概要：meta.json + tables.txt 的行数。 */
    fun summary(): String {
        val meta = RootShell.run("cat $DUMP_DIR/meta.json 2>/dev/null").getOrNull().orEmpty().trim()
        val tables = RootShell.run("cat $DUMP_DIR/tables.txt 2>/dev/null").getOrNull().orEmpty().trim()
        if (meta.isBlank()) return "还没有导出结果。请先点「导出手表健康数据」。"
        val tableCount = tables.lines().count { it.isNotBlank() }
        val totalRows = tables.lines().sumOf { line ->
            line.substringAfter('\t', "").toLongOrNull() ?: 0L
        }
        val size = RootShell.run("du -sh $DUMP_DIR 2>/dev/null").getOrNull().orEmpty().trim()
        val queue = queueStats()
        return "导出时间：${dumpDoneAt() ?: "未完成"}\n表数量：$tableCount，总行数：$totalRows\n占用：$size\n\n$meta" +
            if (queue.isBlank()) "" else "\n\n小米运动健康队列：\n$queue"
    }

    /** 队列统计（由三星健康进程里的 Hook 生成）。 */
    fun queueStats(): String =
        RootShell.run("cat $DUMP_DIR/queue_stats.json 2>/dev/null")
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("No such file") }
            .orEmpty()

    /** 把队列推给小米运动健康并等待导入结果。阻塞，必须在后台线程调用。 */
    fun pushToMiHealth(): String {
        val stats = queueStats()
        if (stats.isBlank()) {
            return "还没有可写入的队列。请先点「导出手表健康数据」，等导出完成后再同步。"
        }
        val prep = RootShell.run(
            "set -e; D=/data/data/com.mi.health/files/watchsleepdnd; " +
                "mkdir -p \"\$D\"; rm -f \"\$D/result.json\"; " +
                "cp $DUMP_DIR/mihealth_queue.json \"\$D/queue.json\"; " +
                "UID=\$(stat -c %u /data/data/com.mi.health); GID=\$(stat -c %g /data/data/com.mi.health); " +
                "chown \$UID:\$GID \"\$D\" \"\$D/queue.json\"; chmod 700 \"\$D\"; chmod 600 \"\$D/queue.json\"; " +
                "ls -lZ \"\$D\""
        ).getOrElse { return "准备队列失败：$it" }
        if (!prep.contains("queue.json")) return "准备队列失败：$prep"

        // 确保小米运动健康进程活着（动态注册的广播接收器只在进程存在时可用）
        RootShell.run("monkey -p $MI_HEALTH_PKG -c android.intent.category.LAUNCHER 1")
        Thread.sleep(3_000)
        val broadcast = RootShell.run("am broadcast -a $ACTION_IMPORT -p $MI_HEALTH_PKG")
            .getOrElse { return "广播失败：$it" }

        val deadline = System.currentTimeMillis() + 90_000
        var result: String? = null
        while (System.currentTimeMillis() < deadline) {
            result = miResult()
            if (result != null) break
            Thread.sleep(1_500)
        }
        return if (result != null) {
            "导入完成：\n$result"
        } else {
            "等待小米运动健康写入超时。请确认 LSPosed 作用域勾选了 com.mi.health，" +
                "并重新打开小米运动健康后再试。\n\n$prep\n$broadcast"
        }
    }

    /** 小米运动健康进程写回来的导入结果。 */
    fun miResult(): String? =
        RootShell.run("cat $MI_RESULT 2>/dev/null")
            .getOrNull()
            ?.trim()
            ?.takeIf { it.isNotBlank() && !it.contains("No such file") }

    /** 拉取到的表清单（用于调试/映射）。 */
    fun tables(): List<Pair<String, Long>> {
        val text = RootShell.run("cat $DUMP_DIR/tables.txt 2>/dev/null").getOrNull().orEmpty()
        return text.lines().mapNotNull { line ->
            val name = line.substringBefore('\t').takeIf { it.isNotBlank() } ?: return@mapNotNull null
            name to (line.substringAfter('\t', "0").toLongOrNull() ?: 0L)
        }
    }
}
