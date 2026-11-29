package com.alfred.wearbridge.core

import java.util.concurrent.TimeUnit

/** Root 命令执行。全部是阻塞调用，必须在后台线程使用。 */
object RootShell {

    data class Output(val code: Int, val text: String) {
        val ok get() = code == 0
    }

    /**
     * 通过 stdin 把命令交给 su，stdout/stderr 合并读取，避免任一管道写满导致死锁。
     * su 不存在、被拒绝或超时都返回非 0。
     */
    fun exec(vararg commands: String, timeoutSec: Long = 20): Output = try {
        val process = ProcessBuilder("su").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { w ->
            commands.forEach { w.write(it); w.newLine() }
            w.write("exit"); w.newLine()
        }
        val output = StringBuilder()
        val pump = Thread {
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { output.appendLine(it) } }
        }.apply { start() }
        if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            Output(-2, "执行超时（${timeoutSec}s），请确认已授予 Root 权限")
        } else {
            pump.join(1000)
            Output(process.exitValue(), output.toString().trim())
        }
    } catch (t: Throwable) {
        Output(-1, "无法获取 Root：${t.message}")
    }

    /** 兼容旧接口：返回 "exit=N\n输出"。 */
    fun run(command: String): Result<String> {
        val out = exec(command)
        return if (out.code < 0) Result.failure(IllegalStateException(out.text))
        else Result.success("exit=${out.code}\n${out.text}".trim())
    }

    /** 检查 Root 是否可用（首次会触发 Magisk/KernelSU 授权弹窗）。 */
    fun isGranted(): Boolean = exec("id -u", timeoutSec = 30).let { it.ok && it.text.lines().lastOrNull()?.trim() == "0" }
}
