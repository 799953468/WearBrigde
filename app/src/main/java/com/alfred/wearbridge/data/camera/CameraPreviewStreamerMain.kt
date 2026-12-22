package com.alfred.wearbridge.data.camera

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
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
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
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
    private const val MAX_QUEUED_MEDIA_PACKETS = 4
    private const val IDLE_UNCONNECTED_TIMEOUT_MS = 35_000L
    private const val POST_EOS_RECONNECT_GRACE_MS = 12_000L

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
            }
        }

        // Single-instance check: if a daemon is already running, poke it via RECONNECT and exit.
        val serverSocket = try {
            LocalServerSocket(MediaBridgeContract.PREVIEW_CTL_SOCKET_NAME)
        } catch (_: IOException) {
            notifyExistingInstanceAndExit(initialMac)
            return
        }

        logI("starting preview daemon (uid=${Process.myUid()}, pid=${Process.myPid()}, ownerUid=$ownerUid, mac=${initialMac ?: "auto"})")
        val runtime = StreamerRuntime(
            serverSocket = serverSocket,
            ownerUid = ownerUid,
            initialMacHint = initialMac,
        )
        try {
            runtime.run()
        } catch (t: Throwable) {
            logE("fatal daemon error: ${t.message ?: t.javaClass.simpleName}", t)
        } finally {
            runtime.closeAll()
            logI("preview daemon exiting")
            exitProcess(0)
        }
    }

    private fun notifyExistingInstanceAndExit(macHint: String?) {
        try {
            LocalSocket().use { client ->
                client.connect(
                    LocalSocketAddress(
                        MediaBridgeContract.PREVIEW_CTL_SOCKET_NAME,
                        LocalSocketAddress.Namespace.ABSTRACT,
                    ),
                )
                client.soTimeout = 1_500
                val cmd = if (macHint != null) "RECONNECT $macHint\n" else "RECONNECT\n"
                client.outputStream.write(cmd.toByteArray(StandardCharsets.UTF_8))
                client.outputStream.flush()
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
    ) {
        private val running = AtomicBoolean(true)
        private val btConnected = AtomicBoolean(false)
        private val streamPaused = AtomicBoolean(false)
        private val macHintRef = AtomicReference<String?>(initialMacHint)
        private val lastActivityElapsedMs = AtomicLong(SystemClock.elapsedRealtime())
        private val connectWaitLock = Object()

        private val annexBAssembler = LiteMirroringProtocol.H264AnnexBAssembler()
        private val activeSessionRef = AtomicReference<BtStreamingSession?>(null)

        @Volatile
        private var shellContext: Context? = null

        @Volatile
        private var displayManager: DisplayManager? = null

        @Volatile
        private var encoder: MediaCodec? = null

        @Volatile
        private var encoderInputSurface: Surface? = null

        @Volatile
        private var glPipeline: GlCapturePipeline? = null

        fun run() {
            startControlSocketAcceptThread()

            val ctx = bootstrapShellContext()
            shellContext = ctx
            val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: throw IllegalStateException("DisplayManager unavailable")
            displayManager = dm

            val codec = createAndStartAvcEncoder()
            encoder = codec
            val inputSurface = encoderInputSurface
                ?: throw IllegalStateException("Encoder input surface unavailable")

            val initialDisplay = resolveActiveDisplay(dm)
            val pipeline = GlCapturePipeline(
                displayManager = dm,
                encoderSurface = inputSurface,
                initialDisplay = initialDisplay,
                shouldRenderFrame = { warmFramesRendered ->
                    // Render initial warm-up frames so SPS/PPS are cached immediately, then render
                    // whenever a Watch BT session is active and not paused.
                    running.get() && (warmFramesRendered < 5 || (btConnected.get() && !streamPaused.get()))
                },
            )
            pipeline.start()
            glPipeline = pipeline

            startEncoderDrainThread(codec)
            runBluetoothConnectLoop(ctx)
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
                                    val argMac = line.substringAfter(' ', "").trim()
                                    if (CameraProtocolCodec.isValidBluetoothMac(argMac)) {
                                        macHintRef.set(argMac)
                                    }
                                    lastActivityElapsedMs.set(SystemClock.elapsedRealtime())
                                    streamPaused.set(false)
                                    requestImmediateIdr()
                                    wakeConnectWaiters()
                                    writeReplyQuietly(sock, "OK\n")
                                    logI("handled RECONNECT (btConnected=${btConnected.get()}, mac=${macHintRef.get() ?: "auto"})")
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
                                if (unit != null && !streamPaused.get()) {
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
        private fun runBluetoothConnectLoop(context: Context) {
            val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            @Suppress("DEPRECATION")
            val adapter = btManager?.adapter ?: BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) {
                logE("BluetoothAdapter unavailable; exiting")
                return
            }

            var idleTimeoutMs = IDLE_UNCONNECTED_TIMEOUT_MS
            var candidateCursor = 0

            while (running.get()) {
                val idleElapsed = SystemClock.elapsedRealtime() - lastActivityElapsedMs.get()
                if (idleElapsed > idleTimeoutMs) {
                    logI("idle timeout (${idleElapsed}ms > ${idleTimeoutMs}ms) without active BT session; shutting down")
                    requestShutdown("idle timeout")
                    break
                }

                if (!adapter.isEnabled) {
                    waitOnConnectLock(1_000L)
                    continue
                }

                val candidates = resolveCandidateWatchDevices(adapter, macHintRef.get())
                if (candidates.isEmpty()) {
                    logW("no bonded watch Bluetooth device found; waiting...")
                    waitOnConnectLock(1_000L)
                    continue
                }

                val target = candidates[candidateCursor % candidates.size]
                candidateCursor++

                val session = tryConnectWatchRfcomm(adapter, target)
                if (session == null) {
                    waitOnConnectLock(BT_CONNECT_RETRY_DELAY_MS)
                    continue
                }

                candidateCursor = 0
                activeSessionRef.set(session)
                btConnected.set(true)
                streamPaused.set(false)
                lastActivityElapsedMs.set(SystemClock.elapsedRealtime())
                logI("connected LiteMirroring RFCOMM session to ${safeDeviceLabel(target)}")

                // Force an immediate IDR keyframe (plus a follow-up sync frame) so seq=0 arrives promptly.
                requestImmediateIdr()
                glPipeline?.nudgeImmediateRender()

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

        @SuppressLint("MissingPermission")
        private fun tryConnectWatchRfcomm(
            adapter: BluetoothAdapter,
            device: BluetoothDevice,
        ): BtStreamingSession? {
            var mediaSocket: BluetoothSocket? = null
            var controlSocket: BluetoothSocket? = null
            return try {
                try {
                    if (adapter.isDiscovering) {
                        adapter.cancelDiscovery()
                    }
                } catch (_: Throwable) {
                }

                val mediaUuid = UUID.fromString(MediaBridgeContract.BT_SPP_MEDIA_UUID)
                val controlUuid = UUID.fromString(MediaBridgeContract.BT_SPP_CONTROL_UUID)

                mediaSocket = device.createInsecureRfcommSocketToServiceRecord(mediaUuid)
                mediaSocket.connect()

                controlSocket = device.createInsecureRfcommSocketToServiceRecord(controlUuid)
                controlSocket.connect()

                BtStreamingSession(
                    mediaSocket = mediaSocket,
                    controlSocket = controlSocket,
                )
            } catch (_: Throwable) {
                closeQuietly(controlSocket)
                closeQuietly(mediaSocket)
                null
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

            fun enqueueEncodedUnit(
                unit: LiteMirroringProtocol.H264AnnexBAssembler.AssembledAccessUnit,
                presentationTimeUs: Long,
            ) {
                if (!sessionOpen.get()) return
                synchronized(mediaQueueLock) {
                    if (!sessionOpen.get()) return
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

                // Nudge a second IDR 250ms after connect in case the first GL swap occurred right after connect.
                Thread({
                    try {
                        Thread.sleep(250L)
                        if (running.get() && sessionOpen.get()) {
                            requestImmediateIdr()
                            glPipeline?.nudgeImmediateRender()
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
                                    requestImmediateIdr()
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
                                    requestImmediateIdr()
                                    glPipeline?.nudgeImmediateRender()
                                    logI("watch requested RESU")
                                }
                                LiteMirroringProtocol.CMD_EOS -> {
                                    endedByWatchEos = true
                                    sendControlPacket(LiteMirroringProtocol.CMD_EOS_ACK)
                                    close()
                                    break
                                }
                                LiteMirroringProtocol.CMD_RECEIVER_REPORT,
                                LiteMirroringProtocol.CMD_TOUCH_EVENT,
                                -> Unit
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

        private fun requestImmediateIdr() {
            val codec = encoder ?: return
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

            fun buildFormat(richOptions: Boolean): MediaFormat =
                MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    if (richOptions) {
                        setInteger(
                            MediaFormat.KEY_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline,
                        )
                        setInteger(
                            MediaFormat.KEY_LEVEL,
                            MediaCodecInfo.CodecProfileLevel.AVCLevel31,
                        )
                        setInteger(
                            MediaFormat.KEY_BITRATE_MODE,
                            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
                        )
                        setInteger(MediaFormat.KEY_PRIORITY, 0)
                        setFloat("max-fps-to-encoder", fps.toFloat())
                        setInteger("prepend-sps-pps-to-idr-frames", 1)
                    }
                }

            var codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val surface = try {
                codec.configure(buildFormat(richOptions = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.createInputSurface()
            } catch (firstErr: Throwable) {
                logW("rich AVC encoder config rejected (${firstErr.message}); retrying baseline config")
                try {
                    codec.release()
                } catch (_: Throwable) {
                }
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(buildFormat(richOptions = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.createInputSurface()
            }
            encoderInputSurface = surface
            codec.start()
            return codec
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
     * Dedicated OpenGL ES 2.0 thread that receives the phone's `VirtualDisplay` frames via an
     * external OES `SurfaceTexture` and renders the `1:1` cropped camera viewfinder square onto
     * the `640x640` hardware H.264 encoder `EGLSurface` at 20 fps.
     */
    private class GlCapturePipeline(
        private val displayManager: DisplayManager,
        private val encoderSurface: Surface,
        initialDisplay: DisplaySnapshot,
        private val shouldRenderFrame: (warmFramesRendered: Int) -> Boolean,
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

        private var currentDisplay: DisplaySnapshot = initialDisplay
        private var currentVdSize = LiteMirroringProtocol.ViewfinderCropPolicy.computeVirtualDisplaySize(
            displayWidth = initialDisplay.width,
            displayHeight = initialDisplay.height,
        )
        private var hasValidTextureImage = false
        private var warmFramesRendered = 0
        private var tickCounter = 0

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
            if (stopped.get() || !::glHandler.isInitialized) return
            glHandler.post {
                if (!stopped.get() && hasValidTextureImage) {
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
                    hasValidTextureImage = true
                }
            }

            if (hasValidTextureImage && shouldRenderFrame(warmFramesRendered)) {
                drawCroppedViewfinderQuad()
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
    private fun bootstrapShellContext(): Context {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }
        val atClass = Class.forName("android.app.ActivityThread")
        val activityThread = atClass.getMethod("systemMain").invoke(null)
        val systemContext = atClass.getMethod("getSystemContext").invoke(activityThread) as Context
        val baseShellCtx = try {
            systemContext.createPackageContext(
                SHELL_PACKAGE,
                Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY,
            )
        } catch (_: Throwable) {
            systemContext
        }
        val shellAttribution = AttributionSource.Builder(Process.myUid())
            .setPid(Process.myPid())
            .setPackageName(SHELL_PACKAGE)
            .build()
        return object : ContextWrapper(baseShellCtx) {
            override fun getPackageName(): String = SHELL_PACKAGE
            override fun getOpPackageName(): String = SHELL_PACKAGE
            override fun getAttributionSource(): AttributionSource = shellAttribution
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
        // Never include VIRTUAL_DISPLAY_FLAG_SECURE: uid 2000 holds CAPTURE_VIDEO_OUTPUT, not CAPTURE_SECURE_VIDEO_OUTPUT.
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR

        val builder = VirtualDisplayConfig.Builder(
            VIRTUAL_DISPLAY_NAME,
            vdWidth,
            vdHeight,
            densityDpi,
        )
            .setFlags(flags)
            .setSurface(surface)
            .setRequestedRefreshRate(MediaBridgeContract.PREVIEW_STREAM_FPS.toFloat())

        if (displayIdToMirror != Display.DEFAULT_DISPLAY) {
            try {
                builder.javaClass
                    .getMethod("setDisplayIdToMirror", Int::class.javaPrimitiveType)
                    .invoke(builder, displayIdToMirror)
            } catch (_: Throwable) {
            }
        }
        val config = builder.build()

        try {
            displayManager.createVirtualDisplay(config)?.let { return it }
        } catch (t: Throwable) {
            logW("DisplayManager.createVirtualDisplay(config) failed (${t.message}); trying fallback")
        }

        val fallback = displayManager.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            vdWidth,
            vdHeight,
            densityDpi,
            surface,
            flags,
        )
        return fallback ?: throw IllegalStateException("createVirtualDisplay returned null")
    }

    @SuppressLint("MissingPermission")
    private fun resolveCandidateWatchDevices(
        adapter: BluetoothAdapter,
        macHint: String?,
    ): List<BluetoothDevice> {
        val normalizedHint = macHint?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
        val bonded = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: Throwable) {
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
