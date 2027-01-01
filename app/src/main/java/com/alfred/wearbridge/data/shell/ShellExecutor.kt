package com.alfred.wearbridge.data.shell

import java.io.InputStream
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
        val output = StringBuffer()
        // Drain stdout/stderr concurrently BEFORE writing commands to stdin to avoid pipe deadlocks.
        val pump = Thread({
            drainStreamSafely(process.inputStream, output)
        }, "WearBridge-RootShellPump").apply {
            isDaemon = true
            start()
        }
        process.outputStream.bufferedWriter().use { writer ->
            for (cmd in commands) {
                writer.write(cmd)
                writer.newLine()
            }
            writer.write("exit")
            writer.newLine()
        }

        if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            pump.join(200L)
            ShellResult(-2, "执行超时（${timeoutSec}s），请确认已授予 Root 权限")
        } else {
            pump.join(1_000L)
            ShellResult(process.exitValue(), output.toString().trim())
        }
    } catch (t: Throwable) {
        ShellResult(-1, "无法获取 Root：${t.message ?: t.javaClass.simpleName}")
    }

    /**
     * Reads all available lines from [stream] into [output], swallowing stream-closed /
     * interrupted I/O errors caused by `process.destroyForcibly()` on another thread so the
     * background pump thread never crashes the app process.
     */
    internal fun drainStreamSafely(stream: InputStream, output: StringBuffer) {
        try {
            stream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    output.append(line).append('\n')
                }
            }
        } catch (_: Throwable) {
            // Expected when the process stream is forcibly closed on timeout or cancellation.
        }
    }
}
