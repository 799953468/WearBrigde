package com.alfred.wearbridge.core.camera

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-JVM protocol codec, command router, timer/zoom policy, and thumbnail scaling math
 * for Galaxy Watch Camera Controller Tier A (`/camera_controller` & `/camera_controller_image`).
 *
 * Intentionally avoids Android runtime classes (`org.json`, `android.graphics.*`) so every
 * protocol transformation and edge case is directly unit-testable on the JVM.
 */
object CameraProtocolCodec {

    /** Parsed `/camera_controller` wire message: `{"msgId":"...","value":"..."}`. */
    data class CameraMessage(
        val msgId: String,
        val value: String = "",
    )

    /** Target scaled dimensions for JPEG thumbnails bounded by [MediaBridgeContract.THUMBNAIL_MAX_EDGE_PX]. */
    data class ScaledSize(
        val width: Int,
        val height: Int,
        val inSampleSize: Int,
    )

    /**
     * Commands intercepted from `ServiceConnection.parseReceivedMessageFromConsumer` and
     * forwarded to WearBridge over [MediaBridgeContract.ACTION_CAMERA_COMMAND].
     */
    val BRIDGED_COMMANDS: Set<String> = setOf(
        MediaBridgeContract.CMD_REQUEST_CAMERA_START,
        MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
        MediaBridgeContract.CMD_NOTIFY_APP_PAUSED,
        MediaBridgeContract.CMD_NOTIFY_APP_RESUMED,
        MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE,
        MediaBridgeContract.CMD_NOTIFY_APP_TERMINATED,
        MediaBridgeContract.CMD_REQUEST_TAKE_PICTURE,
        MediaBridgeContract.CMD_REQUEST_START_BURST,
        MediaBridgeContract.CMD_REQUEST_STOP_BURST,
        MediaBridgeContract.CMD_REQUEST_STOP_SINGLE_TAKE,
        MediaBridgeContract.CMD_REQUEST_START_RECORDING,
        MediaBridgeContract.CMD_REQUEST_STOP_RECORDING,
        MediaBridgeContract.CMD_CANCEL_PHONE_RECORDING,
        MediaBridgeContract.CMD_REQUEST_PAUSE_RECORDING,
        MediaBridgeContract.CMD_REQUEST_RESUME_RECORDING,
        MediaBridgeContract.CMD_REQUEST_SWITCH_TO_PHOTO,
        MediaBridgeContract.CMD_REQUEST_SWITCH_TO_VIDEO,
        MediaBridgeContract.CMD_REQUEST_CURRENT_STATES,
        MediaBridgeContract.CMD_REQUEST_CANCEL_TIMER,
        MediaBridgeContract.CMD_SET_TIMER_STATE,
        MediaBridgeContract.CMD_SET_ZOOM_LEVEL,
        MediaBridgeContract.CMD_INCREASE_ZOOM_VALUE,
        MediaBridgeContract.CMD_DECREASE_ZOOM_VALUE,
        MediaBridgeContract.CMD_SET_LENS_STATE,
        MediaBridgeContract.CMD_SET_FLASH_STATE,
        MediaBridgeContract.CMD_REQUEST_MOTION_PHOTO,
        MediaBridgeContract.CMD_SET_TOUCH_FOCUS,
    )

    /**
     * Commands that trigger Samsung `SemWifiDisplay` (`semStartScanWifiDisplays` /
     * `semDisconnectWifiDisplay`) and must be swallowed cleanly on non-Samsung phones.
     */
    val UNSAFE_WFD_COMMANDS: Set<String> = setOf(
        MediaBridgeContract.CMD_REQUEST_WFD_ON,
        MediaBridgeContract.CMD_REQUEST_WFD_DISCONNECT,
    )

    val SUPPORTED_TIMER_SECONDS: Set<Int> = setOf(0, 2, 3, 5, 10)

    const val MIN_ZOOM_LEVEL: Double = 1.0
    const val MAX_ZOOM_LEVEL: Double = 10.0
    const val ZOOM_STEP: Double = 0.5
    const val ZOOM_PROTOCOL_SCALE: Int = 100
    const val MIN_ZOOM_PROTOCOL: Int = 100
    const val MAX_ZOOM_PROTOCOL: Int = 1000
    const val ZOOM_STEP_PROTOCOL: Int = 50
    const val DEFAULT_PREVIEW_WIDTH: Int = MediaBridgeContract.PREVIEW_STREAM_WIDTH
    const val DEFAULT_PREVIEW_HEIGHT: Int = MediaBridgeContract.PREVIEW_STREAM_HEIGHT

