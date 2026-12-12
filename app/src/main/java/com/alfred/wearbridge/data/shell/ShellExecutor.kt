package com.alfred.wearbridge.data.shell

import java.util.concurrent.TimeUnit

/** Result of executing one or more commands through a privileged shell. */
data class ShellResult(
    val code: Int,
    val text: String,
) {
    val ok: Boolean
        get() = code == 0
}

/** Abstraction over Root command execution so repositories and gateways remain testable. */
interface ShellExecutor {
    fun exec(vararg commands: String, timeoutSec: Long = 20L): ShellResult

    fun isGranted(): Boolean =
        exec("id -u", timeoutSec = 30L).let {
            it.ok && it.text.lines().lastOrNull()?.trim() == "0"
        }
}

/**
 * Production Root shell implementation.
 *
 * Uses `su -M` (global mount namespace) so cross-app file operations under `/data/data/<pkg>` are
 * visible to the target app process. All calls block and must run off the main thread.
 */
object RootShell : ShellExecutor {

    override fun exec(vararg commands: String, timeoutSec: Long): ShellResult = try {
        val process = ProcessBuilder("su", "-M").redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { writer ->
            for (cmd in commands) {
                writer.write(cmd)
                writer.newLine()
            }
            writer.write("exit")
            writer.newLine()
        }
        val output = StringBuilder()
        val pump = Thread({
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { output.appendLine(it) }
            }
        }, "WearBridge-RootShellPump").apply { start() }

        if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            ShellResult(-2, "执行超时（${timeoutSec}s），请确认已授予 Root 权限")
        } else {
            pump.join(1_000L)
            ShellResult(process.exitValue(), output.toString().trim())
        }
    } catch (t: Throwable) {
        ShellResult(-1, "无法获取 Root：${t.message ?: t.javaClass.simpleName}")
    }
}
