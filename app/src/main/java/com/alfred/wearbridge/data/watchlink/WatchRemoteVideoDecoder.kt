package com.alfred.wearbridge.data.watchlink

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Low-latency hardware H.264 (`video/avc`) decoder rendering incoming watch screen frames directly
 * onto an Android `SurfaceView` surface with zero CPU copy.
 *
 * Handles deferred surface attachment, live resolution changes (`META` reconfiguration), and
 * instant recovery by caching the latest IDR keyframe and requesting a fresh IDR when attached.
 */
class WatchRemoteVideoDecoder(
    private val onFirstFrameDecoded: () -> Unit,
    private val onDecodedFps: (Int) -> Unit,
    private val onNeedKeyFrame: () -> Unit,
    private val onDecoderError: (String) -> Unit,
) {
    private val codecLock = Any()

    @Volatile
    private var attachedSurface: Surface? = null

    @Volatile
    private var videoWidth: Int = 0

    @Volatile
    private var videoHeight: Int = 0

    @Volatile
    private var codec: MediaCodec? = null

    @Volatile
    private var codecGeneration: Int = 0

    @Volatile
    private var waitingForKeyFrame: Boolean = true

    @Volatile
    private var lastKeyFrame: WatchRemoteControlProtocol.VideoFramePacket? = null

    private val released = AtomicBoolean(false)
    private val firstFrameReported = AtomicBoolean(false)
    private val decodedCount = AtomicInteger(0)
    private val fpsWindowStartMs = AtomicLong(System.currentTimeMillis())

    fun attachSurface(surface: Surface) {
        if (!surface.isValid) {
            return
        }
        val shouldRequestIdr: Boolean
        synchronized(codecLock) {
            released.set(false)
            attachedSurface = surface
            if (videoWidth > 0 && videoHeight > 0) {
                reconfigureCodecLocked(surface, videoWidth, videoHeight)
                shouldRequestIdr = true
            } else {
                shouldRequestIdr = false
            }
        }
        if (shouldRequestIdr) {
            lastKeyFrame?.let { cached ->
                feedFrame(cached)
            }
            onNeedKeyFrame()
        }
    }

    fun detachSurface(surface: Surface?) {
        synchronized(codecLock) {
            if (surface == null || attachedSurface === surface) {
                attachedSurface = null
                releaseCodecLocked()
            }
        }
    }

    fun onVideoMeta(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            return
        }
        val shouldRequestIdr: Boolean
        synchronized(codecLock) {
            if (released.get()) {
                return
            }
            val sizeChanged = width != videoWidth || height != videoHeight
            videoWidth = width
            videoHeight = height
            val surface = attachedSurface
            if (surface != null && surface.isValid && (codec == null || sizeChanged)) {
                reconfigureCodecLocked(surface, width, height)
                shouldRequestIdr = true
            } else {
                shouldRequestIdr = false
            }
        }
        if (shouldRequestIdr) {
            onNeedKeyFrame()
        }
    }

    fun feedFrame(frame: WatchRemoteControlProtocol.VideoFramePacket) {
        if (frame.data.isEmpty() || released.get()) {
            return
        }
        if (frame.isKeyFrame) {
            lastKeyFrame = frame
        }
        synchronized(codecLock) {
            if (released.get()) {
                return
            }
            val activeCodec = codec ?: return
            if (waitingForKeyFrame) {
                if (!frame.isKeyFrame && !frame.isCodecConfig) {
                    return
                }
                waitingForKeyFrame = false
            }
            try {
                val inIndex = activeCodec.dequeueInputBuffer(DEQUEUE_INPUT_TIMEOUT_US)
                if (inIndex < 0) {
                    return
                }
                val inBuf = activeCodec.getInputBuffer(inIndex) ?: return
                inBuf.clear()
                if (frame.data.size > inBuf.remaining()) {
                    activeCodec.queueInputBuffer(inIndex, 0, 0, frame.ptsUs, 0)
                    return
                }
                inBuf.put(frame.data)
                var codecFlags = 0
                if (frame.isKeyFrame) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                if (frame.isCodecConfig) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                }
                activeCodec.queueInputBuffer(
                    inIndex,
                    0,
                    frame.data.size,
                    frame.ptsUs.coerceAtLeast(0L),
                    codecFlags,
                )
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "remote video decoder queue failed: ${t.message}")
                val surface = attachedSurface
                if (surface != null && surface.isValid && videoWidth > 0 && videoHeight > 0) {
                    try {
                        reconfigureCodecLocked(surface, videoWidth, videoHeight)
                    } catch (_: Throwable) {
                    }
                    onNeedKeyFrame()
                }
            }
        }
    }

    fun reset() {
        synchronized(codecLock) {
            lastKeyFrame = null
            videoWidth = 0
            videoHeight = 0
            firstFrameReported.set(false)
            decodedCount.set(0)
            fpsWindowStartMs.set(System.currentTimeMillis())
            releaseCodecLocked()
        }
    }

    fun release() {
        synchronized(codecLock) {
            released.set(true)
            attachedSurface = null
            lastKeyFrame = null
            firstFrameReported.set(false)
            releaseCodecLocked()
        }
    }

    private fun reconfigureCodecLocked(surface: Surface, width: Int, height: Int) {
        releaseCodecLocked()
        waitingForKeyFrame = true

        fun buildFormat(lowLatency: Boolean): MediaFormat {
            return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_MAX_WIDTH, maxOf(width, 720))
                setInteger(MediaFormat.KEY_MAX_HEIGHT, maxOf(height, 720))
                if (lowLatency) {
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    }
                }
            }
        }

        var startedCodec: MediaCodec? = null
        var lastError: Throwable? = null
        for (lowLatency in listOf(true, false)) {
            var candidate: MediaCodec? = null
            try {
                candidate = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                candidate.configure(buildFormat(lowLatency), surface, null, 0)
                candidate.start()
                startedCodec = candidate
                Log.i(
                    PackageNames.LOG_TAG,
                    "remote H.264 decoder started (name=${candidate.name}, ${width}x${height}, lowLatency=$lowLatency)",
                )
                break
            } catch (t: Throwable) {
                lastError = t
                try {
                    candidate?.release()
                } catch (_: Throwable) {
                }
            }
        }

        if (startedCodec == null) {
            val detail = lastError?.message ?: lastError?.javaClass?.simpleName ?: "unknown"
            Log.e(PackageNames.LOG_TAG, "failed configuring H.264 decoder: $detail")
            onDecoderError("手机端视频解码器初始化失败：$detail")
            return
        }

        codec = startedCodec
        val gen = ++codecGeneration
        startDrainThread(startedCodec, gen)
    }

    private fun startDrainThread(targetCodec: MediaCodec, generation: Int) {
        Thread({
            val info = MediaCodec.BufferInfo()
            while (!released.get() && codecGeneration == generation) {
                val outIndex = try {
                    targetCodec.dequeueOutputBuffer(info, DEQUEUE_OUTPUT_TIMEOUT_US)
                } catch (t: Throwable) {
                    if (!released.get() && codecGeneration == generation) {
                        Log.w(PackageNames.LOG_TAG, "remote decoder dequeue stopped: ${t.message}")
                    }
                    break
                }
                if (outIndex >= 0) {
                    val render = info.size > 0
                    try {
                        targetCodec.releaseOutputBuffer(outIndex, render)
                    } catch (_: Throwable) {
                    }
                    if (render) {
                        if (firstFrameReported.compareAndSet(false, true)) {
                            onFirstFrameDecoded()
                        }
                        val count = decodedCount.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val start = fpsWindowStartMs.get()
                        val elapsed = now - start
                        if (elapsed >= 1_000L && fpsWindowStartMs.compareAndSet(start, now)) {
                            val fps = ((count * 1_000L) / elapsed).toInt().coerceIn(0, 120)
                            decodedCount.set(0)
                            onDecodedFps(fps)
                        }
                    }
                }
            }
        }, "WearBridge-RcDecDrain-$generation").apply {
            isDaemon = true
            start()
        }
    }

    private fun releaseCodecLocked() {
        codecGeneration++
        val existing = codec
        codec = null
        if (existing != null) {
            try {
                existing.stop()
            } catch (_: Throwable) {
            }
            try {
                existing.release()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val DEQUEUE_INPUT_TIMEOUT_US = 10_000L
        private const val DEQUEUE_OUTPUT_TIMEOUT_US = 20_000L
    }
}