    /** Returns `true` when [msgId] should be bridged to WearBridge's phone camera controller. */
    fun isBridgedCommand(msgId: String?): Boolean = msgId != null && msgId in BRIDGED_COMMANDS

    /** Returns `true` when [msgId] touches Samsung `SemWifiDisplay` APIs unavailable on AOSP. */
    fun isUnsafeWfdCommand(msgId: String?): Boolean = msgId != null && msgId in UNSAFE_WFD_COMMANDS

    /** Normalizes watch launch/terminate/recording aliases into canonical command IDs. */
    fun normalizeIncomingCommand(msgId: String): String {
        return when (msgId) {
            MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED -> MediaBridgeContract.CMD_REQUEST_CAMERA_START
            MediaBridgeContract.CMD_NOTIFY_APP_TERMINATED -> MediaBridgeContract.CMD_REQUEST_CAMERA_TERMINATE
            MediaBridgeContract.CMD_CANCEL_PHONE_RECORDING -> MediaBridgeContract.CMD_REQUEST_STOP_RECORDING
            else -> msgId
        }
    }

    /**
     * Extracts the watch Camera Controller app version from either a JSON `notify-app-version`
     * payload (`{"appVersion":"5.0.00.33"}`) or a legacy plain version string (`"3.0.00.10"`).
     */
    fun parseWatchVersionPayload(raw: String?): String? {
        if (raw.isNullOrBlank()) {
            return null
        }
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val fromJson = extractJsonRawOrStringValue(trimmed, "appVersion")
                ?: extractJsonRawOrStringValue(trimmed, "version")
            return fromJson?.trim()?.takeIf { it.isNotEmpty() }
        }
        return trimmed.takeIf { it.isNotEmpty() }
    }

    /**
     * Extracts the watch mirroring mode token (`"bt"`, `"wifi"`, `"none"`) from either a JSON
     * `notify-camera-controller-mirroring-type` payload (`{"mirroringType":"bt"}`) or a plain string.
     */
    fun parseMirroringTypePayload(raw: String?): String? {
        if (raw.isNullOrBlank()) {
            return null
        }
        val trimmed = raw.trim()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val fromJson = extractJsonRawOrStringValue(trimmed, "mirroringType")
                ?: extractJsonRawOrStringValue(trimmed, "mirroring_type")
            return fromJson?.trim()?.takeIf { it.isNotEmpty() }
        }
        return trimmed.takeIf { it.isNotEmpty() }
    }

    /**
     * Parses a `/camera_controller` JSON payload `{"msgId":"...","value":...}` without relying on
     * `org.json` stubs. Supports string, number, boolean, null, or nested-object `value` fields.
     */
    fun parseMessage(json: String?): CameraMessage? {
        if (json.isNullOrBlank()) return null
        val trimmed = json.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val msgId = extractJsonStringValue(trimmed, "msgId")?.takeIf { it.isNotEmpty() } ?: return null
        val value = extractJsonRawOrStringValue(trimmed, "value").orEmpty()
        return CameraMessage(msgId = msgId, value = value)
    }

    /** Encodes a `/camera_controller` JSON payload with a string `value` (or omitted when null). */
    fun encodeMessage(msgId: String, value: String? = null): String = buildString {
        append("{\"msgId\":\"")
        append(escapeJson(msgId))
        append('"')
        if (value != null) {
            append(",\"value\":\"")
            append(escapeJson(value))
            append('"')
        }
        append('}')
    }

    /** Encodes a `/camera_controller` JSON payload with an integer `value`. */
    fun encodeIntMessage(msgId: String, value: Int): String =
        "{\"msgId\":\"${escapeJson(msgId)}\",\"value\":$value}"

    /** Encodes a `/camera_controller` JSON payload with a boolean `value`. */
    fun encodeBooleanMessage(msgId: String, value: Boolean): String =
        "{\"msgId\":\"${escapeJson(msgId)}\",\"value\":$value}"

    /**
     * Encodes the `on-set-current-states` JSON snapshot matching Samsung Watch Camera Controller
     * `com.samsung.android.watch.cameracontroller.model.message.CurrentStates` across v2.x–v5.0.00.33+.
     *
     * Key type constraints enforced by the watch app's Gson deserialization:
     * - `isSupported`, `zoomLevel`, `zoomMin`, `zoomMax`, `zoomStep`, `timeStamp`,
     *   `previewWidth`, `previewHeight`, `orientation`, `isStorageAvailable` MUST be JSON ints
     *   (zoom values are percentage-scaled: `1.0x == 100`, `10.0x == 1000`).
     * - `timerState` MUST be one of `"0"`, `"2"`, `"3"`, `"5"`, `"10"` (never `"off"`, which
     *   triggers NPE / `NumberFormatException` in `ResourceUtil` / `PreviewViewModel`).
     * - `isRecordingMode` (not `isRecording`) is boolean.
     */
    fun buildCurrentStatesJson(
        modeName: String = "Photo",
        lensState: String = "back",
        timerSeconds: Int = 0,
        flashState: String = "off",
        zoomLevel: Double = 1.0,
        isRecording: Boolean = false,
        motionPhotoState: String = "off",
        profile: WatchCameraProtocolProfile = WatchCameraProtocolProfile.DEFAULT,
    ): String {
        val normalizedTimer = normalizeTimerSeconds(timerSeconds)
        val timerToken = timerSecondsToProtocolValue(normalizedTimer)
        val normalizedFlash = normalizeFlashState(flashState, current = "off")
        val normalizedMotionPhoto = normalizeMotionPhotoState(motionPhotoState, current = "off")
        val zoomProtocol = zoomMultiplierToProtocolValue(zoomLevel)
        return buildString {
            append('{')
            append("\"modeName\":\"").append(escapeJson(modeName)).append("\",")
            append("\"isRecordingMode\":").append(isRecording).append(',')
            append("\"isSupported\":1,")
            append("\"lensState\":\"").append(escapeJson(lensState)).append("\",")
            append("\"flashState\":\"").append(escapeJson(normalizedFlash)).append("\",")
            append("\"timerState\":\"").append(timerToken).append("\",")
            append("\"zoomLevel\":").append(zoomProtocol).append(',')
            append("\"zoomMin\":").append(MIN_ZOOM_PROTOCOL).append(',')
            append("\"zoomMax\":").append(MAX_ZOOM_PROTOCOL).append(',')
            append("\"zoomStep\":").append(ZOOM_STEP_PROTOCOL).append(',')
            append("\"timeStamp\":0,")
            append("\"previewWidth\":").append(DEFAULT_PREVIEW_WIDTH).append(',')
            append("\"previewHeight\":").append(DEFAULT_PREVIEW_HEIGHT).append(',')
            append("\"orientation\":0,")
            append("\"callStatus\":\"call_state_off\",")
            append("\"isStorageAvailable\":1")
            if (profile.includeExtendedV5CurrentStateFields) {
                append(",\"supportNewTimerConcept\":false,")
                append("\"isStorageFull\":false,")
                append("\"supportSingletakeVideoSnapshot\":false,")
                append("\"motionPhotoState\":\"").append(escapeJson(normalizedMotionPhoto)).append("\",")
                append("\"motionPhotoSupportedMode\":false,")
                append("\"supportMotionPhotoAuto\":false,")
                append("\"supportFlashType\":\"notSupport\",")
                append("\"switchCameraAvailable\":true,")
                append("\"unavailableTemporarily\":\"\",")
                append("\"resizableMode\":false")
            }
            append('}')
        }
    }

    /**
     * Encodes `on-set-special-states` payload enabling watch zoom controls, tap-to-focus, and
     * refreshing `oneui` (`SyncConstants$MessageKey.ONE_UI_VERSION = "oneui"`) plus `mirroring_type`
     * (`SyncConstants$MessageKey.PHONE_MIRRORING_TYPE = "mirroring_type"`) so the watch persists
     * `phoneOneUiVersion` and keeps Bluetooth mirroring active across v3.x–v5.0.00.33+.
     *
     * Also keeps `"oneUiVersion"` alongside `"oneui"` for legacy compatibility.
     */
    fun buildSpecialStatesZoomJson(
        oneUiVersion: Int = MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION,
        mirroringType: String? = WatchMirroringMode.BT.wireToken,
    ): String {
        return buildString {
            append('{')
            append("\"supportZoom\":true,")
            append("\"isZoomAvailable\":true,")
            append("\"zoomCategory\":\"LEVEL\",")
            append("\"supportTouchFocus\":true,")
            append("\"oneui\":").append(oneUiVersion).append(',')
            append("\"oneUiVersion\":").append(oneUiVersion)
            if (!mirroringType.isNullOrBlank()) {
                append(",\"mirroring_type\":\"").append(escapeJson(mirroringType.trim())).append('"')
            }
            append('}')
        }
    }

    /** Encodes a targeted `on-set-special-states` update for `motionPhotoState` (v5.0.00.33+ / OneUI 9). */
    fun buildSpecialStatesMotionPhotoJson(motionPhotoState: String): String {
        val normalized = normalizeMotionPhotoState(motionPhotoState, current = "off")
        return "{\"motionPhotoState\":\"${escapeJson(normalized)}\"}"
    }

    /**
     * Parses watch `set-touch-focus` JSON payload `{"touchX":320.0,"touchY":240.0}` into
     * `(touchX, touchY)` coordinates in preview space (`[0..DEFAULT_PREVIEW_WIDTH]`).
     */
    fun parseTouchFocusCoordinates(raw: String?): Pair<Double, Double>? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) return null
        val xStr = extractJsonRawOrStringValue(trimmed, "touchX") ?: return null
        val yStr = extractJsonRawOrStringValue(trimmed, "touchY") ?: return null
        val x = xStr.toDoubleOrNull() ?: return null
        val y = yStr.toDoubleOrNull() ?: return null
        if (!x.isFinite() || !y.isFinite() || x < 0.0 || y < 0.0) return null
        return x to y
    }

    /** Validates a colon-delimited 48-bit Bluetooth MAC address (`AA:BB:CC:DD:EE:FF`). */
    fun isValidBluetoothMac(raw: String?): Boolean {
        if (raw == null || raw.length != 17) return false
        for (i in raw.indices) {
            val ch = raw[i]
            if ((i + 1) % 3 == 0) {
                if (ch != ':') return false
            } else {
                val isHex = (ch in '0'..'9') || (ch in 'a'..'f') || (ch in 'A'..'F')
                if (!isHex) return false
            }
        }
        return !raw.equals("02:00:00:00:00:00", ignoreCase = true) &&
            !raw.equals("00:00:00:00:00:00", ignoreCase = true)
    }

    /** Encodes `on-set-camera-state` payload expected by `AidlStubBinder.java:371` (`isSupported` is int `0`/`1`). */
    fun buildCameraStateJson(
        modeName: String,
        isSupported: Boolean = true,
        timestampMs: Long,
    ): String {
        val supportedFlag = if (isSupported) 1 else 0
        return "{\"modeName\":\"${escapeJson(modeName)}\",\"isSupported\":$supportedFlag,\"timestamp\":$timestampMs}"
    }

    /**
     * Parses watch timer strings (`"off"`, `"on"`, `"0"`, `"2"`, `"3"`, `"3s"`, `"5"`, `"5s"`,
     * `"10"`, `"10s"`, `"TIMER_5S"`, etc.) into one of the supported Tier A countdown durations:
     * `0`, `2`, `3`, `5`, or `10` seconds.
     *
     * Watch builds using `supportNewTimerConcept` send `"on"` (3-second countdown) / `"off"`.
     */
    fun parseTimerSeconds(raw: String?): Int {
        if (raw.isNullOrBlank()) {
            return 0
        }
        val normalized = raw.trim().lowercase()
        if (normalized == "off" || normalized == "none" || normalized == "disabled" ||
            normalized == "false" || normalized == "0" || normalized == "0s" || normalized == "-1"
        ) {
            return 0
        }
        if (normalized == "on" || normalized == "true") {
            return 3
        }
        val digits = normalized.filter { it.isDigit() }
        val parsed = digits.toIntOrNull() ?: return 0
        return normalizeTimerSeconds(parsed)
    }

    /** Maps any integer duration to the nearest supported watch timer bucket (`0`, `2`, `3`, `5`, `10`s). */
    fun normalizeTimerSeconds(seconds: Int): Int = when {
        seconds <= 0 -> 0
        seconds <= 2 -> 2
        seconds == 3 -> 3
        seconds <= 5 -> 5
        else -> 10
    }

    /**
     * Encodes timer seconds into the numeric string token expected by watch `ResourceUtil.mTimerResourceMap`
     * (`"0"`, `"2"`, `"3"`, `"5"`, `"10"`).
     */
    fun timerSecondsToProtocolValue(seconds: Int): String = when (normalizeTimerSeconds(seconds)) {
        0 -> "0"
        2 -> "2"
        3 -> "3"
        5 -> "5"
        else -> "10"
    }

    /** Converts a zoom multiplier (e.g. `1.5x`) into the watch's percentage-scaled integer (`150`). */
    fun zoomMultiplierToProtocolValue(level: Double): Int =
        (clampZoomLevel(level) * ZOOM_PROTOCOL_SCALE).roundToInt()

    /**
     * Parses a watch zoom level string (either multiplier `"1.5"`/`"2.5x"` or Samsung's
     * percentage-scaled integer `"100"`..`"1000"`) and clamps it within `[MIN_ZOOM_LEVEL, MAX_ZOOM_LEVEL]`.
     */
    fun parseZoomLevel(raw: String?, fallback: Double = MIN_ZOOM_LEVEL): Double {
        if (raw.isNullOrBlank()) {
            return clampZoomLevel(fallback)
        }
        val cleaned = raw.trim().removeSuffix("x").removeSuffix("X")
        val parsed = cleaned.toDoubleOrNull() ?: return clampZoomLevel(fallback)
        val normalized = if (parsed >= ZOOM_PROTOCOL_SCALE.toDouble()) {
            parsed / ZOOM_PROTOCOL_SCALE.toDouble()
        } else {
            parsed
        }
        return clampZoomLevel(normalized)
    }

    fun clampZoomLevel(level: Double): Double {
        if (level.isNaN() || level.isInfinite()) return MIN_ZOOM_LEVEL
        val clamped = level.coerceIn(MIN_ZOOM_LEVEL, MAX_ZOOM_LEVEL)
        return (clamped * 10.0).roundToInt() / 10.0
    }

    fun stepZoom(current: Double, increase: Boolean): Double {
        val delta = if (increase) ZOOM_STEP else -ZOOM_STEP
        return clampZoomLevel(current + delta)
    }

    fun formatZoom(level: Double): String {
        val clamped = clampZoomLevel(level)
        val scaled = (clamped * 10.0).roundToInt()
        val whole = scaled / 10
        val frac = scaled % 10
        return "$whole.$frac"
    }

    /** Toggles or normalizes lens state (`"back"` <-> `"front"`). */
    fun resolveNextLensState(current: String, requested: String?): String {
        val clean = requested?.trim()?.lowercase().orEmpty()
        return when (clean) {
            "front", "1" -> "front"
            "back", "rear", "0" -> "back"
            else -> if (current.equals("front", ignoreCase = true)) "back" else "front"
        }
    }

    /** Normalizes flash state to watch `Constants.FlashState` tokens (`"off"`, `"on"`, `"auto_off"`, `"auto_on"`). */
    fun normalizeFlashState(requested: String?, current: String = "off"): String {
        return when (requested?.trim()?.lowercase()) {
            "off", "0" -> "off"
            "on", "1" -> "on"
            "auto_on" -> "auto_on"
            "auto", "auto_off", "2" -> "auto_off"
            else -> when (current.lowercase()) {
                "off" -> "on"
                "on" -> "auto_off"
                else -> "off"
            }
        }
    }

    /** Normalizes motion photo state tokens (`"off"`, `"on"`, `"auto"`). */
    fun normalizeMotionPhotoState(requested: String?, current: String = "off"): String {
        return when (requested?.trim()?.lowercase()) {
            "off", "0", "false" -> "off"
            "on", "1", "true" -> "on"
            "auto", "2" -> "auto"
            else -> if (current.equals("on", ignoreCase = true)) {
                "off"
            } else {
                "on"
            }
        }
    }

    /**
     * Parses the major version number from the watch Camera Controller app version string or JSON
     * `notify-app-version` payload (e.g. `"5.0.00.33"` or `{"appVersion":"5.0.00.33"}` -> `5`),
     * matching `AidlStubBinder.onUpdateThumbnail2` (`major >= 3`).
     */
    fun parseWatchMajorVersion(versionName: String?): Int {
        return WatchCameraVersion.parse(versionName)?.major ?: 0
    }

    /**
     * Computes scaled width, height, and power-of-two `inSampleSize` so the longest edge does not
     * exceed [maxEdgePx] while preserving aspect ratio.
     */
    fun computeThumbnailSize(
        sourceWidth: Int,
        sourceHeight: Int,
        maxEdgePx: Int = MediaBridgeContract.THUMBNAIL_MAX_EDGE_PX,
    ): ScaledSize {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive: ${sourceWidth}x${sourceHeight}"
        }
        require(maxEdgePx > 0) { "maxEdgePx must be positive: $maxEdgePx" }

        val longest = max(sourceWidth, sourceHeight)
        var inSampleSize = 1
        while (longest / (inSampleSize * 2) >= maxEdgePx) {
            inSampleSize *= 2
        }

        if (longest <= maxEdgePx) {
            return ScaledSize(width = sourceWidth, height = sourceHeight, inSampleSize = 1)
        }

        val scale = maxEdgePx.toDouble() / longest.toDouble()
        val targetWidth = (sourceWidth * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (sourceHeight * scale).roundToInt().coerceAtLeast(1)
        return ScaledSize(width = targetWidth, height = targetHeight, inSampleSize = inSampleSize)
    }

    /** Escapes a string for embedding inside a JSON double-quoted literal. */
    fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

    private fun extractJsonStringValue(json: String, key: String): String? {
        val valueStart = findKeyValueStart(json, key) ?: return null
        if (valueStart >= json.length || json[valueStart] != '"') return null
        return readJsonString(json, valueStart)?.first
    }

    private fun extractJsonRawOrStringValue(json: String, key: String): String? {
        val valueStart = findKeyValueStart(json, key) ?: return null
        if (valueStart >= json.length) return null
        return when (json[valueStart]) {
            '"' -> readJsonString(json, valueStart)?.first
            '{' -> readBalanced(json, valueStart, '{', '}')
            '[' -> readBalanced(json, valueStart, '[', ']')
            else -> {
                var end = valueStart
                while (end < json.length && json[end] !in charArrayOf(',', '}', ' ', '\t', '\r', '\n')) {
                    end++
                }
                val token = json.substring(valueStart, end)
                if (token == "null") null else token
            }
        }
    }

    private fun findKeyValueStart(json: String, key: String): Int? {
        var idx = 0
        var depth = 0
        while (idx < json.length) {
            val ch = json[idx]
            when (ch) {
                '{' -> {
                    depth++
                    idx++
                }
                '}' -> {
                    depth--
                    idx++
                }
                '"' -> {
                    val parsed = readJsonString(json, idx) ?: return null
                    val token = parsed.first
                    idx = parsed.second
                    if (depth == 1 && token == key) {
                        var cursor = skipWhitespace(json, idx)
                        if (cursor < json.length && json[cursor] == ':') {
                            cursor = skipWhitespace(json, cursor + 1)
                            return cursor
                        }
                    }
                }
                else -> idx++
            }
        }
        return null
    }

    private fun skipWhitespace(s: String, start: Int): Int {
        var i = start
        while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\r' || s[i] == '\n')) {
            i++
        }
        return i
    }

    private fun readJsonString(s: String, quoteStart: Int): Pair<String, Int>? {
        if (quoteStart >= s.length || s[quoteStart] != '"') return null
        val sb = StringBuilder()
        var i = quoteStart + 1
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\') {
                if (i + 1 >= s.length) return null
                val next = s[i + 1]
                when (next) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 5 >= s.length) return null
                        val hex = s.substring(i + 2, i + 6).toIntOrNull(16) ?: return null
                        sb.append(hex.toChar())
                        i += 4
                    }
                    else -> sb.append(next)
                }
                i += 2
            } else if (ch == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(ch)
                i++
            }
        }
        return null
    }

    private fun readBalanced(s: String, start: Int, open: Char, close: Char): String? {
        var depth = 0
        var inString = false
        var escaped = false
        var i = start
        while (i < s.length) {
            val ch = s[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
            } else {
                when (ch) {
                    '"' -> inString = true
                    open -> depth++
                    close -> {
                        depth--
                        if (depth == 0) return s.substring(start, i + 1)
                    }
                }
            }
            i++
        }
        return null
    }
}
