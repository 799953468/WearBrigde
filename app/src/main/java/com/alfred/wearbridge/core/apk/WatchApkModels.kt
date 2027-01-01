package com.alfred.wearbridge.core.apk

/**
 * Transport mode for pushing a local `.apk` file to Galaxy Watch without requiring Wireless ADB:
 * either via the hooked Samsung watch plugin (`WatchFaceResourceMessenger` /
 * `WatchFaceCompanionHelper`) or directly via WearBridge's authenticated watch plugin over
 * Wear OS Data Layer (`SILENT_INSTALL_APK`).
 */
enum class WatchApkTransferMode(
    val label: String,
    val preferWifiDirect: Boolean,
) {
    /** Try Samsung's Wi-Fi Direct file server first and fall back to Bluetooth Channel automatically. */
    AUTO("智能（优先 Wi-Fi）", preferWifiDirect = true),

    /** Stream directly over Wearable DataLayer Bluetooth `ChannelClient` without Wi-Fi Direct handshake. */
    BLUETOOTH_ONLY("仅蓝牙通道", preferWifiDirect = false),

    /** Stream directly over Wear OS Data Layer to WearBridge's watch plugin for silent installation. */
    WATCH_PLUGIN("手表插件通道", preferWifiDirect = false),
    ;

    val usesWatchPluginChannel: Boolean
        get() = this == WATCH_PLUGIN

    val initialTransport: WatchApkTransport
        get() = when (this) {
            AUTO -> WatchApkTransport.WIFI_DIRECT
            BLUETOOTH_ONLY -> WatchApkTransport.BLUETOOTH
            WATCH_PLUGIN -> WatchApkTransport.WATCH_PLUGIN
        }

    companion object {
        val selectableFallbackModes: List<WatchApkTransferMode> = listOf(AUTO, BLUETOOTH_ONLY)

        fun fromName(name: String?): WatchApkTransferMode {
            return entries.firstOrNull { it.name == name } ?: AUTO
        }

        /**
         * Resolves the effective APK transfer mode. When the authenticated watch plugin channel is
         * active, pushes always default to and lock onto [WATCH_PLUGIN]; otherwise falls back to
         * the user's persisted Samsung channel choice ([AUTO] or [BLUETOOTH_ONLY]).
         */
        fun resolveEffective(
            preferredMode: WatchApkTransferMode,
            watchPluginChannelActive: Boolean,
        ): WatchApkTransferMode {
            if (watchPluginChannelActive) {
                return WATCH_PLUGIN
            }
            if (preferredMode.usesWatchPluginChannel) {
                return AUTO
            }
            return preferredMode
        }
    }
}

/** High-level lifecycle stage of a watch APK push operation. */
enum class WatchApkPushStage {
    IDLE,
    STAGING,
    SENDING,
    SENT,
    FAILED,
    ;

    companion object {
        fun fromName(name: String?): WatchApkPushStage {
            return entries.firstOrNull { it.name == name } ?: IDLE
        }
    }
}

/** Transport channel reported during/after APK transfer. */
enum class WatchApkTransport(val label: String) {
    UNKNOWN(""),
    WIFI_DIRECT("Wi-Fi Direct"),
    BLUETOOTH("蓝牙通道"),
    WATCH_PLUGIN("手表插件"),
    ;

    companion object {
        fun fromName(name: String?): WatchApkTransport {
            return entries.firstOrNull { it.name == name } ?: UNKNOWN
        }
    }
}

/** Validated local package (`.apk` / `.apkm` / `.apks` / `.xapk`) staged in cache and ready to push. */
data class StagedWatchApk(
    val displayName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val sizeBytes: Long,
    val stagedFileName: String,
    val stagedFilePath: String,
    val packageFormat: WatchPackageFormat = WatchPackageFormat.APK,
    val splitCount: Int = 1,
    val availableAbis: List<String> = emptyList(),
) {
    val labelOrPackage: String
        get() = displayName.ifBlank { packageName.ifBlank { stagedFileName } }

    val isSplitBundle: Boolean
        get() = packageFormat.isSplitBundle
}

/** Persisted and live status of the latest watch APK push attempt. */
data class WatchApkPushStatus(
    val stage: WatchApkPushStage = WatchApkPushStage.IDLE,
    val lastAtMs: Long = 0L,
    val lastAppName: String = "",
    val lastPackageName: String = "",
    val lastFileName: String = "",
    val lastTransport: WatchApkTransport = WatchApkTransport.UNKNOWN,
    val lastSuccess: Boolean? = null,
    val lastMessage: String = "",
    val uploadProgress: Float? = null,
)

