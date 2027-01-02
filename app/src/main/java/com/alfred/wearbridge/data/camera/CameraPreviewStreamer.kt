package com.alfred.wearbridge.data.camera

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import com.alfred.wearbridge.core.camera.CameraPreviewForegroundGuard
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Controls the lifecycle of the out-of-process `uid 2000` live camera preview streamer
 * ([CameraPreviewStreamerMain]).
 */
interface CameraPreviewStreamer {
    fun startOrReconnect(watchBtMac: String? = null)

    fun startOrReconnect(watchBtMac: String?, portraitCropCenterY: Float?) {
        startOrReconnect(watchBtMac)
    }

    fun startOrReconnect(
        watchBtMac: String?,
        portraitCropCenterY: Float?,
        cameraPackages: Set<String>,
        pluginPackage: String?,
        sessionGeneration: Long,
    ) {
        startOrReconnect(watchBtMac, portraitCropCenterY)
    }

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
    private val onStatusEvent: ((String) -> Unit)? = null,
) : CameraPreviewStreamer {

    private val appContext: Context = context.applicationContext
    private val spawnLock = Any()
    private val activeProcessRef = AtomicReference<Process?>(null)
    private val intentionallyStoppedProcesses: MutableSet<Process> =
        Collections.newSetFromMap(ConcurrentHashMap<Process, Boolean>())

    override fun startOrReconnect(watchBtMac: String?) {
        startOrReconnect(
            watchBtMac = watchBtMac,
            portraitCropCenterY = null,
            cameraPackages = emptySet(),
            pluginPackage = null,
            sessionGeneration = 0L,
        )
    }

    override fun startOrReconnect(watchBtMac: String?, portraitCropCenterY: Float?) {
        startOrReconnect(
            watchBtMac = watchBtMac,
            portraitCropCenterY = portraitCropCenterY,
            cameraPackages = emptySet(),
            pluginPackage = null,
            sessionGeneration = 0L,
        )
    }

    override fun startOrReconnect(
        watchBtMac: String?,
        portraitCropCenterY: Float?,
        cameraPackages: Set<String>,
        pluginPackage: String?,
        sessionGeneration: Long,
    ) {
        val cleanMac = watchBtMac?.trim()?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
        val cleanPlugin = pluginPackage?.trim()?.takeIf { CameraPreviewForegroundGuard.isSafePackageName(it) }
        val cleanPackages = cameraPackages.filterTo(LinkedHashSet()) {
            it != "android" && CameraPreviewForegroundGuard.isSafePackageName(it)
        }
        val reconnectCmd = CameraPreviewForegroundGuard.formatReconnectCommand(
            mac = cleanMac,
            sessionGeneration = sessionGeneration,
            pluginPackage = cleanPlugin,
            cameraPackages = cleanPackages,
        )

        if (sendControlCommand(reconnectCmd)) {
            return
        }

        synchronized(spawnLock) {
            if (sendControlCommand(reconnectCmd)) {
                return
            }
            spawnDaemonProcess(
                cleanMac = cleanMac,
                portraitCropCenterY = portraitCropCenterY,
                cameraPackages = cleanPackages,
                pluginPackage = cleanPlugin,
                sessionGeneration = sessionGeneration,
            )
        }
    }

    override fun stop() {
        val proc = activeProcessRef.getAndSet(null)
        if (proc != null) {
            intentionallyStoppedProcesses.add(proc)
        }
        val stoppedViaSocket = sendControlCommand("STOP")
        if (!stoppedViaSocket) {
            // Send graceful SIGTERM so the daemon's shutdown hook sends EOS_ and releases resources.
            shell.exec(
                "pkill -TERM -f ${MediaBridgeContract.PREVIEW_PROCESS_NICE_NAME} >/dev/null 2>&1 || true",
                timeoutSec = 3L,
            )
        }
        if (proc != null && proc.isAlive) {
            try {
                if (!stoppedViaSocket) {
                    proc.destroy()
                }
            } catch (_: Throwable) {
            }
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
            val peerUid = runCatching { client.peerCredentials.uid }.getOrDefault(-1)
            if (!isTrustedDaemonUid(peerUid)) {
                Log.w(
                    PackageNames.LOG_TAG,
                    "CameraPreviewStreamer: rejected untrusted control socket peer uid=$peerUid",
                )
                return false
            }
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

    private fun spawnDaemonProcess(
        cleanMac: String?,
        portraitCropCenterY: Float?,
        cameraPackages: Set<String>,
        pluginPackage: String?,
        sessionGeneration: Long,
    ) {
        val apkPath = appContext.applicationInfo.sourceDir
        if (apkPath.isNullOrBlank() || !isSafePosixPath(apkPath)) {
            val msg = "实时预览启动失败：APK 路径校验未通过 ($apkPath)"
            Log.e(PackageNames.LOG_TAG, "CameraPreviewStreamer: invalid sourceDir '$apkPath'")
            onStatusEvent?.invoke(msg)
            return
        }
        val ownerUid = appContext.applicationInfo.uid
        val suScript = buildSpawnShellScript(
            apkPath = apkPath,
            ownerUid = ownerUid,
            niceName = MediaBridgeContract.PREVIEW_PROCESS_NICE_NAME,
            entryClass = CameraPreviewStreamerMain::class.java.name,
            cleanMac = cleanMac,
            portraitCropCenterY = portraitCropCenterY,
            cameraPackages = cameraPackages,
            pluginPackage = pluginPackage,
            sessionGeneration = sessionGeneration,
        )

        try {
            val process = ProcessBuilder("su", "-M")
                .redirectErrorStream(true)
                .start()
            process.outputStream.bufferedWriter(StandardCharsets.UTF_8).use { writer ->
                writer.write(suScript)
                writer.newLine()
            }
            activeProcessRef.getAndSet(process)?.let { old ->
                intentionallyStoppedProcesses.add(old)
                if (old.isAlive) {
                    try {
                        old.destroy()
                    } catch (_: Throwable) {
                    }
                }
            }
            Thread({
                var lastDiagnosticLine: String? = null
                try {
                    process.inputStream.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            val trimmed = line.trim()
                            if (trimmed.isEmpty()) {
                                continue
                            }
                            if (trimmed.startsWith(STATUS_LINE_PREFIX)) {
                                val status = trimmed.removePrefix(STATUS_LINE_PREFIX).trim()
                                Log.i(PackageNames.LOG_TAG, "CamPreviewStatus: $status")
                                if (status.isNotEmpty()) {
                                    onStatusEvent?.invoke(status)
                                }
                            } else {
                                lastDiagnosticLine = trimmed
                                Log.i(PackageNames.LOG_TAG, "CamPreviewProc: $trimmed")
                            }
                        }
                    }
                    val exitCode = runCatching { process.waitFor() }.getOrNull()
                    val wasIntentionalStop = intentionallyStoppedProcesses.remove(process) ||
                        activeProcessRef.get() !== process && exitCode == SIGTERM_EXIT_CODE
                    if (exitCode != null && exitCode != 0 && !wasIntentionalStop) {
                        val detail = lastDiagnosticLine?.take(120) ?: "exit=$exitCode"
                        Log.w(PackageNames.LOG_TAG, "CamPreviewProc exited with code=$exitCode ($detail)")
                        onStatusEvent?.invoke("实时预览守护进程异常退出 ($detail)")
                    }
                } catch (_: Throwable) {
                    intentionallyStoppedProcesses.remove(process)
                }
            }, "WearBridge-CamPreviewLogPump").apply {
                isDaemon = true
                start()
            }
            Log.i(
                PackageNames.LOG_TAG,
                "CameraPreviewStreamer: spawned uid 2000 preview daemon (mac=${cleanMac ?: "auto"})",
            )
        } catch (t: Throwable) {
            val detail = t.message ?: t.javaClass.simpleName
            Log.e(PackageNames.LOG_TAG, "CameraPreviewStreamer: failed to spawn preview daemon", t)
            onStatusEvent?.invoke("实时预览进程启动失败：$detail")
        }
    }

    internal companion object {
        internal fun isTrustedDaemonUid(uid: Int): Boolean = uid == 0 || uid == 2000

        internal const val STATUS_LINE_PREFIX = "@@STATUS@@ "
        private const val SIGTERM_EXIT_CODE = 143

        /**
         * Validates an absolute Android APK path such as
         * `/data/app/~~random==/cn.com.nameidi.wearbridge-random==/base.apk` while rejecting
         * shell metacharacters, whitespace, quotes, and parent directory traversal.
         */
        internal fun isSafePosixPath(path: String): Boolean {
            if (!path.startsWith("/") || path.contains("..")) return false
            return path.all { ch ->
                ch.isLetterOrDigit() || ch in charArrayOf('/', '.', '_', '-', '=', ':', '~', '+', '@')
            }
        }

        internal fun buildSpawnShellScript(
            apkPath: String,
            ownerUid: Int,
            niceName: String,
            entryClass: String,
            cleanMac: String?,
            portraitCropCenterY: Float?,
            cameraPackages: Collection<String> = emptyList(),
            pluginPackage: String? = null,
            sessionGeneration: Long = 0L,
        ): String {
            val macArg = if (cleanMac != null) " --mac=$cleanMac" else ""
            val cropArg = portraitCropCenterY
                ?.takeIf { it.isFinite() && it in 0.05f..0.95f }
                ?.let { String.format(Locale.US, " --crop-center-y=%.4f", it) }
                .orEmpty()
            val pkgsFormatted = CameraPreviewForegroundGuard.formatPackageList(cameraPackages)
            val pkgsArg = if (pkgsFormatted.isNotEmpty()) " --camera-pkgs=$pkgsFormatted" else ""
            val pluginArg = pluginPackage
                ?.trim()
                ?.takeIf { CameraPreviewForegroundGuard.isSafePackageName(it) }
                ?.let { " --plugin-pkg=$it" }
                .orEmpty()
            val genArg = if (sessionGeneration > 0L) " --session-gen=$sessionGeneration" else ""
            val appArgs =
                "/system/bin --nice-name=$niceName $entryClass --owner-uid=$ownerUid" +
                    "$macArg$cropArg$pkgsArg$pluginArg$genArg"

            // Strictly no single quotes inside innerCmd so it embeds verbatim in `su ... -c '...'`.
            // `/system/bin/app_process` carries `zygote_exec` which is not a valid SELinux
            // entrypoint for `u:r:shell:s0` on Android 16/17 (`runcon u:r:shell:s0 /system/bin/app_process`
            // fails with EACCES). Enter `u:r:shell:s0` via `/system/bin/sh` (`shell_exec` entrypoint)
            // and then `exec /system/bin/app_process` via `execute_no_trans`.
            val innerCmd =
                "CLASSPATH=\"$apkPath\"; export CLASSPATH; " +
                    "if command -v runcon >/dev/null 2>&1 && " +
                    "runcon u:r:shell:s0 /system/bin/sh -c \"test -r $apkPath && test -x /system/bin/app_process\" >/dev/null 2>&1; then " +
                    "exec runcon u:r:shell:s0 /system/bin/sh -c \"exec /system/bin/app_process $appArgs\"; " +
                    "else exec /system/bin/app_process $appArgs; fi"

            val suGroups = "-g 2000 -G 2000 -G 3001 -G 3002 -G 3003 -G 1004 -G 1007"
            return buildString {
                append("pm grant com.android.shell android.permission.BLUETOOTH_CONNECT >/dev/null 2>&1 || true\n")
                append("pm grant com.android.shell android.permission.BLUETOOTH_SCAN >/dev/null 2>&1 || true\n")
                append("appops set com.android.shell BLUETOOTH_CONNECT allow >/dev/null 2>&1 || true\n")
                append("if [ \"$(su $suGroups 2000 -c 'id -u' 2>/dev/null)\" = \"2000\" ]; then\n")
                append("  exec su $suGroups 2000 -c '$innerCmd'\n")
                append("elif [ \"$(su $suGroups -c 'id -u' 2000 2>/dev/null)\" = \"2000\" ]; then\n")
                append("  exec su $suGroups -c '$innerCmd' 2000\n")
                append("elif [ \"$(su 2000 -c 'id -u' 2>/dev/null)\" = \"2000\" ]; then\n")
                append("  exec su 2000 -c '$innerCmd'\n")
                append("else\n")
                append("  exec su -c '$innerCmd' 2000\n")
                append("fi")
            }
        }
    }
}
