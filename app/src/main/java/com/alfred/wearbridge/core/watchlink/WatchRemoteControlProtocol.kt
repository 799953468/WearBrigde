package com.alfred.wearbridge.core.watchlink

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-JVM wire protocol (`WBRC1`) for WatchLink v2 live watch screen mirroring and remote input
 * control over a single full-duplex direct socket (`LAN TCP` Tier 1 or `Bluetooth RFCOMM` Tier 2).
 *
 * Wire lifecycle:
 * 1. Phone sends signed `remote_offer` over Wear OS Data Layer containing candidate LAN IPs, TCP
 *    port, BT RFCOMM flag/MAC, requested stream parameters, and per-session HMAC token.
 * 2. Watch connects to Phone (LAN TCP first, then BT RFCOMM) and sends:
 *      `WBRC1 <sessionId> <token> <transport>\n`
 * 3. Phone verifies `<sessionId>` and `<token>` in constant time and replies:
 *      `OK\n` (or `ERR <reason>\n`)
 * 4. Both sides exchange 12-byte big-endian framed packets (`WBRC` magic + type + flags + seq + len):
 *    - Watch -> Phone: `META`, `VIDEO_FRAME` (H.264 Annex-B), `STAT`, `PONG`, `ERROR`, `STOP`
 *    - Phone -> Watch: `TOUCH`, `KEY`, `ROTARY`, `TEXT`, `CONFIG`, `REQUEST_IDR`, `WAKE`, `PING`, `STOP`
 *
 * Keep constants and binary layouts strictly synchronized with `com.alfred.dirtyfragcheck.WatchRemoteControlProtocol`.
 */
object WatchRemoteControlProtocol {
    const val PROTO_VERSION = 1
    const val MAGIC_LINE = "WBRC1"
    const val FRAME_MAGIC_INT = 0x57425243 // "WBRC"
    const val FRAME_HEADER_BYTES = 12
    const val MAX_HEADER_LINE_BYTES = 512
    const val MAX_PACKET_PAYLOAD_BYTES = 2 * 1024 * 1024
    const val MAX_TEXT_BYTES = 4_096

    const val RFCOMM_SERVICE_NAME = "WearBridgeWatchLinkRemote"
    val RFCOMM_UUID: UUID = UUID.fromString("9a4d3c21-6b5f-4e0d-8c3b-8f7a2e3d4c5b")

    const val TRANSPORT_LAN_TCP = "lan_tcp"
    const val TRANSPORT_BT_RFCOMM = "bt_rfcomm"
    const val TRANSPORT_NONE = "none"

    const val ACK_STATUS_CONNECTING = "connecting"
    const val ACK_STATUS_REJECTED = "rejected"
    const val ACK_STATUS_FAILED = "failed"

    // ---- Watch -> Phone packet types ----
    const val TYPE_META = 0x01
    const val TYPE_VIDEO_FRAME = 0x02
    const val TYPE_STAT = 0x03
    const val TYPE_PONG = 0x04
    const val TYPE_ERROR = 0x05

    // ---- Shared lifecycle packet type ----
    const val TYPE_STOP = 0x0F

    // ---- Phone -> Watch packet types ----
    const val TYPE_TOUCH = 0x10
    const val TYPE_KEY = 0x11
    const val TYPE_ROTARY = 0x12
    const val TYPE_TEXT = 0x13
    const val TYPE_CONFIG = 0x14
    const val TYPE_REQUEST_IDR = 0x15
    const val TYPE_WAKE = 0x16
    const val TYPE_PING = 0x17

    // ---- Video frame flags ----
    const val VIDEO_FLAG_KEY_FRAME = 0x01
    const val VIDEO_FLAG_CODEC_CONFIG = 0x02

    // ---- Touch action constants (matching Android MotionEvent masked actions) ----
    const val TOUCH_ACTION_DOWN = 0
    const val TOUCH_ACTION_UP = 1
    const val TOUCH_ACTION_MOVE = 2
    const val TOUCH_ACTION_CANCEL = 3
    const val TOUCH_ACTION_POINTER_DOWN = 5
    const val TOUCH_ACTION_POINTER_UP = 6