/**
 * Pure naming and Wearable channel-path helpers shared between the companion app and the
 * watch plugin hook.
 */
object WatchApkFileNamePolicy {
    const val CHANNEL_PATH_PREFIX = "/w_module_watchface/channel/application_package/"
    const val SUPPORTED_FORMAT_HINT = ".apk / .apkm / .apks / .xapk"
    private const val MAX_STEM_LENGTH = 48
    private const val DEFAULT_STEM = "watch_app"
    private val knownExtensions = listOf(".apkm", ".apks", ".xapk", ".apk")

    private val unsafeChars = Regex("[^A-Za-z0-9._-]")
    private val multiUnderscore = Regex("_+")
    private val nonChannelTokenChars = Regex("[^A-Za-z0-9_]")

    /**
     * Produces a safe, single-segment ASCII `.apk` filename compatible with both `File(filesDir, name)`
     * and Samsung's `ChannelAppPackageDataSender.fileNameInPath(name)` (which keeps `[A-Za-z0-9_]`).
     */
    fun sanitizeFileName(rawName: String?, fallbackPackageName: String? = null): String {
        return sanitizePackageFileName(
            rawName = rawName,
            fallbackPackageName = fallbackPackageName,
            format = WatchPackageFormat.APK,
        )
    }

    /**
     * Produces a safe, single-segment ASCII filename preserving the package's actual extension
     * (`.apk`, `.apkm`, `.apks`, or `.xapk`).
     */
    fun sanitizePackageFileName(
        rawName: String?,
        fallbackPackageName: String? = null,
        format: WatchPackageFormat = WatchPackageFormat.APK,
    ): String {
        val rawLeaf = rawName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        var rawWithoutExt = rawLeaf
        for (ext in knownExtensions) {
            if (rawLeaf.endsWith(ext, ignoreCase = true)) {
                rawWithoutExt = rawLeaf.dropLast(ext.length)
                break
            }
        }
        val primaryStem = cleanStem(rawWithoutExt)
        val fallbackStem = cleanStem(fallbackPackageName.orEmpty())
        val chosen = when {
            primaryStem.isNotEmpty() -> primaryStem
            fallbackStem.isNotEmpty() -> fallbackStem
            else -> DEFAULT_STEM
        }
        return "$chosen${format.extension}"
    }

    /**
     * Mirrors Samsung `ChannelAppPackageDataSender.fileNameInPath(fileName)`:
     * replaces `.` with `_` and strips characters outside `[A-Za-z0-9_]`.
     */
    fun toChannelPathToken(fileName: String): String =
        fileName.replace('.', '_').replace(nonChannelTokenChars, "").ifEmpty { DEFAULT_STEM }

    /**
     * Builds the Wearable DataLayer channel path (`/w_module_watchface/channel/application_package/<token>`)
     * expected by `com.samsung.android.watch.watchface.companionhelper` on the watch.
     */
    fun buildApplicationPackageChannelPath(fileName: String): String =
        "$CHANNEL_PATH_PREFIX${toChannelPathToken(fileName)}"

    /** Returns true when a GMS `ChannelClient.Channel` path belongs to watch APK transfer. */
    fun isApplicationPackageChannelPath(path: String?): Boolean =
        !path.isNullOrBlank() && path.startsWith(CHANNEL_PATH_PREFIX)

    /** Formats a GMS `ChannelClient` close reason into a user-readable Chinese failure suffix. */
    fun formatChannelCloseReason(closeReason: Int, errorCode: Int): String {
        val reason = when (closeReason) {
            0 -> "正常关闭"
            1 -> "手表蓝牙连接已断开"
            2 -> "手表端已关闭通道"
            3 -> "手机端已取消传输"
            4 -> "连接超时（请确认手表在线且在附近）"
            else -> "通道错误($closeReason)"
        }
        return if (errorCode != 0) "$reason，错误码 $errorCode" else reason
    }

    private fun cleanStem(input: String): String {
        if (input.isBlank()) return ""
        val cleaned = input
            .replace(unsafeChars, "_")
            .replace("..", "_")
            .replace(multiUnderscore, "_")
            .trim('.', '_', '-')
        if (cleaned.isEmpty()) return ""
        return cleaned.take(MAX_STEM_LENGTH).trimEnd('.', '_', '-')
    }
}
