package com.alfred.wearbridge.core.camera

/**
 * Parsed version tuple for Samsung Watch Camera Controller (`com.samsung.android.watch.cameracontroller`),
 * supporting 1- to 4-segment version strings such as `"2.1.00.10"`, `"3.0.01"`, `"4.2.00.12"`,
 * `"5.0.00.31"`, and `"5.0.00.33"`.
 */
data class WatchCameraVersion(
    val major: Int,
    val minor: Int = 0,
    val patch: Int = 0,
    val build: Int = 0,
    val raw: String = "$major.$minor.$patch.$build",
) : Comparable<WatchCameraVersion> {

    override fun compareTo(other: WatchCameraVersion): Int {
        if (major != other.major) {
            return major.compareTo(other.major)
        }
        if (minor != other.minor) {
            return minor.compareTo(other.minor)
        }
        if (patch != other.patch) {
            return patch.compareTo(other.patch)
        }
        return build.compareTo(other.build)
    }

    companion object {
        /**
         * Parses a watch version from either a raw version string (`"5.0.00.33"`) or a JSON
         * `notify-app-version` payload (`{"appVersion":"5.0.00.33"}`).
         */
        fun parse(rawInput: String?): WatchCameraVersion? {
            val extracted = CameraProtocolCodec.parseWatchVersionPayload(rawInput) ?: return null
            val parts = extracted.split('.')
            if (parts.isEmpty()) {
                return null
            }
            val parsed = IntArray(4)
            var hasAnyNumber = false
            for (index in 0 until minOf(parts.size, 4)) {
                val digits = parts[index].takeWhile { it.isDigit() }
                if (digits.isEmpty()) {
                    if (index == 0) {
                        return null
                    }
                    break
                }
                val num = digits.toIntOrNull()
                if (num == null) {
                    if (index == 0) {
                        return null
                    }
                    break
                }
                parsed[index] = num.coerceAtLeast(0)
                hasAnyNumber = true
            }
            if (!hasAnyNumber || parsed[0] <= 0) {
                return null
            }
            return WatchCameraVersion(
                major = parsed[0],
                minor = parsed[1],
                patch = parsed[2],
                build = parsed[3],
                raw = extracted,
            )
        }
    }
}

/** Mirroring transport reported by Watch Camera Controller via `notify-camera-controller-mirroring-type`. */
enum class WatchMirroringMode(val wireToken: String) {
    BT("bt"),
    WIFI("wifi"),
    NONE("none"),
    UNKNOWN("");

    companion object {
        fun parse(rawInput: String?): WatchMirroringMode {
            val extracted = CameraProtocolCodec.parseMirroringTypePayload(rawInput)
                ?.lowercase()
                ?: return UNKNOWN
            return when (extracted) {
                "bt", "bluetooth" -> BT
                "wifi", "wfd", "wifi_direct" -> WIFI
                "none" -> NONE
                else -> UNKNOWN
            }
        }
    }
}

/** Thumbnail handshake strategy matching Samsung Watch Camera Controller generations. */
enum class WatchThumbnailProtocol {
    /** Legacy v1.x watch app: sends `on-update-thumbnail` + `sendBitmap(bitmap, -1)`. */
    LEGACY_V1,

    /** v2.x (or unknown version fallback): skips memory check, sends `on-update-thumbnail2` + `sendBitmap(bitmap, type)`. */
    DIRECT_V2,

    /** v3.x+ watch app: queries `request-is-watch-memory-full` before pushing `on-update-thumbnail2` + `sendBitmap(bitmap, type)`. */
    MEMORY_CHECK_V3_PLUS,
}

