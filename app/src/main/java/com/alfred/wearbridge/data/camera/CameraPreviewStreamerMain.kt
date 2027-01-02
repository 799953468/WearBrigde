package com.alfred.wearbridge.data.camera

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import com.alfred.wearbridge.core.camera.CameraForegroundDecision
import com.alfred.wearbridge.core.camera.CameraForegroundObservation
import com.alfred.wearbridge.core.camera.CameraPreviewForegroundGuard
import com.alfred.wearbridge.core.camera.CameraProtocolCodec
import com.alfred.wearbridge.core.camera.LiteMirroringProtocol
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/**
 * Out-of-process `uid 2000` (`com.android.shell`) live camera preview streamer invoked via
 * `app_process` (`--nice-name=wearbridge_cam_preview`).
 *
 * Why a dedicated `uid 2000` process:
 * 1. HyperOS `GreezeManager` freezes background app UIDs (`cn.com.nameidi.wearbridge`) ~5 seconds
 *    after Xiaomi Camera enters the foreground, whereas `uid 2000` is exempt from app freezing.
 * 2. `com.android.shell` holds both `CAPTURE_VIDEO_OUTPUT` (auto-mirroring `VirtualDisplay` without
 *    a `MediaProjection` prompt) and `BLUETOOTH_CONNECT` (RFCOMM client sockets to the watch).
 *
 * Pipeline:
 * `VirtualDisplay` (active phone display aspect ratio) -> `GL_TEXTURE_EXTERNAL_OES` ->
 * OpenGL ES 2.0 `1:1` viewfinder square crop (`640x640` @ 20 fps) -> Hardware H.264 `MediaCodec` ->
 * Samsung `LiteMirroringAgent` Bluetooth RFCOMM `"VIDD"` media & control sockets on Galaxy Watch.
 */
object CameraPreviewStreamerMain {

    private const val LOG_SUBTAG = "CamPreviewDaemon"
    private const val SHELL_PACKAGE = "com.android.shell"
    private const val SHELL_UID = 2000
    private const val VIRTUAL_DISPLAY_NAME = "WearBridgeWatchPreview"

    private const val EGL_RECORDABLE_ANDROID = 0x3142
    private const val FRAME_INTERVAL_MS = 1000L / MediaBridgeContract.PREVIEW_STREAM_FPS
    private const val DISPLAY_CHECK_EVERY_TICKS = 20
    private const val BT_CONNECT_RETRY_DELAY_MS = 350L
    private const val BT_MEDIA_CONNECT_ATTEMPTS = 3
    private const val BT_MEDIA_CONNECT_RETRY_MS = 150L
    private const val IDR_REQUEST_MIN_INTERVAL_MS = 200L
    private const val MAX_QUEUED_MEDIA_PACKETS = 4
    private const val IDLE_UNCONNECTED_TIMEOUT_MS = 35_000L
    private const val POST_EOS_RECONNECT_GRACE_MS = 12_000L
    private const val FOREGROUND_POLL_BINDER_MS = 150L
    private const val FOREGROUND_POLL_DUMPSYS_MS = 400L

    private data class ShellContextBundle(
        val context: Context,
        val attributionSource: AttributionSource,
    )

    private data class DisplaySnapshot(
        val displayId: Int,
        val width: Int,
        val height: Int,
        val densityDpi: Int,
    )

    @JvmStatic
    fun main(args: Array<String>) {
        var ownerUid = -1
        var initialMac: String? = null
        var portraitCropCenterY =
            LiteMirroringProtocol.ViewfinderCropPolicy.DEFAULT_PORTRAIT_CENTER_FROM_TOP
        var initialCameraPackages: Set<String> = emptySet()
        var initialPluginPackage: String? = null
        var initialSessionGen = 0L
        for (arg in args) {
            when {
                arg.startsWith("--owner-uid=") -> {
                    ownerUid = arg.removePrefix("--owner-uid=").trim().toIntOrNull() ?: -1
                }
                arg.startsWith("--mac=") -> {
                    val candidate = arg.removePrefix("--mac=").trim()
                    if (CameraProtocolCodec.isValidBluetoothMac(candidate)) {
                        initialMac = candidate
                    }
                }
                arg.startsWith("--crop-center-y=") -> {
                    val parsed = arg.removePrefix("--crop-center-y=").trim().toFloatOrNull()
                    if (parsed != null && parsed.isFinite() && parsed in 0.05f..0.95f) {
                        portraitCropCenterY = parsed
                    }
                }
                arg.startsWith("--camera-pkgs=") -> {
                    initialCameraPackages = CameraPreviewForegroundGuard.parsePackageList(
                        arg.removePrefix("--camera-pkgs="),
                    )
                }
                arg.startsWith("--plugin-pkg=") -> {
                    val candidate = arg.removePrefix("--plugin-pkg=").trim()
                    if (CameraPreviewForegroundGuard.isSafePackageName(candidate)) {
                        initialPluginPackage = candidate
                    }
                }
                arg.startsWith("--session-gen=") -> {
                    val parsed = arg.removePrefix("--session-gen=").trim().toLongOrNull()
                    if (parsed != null && parsed > 0L) {
                        initialSessionGen = parsed
                    }
                }
            }
        }

        // Single-instance check: if a daemon is already running, poke it via RECONNECT and exit.
        val serverSocket = try {
            LocalServerSocket(MediaBridgeContract.PREVIEW_CTL_SOCKET_NAME)
        } catch (_: IOException) {
            notifyExistingInstanceAndExit(
                macHint = initialMac,
                sessionGen = initialSessionGen,
                pluginPackage = initialPluginPackage,
                cameraPackages = initialCameraPackages,
            )
            return
        }

        logI(
            "starting preview daemon (uid=${Process.myUid()}, pid=${Process.myPid()}, " +
                "ownerUid=$ownerUid, mac=${initialMac ?: "auto"}, cropY=$portraitCropCenterY, " +
                "gen=$initialSessionGen, cameraPkgs=$initialCameraPackages)",
        )
        val runtime = StreamerRuntime(
            serverSocket = serverSocket,
            ownerUid = ownerUid,
            initialMacHint = initialMac,
            portraitCropCenterY = portraitCropCenterY,
            initialCameraPackages = initialCameraPackages,
            initialPluginPackage = initialPluginPackage,
            initialSessionGeneration = initialSessionGen,
        )
        runCatching {
            Runtime.getRuntime().addShutdownHook(
                Thread({
                    runtime.requestShutdown("received SIGTERM")
                }, "WearBridge-PreviewShutdown"),
            )
        }
        try {
            runtime.run()
        } catch (t: Throwable) {
            val detail = "${t.javaClass.simpleName}: ${t.message}"
            logE("fatal daemon error: $detail", t)
            reportStatus("实时预览异常终止：$detail")
        } finally {
            runtime.closeAll()
            logI("preview daemon exiting")
            exitProcess(0)
        }
    }

    private fun notifyExistingInstanceAndExit(
        macHint: String?,
        sessionGen: Long,
        pluginPackage: String?,
        cameraPackages: Set<String>,
    ) {
        try {
            LocalSocket().use { client ->
                client.connect(
                    LocalSocketAddress(
                        MediaBridgeContract.PREVIEW_CTL_SOCKET_NAME,
                        LocalSocketAddress.Namespace.ABSTRACT,
                    ),
                )
                client.soTimeout = 1_500
                val cmd = CameraPreviewForegroundGuard.formatReconnectCommand(
                    mac = macHint,
                    sessionGeneration = sessionGen,
                    pluginPackage = pluginPackage,
                    cameraPackages = cameraPackages,
                )
                client.outputStream.write("$cmd\n".toByteArray(StandardCharsets.UTF_8))
                client.outputStream.flush()
                client.inputStream.bufferedReader(StandardCharsets.UTF_8).readLine()
            }
            logI("signaled existing preview daemon to reconnect")
        } catch (t: Throwable) {
            logW("existing socket busy and reconnect poke failed: ${t.message}")
        }
        exitProcess(0)
    }