    // ---- Key action constants ----
    const val KEY_ACTION_DOWN = 0
    const val KEY_ACTION_UP = 1
    const val KEY_ACTION_CLICK = 2
    const val KEY_ACTION_LONG_PRESS = 3

    // ---- Text flags ----
    const val TEXT_FLAG_SUBMIT_ENTER = 0x01
    const val TEXT_FLAG_CLIPBOARD_ONLY = 0x02

    // ---- Common Android keycodes ----
    const val KEYCODE_HOME = 3
    const val KEYCODE_BACK = 4
    const val KEYCODE_VOLUME_UP = 24
    const val KEYCODE_VOLUME_DOWN = 25
    const val KEYCODE_POWER = 26
    const val KEYCODE_ENTER = 66
    const val KEYCODE_DEL = 67
    const val KEYCODE_MEDIA_PLAY_PAUSE = 85
    const val KEYCODE_APP_SWITCH = 187
    const val KEYCODE_SLEEP = 223
    const val KEYCODE_WAKEUP = 224
    const val KEYCODE_STEM_PRIMARY = 264
    const val KEYCODE_STEM_1 = 265

    private val SAFE_ID_REGEX = Regex("^[A-Za-z0-9_-]{8,64}$")

    enum class QualityPreset(
        val id: String,
        val label: String,
        val maxSize: Int,
        val fps: Int,
        val bitrateBps: Int,
    ) {
        SMOOTH(
            id = "smooth",
            label = "流畅",
            maxSize = 320,
            fps = 15,
            bitrateBps = 500_000,
        ),
        BALANCED(
            id = "balanced",
            label = "均衡",
            maxSize = 384,
            fps = 24,
            bitrateBps = 1_100_000,
        ),
        HIGH(
            id = "high",
            label = "原画",
            maxSize = 480,
            fps = 30,
            bitrateBps = 2_000_000,
        ),
        ;

        companion object {
            fun fromId(value: String?): QualityPreset {
                return entries.firstOrNull { it.id.equals(value, ignoreCase = true) } ?: BALANCED
            }
        }
    }

    data class StreamConfig(
        val maxSize: Int,
        val fps: Int,
        val bitrateBps: Int,
    )

    data class ClientHello(
        val sessionId: String,
        val token: String,
        val transport: String,
    )

    data class Frame(
        val type: Int,
        val flags: Int,
        val seq: Int,
        val payload: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) {
                return true
            }
            if (other !is Frame) {
                return false
            }
            return type == other.type &&
                flags == other.flags &&
                seq == other.seq &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = type
            result = 31 * result + flags
            result = 31 * result + seq
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    data class MetaPacket(
        val displayWidth: Int,
        val displayHeight: Int,
        val videoWidth: Int,
        val videoHeight: Int,
        val rotation: Int,
        val isRound: Boolean,
        val screenAwake: Boolean,
        val fps: Int,
        val bitrateKbps: Int,
    )

    data class VideoFramePacket(
        val ptsUs: Long,
        val flags: Int,
        val seq: Int,
        val data: ByteArray,
    ) {
        val isKeyFrame: Boolean
            get() {
                return (flags and VIDEO_FLAG_KEY_FRAME) != 0
            }

        val isCodecConfig: Boolean
            get() {
                return (flags and VIDEO_FLAG_CODEC_CONFIG) != 0
            }

        override fun equals(other: Any?): Boolean {
            if (this === other) {
                return true
            }
            if (other !is VideoFramePacket) {
                return false
            }
            return ptsUs == other.ptsUs &&
                flags == other.flags &&
                seq == other.seq &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = ptsUs.hashCode()
            result = 31 * result + flags
            result = 31 * result + seq
            result = 31 * result + data.contentHashCode()
            return result
        }
    }

    data class StatPacket(
        val screenAwake: Boolean,
        val encodedFps: Int,
        val droppedFrames: Int,
        val uptimeMs: Long,
    )

    data class TouchPacket(
        val action: Int,
        val pointerId: Int,
        val xNorm: Int,
        val yNorm: Int,
        val actionIndex: Int = 0,
    )

