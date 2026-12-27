package com.alfred.wearbridge.core.camera

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.zip.CRC32
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure-JVM implementation of Samsung Galaxy Watch Camera Controller's `LiteMirroringAgent`
 * Bluetooth RFCOMM live-preview wire protocol (`BtMirroringManagerImpl`), H.264 Annex-B
 * SPS/PPS keyframe assembler, and `1:1` camera viewfinder crop + touch-focus geometry.
 *
 * Intentionally avoids `android.*` dependencies so every binary packet invariant and coordinate
 * transformation is deterministically unit-testable on the JVM.
 */
object LiteMirroringProtocol {

    const val MEDIA_MAGIC: String = "VIDD"
    const val MEDIA_HEADER_BYTES: Int = 28
    const val CONTROL_HEADER_BYTES: Int = 8
    const val MAX_CONTROL_PAYLOAD_BYTES: Int = 64 * 1024

    /** Matches `MediaCodec.BUFFER_FLAG_KEY_FRAME` checked by watch `u4/b.java` (`flags == 1`). */
    const val FLAG_KEY_FRAME: Int = 1

    /** Matches `MediaCodec.BUFFER_FLAG_CODEC_CONFIG` (`2`). */
    const val FLAG_CODEC_CONFIG: Int = 2

    // ---- 4-byte ASCII control commands (`u4/a.java` & `g/h.java`) ----
    const val CMD_KEEP_ALIVE: String = "KPA_"
    const val CMD_KEEP_ALIVE_ACK: String = "KPAR"
    const val CMD_REQUEST_IDR: String = "IDR_"
    const val CMD_PAUSE: String = "PAUS"
    const val CMD_RESUME: String = "RESU"
    const val CMD_EOS: String = "EOS_"
    const val CMD_EOS_ACK: String = "EOSR"
    const val CMD_RECEIVER_REPORT: String = "RRP_"
    const val CMD_TOUCH_EVENT: String = "TEV_"

    private val MEDIA_MAGIC_BYTES: ByteArray = MEDIA_MAGIC.toByteArray(StandardCharsets.UTF_8)

    /** Decoded 28-byte Big-Endian `"VIDD"` media frame header. */
    data class MediaPacketHeader(
        val magic: String,
        val payloadSize: Int,
        val flags: Int,
        val ptsUs: Long,
        val seq: Int,
        val crc32: Int,
    )