/**
 * Multi-version capability & wire-compatibility profile resolved from the watch app's reported
 * version (`notify-app-version`) and mirroring mode (`notify-camera-controller-mirroring-type`).
 *
 * Verified against Watch Camera Controller generations:
 * - v1.x / v2.x: legacy thumbnail protocol, no memory check, core `CurrentStates` fields, WFD-only.
 * - v3.x / v4.x: memory-check thumbnail handshake, BT `LiteMirroringAgent` when `phoneOneUiVersion >= 50101`.
 * - v5.0.00.31: 26-field `CurrentStates` schema + `LiteMirroringAgent` BT RFCOMM streaming.
 * - v5.0.00.33+: adds OneUI 9 (`>= 90000`) Assist Panel gating, `request-motion-photo`, and
 *   `cancel-phone-recording`; reads `"oneui"` and `"mirroring_type"` from `on-set-special-states`,
 *   and runs in Samsung's classic OneUI 7/8 compatibility mode when `phoneOneUiVersion == 70000`.
 */
data class WatchCameraProtocolProfile(
    val version: WatchCameraVersion?,
    val mirroringMode: WatchMirroringMode,
    val effectiveOneUiVersion: Int,
    val supportsBtMirroring: Boolean,
    val shouldHealOobeOneUiVersion: Boolean,
    val thumbnailProtocol: WatchThumbnailProtocol,
    val includeExtendedV5CurrentStateFields: Boolean,
) {
    /** Value emitted in `on-set-special-states` `"mirroring_type"`, or `null` when omitted. */
    val specialStatesMirroringType: String?
        get() {
            return if (supportsBtMirroring) {
                WatchMirroringMode.BT.wireToken
            } else {
                null
            }
        }

    companion object {
        private const val BT_CAPABLE_WATCH_MAJOR_MIN = 4
        private const val MEMORY_CHECK_WATCH_MAJOR_MIN = 3
        private const val EXTENDED_CURRENT_STATES_MAJOR_MIN = 5

        /** Default profile when watch version / mirroring type have not been observed yet. */
        val DEFAULT: WatchCameraProtocolProfile = resolve(rawVersion = null, rawMirroringType = null)

        fun resolve(
            rawVersion: String?,
            rawMirroringType: String?,
        ): WatchCameraProtocolProfile {
            val version = WatchCameraVersion.parse(rawVersion)
            val mirroringMode = WatchMirroringMode.parse(rawMirroringType)

            val isBtCapableWatch = version == null || version.major >= BT_CAPABLE_WATCH_MAJOR_MIN
            val supportsBtMirroring = when (mirroringMode) {
                WatchMirroringMode.BT -> true
                WatchMirroringMode.WIFI, WatchMirroringMode.NONE -> false
                WatchMirroringMode.UNKNOWN -> isBtCapableWatch
            }

            // A v4+/v5+ watch reporting "wifi" indicates its local `phoneOneUiVersion` preference
            // is missing or < 50101 (e.g., fresh install/update before OOBE sync); re-pushing
            // `/camera_controller_oobe` ("70000") heals BT mirroring for the next session.
            val shouldHealOobe = mirroringMode == WatchMirroringMode.WIFI && isBtCapableWatch

            val thumbnailProtocol = when {
                version == null -> WatchThumbnailProtocol.DIRECT_V2
                version.major <= 1 -> WatchThumbnailProtocol.LEGACY_V1
                version.major < MEMORY_CHECK_WATCH_MAJOR_MIN -> WatchThumbnailProtocol.DIRECT_V2
                else -> WatchThumbnailProtocol.MEMORY_CHECK_V3_PLUS
            }

            val includeExtendedV5Fields = version == null ||
                version.major >= EXTENDED_CURRENT_STATES_MAJOR_MIN

            return WatchCameraProtocolProfile(
                version = version,
                mirroringMode = mirroringMode,
                effectiveOneUiVersion = MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION,
                supportsBtMirroring = supportsBtMirroring,
                shouldHealOobeOneUiVersion = shouldHealOobe,
                thumbnailProtocol = thumbnailProtocol,
                includeExtendedV5CurrentStateFields = includeExtendedV5Fields,
            )
        }
    }
}