    data class KeyPacket(
        val keyCode: Int,
        val keyAction: Int,
        val metaState: Int = 0,
    )

    data class TextPacket(
        val text: String,
        val flags: Int,
    ) {
        val submitEnter: Boolean
            get() {
                return (flags and TEXT_FLAG_SUBMIT_ENTER) != 0
            }

        val clipboardOnly: Boolean
            get() {
                return (flags and TEXT_FLAG_CLIPBOARD_ONLY) != 0
            }
    }

    data class EncodedSize(
        val width: Int,
        val height: Int,
    )

    fun isSafeSessionId(id: String): Boolean {
        return SAFE_ID_REGEX.matches(id)
    }

    fun transportDisplayName(transport: String): String {
        return when (transport) {
            TRANSPORT_LAN_TCP -> "局域网直连"
            TRANSPORT_BT_RFCOMM -> "蓝牙直连"
            else -> "直连通道"
        }
    }

    fun clampConfigForTransport(config: StreamConfig, transport: String): StreamConfig {
        val baseMax = config.maxSize.coerceIn(160, 720)
        val baseFps = config.fps.coerceIn(5, 30)
        val baseBitrate = config.bitrateBps.coerceIn(200_000, 4_000_000)
        if (transport == TRANSPORT_BT_RFCOMM) {
            return StreamConfig(
                maxSize = baseMax.coerceAtMost(368),
                fps = baseFps.coerceAtMost(15),
                bitrateBps = baseBitrate.coerceAtMost(650_000),
            )
        }
        return StreamConfig(
            maxSize = baseMax,
            fps = baseFps,
            bitrateBps = baseBitrate,
        )
    }

    /**
     * Scales physical display dimensions so `max(w, h) <= maxSize`, aligning both width and height
     * to multiples of 16 (`>= 160`) for broad hardware H.264 encoder compatibility.
     */
    fun computeEncodedSize(displayWidth: Int, displayHeight: Int, maxSize: Int): EncodedSize {
        val safeW = displayWidth.coerceAtLeast(160)
        val safeH = displayHeight.coerceAtLeast(160)
        val clampedMax = maxSize.coerceIn(160, 720)
        val longEdge = max(safeW, safeH)
        val scale = if (longEdge > clampedMax) {
            clampedMax.toDouble() / longEdge.toDouble()
        } else {
            1.0
        }
        val targetW = alignTo16((safeW * scale).roundToInt()).coerceAtLeast(160)
        val targetH = alignTo16((safeH * scale).roundToInt()).coerceAtLeast(160)
        return EncodedSize(width = targetW, height = targetH)
    }

    fun encodeNormalizedCoord(fraction: Float): Int {
        if (!fraction.isFinite()) {
            return 0
        }
        return (fraction.coerceIn(0f, 1f) * 65_535f).roundToInt().coerceIn(0, 65_535)
    }

    fun decodeNormalizedCoord(norm: Int, displayExtent: Int): Float {
        if (displayExtent <= 1) {
            return 0f
        }
        val clamped = norm.coerceIn(0, 65_535)
        return (clamped.toFloat() / 65_535f) * (displayExtent - 1).toFloat()
    }

    fun formatClientHello(sessionId: String, token: String, transport: String): String {
        val safeTransport = when (transport) {
            TRANSPORT_LAN_TCP, TRANSPORT_BT_RFCOMM -> transport
            else -> TRANSPORT_LAN_TCP
        }
        return "$MAGIC_LINE $sessionId ${token.lowercase(Locale.ROOT)} $safeTransport\n"
    }

    fun parseClientHello(line: String): ClientHello? {
        val parts = line.trim().split(' ')
        if (parts.size != 4 || parts[0] != MAGIC_LINE) {
            return null
        }
        val sessionId = parts[1].trim()
        val token = parts[2].trim().lowercase(Locale.ROOT)
        val transport = parts[3].trim()
        if (!isSafeSessionId(sessionId) || token.length < 32) {
            return null
        }
        if (transport != TRANSPORT_LAN_TCP && transport != TRANSPORT_BT_RFCOMM) {
            return null
        }
        return ClientHello(
            sessionId = sessionId,
            token = token,
            transport = transport,
        )
    }