    private class StreamerRuntime(
        private val serverSocket: LocalServerSocket,
        private val ownerUid: Int,
        initialMacHint: String?,
        private val portraitCropCenterY: Float,
        private val initialCameraPackages: Set<String>,
        initialPluginPackage: String?,
        initialSessionGeneration: Long,
    ) {
        private val running = AtomicBoolean(true)
        private val btConnected = AtomicBoolean(false)
        private val streamPaused = AtomicBoolean(false)
        private val cameraForegroundAllowed = AtomicBoolean(false)
        private val backgroundStopNotified = AtomicBoolean(false)
        private val macHintRef = AtomicReference<String?>(initialMacHint)
        private val pluginPackageRef = AtomicReference<String?>(initialPluginPackage)
        private val sessionGenerationRef = AtomicLong(initialSessionGeneration)
        private val lastActivityElapsedMs = AtomicLong(SystemClock.elapsedRealtime())
        private val lastIdrRequestElapsedMs = AtomicLong(0L)
        private val connectWaitLock = Object()
        private val fgMonitorWaitLock = Object()
        private val guardLock = Any()
        private val foregroundGuard = CameraPreviewForegroundGuard()

        private val annexBAssembler = LiteMirroringProtocol.H264AnnexBAssembler()
        private val activeSessionRef = AtomicReference<BtStreamingSession?>(null)

        @Volatile
        private var shellContext: Context? = null

        @Volatile
        private var shellAttributionSource: AttributionSource? = null

        @Volatile
        private var displayManager: DisplayManager? = null

        @Volatile
        private var foregroundProbe: ForegroundCameraProbe? = null

        @Volatile
        private var encoder: MediaCodec? = null

        @Volatile
        private var encoderInputSurface: Surface? = null

        @Volatile
        private var glPipeline: GlCapturePipeline? = null

        fun run() {
            startControlSocketAcceptThread()

            val bundle = bootstrapShellContext()
            val ctx = bundle.context
            shellContext = ctx
            shellAttributionSource = bundle.attributionSource
            val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: throw IllegalStateException("DisplayManager unavailable")
            displayManager = dm

            val resolvedCameraPackages = if (initialCameraPackages.isNotEmpty()) {
                initialCameraPackages
            } else {
                discoverInstalledCameraPackages(ctx)
            }
            val now = SystemClock.elapsedRealtime()
            synchronized(guardLock) {
                foregroundGuard.resetForNewSession(now, resolvedCameraPackages)
                cameraForegroundAllowed.set(foregroundGuard.isStreamingAllowed())
            }
            if (resolvedCameraPackages.isEmpty()) {
                logW("no camera packages resolved for foreground guard; failing open on app check")
            } else {
                logI("camera foreground guard allowlist=$resolvedCameraPackages")
            }

            val probe = ForegroundCameraProbe(
                context = ctx,
                activeDisplayIdProvider = { glPipeline?.currentDisplayId() ?: Display.DEFAULT_DISPLAY },
            )
            foregroundProbe = probe
            // Evaluate once immediately so an already-foreground camera starts streaming right away.
            evaluateForegroundTick(probe, SystemClock.elapsedRealtime())

            val codec = createAndStartAvcEncoder()
            encoder = codec
            val inputSurface = encoderInputSurface
                ?: throw IllegalStateException("Encoder input surface unavailable")

            val initialDisplay = resolveActiveDisplay(dm)
            val pipeline = GlCapturePipeline(
                displayManager = dm,
                encoderSurface = inputSurface,
                initialDisplay = initialDisplay,
                portraitCropCenterY = portraitCropCenterY,
                shouldRenderRealFrame = {
                    running.get() &&
                        btConnected.get() &&
                        !streamPaused.get() &&
                        cameraForegroundAllowed.get()
                },
                shouldRenderWarmupBlackFrame = { warmFramesRendered ->
                    running.get() &&
                        !annexBAssembler.hasCodecConfig() &&
                        warmFramesRendered < 5
                },
            )
            pipeline.start()
            glPipeline = pipeline

            startEncoderDrainThread(codec)
            startForegroundMonitorThread(probe)
            runBluetoothConnectLoop(ctx, bundle.attributionSource)
        }

        private fun startControlSocketAcceptThread() {
            Thread({
                while (running.get()) {
                    val client = try {
                        serverSocket.accept()
                    } catch (_: IOException) {
                        break
                    }
                    try {
                        client.use { sock ->
                            sock.soTimeout = 1_500
                            val peerUid = try {
                                sock.peerCredentials.uid
                            } catch (_: Throwable) {
                                -1
                            }
                            val authorized = peerUid == 0 ||
                                peerUid == SHELL_UID ||
                                peerUid == Process.myUid() ||
                                (ownerUid > 0 && peerUid == ownerUid)
                            if (!authorized) {
                                logW("rejected control socket client uid=$peerUid")
                                return@use
                            }
                            val line = sock.inputStream
                                .bufferedReader(StandardCharsets.UTF_8)
                                .readLine()
                                ?.trim()
                                .orEmpty()
                            when {
                                line.equals("STOP", ignoreCase = true) -> {
                                    writeReplyQuietly(sock, "OK\n")
                                    requestShutdown("received STOP command")
                                }
                                line.startsWith("RECONNECT", ignoreCase = true) -> {
                                    val args = CameraPreviewForegroundGuard.parseReconnectCommand(line)
                                    if (args.mac != null) {
                                        macHintRef.set(args.mac)
                                    }
                                    if (args.sessionGeneration > 0L) {
                                        sessionGenerationRef.set(args.sessionGeneration)
                                    }
                                    if (args.pluginPackage != null) {
                                        pluginPackageRef.set(args.pluginPackage)
                                    }
                                    val now = SystemClock.elapsedRealtime()
                                    synchronized(guardLock) {
                                        val nextPackages = if (args.cameraPackages.isNotEmpty()) {
                                            args.cameraPackages
                                        } else {
                                            foregroundGuard.currentAllowedPackages()
                                        }
                                        foregroundGuard.resetForNewSession(now, nextPackages)
                                        cameraForegroundAllowed.set(foregroundGuard.isStreamingAllowed())
                                    }
                                    backgroundStopNotified.set(false)
                                    lastActivityElapsedMs.set(now)
                                    streamPaused.set(false)
                                    if (cameraForegroundAllowed.get()) {
                                        activeSessionRef.get()?.resumeForCameraForeground()
                                        requestImmediateIdr(force = true)
                                        glPipeline?.nudgeImmediateRender()
                                    } else {
                                        activeSessionRef.get()?.pauseForCameraBackground()
                                    }
                                    wakeConnectWaiters()
                                    wakeForegroundMonitor()
                                    writeReplyQuietly(sock, "OK\n")
                                    logI(
                                        "handled RECONNECT (btConnected=${btConnected.get()}, " +
                                            "mac=${macHintRef.get() ?: "auto"}, " +
                                            "gen=${sessionGenerationRef.get()}, " +
                                            "cameraFg=${cameraForegroundAllowed.get()})",
                                    )
                                }
                                line.equals("PING", ignoreCase = true) -> {
                                    writeReplyQuietly(sock, "OK\n")
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }, "WearBridge-PreviewCtlSocket").apply {
                isDaemon = true
                start()
            }
        }

        private fun writeReplyQuietly(sock: LocalSocket, reply: String) {
            try {
                sock.outputStream.write(reply.toByteArray(StandardCharsets.UTF_8))
                sock.outputStream.flush()
            } catch (_: Throwable) {
            }
        }

        private fun startEncoderDrainThread(codec: MediaCodec) {
            Thread({
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                val info = MediaCodec.BufferInfo()
                while (running.get()) {
                    val outIndex = try {
                        codec.dequeueOutputBuffer(info, 50_000L)
                    } catch (t: Throwable) {
                        if (running.get()) {
                            logW("encoder dequeue stopped: ${t.message}")
                        }
                        break
                    }

                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            try {
                                val fmt = codec.outputFormat
                                val csd0 = fmt.getByteBuffer("csd-0")?.toByteArrayCopy()
                                val csd1 = fmt.getByteBuffer("csd-1")?.toByteArrayCopy()
                                annexBAssembler.setCodecConfigFromCsd(csd0, csd1)
                                logI("encoder format ready (csd0=${csd0?.size ?: 0}B, csd1=${csd1?.size ?: 0}B)")
                            } catch (t: Throwable) {
                                logW("failed reading encoder outputFormat: ${t.message}")
                            }
                        }
                        outIndex >= 0 -> {
                            val encodedBytes = try {
                                val buf = codec.getOutputBuffer(outIndex)
                                if (buf != null && info.size > 0) {
                                    val dup = buf.duplicate()
                                    dup.position(info.offset)
                                    dup.limit(info.offset + info.size)
                                    ByteArray(info.size).also { dup.get(it) }
                                } else {
                                    null
                                }
                            } finally {
                                try {
                                    codec.releaseOutputBuffer(outIndex, false)
                                } catch (_: Throwable) {
                                }
                            }

                            if (encodedBytes != null) {
                                val unit = annexBAssembler.onEncodedBuffer(encodedBytes, info.flags)
                                if (unit != null && !streamPaused.get() && cameraForegroundAllowed.get()) {
                                    activeSessionRef.get()?.enqueueEncodedUnit(unit, info.presentationTimeUs)
                                }
                            }
                        }
                    }
                }
            }, "WearBridge-PreviewEncoderDrain").apply {
                isDaemon = true
                start()
            }
        }

        @SuppressLint("MissingPermission")
        private fun runBluetoothConnectLoop(
            context: Context,
            shellAttribution: AttributionSource,
        ) {
            val adapter = resolveBluetoothAdapter(context, shellAttribution)
            if (adapter == null) {
                logE("BluetoothAdapter unavailable; exiting")
                reportStatus("实时预览失败：无法获取蓝牙适配器")
                return
            }

            var idleTimeoutMs = IDLE_UNCONNECTED_TIMEOUT_MS
            var candidateCursor = 0
            var lastConnectErrSummary: String? = null
            var connectFailureCount = 0
            var loggedNoBonded = false

            while (running.get()) {
                val idleElapsed = SystemClock.elapsedRealtime() - lastActivityElapsedMs.get()
                if (idleElapsed > idleTimeoutMs) {
                    logI("idle timeout (${idleElapsed}ms > ${idleTimeoutMs}ms) without active BT session; shutting down")
                    if (lastConnectErrSummary != null) {
                        reportStatus("实时预览蓝牙连接超时：$lastConnectErrSummary")
                    }
                    requestShutdown("idle timeout")
                    break
                }

                if (!adapter.isEnabled) {
                    waitOnConnectLock(1_000L)
                    continue
                }

                val candidates = resolveCandidateWatchDevices(adapter, macHintRef.get())
                if (candidates.isEmpty()) {
                    if (!loggedNoBonded) {
                        loggedNoBonded = true
                        logW("no bonded watch Bluetooth device found; waiting...")
                        reportStatus("实时预览等待手表蓝牙设备（未发现已配对的手表）")
                    }
                    waitOnConnectLock(1_000L)
                    continue
                }
                loggedNoBonded = false

                val target = candidates[candidateCursor % candidates.size]
                candidateCursor++

                val attempt = tryConnectWatchRfcomm(adapter, target)
                val session = attempt.session
                if (session == null) {
                    connectFailureCount++
                    val errSummary = attempt.errorSummary ?: "unknown"
                    if (errSummary != lastConnectErrSummary || connectFailureCount == 1 || connectFailureCount % 15 == 0) {
                        logW(
                            "RFCOMM connect to ${safeDeviceLabel(target)} failed " +
                                "(attempt=$connectFailureCount): $errSummary",
                        )
                        if (connectFailureCount == 1 && errSummary.contains("SecurityException")) {
                            reportStatus("实时预览蓝牙权限被拒绝：$errSummary")
                        }
                        lastConnectErrSummary = errSummary
                    }
                    waitOnConnectLock(BT_CONNECT_RETRY_DELAY_MS)
                    continue
                }

                lastConnectErrSummary = null
                connectFailureCount = 0
                candidateCursor = 0
                activeSessionRef.set(session)
                btConnected.set(true)
                streamPaused.set(false)
                lastActivityElapsedMs.set(SystemClock.elapsedRealtime())
                val targetLabel = safeDeviceLabel(target)
                logI("connected LiteMirroring RFCOMM session to $targetLabel")
                reportStatus("实时预览已连接手表：$targetLabel")

                // Force an immediate IDR keyframe (plus a follow-up sync frame) once camera is in foreground.
                if (cameraForegroundAllowed.get()) {
                    requestImmediateIdr(force = true)
                    glPipeline?.nudgeImmediateRender()
                }

                val endedByWatchEos = try {
                    session.runLoop()
                } finally {
                    btConnected.set(false)
                    activeSessionRef.compareAndSet(session, null)
                    session.close()
                }

                lastActivityElapsedMs.set(SystemClock.elapsedRealtime())
                idleTimeoutMs = if (endedByWatchEos) {
                    logI("watch sent EOS_; entering short reconnect grace window (${POST_EOS_RECONNECT_GRACE_MS}ms)")
                    POST_EOS_RECONNECT_GRACE_MS
                } else {
                    logI("BT session closed; ready for reconnect (${IDLE_UNCONNECTED_TIMEOUT_MS}ms)")
                    IDLE_UNCONNECTED_TIMEOUT_MS
                }
                if (running.get()) {
                    waitOnConnectLock(if (endedByWatchEos) 1_500L else BT_CONNECT_RETRY_DELAY_MS)
                }
            }
        }

        private inner class RfcommConnectAttempt(
            val session: BtStreamingSession?,
            val errorSummary: String? = null,
        )

        @SuppressLint("MissingPermission")
        private fun tryConnectWatchRfcomm(
            adapter: BluetoothAdapter,
            device: BluetoothDevice,
        ): RfcommConnectAttempt {
            var controlSocket: BluetoothSocket? = null
            var mediaSocket: BluetoothSocket? = null
            try {
                try {
                    if (adapter.isDiscovering) {
                        adapter.cancelDiscovery()
                    }
                } catch (_: Throwable) {
                }

                val controlUuid = UUID.fromString(MediaBridgeContract.BT_SPP_CONTROL_UUID)
                val mediaUuid = UUID.fromString(MediaBridgeContract.BT_SPP_MEDIA_UUID)

                // Connect ControlServer FIRST: on Galaxy Watch (`g/h.java`), MediaServer starts
                // before ControlServer, and closing ControlServer does NOT tear down SinkHandler
                // whereas closing MediaReceiver permanently shuts down the watch session.
                controlSocket = device.createInsecureRfcommSocketToServiceRecord(controlUuid)
                controlSocket.connect()

                var mediaErr: Throwable? = null
                for (attempt in 1..BT_MEDIA_CONNECT_ATTEMPTS) {
                    var candidate: BluetoothSocket? = null
                    try {
                        candidate = device.createInsecureRfcommSocketToServiceRecord(mediaUuid)
                        candidate.connect()
                        mediaSocket = candidate
                        mediaErr = null
                        break
                    } catch (t: Throwable) {
                        mediaErr = t
                        closeQuietly(candidate)
                        mediaSocket = null
                        if (attempt < BT_MEDIA_CONNECT_ATTEMPTS && running.get()) {
                            try {
                                Thread.sleep(BT_MEDIA_CONNECT_RETRY_MS)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }
                }
                val connectedMedia = mediaSocket
                if (connectedMedia == null) {
                    closeQuietly(controlSocket)
                    val summary = mediaErr?.let { "media ${it.javaClass.simpleName}: ${it.message}" }
                        ?: "media socket connect failed"
                    return RfcommConnectAttempt(session = null, errorSummary = summary)
                }

                return RfcommConnectAttempt(
                    session = BtStreamingSession(
                        mediaSocket = connectedMedia,
                        controlSocket = controlSocket,
                    ),
                )
            } catch (t: Throwable) {
                closeQuietly(mediaSocket)
                closeQuietly(controlSocket)
                return RfcommConnectAttempt(
                    session = null,
                    errorSummary = "control ${t.javaClass.simpleName}: ${t.message}",
                )
            }
        }

        private inner class BtStreamingSession(
            private val mediaSocket: BluetoothSocket,
            private val controlSocket: BluetoothSocket,
        ) : Closeable {
            private val sessionOpen = AtomicBoolean(true)
            private val controlWriteLock = Any()
            private val mediaQueueLock = Object()
            private val mediaQueue = ArrayDeque<ByteArray>(MAX_QUEUED_MEDIA_PACKETS + 1)

            private var seqCounter = 0
            private var firstFramePtsUs = 0L
            private var needKeyFrameNext = true
            private var loggedFirstPacketSent = false
            private var loggedFirstWatchReport = false

            fun enqueueEncodedUnit(
                unit: LiteMirroringProtocol.H264AnnexBAssembler.AssembledAccessUnit,
                presentationTimeUs: Long,
            ) {
                if (!sessionOpen.get() || !cameraForegroundAllowed.get()) {
                    return
                }
                synchronized(mediaQueueLock) {
                    if (!sessionOpen.get() || !cameraForegroundAllowed.get()) {
                        return
                    }
                    if (mediaQueue.size >= MAX_QUEUED_MEDIA_PACKETS) {
                        // Drop queued backlog on RFCOMM congestion and wait for a fresh IDR keyframe
                        // so latency stays low and the watch decoder never receives broken P-frames.
                        mediaQueue.clear()
                        needKeyFrameNext = true
                        requestImmediateIdr()
                    }
                    if (needKeyFrameNext) {
                        if (!unit.isKeyFrame) {
                            requestImmediateIdr()
                            return
                        }
                        needKeyFrameNext = false
                    }
                    val seq = seqCounter++
                    if (seq == 0) {
                        firstFramePtsUs = presentationTimeUs
                    }
                    val relativePtsUs = LiteMirroringProtocol.computeRelativePtsUs(
                        framePtsUs = presentationTimeUs,
                        firstFramePtsUs = firstFramePtsUs,
                        seq = seq,
                    )
                    val packet = LiteMirroringProtocol.encodeMediaPacket(
                        payload = unit.bytes,
                        flags = unit.wireFlags,
                        ptsUs = relativePtsUs,
                        seq = seq,
                    )
                    mediaQueue.addLast(packet)
                    mediaQueueLock.notifyAll()
                }
            }

            /** Runs control reader and media writer until disconnect or watch `"EOS_"`. */
            fun runLoop(): Boolean {
                val writerThread = Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
                    val out = try {
                        mediaSocket.outputStream
                    } catch (_: Throwable) {
                        close()
                        return@Thread
                    }
                    while (running.get() && sessionOpen.get()) {
                        val packet = synchronized(mediaQueueLock) {
                            while (running.get() && sessionOpen.get() && mediaQueue.isEmpty()) {
                                try {
                                    mediaQueueLock.wait(250L)
                                } catch (_: InterruptedException) {
                                    return@Thread
                                }
                            }
                            if (!running.get() || !sessionOpen.get()) null else mediaQueue.pollFirst()
                        } ?: break

                        try {
                            out.write(packet)
                            out.flush()
                            if (!loggedFirstPacketSent) {
                                loggedFirstPacketSent = true
                                logI("first VIDD H.264 IDR packet written to watch (${packet.size}B)")
                                reportStatus("实时预览画面已开始推送（首帧 ${packet.size}B）")
                            }
                        } catch (t: Throwable) {
                            if (sessionOpen.get()) {
                                logW("media RFCOMM write closed: ${t.message}")
                            }
                            close()
                            break
                        }
                    }
                }, "WearBridge-BtMediaWriter").apply {
                    isDaemon = true
                    start()
                }

                // Nudge a second IDR 250ms after connect and verify VirtualDisplay frames after 3s.
                Thread({
                    try {
                        Thread.sleep(250L)
                        if (running.get() && sessionOpen.get() && cameraForegroundAllowed.get()) {
                            requestImmediateIdr(force = true)
                            glPipeline?.nudgeImmediateRender()
                        }
                        Thread.sleep(2_750L)
                        if (running.get() && sessionOpen.get() && !loggedFirstPacketSent) {
                            val hasFrames = glPipeline?.hasReceivedDisplayFrame() == true
                            val hasCfg = annexBAssembler.hasCodecConfig()
                            val camFg = cameraForegroundAllowed.get()
                            logW(
                                "no H.264 frame sent 3s after BT connect " +
                                    "(vdFrame=$hasFrames, codecConfig=$hasCfg, paused=${streamPaused.get()}, cameraFg=$camFg)",
                            )
                            if (!hasFrames && camFg) {
                                reportStatus("实时预览告警：连接成功但未捕获到手机屏幕画面（VirtualDisplay 无帧）")
                            }
                        }
                    } catch (_: InterruptedException) {
                    }
                }, "WearBridge-InitialIdrNudge").apply {
                    isDaemon = true
                    start()
                }

                var endedByWatchEos = false
                val parser = LiteMirroringProtocol.ControlStreamParser()
                val readBuf = ByteArray(1024)

                try {
                    val input = controlSocket.inputStream
                    while (running.get() && sessionOpen.get()) {
                        val n = input.read(readBuf)
                        if (n < 0) break
                        if (n == 0) continue

                        lastActivityElapsedMs.set(SystemClock.elapsedRealtime())

                        val packets = parser.feed(readBuf, 0, n)
                        for (pkt in packets) {
                            when (pkt.cmd) {
                                LiteMirroringProtocol.CMD_KEEP_ALIVE -> {
                                    sendControlPacket(LiteMirroringProtocol.CMD_KEEP_ALIVE_ACK)
                                }
                                LiteMirroringProtocol.CMD_REQUEST_IDR -> {
                                    synchronized(mediaQueueLock) {
                                        mediaQueue.clear()
                                        needKeyFrameNext = true
                                    }
                                    requestImmediateIdr(force = true)
                                    glPipeline?.nudgeImmediateRender()
                                }
                                LiteMirroringProtocol.CMD_PAUSE -> {
                                    streamPaused.set(true)
                                    logI("watch requested PAUS")
                                }
                                LiteMirroringProtocol.CMD_RESUME -> {
                                    streamPaused.set(false)
                                    synchronized(mediaQueueLock) {
                                        mediaQueue.clear()
                                        needKeyFrameNext = true
                                    }
                                    requestImmediateIdr(force = true)
                                    glPipeline?.nudgeImmediateRender()
                                    logI("watch requested RESU")
                                }
                                LiteMirroringProtocol.CMD_EOS -> {
                                    endedByWatchEos = true
                                    sendControlPacket(LiteMirroringProtocol.CMD_EOS_ACK)
                                    close()
                                    break
                                }
                                LiteMirroringProtocol.CMD_RECEIVER_REPORT -> {
                                    if (!loggedFirstWatchReport) {
                                        loggedFirstWatchReport = true
                                        logI("received watch RRP_ receiver report (${pkt.data.size}B)")
                                    }
                                }
                                LiteMirroringProtocol.CMD_TOUCH_EVENT -> Unit
                            }
                        }
                    }
                } catch (t: Throwable) {
                    if (running.get() && sessionOpen.get()) {
                        logI("control RFCOMM read ended: ${t.message}")
                    }
                } finally {
                    close()
                    try {
                        writerThread.join(500L)
                    } catch (_: InterruptedException) {
                    }
                }
                return endedByWatchEos
            }

            fun pauseForCameraBackground() {
                synchronized(mediaQueueLock) {
                    mediaQueue.clear()
                    needKeyFrameNext = true
                }
            }

            fun resumeForCameraForeground() {
                synchronized(mediaQueueLock) {
                    mediaQueue.clear()
                    needKeyFrameNext = true
                }
            }

            fun sendGracefulEosAndClose() {
                if (sessionOpen.get()) {
                    sendControlPacket(LiteMirroringProtocol.CMD_EOS)
                }
                close()
            }

            private fun sendControlPacket(cmd: String) {
                synchronized(controlWriteLock) {
                    try {
                        val bytes = LiteMirroringProtocol.encodeControlPacket(cmd)
                        val out = controlSocket.outputStream
                        out.write(bytes)
                        out.flush()
                    } catch (_: Throwable) {
                    }
                }
            }

            override fun close() {
                if (!sessionOpen.compareAndSet(true, false)) return
                synchronized(mediaQueueLock) {
                    mediaQueue.clear()
                    mediaQueueLock.notifyAll()
                }
                closeQuietly(controlSocket)
                closeQuietly(mediaSocket)
            }
        }

        private fun requestImmediateIdr(force: Boolean = false) {
            val codec = encoder ?: return
            val now = SystemClock.elapsedRealtime()
            if (force) {
                lastIdrRequestElapsedMs.set(now)
            } else {
                val prev = lastIdrRequestElapsedMs.get()
                if (now - prev < IDR_REQUEST_MIN_INTERVAL_MS ||
                    !lastIdrRequestElapsedMs.compareAndSet(prev, now)
                ) {
                    return
                }
            }
            try {
                val params = Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                }
                codec.setParameters(params)
            } catch (_: Throwable) {
            }
        }

        private fun createAndStartAvcEncoder(): MediaCodec {
            val width = MediaBridgeContract.PREVIEW_STREAM_WIDTH
            val height = MediaBridgeContract.PREVIEW_STREAM_HEIGHT
            val fps = MediaBridgeContract.PREVIEW_STREAM_FPS
            val bitrate = MediaBridgeContract.PREVIEW_STREAM_BITRATE

            fun buildFormat(tier: Int): MediaFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    if (tier <= 2) {
                        setInteger(
                            MediaFormat.KEY_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                        )
                        setInteger("prepend-sps-pps-to-idr-frames", 1)
                    }
                    if (tier == 1) {
                        setInteger(
                            MediaFormat.KEY_BITRATE_MODE,
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
                        )
                        setInteger(MediaFormat.KEY_PRIORITY, 0)
                        setFloat("max-fps-to-encoder", fps.toFloat())
                    }
                }

            var lastErr: Throwable? = null
            for (tier in 1..3) {
                var codec: MediaCodec? = null
                try {
                    codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    codec.configure(
                        buildFormat(tier),
                        null,
                        null,
                        MediaCodec.CONFIGURE_FLAG_ENCODE,
                    )
                    val surface = codec.createInputSurface()
                    encoderInputSurface = surface
                    codec.start()
                    logI("AVC encoder started (name=${codec.name}, tier=$tier, ${width}x${height}@${fps}fps)")
                    return codec
                } catch (err: Throwable) {
                    lastErr = err
                    logW("AVC encoder tier=$tier rejected (${err.message}); trying next tier")
                    try {
                        codec?.release()
                    } catch (_: Throwable) {
                    }
                }
            }
            throw IllegalStateException("Failed to configure AVC encoder", lastErr)
        }

        private fun startForegroundMonitorThread(probe: ForegroundCameraProbe) {
            Thread({
                while (running.get()) {
                    try {
                        evaluateForegroundTick(probe, SystemClock.elapsedRealtime())
                    } catch (t: Throwable) {
                        logW("foreground camera monitor tick failed: ${t.message}")
                    }
                    if (!running.get()) {
                        break
                    }
                    waitOnForegroundMonitorLock(probe.recommendedPollIntervalMs())
                }
            }, "WearBridge-PreviewFgMonitor").apply {
                isDaemon = true
                start()
            }
        }

        private fun evaluateForegroundTick(probe: ForegroundCameraProbe, nowMs: Long) {
            val observation = probe.probe()
            val evaluation = synchronized(guardLock) {
                foregroundGuard.evaluate(observation, nowMs)
            }
            cameraForegroundAllowed.set(evaluation.streamingAllowed)

            if (evaluation.becameBlocked) {
                activeSessionRef.get()?.pauseForCameraBackground()
                logI("camera left foreground ($observation); paused live preview frames immediately")
            } else if (evaluation.becameAllowed) {
                activeSessionRef.get()?.resumeForCameraForeground()
                if (btConnected.get() && !streamPaused.get()) {
                    requestImmediateIdr(force = true)
                    glPipeline?.nudgeImmediateRender()
                }
                logI("camera active in foreground ($observation); live preview streaming allowed")
            }

            if (evaluation.decision == CameraForegroundDecision.STOP_SESSION) {
                val reason = evaluation.stopReason ?: MediaBridgeContract.REASON_CAMERA_BACKGROUNDED
                logI("stopping preview stream because camera is not in foreground ($reason, obs=$observation)")
                activeSessionRef.get()?.sendGracefulEosAndClose()
                notifyHostCameraStoppedOnce(reason)
                requestShutdown("camera guard stop: $reason")
            }
        }

        private fun notifyHostCameraStoppedOnce(reason: String) {
            if (!backgroundStopNotified.compareAndSet(false, true)) {
                return
            }
            val gen = sessionGenerationRef.get()
            val pluginPkg = pluginPackageRef.get()
            val targetUserId = if (ownerUid >= 0) ownerUid / 100_000 else 0
            val attribution = shellAttributionSource

            val notified = (attribution != null && tryNotifyHostViaExternalProvider(
                attributionSource = attribution,
                targetUserId = targetUserId,
                pluginPackage = pluginPkg,
                sessionGeneration = gen,
                reason = reason,
            )) || tryNotifyHostViaContentCli(
                targetUserId = targetUserId,
                pluginPackage = pluginPkg,
                sessionGeneration = gen,
                reason = reason,
            )

            if (!notified) {
                val fallbackMsg = when (reason) {
                    MediaBridgeContract.REASON_SCREEN_OFF -> "手机已息屏，已停止手表预览推送"
                    MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT -> "未检测到相机进入前台，已停止手表预览推送"
                    else -> "相机已切至后台，已停止手表预览推送"
                }
                reportStatus(fallbackMsg)
            }
        }

        @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
        private fun tryNotifyHostViaExternalProvider(
            attributionSource: AttributionSource,
            targetUserId: Int,
            pluginPackage: String?,
            sessionGeneration: Long,
            reason: String,
        ): Boolean {
            val token = Binder()
            val authority = MediaBridgeContract.COMMAND_PROVIDER_AUTHORITY
            var am: Any? = null
            return try {
                val smCls = Class.forName("android.os.ServiceManager")
                val binder = smCls.getMethod("getService", String::class.java)
                    .invoke(null, Context.ACTIVITY_SERVICE) as? IBinder
                    ?: return false
                val stubCls = Class.forName("android.app.IActivityManager\$Stub")
                am = stubCls.getMethod("asInterface", IBinder::class.java)
                    .invoke(null, binder) ?: return false

                val getExt = am.javaClass.getMethod(
                    "getContentProviderExternal",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    IBinder::class.java,
                    String::class.java,
                )
                val holder = getExt.invoke(am, authority, targetUserId, token, "*wearbridge_cam_preview*")
                    ?: return false
                val provider = holder.javaClass.getField("provider").get(holder) ?: return false

                val extras = Bundle().apply {
                    putLong(MediaBridgeContract.EXTRA_SESSION_GEN, sessionGeneration)
                    putString(MediaBridgeContract.EXTRA_STOP_REASON, reason)
                    if (!pluginPackage.isNullOrBlank()) {
                        putString(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE, pluginPackage)
                    }
                }
                val callMethod = provider.javaClass.getMethod(
                    "call",
                    AttributionSource::class.java,
                    String::class.java,
                    String::class.java,
                    String::class.java,
                    Bundle::class.java,
                )
                val response = callMethod.invoke(
                    provider,
                    attributionSource,
                    authority,
                    MediaBridgeContract.METHOD_CAMERA_PREVIEW_STOPPED,
                    null,
                    extras,
                ) as? Bundle
                val handled = response?.getBoolean(MediaBridgeContract.EXTRA_HANDLED, false) == true
                logI(
                    "notified WearBridge via external ContentProvider " +
                        "(handled=$handled, reason=$reason, gen=$sessionGeneration)",
                )
                handled
            } catch (t: Throwable) {
                val cause = t.cause ?: t
                logW(
                    "external ContentProvider notify failed: " +
                        "${cause.javaClass.simpleName}: ${cause.message}",
                )
                false
            } finally {
                if (am != null) {
                    try {
                        am.javaClass.getMethod(
                            "removeContentProviderExternalAsUser",
                            String::class.java,
                            IBinder::class.java,
                            Int::class.javaPrimitiveType,
                        ).invoke(am, authority, token, targetUserId)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        private fun tryNotifyHostViaContentCli(
            targetUserId: Int,
            pluginPackage: String?,
            sessionGeneration: Long,
            reason: String,
        ): Boolean {
            val safeReason = reason.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                .ifEmpty { MediaBridgeContract.REASON_CAMERA_BACKGROUNDED }
            val cmd = ArrayList<String>(14).apply {
                add("/system/bin/content")
                add("call")
                add("--user")
                add(targetUserId.toString())
                add("--uri")
                add(MediaBridgeContract.COMMAND_PROVIDER_URI)
                add("--method")
                add(MediaBridgeContract.METHOD_CAMERA_PREVIEW_STOPPED)
                add("--extra")
                add("${MediaBridgeContract.EXTRA_SESSION_GEN}:l:$sessionGeneration")
                add("--extra")
                add("${MediaBridgeContract.EXTRA_STOP_REASON}:s:$safeReason")
                if (!pluginPackage.isNullOrBlank() &&
                    CameraPreviewForegroundGuard.isSafePackageName(pluginPackage)
                ) {
                    add("--extra")
                    add("${MediaBridgeContract.EXTRA_PLUGIN_PACKAGE}:s:$pluginPackage")
                }
            }
            return try {
                val proc = ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .start()
                val finished = proc.waitFor(4L, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    logW("content CLI notify timed out")
                    return false
                }
                val output = runCatching {
                    proc.inputStream.bufferedReader(StandardCharsets.UTF_8).readText().trim()
                }.getOrDefault("")
                val ok = proc.exitValue() == 0 && output.contains("handled=true")
                logI("notified WearBridge via content CLI (ok=$ok, exit=${proc.exitValue()}, out=${output.take(120)})")
                ok
            } catch (t: Throwable) {
                logW("content CLI notify failed: ${t.javaClass.simpleName}: ${t.message}")
                false
            }
        }

        private fun waitOnForegroundMonitorLock(timeoutMs: Long) {
            if (!running.get() || timeoutMs <= 0L) {
                return
            }
            synchronized(fgMonitorWaitLock) {
                if (!running.get()) {
                    return
                }
                try {
                    fgMonitorWaitLock.wait(timeoutMs)
                } catch (_: InterruptedException) {
                }
            }
        }

        private fun wakeForegroundMonitor() {
            synchronized(fgMonitorWaitLock) {
                fgMonitorWaitLock.notifyAll()
            }
        }

        private fun waitOnConnectLock(timeoutMs: Long) {
            if (!running.get() || timeoutMs <= 0L) return
            synchronized(connectWaitLock) {
                if (!running.get()) return
                try {
                    connectWaitLock.wait(timeoutMs)
                } catch (_: InterruptedException) {
                }
            }
        }

        private fun wakeConnectWaiters() {
            synchronized(connectWaitLock) {
                connectWaitLock.notifyAll()
            }
        }

        fun requestShutdown(reason: String) {
            if (!running.compareAndSet(true, false)) return
            logI("shutting down preview daemon ($reason)")
            activeSessionRef.get()?.sendGracefulEosAndClose()
            closeQuietly(serverSocket)
            wakeConnectWaiters()
            wakeForegroundMonitor()
        }

        fun closeAll() {
            running.set(false)
            activeSessionRef.getAndSet(null)?.sendGracefulEosAndClose()
            closeQuietly(serverSocket)
            try {
                glPipeline?.stopAndRelease()
            } catch (_: Throwable) {
            }
            glPipeline = null
            try {
                encoderInputSurface?.release()
            } catch (_: Throwable) {
            }
            encoderInputSurface = null
            try {
                encoder?.stop()
            } catch (_: Throwable) {
            }
            try {
                encoder?.release()
            } catch (_: Throwable) {
            }
            encoder = null
        }
    }

    /**
     * Layered foreground-app probe running inside `uid 2000 (com.android.shell)` with zero
     * dependency on the companion app (which HyperOS GreezeManager freezes while Camera runs).
     *
     * Strategy order:
     * 1. `PowerManager.isInteractive` (screen off -> immediate [CameraForegroundObservation.ScreenOff]).
     * 2. `IActivityTaskManager.getFocusedRootTaskInfo()` (<1ms Binder IPC; sees `visible` + `topActivity`,
     *    accurately distinguishing secure lockscreen camera from un-occluded lockscreen).
     * 3. `ActivityManager.getRunningTasks(5)` (public SDK fallback backed by `REAL_GET_TASKS`).
     * 4. `/system/bin/dumpsys window displays` (last-resort CLI fallback parsed by
     *    [CameraPreviewForegroundGuard.parseDumpsysWindowFocus]).
     */
    private class ForegroundCameraProbe(
        private val context: Context,
        private val activeDisplayIdProvider: () -> Int,
    ) {
        private val powerManager: PowerManager? = runCatching {
            context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }.getOrNull()

        private val activityManager: ActivityManager? = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()

        private var atmsService: Any? = null
        private var atmsGetFocusedRootTaskInfo: java.lang.reflect.Method? = null
        private var atmsInitAttempted: Boolean = false
        private var atmsSupported: Boolean = true
        private var runningTasksSupported: Boolean = true
        private var activeStrategyLabel: String? = null

        fun recommendedPollIntervalMs(): Long {
            return if (atmsSupported || runningTasksSupported) {
                FOREGROUND_POLL_BINDER_MS
            } else {
                FOREGROUND_POLL_DUMPSYS_MS
            }
        }

        fun probe(): CameraForegroundObservation {
            val pm = powerManager
            if (pm != null && !runCatching { pm.isInteractive }.getOrDefault(true)) {
                return CameraForegroundObservation.ScreenOff
            }

            if (atmsSupported) {
                val viaAtms = tryProbeViaActivityTaskManager()
                if (viaAtms != null) {
                    recordActiveStrategy("IActivityTaskManager.getFocusedRootTaskInfo")
                    return viaAtms
                }
            }

            if (runningTasksSupported) {
                val viaTasks = tryProbeViaRunningTasks()
                if (viaTasks != null) {
                    recordActiveStrategy("ActivityManager.getRunningTasks")
                    return viaTasks
                }
            }

            val viaDumpsys = tryProbeViaDumpsysWindow()
            if (viaDumpsys !is CameraForegroundObservation.Unknown) {
                recordActiveStrategy("dumpsys window displays")
            }
            return viaDumpsys
        }

        private fun recordActiveStrategy(label: String) {
            if (activeStrategyLabel != label) {
                activeStrategyLabel = label
                logI("foreground camera probe active via $label")
            }
        }

        @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
        private fun ensureAtmsInitialized() {
            if (atmsInitAttempted) {
                return
            }
            atmsInitAttempted = true
            try {
                val smCls = Class.forName("android.os.ServiceManager")
                val binder = smCls.getMethod("getService", String::class.java)
                    .invoke(null, "activity_task") as? IBinder
                if (binder == null) {
                    atmsSupported = false
                    return
                }
                val stubCls = Class.forName("android.app.IActivityTaskManager\$Stub")
                val service = stubCls.getMethod("asInterface", IBinder::class.java)
                    .invoke(null, binder)
                if (service == null) {
                    atmsSupported = false
                    return
                }
                val method = service.javaClass.getMethod("getFocusedRootTaskInfo")
                atmsService = service
                atmsGetFocusedRootTaskInfo = method
            } catch (t: Throwable) {
                val cause = t.cause ?: t
                logW("IActivityTaskManager init unavailable (${cause.javaClass.simpleName}: ${cause.message}); falling back")
                atmsSupported = false
            }
        }

        private fun tryProbeViaActivityTaskManager(): CameraForegroundObservation? {
            ensureAtmsInitialized()
            val service = atmsService ?: return null
            val method = atmsGetFocusedRootTaskInfo ?: return null
            return try {
                val rootInfo = method.invoke(service)
                    ?: return CameraForegroundObservation.NoVisibleApp
                val visible = readBooleanFieldOrNull(rootInfo, "visible")
                val isVisible = readBooleanFieldOrNull(rootInfo, "isVisible")
                if (visible == false || isVisible == false) {
                    return CameraForegroundObservation.NoVisibleApp
                }
                val pkg = extractPackageFromTaskInfo(rootInfo)
                if (!pkg.isNullOrBlank()) {
                    CameraForegroundObservation.VisibleApp(pkg)
                } else {
                    CameraForegroundObservation.NoVisibleApp
                }
            } catch (t: Throwable) {
                val cause = t.cause ?: t
                logW("getFocusedRootTaskInfo failed (${cause.javaClass.simpleName}: ${cause.message}); falling back")
                atmsSupported = false
                null
            }
        }

        @Suppress("DEPRECATION")
        private fun tryProbeViaRunningTasks(): CameraForegroundObservation? {
            val am = activityManager
            if (am == null) {
                runningTasksSupported = false
                return null
            }
            return try {
                val tasks = am.getRunningTasks(5)
                if (tasks.isNullOrEmpty()) {
                    // Empty result may indicate permission restriction; let dumpsys fallback decide.
                    return null
                }
                var sawVisibilityField = false
                var focusedVisible: ActivityManager.RunningTaskInfo? = null
                var firstVisible: ActivityManager.RunningTaskInfo? = null

                for (task in tasks) {
                    val isVisible = readBooleanFieldOrNull(task, "isVisible")
                    val isFocused = readBooleanFieldOrNull(task, "isFocused")
                    if (isVisible != null) {
                        sawVisibilityField = true
                        if (isVisible) {
                            if (firstVisible == null) {
                                firstVisible = task
                            }
                            if (isFocused == true && focusedVisible == null) {
                                focusedVisible = task
                            }
                        }
                    }
                }

                if (sawVisibilityField) {
                    val chosen = focusedVisible ?: firstVisible
                        ?: return CameraForegroundObservation.NoVisibleApp
                    val pkg = extractPackageFromTaskInfo(chosen)
                    return if (!pkg.isNullOrBlank()) {
                        CameraForegroundObservation.VisibleApp(pkg)
                    } else {
                        CameraForegroundObservation.NoVisibleApp
                    }
                }

                val topPkg = extractPackageFromTaskInfo(tasks[0])
                if (!topPkg.isNullOrBlank()) {
                    CameraForegroundObservation.VisibleApp(topPkg)
                } else {
                    CameraForegroundObservation.NoVisibleApp
                }
            } catch (t: Throwable) {
                val cause = t.cause ?: t
                logW("ActivityManager.getRunningTasks failed (${cause.javaClass.simpleName}: ${cause.message}); falling back")
                runningTasksSupported = false
                null
            }
        }

        private fun tryProbeViaDumpsysWindow(): CameraForegroundObservation {
            return try {
                val proc = ProcessBuilder("/system/bin/dumpsys", "window", "displays")
                    .redirectErrorStream(true)
                    .start()
                val output = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                if (!proc.waitFor(2L, TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    return CameraForegroundObservation.Unknown
                }
                CameraPreviewForegroundGuard.parseDumpsysWindowFocus(
                    dumpsysOutput = output,
                    preferredDisplayId = activeDisplayIdProvider(),
                )
            } catch (t: Throwable) {
                logW("dumpsys window fallback failed: ${t.javaClass.simpleName}: ${t.message}")
                CameraForegroundObservation.Unknown
            }
        }

        private fun extractPackageFromTaskInfo(taskInfo: Any): String? {
            val topComp = readFieldOrNull(taskInfo, "topActivity") as? ComponentName
            if (topComp != null && topComp.packageName.isNotBlank()) {
                return topComp.packageName
            }
            val baseComp = readFieldOrNull(taskInfo, "baseActivity") as? ComponentName
            if (baseComp != null && baseComp.packageName.isNotBlank()) {
                return baseComp.packageName
            }
            val realComp = readFieldOrNull(taskInfo, "realActivity") as? ComponentName
            if (realComp != null && realComp.packageName.isNotBlank()) {
                return realComp.packageName
            }
            val childNames = readFieldOrNull(taskInfo, "childTaskNames") as? Array<*>
            val lastChild = childNames?.lastOrNull() as? String
            if (!lastChild.isNullOrBlank()) {
                val pkg = lastChild.substringBefore('/').trim()
                if (pkg.isNotEmpty()) {
                    return pkg
                }
            }
            return null
        }

        private fun readBooleanFieldOrNull(target: Any, fieldName: String): Boolean? {
            return readFieldOrNull(target, fieldName) as? Boolean
        }

        private fun readFieldOrNull(target: Any, fieldName: String): Any? {
            var cls: Class<*>? = target.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val field = cls.getDeclaredField(fieldName)
                    field.isAccessible = true
                    return field.get(target)
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    return null
                }
            }
            return null
        }
    }

    @SuppressLint("QueryPermissionsNeeded")
    private fun discoverInstalledCameraPackages(context: Context): Set<String> {
        val packages = LinkedHashSet<String>()
        val pm = runCatching { context.packageManager }.getOrNull() ?: return packages
        val actions = arrayOf(
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,
            MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA_SECURE,
            MediaStore.INTENT_ACTION_VIDEO_CAMERA,
        )
        for (action in actions) {
            try {
                val resolved = pm.queryIntentActivities(Intent(action), 0)
                for (info in resolved) {
                    val pkg = info.activityInfo?.packageName?.trim()
                    if (pkg != null &&
                        pkg != "android" &&
                        CameraPreviewForegroundGuard.isSafePackageName(pkg)
                    ) {
                        packages.add(pkg)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return packages
    }

    /**
     * Dedicated OpenGL ES 2.0 thread that receives the phone's `VirtualDisplay` frames via an
     * external OES `SurfaceTexture` and renders the `1:1` cropped camera viewfinder square onto
     * the `640x640` hardware H.264 encoder `EGLSurface` at 20 fps.
     */
    private class GlCapturePipeline(
        private val displayManager: DisplayManager,
        private val encoderSurface: Surface,
        initialDisplay: DisplaySnapshot,
        private val portraitCropCenterY: Float,
        private val shouldRenderRealFrame: () -> Boolean,
        private val shouldRenderWarmupBlackFrame: (warmFramesRendered: Int) -> Boolean,
    ) {
        private val glThread = HandlerThread("WearBridge-PreviewGL", Process.THREAD_PRIORITY_DISPLAY)
        private lateinit var glHandler: Handler

        private val frameAvailable = AtomicBoolean(false)
        private val stopped = AtomicBoolean(false)

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        private var oesTexId: Int = 0
        private var surfaceTexture: SurfaceTexture? = null
        private var oesSurface: Surface? = null
        private var virtualDisplay: VirtualDisplay? = null

        private var programId: Int = 0
        private var aPositionLoc: Int = -1
        private var aTexCoordLoc: Int = -1
        private var uStMatrixLoc: Int = -1

        private val stMatrix = FloatArray(16)
        private val vertexBuffer: FloatBuffer = createFloatBuffer(
            floatArrayOf(
                -1f, -1f,
                1f, -1f,
                -1f, 1f,
                1f, 1f,
            ),
        )
        private val texCoordBuffer: FloatBuffer = createFloatBuffer(FloatArray(8))

        @Volatile
        private var currentDisplay: DisplaySnapshot = initialDisplay
        private var currentVdSize = LiteMirroringProtocol.ViewfinderCropPolicy.computeVirtualDisplaySize(
            displayWidth = initialDisplay.width,
            displayHeight = initialDisplay.height,
        )
        @Volatile
        private var hasValidTextureImage = false
        private var warmFramesRendered = 0
        private var tickCounter = 0

        fun hasReceivedDisplayFrame(): Boolean = hasValidTextureImage

        fun currentDisplayId(): Int = currentDisplay.displayId

        private val renderTick = object : Runnable {
            override fun run() {
                if (stopped.get()) return
                try {
                    onTick()
                } catch (t: Throwable) {
                    logW("GL tick error: ${t.message}")
                }
                if (!stopped.get()) {
                    glHandler.postDelayed(this, FRAME_INTERVAL_MS)
                }
            }
        }

        fun start() {
            glThread.start()
            glHandler = Handler(glThread.looper)
            val initLatch = CountDownLatch(1)
            val initError = AtomicReference<Throwable?>(null)
            glHandler.post {
                try {
                    initGlAndVirtualDisplay()
                    glHandler.post(renderTick)
                } catch (t: Throwable) {
                    initError.set(t)
                } finally {
                    initLatch.countDown()
                }
            }
            if (!initLatch.await(8L, TimeUnit.SECONDS)) {
                throw IllegalStateException("Timed out initializing GL capture pipeline")
            }
            initError.get()?.let { throw it }
        }

        fun nudgeImmediateRender() {
            if (stopped.get() || !::glHandler.isInitialized) {
                return
            }
            glHandler.post {
                if (!stopped.get() && hasValidTextureImage && shouldRenderRealFrame()) {
                    drawCroppedViewfinderQuad()
                }
            }
        }

        fun stopAndRelease() {
            if (!stopped.compareAndSet(false, true)) return
            if (!::glHandler.isInitialized) return
            val releaseLatch = CountDownLatch(1)
            glHandler.post {
                try {
                    glHandler.removeCallbacksAndMessages(null)
                    releaseGlAndVirtualDisplay()
                } finally {
                    releaseLatch.countDown()
                }
            }
            releaseLatch.await(3L, TimeUnit.SECONDS)
            glThread.quitSafely()
        }

        private fun initGlAndVirtualDisplay() {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay === EGL14.EGL_NO_DISPLAY) {
                throw IllegalStateException("eglGetDisplay failed")
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                throw IllegalStateException("eglInitialize failed")
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 ||
                configs[0] == null
            ) {
                throw IllegalStateException("eglChooseConfig failed")
            }
            val eglConfig = configs[0]!!

            val ctxAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE,
            )
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext === EGL14.EGL_NO_CONTEXT) {
                throw IllegalStateException("eglCreateContext failed")
            }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, encoderSurface, surfaceAttribs, 0)
            if (eglSurface === EGL14.EGL_NO_SURFACE) {
                throw IllegalStateException("eglCreateWindowSurface failed")
            }
            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                throw IllegalStateException("eglMakeCurrent failed")
            }

            programId = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER_OES)
            aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
            aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTextureCoord")
            uStMatrixLoc = GLES20.glGetUniformLocation(programId, "uSTMatrix")

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            oesTexId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glTexParameterf(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR.toFloat(),
            )
            GLES20.glTexParameterf(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR.toFloat(),
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE,
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE,
            )

            updateCropTexCoords(currentDisplay.width, currentDisplay.height)

            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(currentVdSize.width, currentVdSize.height)
                setOnFrameAvailableListener({ frameAvailable.set(true) }, glHandler)
            }
            surfaceTexture = st
            val surface = Surface(st)
            oesSurface = surface

            virtualDisplay = createMirroringVirtualDisplay(
                displayManager = displayManager,
                surface = surface,
                vdWidth = currentVdSize.width,
                vdHeight = currentVdSize.height,
                densityDpi = currentDisplay.densityDpi,
                displayIdToMirror = currentDisplay.displayId,
            )
            logI(
                "VirtualDisplay mirroring displayId=${currentDisplay.displayId} " +
                    "(${currentDisplay.width}x${currentDisplay.height} -> " +
                    "${currentVdSize.width}x${currentVdSize.height} -> 640x640)",
            )
        }

        private fun onTick() {
            tickCounter++
            if (tickCounter % DISPLAY_CHECK_EVERY_TICKS == 0) {
                refreshDisplayGeometryIfChanged()
            }

            if (frameAvailable.getAndSet(false)) {
                surfaceTexture?.let { st ->
                    st.updateTexImage()
                    st.getTransformMatrix(stMatrix)
                    if (!hasValidTextureImage) {
                        hasValidTextureImage = true
                        logI("first VirtualDisplay frame captured (${currentVdSize.width}x${currentVdSize.height})")
                    }
                }
            }

            if (hasValidTextureImage && shouldRenderRealFrame()) {
                drawCroppedViewfinderQuad()
                if (warmFramesRendered < 10) {
                    warmFramesRendered++
                }
            } else if (shouldRenderWarmupBlackFrame(warmFramesRendered)) {
                drawSolidBlackWarmupFrame()
                if (warmFramesRendered < 10) {
                    warmFramesRendered++
                }
            }
        }

        private fun refreshDisplayGeometryIfChanged() {
            val latest = resolveActiveDisplay(displayManager, ignoreVirtualDisplayName = VIRTUAL_DISPLAY_NAME)
            if (latest == currentDisplay) return

            val prevDisplayId = currentDisplay.displayId
            currentDisplay = latest
            updateCropTexCoords(latest.width, latest.height)

            val nextVdSize = LiteMirroringProtocol.ViewfinderCropPolicy.computeVirtualDisplaySize(
                displayWidth = latest.width,
                displayHeight = latest.height,
            )
            val surface = oesSurface ?: return

            if (latest.displayId != prevDisplayId) {
                // Fold/unfold switched physical displays (e.g. main display 0 <-> cover display 1).
                currentVdSize = nextVdSize
                surfaceTexture?.setDefaultBufferSize(nextVdSize.width, nextVdSize.height)
                try {
                    virtualDisplay?.release()
                } catch (_: Throwable) {
                }
                virtualDisplay = createMirroringVirtualDisplay(
                    displayManager = displayManager,
                    surface = surface,
                    vdWidth = nextVdSize.width,
                    vdHeight = nextVdSize.height,
                    densityDpi = latest.densityDpi,
                    displayIdToMirror = latest.displayId,
                )
                logI("switched VirtualDisplay mirror to displayId=${latest.displayId} (${latest.width}x${latest.height})")
            } else if (nextVdSize != currentVdSize) {
                currentVdSize = nextVdSize
                surfaceTexture?.setDefaultBufferSize(nextVdSize.width, nextVdSize.height)
                try {
                    virtualDisplay?.resize(nextVdSize.width, nextVdSize.height, latest.densityDpi)
                } catch (_: Throwable) {
                }
            }
        }

        private fun updateCropTexCoords(displayWidth: Int, displayHeight: Int) {
            val uv = LiteMirroringProtocol.ViewfinderCropPolicy.computeSquareCropUv(
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                portraitCenterFromTop = portraitCropCenterY,
            )
            val coords = floatArrayOf(
                uv.uMin, uv.vMin,
                uv.uMax, uv.vMin,
                uv.uMin, uv.vMax,
                uv.uMax, uv.vMax,
            )
            texCoordBuffer.clear()
            texCoordBuffer.put(coords)
            texCoordBuffer.position(0)
        }

        private fun drawSolidBlackWarmupFrame() {
            GLES20.glViewport(
                0,
                0,
                MediaBridgeContract.PREVIEW_STREAM_WIDTH,
                MediaBridgeContract.PREVIEW_STREAM_HEIGHT,
            )
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            EGLExt.eglPresentationTimeANDROID(
                eglDisplay,
                eglSurface,
                SystemClock.elapsedRealtimeNanos(),
            )
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        private fun drawCroppedViewfinderQuad() {
            GLES20.glViewport(
                0,
                0,
                MediaBridgeContract.PREVIEW_STREAM_WIDTH,
                MediaBridgeContract.PREVIEW_STREAM_HEIGHT,
            )
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            GLES20.glUseProgram(programId)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)

            vertexBuffer.position(0)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)
            GLES20.glEnableVertexAttribArray(aPositionLoc)

            texCoordBuffer.position(0)
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)
            GLES20.glEnableVertexAttribArray(aTexCoordLoc)

            GLES20.glUniformMatrix4fv(uStMatrixLoc, 1, false, stMatrix, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            EGLExt.eglPresentationTimeANDROID(
                eglDisplay,
                eglSurface,
                SystemClock.elapsedRealtimeNanos(),
            )
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        }

        private fun releaseGlAndVirtualDisplay() {
            try {
                virtualDisplay?.release()
            } catch (_: Throwable) {
            }
            virtualDisplay = null

            try {
                oesSurface?.release()
            } catch (_: Throwable) {
            }
            oesSurface = null

            try {
                surfaceTexture?.setOnFrameAvailableListener(null)
                surfaceTexture?.release()
            } catch (_: Throwable) {
            }
            surfaceTexture = null

            if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                try {
                    if (programId != 0) {
                        GLES20.glDeleteProgram(programId)
                        programId = 0
                    }
                    if (oesTexId != 0) {
                        GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0)
                        oesTexId = 0
                    }
                } catch (_: Throwable) {
                }
                try {
                    EGL14.eglMakeCurrent(
                        eglDisplay,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                } catch (_: Throwable) {
                }
                if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                    try {
                        EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    } catch (_: Throwable) {
                    }
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                    try {
                        EGL14.eglDestroyContext(eglDisplay, eglContext)
                    } catch (_: Throwable) {
                    }
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                try {
                    EGL14.eglTerminate(eglDisplay)
                } catch (_: Throwable) {
                }
                eglDisplay = EGL14.EGL_NO_DISPLAY
            }
        }
    }

    private const val VERTEX_SHADER = """
        uniform mat4 uSTMatrix;
        attribute vec4 aPosition;
        attribute vec4 aTextureCoord;
        varying vec2 vTextureCoord;
        void main() {
            gl_Position = aPosition;
            vTextureCoord = (uSTMatrix * aTextureCoord).xy;
        }
    """

    private const val FRAGMENT_SHADER_OES = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        varying vec2 vTextureCoord;
        uniform samplerExternalOES sTexture;
        void main() {
            gl_FragColor = texture2D(sTexture, vTextureCoord);
        }
    """

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun bootstrapShellContext(): ShellContextBundle {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }
        val atClass = Class.forName("android.app.ActivityThread")
        val activityThread = atClass.getMethod("systemMain").invoke(null)
            ?: throw IllegalStateException("ActivityThread.systemMain() returned null")

        // Populate ActivityThread.mBoundApplication with com.android.shell BEFORE creating
        // system/package contexts so ActivityThread.currentPackageName() and
        // AttributionSource.myAttributionSource() resolve to "com.android.shell" instead of null.
        injectShellBoundApplication(activityThread)

        val systemContext = atClass.getMethod("getSystemContext").invoke(activityThread) as Context
        val rawAttribution = AttributionSource.Builder(Process.myUid())
            .setPid(Process.myPid())
            .setPackageName(SHELL_PACKAGE)
            .build()
        val shellAttribution = registerAttributionSourceIfSupported(systemContext, rawAttribution)

        // Patch ContextImpl fields BEFORE createPackageContext so ContextImpl's copy constructor
        // inherits mOpPackageName="com.android.shell" instead of "android"/null.
        patchContextImplIdentity(systemContext, shellAttribution)

        val baseShellCtx = try {
            systemContext.createPackageContext(
                SHELL_PACKAGE,
                Context.CONTEXT_IGNORE_SECURITY,
            )
        } catch (t: Throwable) {
            logW("createPackageContext($SHELL_PACKAGE) failed (${t.javaClass.simpleName}: ${t.message}); using patched systemContext")
            systemContext
        }
        patchContextImplIdentity(baseShellCtx, shellAttribution)

        val wrapped = object : ContextWrapper(baseShellCtx) {
            override fun getPackageName(): String = SHELL_PACKAGE
            override fun getOpPackageName(): String = SHELL_PACKAGE
            override fun getAttributionSource(): AttributionSource = shellAttribution
        }
        logI(
            "shell context ready (pkg=${baseShellCtx.packageName}, " +
                "opPkg=${baseShellCtx.opPackageName}, attr=${baseShellCtx.attributionSource})",
        )
        return ShellContextBundle(context = wrapped, attributionSource = shellAttribution)
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun injectShellBoundApplication(activityThread: Any) {
        try {
            val bindDataClass = Class.forName("android.app.ActivityThread\$AppBindData")
            val bindDataCtor = bindDataClass.getDeclaredConstructor().apply { isAccessible = true }
            val bindData = bindDataCtor.newInstance()
            val appInfo = ApplicationInfo().apply {
                packageName = SHELL_PACKAGE
                uid = Process.myUid()
            }
            setFieldIfPresent(bindData, "appInfo", appInfo)
            setFieldIfPresent(bindData, "processName", SHELL_PACKAGE)
            setFieldIfPresent(activityThread, "mBoundApplication", bindData)
        } catch (t: Throwable) {
            logW("injectShellBoundApplication skipped: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun registerAttributionSourceIfSupported(
        context: Context,
        attribution: AttributionSource,
    ): AttributionSource = try {
        val permMgr = context.getSystemService("permission")
        if (permMgr != null) {
            val reg = permMgr.javaClass.getMethod(
                "registerAttributionSource",
                AttributionSource::class.java,
            )
            (reg.invoke(permMgr, attribution) as? AttributionSource) ?: attribution
        } else {
            attribution
        }
    } catch (_: Throwable) {
        attribution
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun patchContextImplIdentity(context: Context, attribution: AttributionSource) {
        setFieldIfPresent(context, "mBasePackageName", SHELL_PACKAGE)
        setFieldIfPresent(context, "mOpPackageName", SHELL_PACKAGE)
        setFieldIfPresent(context, "mAttributionSource", attribution)
    }

    private fun setFieldIfPresent(target: Any, fieldName: String, value: Any?) {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val field = cls.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (t: Throwable) {
                logW("failed setting ${target.javaClass.simpleName}.$fieldName: ${t.message}")
                return
            }
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission", "PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun resolveBluetoothAdapter(
        context: Context,
        shellAttribution: AttributionSource,
    ): BluetoothAdapter? {
        ensureBluetoothFrameworkInitialized()

        val adapter = tryCreateAdapterWithContext(context)
            ?: tryCreateAdapterWithAttribution(shellAttribution)
            ?: try {
                (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            } catch (t: Throwable) {
                logW("BluetoothManager.adapter failed: ${t.javaClass.simpleName}: ${t.message}")
                null
            }
            ?: tryCreateAdapterDirectViaServiceManager(context, shellAttribution)
            ?: BluetoothAdapter.getDefaultAdapter()

        if (adapter != null) {
            val attrDesc = try {
                val field = BluetoothAdapter::class.java.getDeclaredField("mAttributionSource")
                field.isAccessible = true
                field.get(adapter)?.toString() ?: "null"
            } catch (_: Throwable) {
                "unknown"
            }
            logI("BluetoothAdapter ready (enabled=${adapter.isEnabled}, attr=$attrDesc)")
        }
        return adapter
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun ensureBluetoothFrameworkInitialized() {
        try {
            val bfiCls = Class.forName("android.bluetooth.BluetoothFrameworkInitializer")
            val getter = bfiCls.getDeclaredMethod("getBluetoothServiceManager").apply {
                isAccessible = true
            }
            if (getter.invoke(null) != null) {
                return
            }

            try {
                val atCls = Class.forName("android.app.ActivityThread")
                val initMainline = atCls.getDeclaredMethod("initializeMainlineModules").apply {
                    isAccessible = true
                }
                initMainline.invoke(null)
                if (getter.invoke(null) != null) {
                    logI("initialized BluetoothFrameworkInitializer via ActivityThread.initializeMainlineModules")
                    return
                }
            } catch (t: Throwable) {
                val cause = t.cause ?: t
                logW("ActivityThread.initializeMainlineModules skipped: ${cause.javaClass.simpleName}: ${cause.message}")
            }

            val bsmCls = Class.forName("android.os.BluetoothServiceManager")
            val bsmCtor = bsmCls.getDeclaredConstructor().apply { isAccessible = true }
            val bsmInstance = bsmCtor.newInstance()
            val setter = bfiCls.getDeclaredMethod("setBluetoothServiceManager", bsmCls).apply {
                isAccessible = true
            }
            setter.invoke(null, bsmInstance)
            logI("initialized BluetoothFrameworkInitializer via direct BluetoothServiceManager")
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            logW("ensureBluetoothFrameworkInitialized failed: ${cause.javaClass.simpleName}: ${cause.message}")
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun tryCreateAdapterWithContext(context: Context): BluetoothAdapter? {
        return try {
            val createAdapter = BluetoothAdapter::class.java.getDeclaredMethod(
                "createAdapter",
                Context::class.java,
            ).apply {
                isAccessible = true
            }
            createAdapter.invoke(null, context) as? BluetoothAdapter
        } catch (_: NoSuchMethodException) {
            null
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            logW("BluetoothAdapter.createAdapter(Context) failed: ${cause.javaClass.simpleName}: ${cause.message}")
            null
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun tryCreateAdapterWithAttribution(shellAttribution: AttributionSource): BluetoothAdapter? {
        return try {
            val createAdapter = BluetoothAdapter::class.java.getDeclaredMethod(
                "createAdapter",
                AttributionSource::class.java,
            ).apply {
                isAccessible = true
            }
            createAdapter.invoke(null, shellAttribution) as? BluetoothAdapter
        } catch (_: NoSuchMethodException) {
            null
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            logW("BluetoothAdapter.createAdapter(AttributionSource) failed: ${cause.javaClass.simpleName}: ${cause.message}")
            null
        }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun tryCreateAdapterDirectViaServiceManager(
        context: Context,
        shellAttribution: AttributionSource,
    ): BluetoothAdapter? {
        return try {
            val smCls = Class.forName("android.os.ServiceManager")
            val getService = smCls.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, "bluetooth_manager") as? android.os.IBinder
                ?: return null
            val stubCls = Class.forName("android.bluetooth.IBluetoothManager\$Stub")
            val asInterface = stubCls.getMethod("asInterface", android.os.IBinder::class.java)
            val service = asInterface.invoke(null, binder) ?: return null
            val mgrIfCls = Class.forName("android.bluetooth.IBluetoothManager")

            val ctxCtor = try {
                BluetoothAdapter::class.java.getDeclaredConstructor(mgrIfCls, Context::class.java)
                    .apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                null
            }
            if (ctxCtor != null) {
                return ctxCtor.newInstance(service, context)
            }

            val attrCtor = BluetoothAdapter::class.java.getDeclaredConstructor(
                mgrIfCls,
                AttributionSource::class.java,
            ).apply {
                isAccessible = true
            }
            attrCtor.newInstance(service, shellAttribution)
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            logW("direct IBluetoothManager adapter fallback failed: ${cause.javaClass.simpleName}: ${cause.message}")
            null
        }
    }

    private fun resolveActiveDisplay(
        displayManager: DisplayManager,
        ignoreVirtualDisplayName: String = VIRTUAL_DISPLAY_NAME,
    ): DisplaySnapshot {
        val allDisplays = collectCandidateDisplays(displayManager)
            .filter { it.name != ignoreVirtualDisplayName }

        val chosen = allDisplays.firstOrNull {
            it.displayId == Display.DEFAULT_DISPLAY && it.state == Display.STATE_ON
        } ?: allDisplays.firstOrNull {
            it.state == Display.STATE_ON
        } ?: allDisplays.firstOrNull {
            it.displayId == Display.DEFAULT_DISPLAY
        } ?: displayManager.getDisplay(Display.DEFAULT_DISPLAY)

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        chosen?.getRealMetrics(metrics)
        val width = metrics.widthPixels.takeIf { it > 0 } ?: 1080
        val height = metrics.heightPixels.takeIf { it > 0 } ?: 2400
        val dpi = metrics.densityDpi.takeIf { it > 0 } ?: 420
        return DisplaySnapshot(
            displayId = chosen?.displayId ?: Display.DEFAULT_DISPLAY,
            width = width,
            height = height,
            densityDpi = dpi,
        )
    }

    private fun collectCandidateDisplays(displayManager: DisplayManager): List<Display> {
        val viaAllCategory = try {
            displayManager.getDisplays("android.hardware.display.category.ALL_INCLUDING_DISABLED")
                ?.toList()
                .orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        if (viaAllCategory.isNotEmpty()) return viaAllCategory
        return displayManager.displays?.toList().orEmpty()
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun createMirroringVirtualDisplay(
        displayManager: DisplayManager,
        surface: Surface,
        vdWidth: Int,
        vdHeight: Int,
        densityDpi: Int,
        displayIdToMirror: Int,
    ): VirtualDisplay {
        val errors = ArrayList<String>(4)

        // Strategy 1 (Android 14+/15/16/17 AOSP/scrcpy mirroring API):
        // Uses VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR without PUBLIC, avoiding public display restrictions.
        try {
            val staticCreate = DisplayManager::class.java.getMethod(
                "createVirtualDisplay",
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Surface::class.java,
            )
            val vd = staticCreate.invoke(
                null,
                VIRTUAL_DISPLAY_NAME,
                vdWidth,
                vdHeight,
                displayIdToMirror,
                surface,
            ) as? VirtualDisplay
            if (vd != null) {
                logI("created VirtualDisplay via static DisplayManager.createVirtualDisplay(5-arg)")
                return vd
            }
            errors.add("static-5arg returned null")
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            errors.add("static-5arg: ${cause.javaClass.simpleName}: ${cause.message}")
        }

        // Strategy 2 & 3: VirtualDisplayConfig.Builder — try AUTO_MIRROR alone first (safer on
        // Android 15/16/17), then PUBLIC | AUTO_MIRROR (never SECURE).
        val flagCandidates = listOf(
            "auto_mirror" to DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            "public+auto_mirror" to (
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR
                ),
        )
        for ((label, flags) in flagCandidates) {
            try {
                val builder = VirtualDisplayConfig.Builder(
                    VIRTUAL_DISPLAY_NAME,
                    vdWidth,
                    vdHeight,
                    densityDpi,
                )
                    .setFlags(flags)
                    .setSurface(surface)
                    .setRequestedRefreshRate(MediaBridgeContract.PREVIEW_STREAM_FPS.toFloat())
                try {
                    builder.javaClass
                        .getMethod("setDisplayIdToMirror", Int::class.javaPrimitiveType)
                        .invoke(builder, displayIdToMirror)
                } catch (_: Throwable) {
                }
                val vd = displayManager.createVirtualDisplay(builder.build())
                if (vd != null) {
                    logI("created VirtualDisplay via VirtualDisplayConfig ($label)")
                    return vd
                }
                errors.add("config($label) returned null")
            } catch (t: Throwable) {
                errors.add("config($label): ${t.javaClass.simpleName}: ${t.message}")
            }
        }

        // Strategy 4: Legacy DisplayManager.createVirtualDisplay overload.
        for ((label, flags) in flagCandidates) {
            try {
                val vd = displayManager.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    vdWidth,
                    vdHeight,
                    densityDpi,
                    surface,
                    flags,
                )
                if (vd != null) {
                    logI("created VirtualDisplay via legacy createVirtualDisplay ($label)")
                    return vd
                }
                errors.add("legacy($label) returned null")
            } catch (t: Throwable) {
                errors.add("legacy($label): ${t.javaClass.simpleName}: ${t.message}")
            }
        }

        throw IllegalStateException("createVirtualDisplay failed: ${errors.joinToString("; ")}")
    }

    @SuppressLint("MissingPermission")
    private fun resolveCandidateWatchDevices(
        adapter: BluetoothAdapter,
        macHint: String?,
    ): List<BluetoothDevice> {
        val normalizedHint = macHint?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
        val bonded = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (t: Throwable) {
            logW("adapter.bondedDevices failed: ${t.javaClass.simpleName}: ${t.message}")
            emptyList()
        }
        if (bonded.isEmpty()) {
            if (normalizedHint != null) {
                return runCatching { listOf(adapter.getRemoteDevice(normalizedHint.uppercase())) }
                    .getOrDefault(emptyList())
            }
            return emptyList()
        }

        data class RankedDevice(
            val device: BluetoothDevice,
            val score: Int,
        )

        val ranked = bonded.mapNotNull { dev ->
            val addr = runCatching { dev.address }.getOrNull().orEmpty()
            val name = runCatching { dev.name }.getOrNull().orEmpty()
            val majorClass = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: -1
            val connected = isBluetoothDeviceConnected(dev)

            val matchesHint = normalizedHint != null && addr.equals(normalizedHint, ignoreCase = true)
            val isWearableClass = majorClass == BluetoothClass.Device.Major.WEARABLE
            val isWatchName = name.contains("Watch", ignoreCase = true) ||
                name.contains("Galaxy", ignoreCase = true) ||
                name.contains("Gear", ignoreCase = true)

            if (!matchesHint && !isWearableClass && !isWatchName && !connected) {
                return@mapNotNull null
            }
            var score = 0
            if (connected) score += 100
            if (matchesHint) score += 80
            if (isWearableClass) score += 40
            if (isWatchName) score += 20
            RankedDevice(dev, score)
        }.sortedByDescending { it.score }

        return ranked.map { it.device }
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
    private fun isBluetoothDeviceConnected(device: BluetoothDevice): Boolean = try {
        (device.javaClass.getMethod("isConnected").invoke(device) as? Boolean) == true
    } catch (_: Throwable) {
        false
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceLabel(device: BluetoothDevice): String {
        val name = runCatching { device.name }.getOrNull() ?: "Watch"
        val addr = runCatching { device.address }.getOrNull() ?: "?"
        return "$name ($addr)"
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val info = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("GL program link failed: $info")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("GL shader compile failed: $info")
        }
        return shader
    }

    private fun createFloatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(values)
                position(0)
            }

    private fun ByteBuffer.toByteArrayCopy(): ByteArray {
        val dup = duplicate()
        val out = ByteArray(dup.remaining())
        dup.get(out)
        return out
    }

    private fun closeQuietly(closeable: Closeable?) {
        try {
            closeable?.close()
        } catch (_: Throwable) {
        }
    }

    private fun reportStatus(msg: String) {
        try {
            println("${ProcessCameraPreviewStreamer.STATUS_LINE_PREFIX}$msg")
            System.out.flush()
        } catch (_: Throwable) {
        }
    }

    private fun logI(msg: String) {
        Log.i(PackageNames.LOG_TAG, "$LOG_SUBTAG: $msg")
    }

    private fun logW(msg: String) {
        Log.w(PackageNames.LOG_TAG, "$LOG_SUBTAG: $msg")
    }

    private fun logE(msg: String, t: Throwable? = null) {
        if (t != null) {
            Log.e(PackageNames.LOG_TAG, "$LOG_SUBTAG: $msg", t)
        } else {
            Log.e(PackageNames.LOG_TAG, "$LOG_SUBTAG: $msg")
        }
    }
}
