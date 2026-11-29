package com.alfred.wearbridge.core

import java.util.concurrent.TimeUnit

/** Root command execution. All calls block and must run on a background thread. */
object RootShell {

    data class Output(val code: Int, val text: String) {
        val ok get() = code == 0
    }

    /**
     * Feeds commands to su via stdin and reads merged stdout/stderr, avoiding deadlock from a full pipe.
     * Returns non-zero when su is missing, denied, or times out.
     */
    fun exec(vararg commands: String, timeoutSec: Long = 20): Output = try {
        // -M: force the global mount namespace; otherwise writes from the module app to another app's data directory stay in this process's namespace and are invisible to the target app.
        val process = ProcessBuilder("su", "-M").redirectErrorStream(true).start()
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

    /** Legacy interface: returns "exit=N\noutput". */
    fun run(command: String): Result<String> {
        val out = exec(command)
        return if (out.code < 0) Result.failure(IllegalStateException(out.text))
        else Result.success("exit=${out.code}\n${out.text}".trim())
    }

    /** Checks whether Root is available (the first call triggers the Magisk/KernelSU prompt). */
    fun isGranted(): Boolean = exec("id -u", timeoutSec = 30).let { it.ok && it.text.lines().lastOrNull()?.trim() == "0" }
}