    fun formatServerOk(): String {
        return "OK\n"
    }

    fun formatError(reason: String): String {
        val sanitized = reason.replace('\r', ' ').replace('\n', ' ').trim().take(160)
        return "ERR ${sanitized.ifEmpty { "ERROR" }}\n"
    }

    @Throws(IOException::class)
    fun readLineBounded(input: InputStream, maxBytes: Int = MAX_HEADER_LINE_BYTES): String {
        val buf = ByteArray(maxBytes)
        var count = 0
        while (true) {
            val b = input.read()
            if (b < 0) {
                if (count == 0) {
                    throw EOFException("Unexpected EOF while reading handshake line")
                }
                break
            }
            if (b == '\n'.code) {
                break
            }
            if (b == '\r'.code) {
                continue
            }
            if (count >= maxBytes) {
                throw IOException("Handshake line exceeds $maxBytes bytes")
            }
            buf[count++] = b.toByte()
        }
        return String(buf, 0, count, StandardCharsets.UTF_8)
    }

    @Throws(IOException::class)
    fun writeFrame(
        output: OutputStream,
        type: Int,
        flags: Int = 0,
        seq: Int = 0,
        payload: ByteArray = ByteArray(0),
        flush: Boolean = true,
    ) {
        if (payload.size > MAX_PACKET_PAYLOAD_BYTES) {
            throw IOException("Packet payload exceeds limit: ${payload.size}")
        }
        val header = ByteArray(FRAME_HEADER_BYTES)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(FRAME_MAGIC_INT)
        buf.put((type and 0xFF).toByte())
        buf.put((flags and 0xFF).toByte())
        buf.putShort((seq and 0xFFFF).toShort())
        buf.putInt(payload.size)
        output.write(header)
        if (payload.isNotEmpty()) {
            output.write(payload)
        }
        if (flush) {
            output.flush()
        }
    }

    /**
     * Reads one framed binary packet from [input].
     * Returns `null` on clean EOF before the first header byte; throws [IOException] on corrupt
     * framing or mid-packet truncation.
     */
    @Throws(IOException::class)
    fun readFrame(input: InputStream): Frame? {
        val header = ByteArray(FRAME_HEADER_BYTES)
        val first = input.read()
        if (first < 0) {
            return null
        }
        header[0] = first.toByte()
        readFully(input, header, 1, FRAME_HEADER_BYTES - 1)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
        val magic = buf.int
        if (magic != FRAME_MAGIC_INT) {
            throw IOException("Invalid WBRC frame magic: 0x${Integer.toHexString(magic)}")
        }
        val type = buf.get().toInt() and 0xFF
        val flags = buf.get().toInt() and 0xFF
        val seq = buf.short.toInt() and 0xFFFF
        val payloadLen = buf.int
        if (payloadLen < 0 || payloadLen > MAX_PACKET_PAYLOAD_BYTES) {
            throw IOException("Invalid WBRC payload length: $payloadLen")
        }
        val payload = if (payloadLen == 0) {
            ByteArray(0)
        } else {
            ByteArray(payloadLen).also { dest ->
                readFully(input, dest, 0, payloadLen)
            }
        }
        return Frame(type = type, flags = flags, seq = seq, payload = payload)
    }

    // ---- Payload encoders / decoders ----

