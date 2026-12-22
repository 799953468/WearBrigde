package com.alfred.wearbridge.data.camera

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

/**
 * Controls the lifecycle of the out-of-process `uid 2000` live camera preview streamer
 * ([CameraPreviewStreamerMain]).
 */
interface CameraPreviewStreamer {
    fun startOrReconnect(watchBtMac: String? = null)
    fun stop()
}

/** No-op implementation used in pure-JVM unit tests. */
object NoOpCameraPreviewStreamer : CameraPreviewStreamer {
    override fun startOrReconnect(watchBtMac: String?) = Unit
    override fun stop() = Unit
}

/**
 * Spawns and communicates with [CameraPreviewStreamerMain] over an abstract `LocalSocket`
 * (`wearbridge_cam_preview_ctl`), launching `app_process` as `uid 2000 (com.android.shell)`
 * via Root (`su`) when no daemon is currently running.
 */
class ProcessCameraPreviewStreamer(
    context: Context,
    private val shell: ShellExecutor,
) : CameraPreviewStreamer {

    private val appContext: Context = context.applicationContext
    private val spawnLock = Any()
    private val activeProcessRef = AtomicReference<Process?>(null)

    override fun startOrReconnect(watchBtMac: String?) {
        val cleanMac = watchBtMac?.trim()?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
        val reconnectCmd = if (cleanMac != null) "RECONNECT $cleanMac" else "RECONNECT"

        if (sendControlCommand(reconnectCmd)) {
            return
        }

        synchronized(spawnLock) {
            if (sendControlCommand(reconnectCmd)) {
                return
            }
            spawnDaemonProcess(cleanMac)
        }
    }

    override fun stop() {
        val stoppedViaSocket = sendControlCommand("STOP")
        val proc = activeProcessRef.getAndSet(null)
        if (proc != null && proc.isAlive) {
            try {
                if (!stoppedViaSocket) {
                    proc.destroy()
                }
            } catch (_: Throwable) {
            }
        }
        if (!stoppedViaSocket) {
            // Best-effort cleanup if an orphaned daemon exists before its LocalServerSocket bound.
            shell.exec(
                "pkill -f ${MediaBridgeContract.PREVIEW_PROCESS_NICE_NAME} >/dev/null 2>&1 || true",
                timeoutSec = 3L,
            )
        }
    }

    private fun sendControlCommand(command: String): Boolean = try {
        LocalSocket().use { client ->
            client.connect(
                LocalSocketAddress(
                    MediaBridgeContract.PREVIEW_CTL_SOCKET_NAME,
                    LocalSocketAddress.Namespace.ABSTRACT,
                ),
            )
            client.soTimeout = 1_200
            client.outputStream.write("$command\n".toByteArray(StandardCharsets.UTF_8))
            client.outputStream.flush()
            val reply = client.inputStream
                .bufferedReader(StandardCharsets.UTF_8)
                .readLine()
                ?.trim()
            reply == "OK"
        }
    } catch (_: Throwable) {
        false
    }

    private fun spawnDaemonProcess(cleanMac: String?) {
        val apkPath = appContext.applicationInfo.sourceDir
        if (apkPath.isNullOrBlank() || !isSafePosixPath(apkPath)) {
            Log.e(PackageNames.LOG_TAG, "CameraPreviewStreamer: invalid sourceDir '$apkPath'")
            return
        }
        val ownerUid = appContext.applicationInfo.uid
        val entryClass = CameraPreviewStreamerMain::class.java.name
        val niceName = MediaBridgeContract.PREVIEW_PROCESS_NICE_NAME
        val macArg = if (cleanMac != null) " --mac=$cleanMac" else ""
        val appProcessCmd =
            "CLASSPATH='$apkPath' /system/bin/app_process /system/bin " +
                "--nice-name=$niceName $entryClass --owner-uid=$ownerUid$macArg"

        // Probe toybox/KernelSU `-g/-G` group flag support first with `true`, then `exec` the
        // chosen `su` invocation directly so terminating `app_process` never triggers a fallback respawn.
        val suScript =
            "if su -g 2000 -G 2000 -G 3001 -G 3002 -G 3003 -G 1004 -G 1007 2000 -c true >/dev/null 2>&1; then " +
                "exec su -g 2000 -G 2000 -G 3001 -G 3002 -G 3003 -G 1004 -G 1007 2000 -c \"$appProcessCmd\"; " +
                "else exec su 2000 -c \"$appProcessCmd\"; fi"

        try {
            val process = ProcessBuilder("su", "-M")
                .redirectErrorStream(true)
                .start()
            process.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write("exec sh -c '${escapeSingleQuotes(suScript)}'")
                writer.newLine()
            }
            activeProcessRef.getAndSet(process)?.let { old ->
                if (old.isAlive) {
                    runCatching { old.destroy() }
                }
            }
            Thread({
                try {
                    process.inputStream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            if (line.isNotBlank()) {
                                Log.i(PackageNames.LOG_TAG, "CamPreviewProc: $line")
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }, "WearBridge-CamPreviewLogPump").apply {
                isDaemon = true
                start()
            }
            Log.i(PackageNames.LOG_TAG, "CameraPreviewStreamer: spawned uid 2000 preview daemon")
        } catch (t: Throwable) {
            Log.e(PackageNames.LOG_TAG, "CameraPreviewStreamer: failed to spawn preview daemon", t)
        }
    }

    private fun isSafePosixPath(path: String): Boolean =
        path.all { ch ->
            ch.isLetterOrDigit() || ch in charArrayOf('/', '.', '_', '-', '=', ':')
        }

    private fun escapeSingleQuotes(raw: String): String =
        raw.replace("'", "'\"'\"'")
}