    /** Decoded 8-byte Big-Endian control command packet (`cmd[4]` + `size: Int32` + `data`). */
    data class ControlPacket(
        val cmd: String,
        val data: ByteArray = ByteArray(0),
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ControlPacket) return false
            return cmd == other.cmd && data.contentEquals(other.data)
        }

        override fun hashCode(): Int = 31 * cmd.hashCode() + data.contentHashCode()
    }

    /** Computes standard IEEE 802.3 `CRC32` truncated to signed 32-bit `Int` as used by `u4/b.java`. */
    fun computeCrc32(
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
    ): Int {
        require(offset >= 0 && length >= 0 && offset + length <= payload.size) {
            "Invalid slice offset=$offset length=$length size=${payload.size}"
        }
        val crc = CRC32()
        crc.update(payload, offset, length)
        return crc.value.toInt()
    }

    /**
     * Computes relative presentation timestamp in microseconds for watch `MediaReceiver` (`u4/b.java`).
     *
     * Frame `seq == 0` **must** carry `ptsUs == 0L` so the watch receiver initializes its wall-clock
     * latency baseline (`if (pts == 0L) baseNano = System.nanoTime()`). Subsequent frames carry
     * monotonically positive elapsed microseconds (`>= 1L`) so frame 1 never resets the baseline.
     */
    fun computeRelativePtsUs(framePtsUs: Long, firstFramePtsUs: Long, seq: Int): Long {
        if (seq <= 0) return 0L
        return (framePtsUs - firstFramePtsUs).coerceAtLeast(1L)
    }

    /**
     * Encodes an H.264 Annex-B access unit into a `"VIDD"` media packet:
     * `[0..3] "VIDD" | [4..7] size | [8..11] flags | [12..19] ptsUs | [20..23] seq | [24..27] crc32 | payload`.
     */
    fun encodeMediaPacket(
        payload: ByteArray,
        flags: Int,
        ptsUs: Long,
        seq: Int,
    ): ByteArray {
        val crc = computeCrc32(payload)
        val out = ByteArray(MEDIA_HEADER_BYTES + payload.size)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(MEDIA_MAGIC_BYTES)
        buf.putInt(payload.size)
        buf.putInt(flags)
        buf.putLong(ptsUs)
        buf.putInt(seq)
        buf.putInt(crc)
        buf.put(payload)
        return out
    }

    /** Decodes a 28-byte `"VIDD"` media packet header from [bytes] starting at [offset]. */
    fun decodeMediaHeader(bytes: ByteArray, offset: Int = 0): MediaPacketHeader? {
        if (offset < 0 || bytes.size - offset < MEDIA_HEADER_BYTES) return null
        val magic = String(bytes, offset, 4, StandardCharsets.UTF_8)
        val buf = ByteBuffer.wrap(bytes, offset + 4, MEDIA_HEADER_BYTES - 4).order(ByteOrder.BIG_ENDIAN)
        return MediaPacketHeader(
            magic = magic,
            payloadSize = buf.int,
            flags = buf.int,
            ptsUs = buf.long,
            seq = buf.int,
            crc32 = buf.int,
        )
    }

    /** Encodes a `LiteMirroringAgent` control command (`cmd[4]` + `size: Int32` + `data`). */
    fun encodeControlPacket(cmd: String, data: ByteArray = ByteArray(0)): ByteArray {
        val cmdBytes = cmd.toByteArray(StandardCharsets.UTF_8)
        require(cmdBytes.size == 4) { "Control command must be exactly 4 UTF-8 bytes: '$cmd'" }
        val out = ByteArray(CONTROL_HEADER_BYTES + data.size)
        val buf = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN)
        buf.put(cmdBytes)
        buf.putInt(data.size)
        if (data.isNotEmpty()) {
            buf.put(data)
        }
        return out
    }

    /**
     * Stateful chunked stream parser for the Bluetooth RFCOMM control socket (`u4/a.java`).
     * Handles arbitrary RFCOMM packet fragmentation and coalesced bursts cleanly.
     */
    class ControlStreamParser {
        private val buffer = ByteArrayOutputStream(256)

        fun reset() {
            buffer.reset()
        }

        fun feed(
            chunk: ByteArray,
            offset: Int = 0,
            length: Int = chunk.size - offset,
        ): List<ControlPacket> {
            require(offset >= 0 && length >= 0 && offset + length <= chunk.size) {
                "Invalid chunk slice offset=$offset length=$length size=${chunk.size}"
            }
            if (length == 0) return emptyList()
            buffer.write(chunk, offset, length)
            if (buffer.size() < CONTROL_HEADER_BYTES) return emptyList()

            val snap = buffer.toByteArray()
            val results = ArrayList<ControlPacket>(2)
            var cursor = 0

            while (snap.size - cursor >= CONTROL_HEADER_BYTES) {
                val cmd = String(snap, cursor, 4, StandardCharsets.UTF_8)
                val payloadSize = ByteBuffer.wrap(snap, cursor + 4, 4)
                    .order(ByteOrder.BIG_ENDIAN)
                    .int
                if (payloadSize < 0 || payloadSize > MAX_CONTROL_PAYLOAD_BYTES) {
                    buffer.reset()
                    throw IllegalArgumentException(
                        "Malformed control packet '$cmd' with size=$payloadSize",
                    )
                }
                val frameBytes = CONTROL_HEADER_BYTES + payloadSize
                if (snap.size - cursor < frameBytes) {
                    break
                }
                val payload = if (payloadSize == 0) {
                    ByteArray(0)
                } else {
                    snap.copyOfRange(cursor + CONTROL_HEADER_BYTES, cursor + frameBytes)
                }
                results.add(ControlPacket(cmd = cmd, data = payload))
                cursor += frameBytes
            }

            if (cursor > 0) {
                buffer.reset()
                val remaining = snap.size - cursor
                if (remaining > 0) {
                    buffer.write(snap, cursor, remaining)
                }
            }
            return results
        }
    }

    /**
     * Caches H.264 SPS/PPS codec-config NAL units and guarantees every emitted IDR keyframe
     * carries in-band Annex-B SPS+PPS and wire `flags = 1` (`FLAG_KEY_FRAME`), as required by
     * watch `ScreenDecoder` (`v4/a.java`, which starts `video/avc` without out-of-band `csd-0`).
     */
    class H264AnnexBAssembler {
        data class AssembledAccessUnit(
            val bytes: ByteArray,
            val isKeyFrame: Boolean,
        ) {
            val wireFlags: Int
                get() = if (isKeyFrame) FLAG_KEY_FRAME else 0
        }

        @Volatile
        private var cachedSps: ByteArray? = null

        @Volatile
        private var cachedPps: ByteArray? = null

        @Volatile
        private var cachedCodecConfig: ByteArray? = null

        fun hasCodecConfig(): Boolean =
            cachedCodecConfig?.isNotEmpty() == true ||
                (cachedSps?.isNotEmpty() == true && cachedPps?.isNotEmpty() == true)

        /** Populates SPS/PPS cache from `MediaCodec.outputFormat` (`csd-0` and `csd-1`). */
        fun setCodecConfigFromCsd(csd0: ByteArray?, csd1: ByteArray?) {
            val sps = csd0?.takeIf { it.isNotEmpty() }?.let(::ensureAnnexBStartCode)
            val pps = csd1?.takeIf { it.isNotEmpty() }?.let(::ensureAnnexBStartCode)
            if (sps == null && pps == null) return
            if (sps != null) updateCachedCodecConfig(sps)
            if (pps != null) updateCachedCodecConfig(pps)
        }

        /**
         * Processes a raw output buffer dequeued from `MediaCodec`.
         *
         * Standalone `BUFFER_FLAG_CODEC_CONFIG` buffers are cached (merging separate SPS and PPS
         * buffers when emitted individually by hardware encoders) and withheld (`null`) so the
         * first transmitted packet (`seq = 0, pts = 0`) is always a complete SPS+PPS+IDR frame.
         */
        fun onEncodedBuffer(data: ByteArray, bufferFlags: Int): AssembledAccessUnit? {
            if (data.isEmpty()) return null
            val annexB = ensureAnnexBStartCode(data)

            if ((bufferFlags and FLAG_CODEC_CONFIG) != 0) {
                updateCachedCodecConfig(annexB)
                return null
            }

            val isKey = (bufferFlags and FLAG_KEY_FRAME) != 0 || containsNalType(annexB, NAL_TYPE_IDR)
            if (!isKey) {
                return AssembledAccessUnit(bytes = annexB, isKeyFrame = false)
            }

            val cfg = cachedCodecConfig
            val hasInlineSpsAndPps =
                containsNalType(annexB, NAL_TYPE_SPS) && containsNalType(annexB, NAL_TYPE_PPS)
            val assembled = if (cfg != null && cfg.isNotEmpty() && !hasInlineSpsAndPps) {
                ByteArray(cfg.size + annexB.size).also { dest ->
                    System.arraycopy(cfg, 0, dest, 0, cfg.size)
                    System.arraycopy(annexB, 0, dest, cfg.size, annexB.size)
                }
            } else {
                annexB
            }
            return AssembledAccessUnit(bytes = assembled, isKeyFrame = true)
        }

        private fun updateCachedCodecConfig(annexB: ByteArray) {
            val nalUnits = splitAnnexBNalUnits(annexB)
            var updatedParts = false
            for (unit in nalUnits) {
                val nalType = nalUnitType(unit)
                when (nalType) {
                    NAL_TYPE_SPS -> {
                        cachedSps = unit.copyOf()
                        updatedParts = true
                    }
                    NAL_TYPE_PPS -> {
                        cachedPps = unit.copyOf()
                        updatedParts = true
                    }
                }
            }
            if (updatedParts) {
                val sps = cachedSps
                val pps = cachedPps
                val out = ByteArrayOutputStream((sps?.size ?: 0) + (pps?.size ?: 0))
                if (sps != null) out.write(sps)
                if (pps != null) out.write(pps)
                val merged = out.toByteArray()
                if (merged.isNotEmpty()) {
                    cachedCodecConfig = merged
                }
            } else if (annexB.isNotEmpty()) {
                cachedCodecConfig = annexB.copyOf()
            }
        }

        companion object {
            private const val NAL_TYPE_IDR = 5
            private const val NAL_TYPE_SPS = 7
            private const val NAL_TYPE_PPS = 8

            internal fun splitAnnexBNalUnits(data: ByteArray): List<ByteArray> {
                val starts = ArrayList<Int>(4)
                var i = 0
                while (i + 2 < data.size) {
                    val prefixLen = hasAnnexBStartCodeAt(data, i)
                    if (prefixLen > 0) {
                        starts.add(i)
                        i += prefixLen
                    } else {
                        i++
                    }
                }
                if (starts.isEmpty()) return emptyList()
                val units = ArrayList<ByteArray>(starts.size)
                for (idx in starts.indices) {
                    val start = starts[idx]
                    val end = if (idx + 1 < starts.size) starts[idx + 1] else data.size
                    if (end > start) {
                        units.add(data.copyOfRange(start, end))
                    }
                }
                return units
            }

            private fun nalUnitType(unit: ByteArray): Int {
                val prefixLen = hasAnnexBStartCodeAt(unit, 0)
                if (prefixLen <= 0 || prefixLen >= unit.size) return -1
                return unit[prefixLen].toInt() and 0x1F
            }

            internal fun hasAnnexBStartCodeAt(data: ByteArray, index: Int): Int {
                if (index + 3 < data.size &&
                    data[index].toInt() == 0 &&
                    data[index + 1].toInt() == 0 &&
                    data[index + 2].toInt() == 0 &&
                    data[index + 3].toInt() == 1
                ) {
                    return 4
                }
                if (index + 2 < data.size &&
                    data[index].toInt() == 0 &&
                    data[index + 1].toInt() == 0 &&
                    data[index + 2].toInt() == 1
                ) {
                    return 3
                }
                return 0
            }

            internal fun containsNalType(data: ByteArray, targetNalType: Int): Boolean {
                var i = 0
                while (i + 3 < data.size) {
                    val prefixLen = hasAnnexBStartCodeAt(data, i)
                    if (prefixLen > 0) {
                        val nalHeaderIdx = i + prefixLen
                        if (nalHeaderIdx < data.size) {
                            val nalType = data[nalHeaderIdx].toInt() and 0x1F
                            if (nalType == targetNalType) return true
                        }
                        i = nalHeaderIdx + 1
                    } else {
                        i++
                    }
                }
                return false
            }

            private fun ensureAnnexBStartCode(data: ByteArray): ByteArray {
                if (hasAnnexBStartCodeAt(data, 0) > 0) return data
                return ByteArray(4 + data.size).also { out ->
                    out[3] = 1
                    System.arraycopy(data, 0, out, 4, data.size)
                }
            }
        }
    }

    /**
     * Pure geometry policy that crops the phone's camera viewfinder into a clean `1:1` square
     * filling the round watch face (hiding status bars, mode carousels, and shutter chrome)
     * and maps watch `set-touch-focus` taps back to the exact phone screen pixel.
     */
    object ViewfinderCropPolicy {
        /**
         * Vertical center of Xiaomi Camera's portrait 4:3/1:1 viewfinder region as a fraction
         * from the top of the phone display (`0.0` = top edge, `1.0` = bottom edge).
         */
        const val DEFAULT_PORTRAIT_CENTER_FROM_TOP: Float = 0.475f

        data class Dimensions(
            val width: Int,
            val height: Int,
        )

        /**
         * Pre-`SurfaceTexture.getTransformMatrix` texture coordinates (`u` left->right `[0..1]`,
         * `v` bottom->top `[0..1]`, because Android `stMatrix` flips `v` vertically).
         */
        data class CropUv(
            val uMin: Float,
            val uMax: Float,
            val vMin: Float,
            val vMax: Float,
        )

        data class NormalizedRect(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
        )

        data class DisplayPoint(
            val xPx: Int,
            val yPx: Int,
        )

        /**
         * Scales the mirrored `VirtualDisplay` so its shorter edge equals [targetShortEdge]
         * (`640px`), keeping both dimensions positive even numbers for GPU/codec alignment.
         */
        fun computeVirtualDisplaySize(
            displayWidth: Int,
            displayHeight: Int,
            targetShortEdge: Int = MediaBridgeContract.PREVIEW_STREAM_WIDTH,
        ): Dimensions {
            require(displayWidth > 0 && displayHeight > 0) {
                "Display dimensions must be positive: ${displayWidth}x${displayHeight}"
            }
            require(targetShortEdge >= 2) { "targetShortEdge must be >= 2: $targetShortEdge" }
            val shortEdge = min(displayWidth, displayHeight).toDouble()
            val scale = targetShortEdge.toDouble() / shortEdge
            val rawW = (displayWidth * scale).roundToInt().coerceAtLeast(2)
            val rawH = (displayHeight * scale).roundToInt().coerceAtLeast(2)
            return Dimensions(
                width = roundToEven(rawW),
                height = roundToEven(rawH),
            )
        }

        /**
         * Computes normalized top-left-origin (`[0..1]`) square crop bounds on the phone display.
         */
        fun computeSquareCropRect(
            displayWidth: Int,
            displayHeight: Int,
            portraitCenterFromTop: Float = DEFAULT_PORTRAIT_CENTER_FROM_TOP,
        ): NormalizedRect {
            require(displayWidth > 0 && displayHeight > 0) {
                "Display dimensions must be positive: ${displayWidth}x${displayHeight}"
            }
            return if (displayHeight >= displayWidth) {
                val spanY = (displayWidth.toFloat() / displayHeight.toFloat()).coerceIn(0.01f, 1f)
                val centerY = portraitCenterFromTop.coerceIn(0f, 1f)
                val top = (centerY - spanY * 0.5f).coerceIn(0f, 1f - spanY)
                NormalizedRect(
                    left = 0f,
                    top = top,
                    right = 1f,
                    bottom = (top + spanY).coerceAtMost(1f),
                )
            } else {
                val spanX = (displayHeight.toFloat() / displayWidth.toFloat()).coerceIn(0.01f, 1f)
                val left = (0.5f - spanX * 0.5f).coerceIn(0f, 1f - spanX)
                NormalizedRect(
                    left = left,
                    top = 0f,
                    right = (left + spanX).coerceAtMost(1f),
                    bottom = 1f,
                )
            }
        }

        /**
         * Converts [computeSquareCropRect] into OpenGL `(s, t)` quad coordinates prior to
         * multiplying by `SurfaceTexture.getTransformMatrix` (`v = 1 - yFromTop`).
         */
        fun computeSquareCropUv(
            displayWidth: Int,
            displayHeight: Int,
            portraitCenterFromTop: Float = DEFAULT_PORTRAIT_CENTER_FROM_TOP,
        ): CropUv {
            val rect = computeSquareCropRect(displayWidth, displayHeight, portraitCenterFromTop)
            return CropUv(
                uMin = rect.left,
                uMax = rect.right,
                vMin = (1f - rect.bottom).coerceIn(0f, 1f),
                vMax = (1f - rect.top).coerceIn(0f, 1f),
            )
        }

        /**
         * Maps watch `RequestTouchFocus` coordinates (`[0..previewWidth] x [0..previewHeight]`)
         * onto the corresponding pixel inside the cropped viewfinder square on the phone display.
         */
        fun mapWatchTouchToDisplayPx(
            touchX: Double,
            touchY: Double,
            previewWidth: Int = MediaBridgeContract.PREVIEW_STREAM_WIDTH,
            previewHeight: Int = MediaBridgeContract.PREVIEW_STREAM_HEIGHT,
            displayWidth: Int,
            displayHeight: Int,
            portraitCenterFromTop: Float = DEFAULT_PORTRAIT_CENTER_FROM_TOP,
        ): DisplayPoint {
            require(previewWidth > 0 && previewHeight > 0) {
                "Preview dimensions must be positive: ${previewWidth}x${previewHeight}"
            }
            val rect = computeSquareCropRect(displayWidth, displayHeight, portraitCenterFromTop)
            val normX = (touchX / previewWidth.toDouble()).coerceIn(0.0, 1.0)
            val normY = (touchY / previewHeight.toDouble()).coerceIn(0.0, 1.0)
            val displayFracX = rect.left + normX * (rect.right - rect.left)
            val displayFracY = rect.top + normY * (rect.bottom - rect.top)
            val xPx = (displayFracX * displayWidth.toDouble())
                .roundToInt()
                .coerceIn(0, displayWidth - 1)
            val yPx = (displayFracY * displayHeight.toDouble())
                .roundToInt()
                .coerceIn(0, displayHeight - 1)
            return DisplayPoint(xPx = xPx, yPx = yPx)
        }

        private fun roundToEven(value: Int): Int {
            if (value <= 2) return 2
            return if (value and 1 == 0) value else value + 1
        }
    }
}