    fun encodeMeta(meta: MetaPacket): ByteArray {
        return ByteBuffer.allocate(28).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(meta.displayWidth)
            putInt(meta.displayHeight)
            putInt(meta.videoWidth)
            putInt(meta.videoHeight)
            put((meta.rotation and 0xFF).toByte())
            put(if (meta.isRound) 1.toByte() else 0.toByte())
            put(if (meta.screenAwake) 1.toByte() else 0.toByte())
            put((meta.fps and 0xFF).toByte())
            putInt(meta.bitrateKbps)
            putInt(0)
        }.array()
    }

    fun decodeMeta(payload: ByteArray): MetaPacket? {
        if (payload.size < 28) {
            return null
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return MetaPacket(
            displayWidth = buf.int,
            displayHeight = buf.int,
            videoWidth = buf.int,
            videoHeight = buf.int,
            rotation = buf.get().toInt() and 0xFF,
            isRound = buf.get().toInt() != 0,
            screenAwake = buf.get().toInt() != 0,
            fps = buf.get().toInt() and 0xFF,
            bitrateKbps = buf.int,
        )
    }

    fun encodeVideoPayload(ptsUs: Long, annexB: ByteArray): ByteArray {
        val out = ByteArray(8 + annexB.size)
        ByteBuffer.wrap(out, 0, 8).order(ByteOrder.BIG_ENDIAN).putLong(ptsUs)
        System.arraycopy(annexB, 0, out, 8, annexB.size)
        return out
    }

    fun decodeVideoFrame(frame: Frame): VideoFramePacket? {
        if (frame.type != TYPE_VIDEO_FRAME || frame.payload.size < 8) {
            return null
        }
        val ptsUs = ByteBuffer.wrap(frame.payload, 0, 8).order(ByteOrder.BIG_ENDIAN).long
        val data = frame.payload.copyOfRange(8, frame.payload.size)
        return VideoFramePacket(
            ptsUs = ptsUs,
            flags = frame.flags,
            seq = frame.seq,
            data = data,
        )
    }

    fun encodeStat(stat: StatPacket): ByteArray {
        return ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).apply {
            put(if (stat.screenAwake) 1.toByte() else 0.toByte())
            put((stat.encodedFps and 0xFF).toByte())
            putShort((stat.droppedFrames and 0xFFFF).toShort())
            putLong(stat.uptimeMs)
        }.array()
    }

    fun decodeStat(payload: ByteArray): StatPacket? {
        if (payload.size < 12) {
            return null
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return StatPacket(
            screenAwake = buf.get().toInt() != 0,
            encodedFps = buf.get().toInt() and 0xFF,
            droppedFrames = buf.short.toInt() and 0xFFFF,
            uptimeMs = buf.long,
        )
    }

    fun encodeTimestamp(tsMs: Long): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(tsMs).array()
    }

    fun decodeTimestamp(payload: ByteArray): Long? {
        if (payload.size < 8) {
            return null
        }
        return ByteBuffer.wrap(payload, 0, 8).order(ByteOrder.BIG_ENDIAN).long
    }

    fun encodeTouch(touch: TouchPacket): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            put((touch.action and 0xFF).toByte())
            put((touch.pointerId and 0xFF).toByte())
            putShort((touch.xNorm and 0xFFFF).toShort())
            putShort((touch.yNorm and 0xFFFF).toShort())
            put((touch.actionIndex and 0xFF).toByte())
            put(0.toByte())
        }.array()
    }

    fun decodeTouch(payload: ByteArray): TouchPacket? {
        if (payload.size < 8) {
            return null
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return TouchPacket(
            action = buf.get().toInt() and 0xFF,
            pointerId = buf.get().toInt() and 0xFF,
            xNorm = buf.short.toInt() and 0xFFFF,
            yNorm = buf.short.toInt() and 0xFFFF,
            actionIndex = buf.get().toInt() and 0xFF,
        )
    }

    fun encodeKey(key: KeyPacket): ByteArray {
        return ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(key.keyCode)
            put((key.keyAction and 0xFF).toByte())
            put((key.metaState and 0xFF).toByte())
        }.array()
    }

    fun decodeKey(payload: ByteArray): KeyPacket? {
        if (payload.size < 6) {
            return null
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        return KeyPacket(
            keyCode = buf.int,
            keyAction = buf.get().toInt() and 0xFF,
            metaState = buf.get().toInt() and 0xFF,
        )
    }

    fun encodeRotary(scrollDelta: Float): ByteArray {
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(scrollDelta).array()
    }

    fun decodeRotary(payload: ByteArray): Float? {
        if (payload.size < 4) {
            return null
        }
        val value = ByteBuffer.wrap(payload, 0, 4).order(ByteOrder.BIG_ENDIAN).float
        return if (value.isFinite()) value else null
    }

    fun encodeText(text: String, flags: Int = 0): ByteArray {
        val rawBytes = text.toByteArray(StandardCharsets.UTF_8)
        val clipped = if (rawBytes.size <= MAX_TEXT_BYTES) {
            rawBytes
        } else {
            truncateUtf8Bytes(text, MAX_TEXT_BYTES)
        }
        val out = ByteArray(1 + clipped.size)
        out[0] = (flags and 0xFF).toByte()
        System.arraycopy(clipped, 0, out, 1, clipped.size)
        return out
    }

    fun decodeText(payload: ByteArray): TextPacket? {
        if (payload.isEmpty()) {
            return null
        }
        val flags = payload[0].toInt() and 0xFF
        val text = if (payload.size == 1) {
            ""
        } else {
            String(payload, 1, payload.size - 1, StandardCharsets.UTF_8)
        }
        return TextPacket(text = text, flags = flags)
    }

    fun encodeConfig(config: StreamConfig): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(config.maxSize.coerceIn(160, 720).toShort())
            put(config.fps.coerceIn(5, 30).toByte())
            put(0.toByte())
            putInt(config.bitrateBps.coerceIn(200_000, 4_000_000))
        }.array()
    }

    fun decodeConfig(payload: ByteArray): StreamConfig? {
        if (payload.size < 8) {
            return null
        }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
        val maxSize = buf.short.toInt() and 0xFFFF
        val fps = buf.get().toInt() and 0xFF
        buf.get()
        val bitrate = buf.int
        return StreamConfig(
            maxSize = maxSize.coerceIn(160, 720),
            fps = fps.coerceIn(5, 30),
            bitrateBps = bitrate.coerceIn(200_000, 4_000_000),
        )
    }

    fun encodeUtf8(message: String): ByteArray {
        return message.trim().take(512).toByteArray(StandardCharsets.UTF_8)
    }

    fun decodeUtf8(payload: ByteArray): String {
        if (payload.isEmpty()) {
            return ""
        }
        return String(payload, StandardCharsets.UTF_8)
    }

    /**
     * Caches H.264 Annex-B SPS/PPS NAL units so every IDR keyframe emitted by the watch carries
     * in-band codec config and phone decoders can recover instantaneously after reconnect/surface
     * recreation.
     */
    class H264AnnexBAssembler {
        data class AssembledUnit(
            val bytes: ByteArray,
            val isKeyFrame: Boolean,
        ) {
            val wireFlags: Int
                get() {
                    return if (isKeyFrame) VIDEO_FLAG_KEY_FRAME else 0
                }
        }

        @Volatile
        private var cachedSps: ByteArray? = null

        @Volatile
        private var cachedPps: ByteArray? = null

        @Volatile
        private var cachedConfig: ByteArray? = null

        fun cachedCodecConfig(): ByteArray? {
            return cachedConfig?.copyOf()
        }

        fun setCodecConfigFromCsd(csd0: ByteArray?, csd1: ByteArray?) {
            if (csd0 != null && csd0.isNotEmpty()) {
                updateConfig(ensureAnnexBStartCode(csd0))
            }
            if (csd1 != null && csd1.isNotEmpty()) {
                updateConfig(ensureAnnexBStartCode(csd1))
            }
        }

        fun onEncodedBuffer(data: ByteArray, isCodecConfig: Boolean, isKeyFlag: Boolean): AssembledUnit? {
            if (data.isEmpty()) {
                return null
            }
            val annexB = ensureAnnexBStartCode(data)
            if (isCodecConfig) {
                updateConfig(annexB)
                return null
            }
            val isKey = isKeyFlag || containsNalType(annexB, NAL_TYPE_IDR)
            if (!isKey) {
                return AssembledUnit(bytes = annexB, isKeyFrame = false)
            }
            val cfg = cachedConfig
            val hasInline = containsNalType(annexB, NAL_TYPE_SPS) && containsNalType(annexB, NAL_TYPE_PPS)
            val assembled = if (cfg != null && cfg.isNotEmpty() && !hasInline) {
                ByteArray(cfg.size + annexB.size).also { dest ->
                    System.arraycopy(cfg, 0, dest, 0, cfg.size)
                    System.arraycopy(annexB, 0, dest, cfg.size, annexB.size)
                }
            } else {
                annexB
            }
            return AssembledUnit(bytes = assembled, isKeyFrame = true)
        }

        private fun updateConfig(annexB: ByteArray) {
            val units = splitNalUnits(annexB)
            var matched = false
            for (unit in units) {
                when (nalUnitType(unit)) {
                    NAL_TYPE_SPS -> {
                        cachedSps = unit.copyOf()
                        matched = true
                    }
                    NAL_TYPE_PPS -> {
                        cachedPps = unit.copyOf()
                        matched = true
                    }
                }
            }
            if (matched) {
                val sps = cachedSps
                val pps = cachedPps
                val out = ByteArrayOutputStream((sps?.size ?: 0) + (pps?.size ?: 0))
                if (sps != null) {
                    out.write(sps)
                }
                if (pps != null) {
                    out.write(pps)
                }
                val merged = out.toByteArray()
                if (merged.isNotEmpty()) {
                    cachedConfig = merged
                }
            } else if (annexB.isNotEmpty()) {
                cachedConfig = annexB.copyOf()
            }
        }

        companion object {
            private const val NAL_TYPE_IDR = 5
            private const val NAL_TYPE_SPS = 7
            private const val NAL_TYPE_PPS = 8

            private fun splitNalUnits(data: ByteArray): List<ByteArray> {
                val starts = ArrayList<Int>(4)
                var i = 0
                while (i + 2 < data.size) {
                    val prefix = startCodeLen(data, i)
                    if (prefix > 0) {
                        starts.add(i)
                        i += prefix
                    } else {
                        i++
                    }
                }
                if (starts.isEmpty()) {
                    return emptyList()
                }
                val result = ArrayList<ByteArray>(starts.size)
                for (idx in starts.indices) {
                    val start = starts[idx]
                    val end = if (idx + 1 < starts.size) starts[idx + 1] else data.size
                    if (end > start) {
                        result.add(data.copyOfRange(start, end))
                    }
                }
                return result
            }

            private fun nalUnitType(unit: ByteArray): Int {
                val prefix = startCodeLen(unit, 0)
                if (prefix <= 0 || prefix >= unit.size) {
                    return -1
                }
                return unit[prefix].toInt() and 0x1F
            }

            private fun containsNalType(data: ByteArray, targetType: Int): Boolean {
                var i = 0
                while (i + 3 < data.size) {
                    val prefix = startCodeLen(data, i)
                    if (prefix > 0) {
                        val headerIdx = i + prefix
                        if (headerIdx < data.size && (data[headerIdx].toInt() and 0x1F) == targetType) {
                            return true
                        }
                        i = headerIdx + 1
                    } else {
                        i++
                    }
                }
                return false
            }

            private fun startCodeLen(data: ByteArray, index: Int): Int {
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

            private fun ensureAnnexBStartCode(data: ByteArray): ByteArray {
                if (startCodeLen(data, 0) > 0) {
                    return data
                }
                return ByteArray(4 + data.size).also { out ->
                    out[3] = 1
                    System.arraycopy(data, 0, out, 4, data.size)
                }
            }
        }
    }

    private fun alignTo16(value: Int): Int {
        if (value <= 16) {
            return 16
        }
        return (value / 16) * 16
    }

    @Throws(IOException::class)
    private fun readFully(input: InputStream, dest: ByteArray, offset: Int, length: Int) {
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val read = input.read(dest, pos, end - pos)
            if (read < 0) {
                throw EOFException("Unexpected EOF while reading WBRC frame (${pos - offset}/$length)")
            }
            if (read == 0) {
                continue
            }
            pos += read
        }
    }

    private fun truncateUtf8Bytes(text: String, maxBytes: Int): ByteArray {
        var used = 0
        var endIdx = 0
        while (endIdx < text.length) {
            val cp = text.codePointAt(endIdx)
            val chars = Character.charCount(cp)
            val bytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + bytes > maxBytes) {
                break
            }
            used += bytes
            endIdx += chars
        }
        return text.substring(0, endIdx).toByteArray(StandardCharsets.UTF_8)
    }
}
