package com.alfred.wearbridge.core.camera

/**
 * Snapshot of the phone's current foreground display state as observed by the `uid 2000`
 * camera preview daemon.
 */
sealed interface CameraForegroundObservation {
    /** Screen is interactive and a visible task belonging to [packageName] is focused. */
    data class VisibleApp(val packageName: String) : CameraForegroundObservation

    /** Phone screen is off / non-interactive. */
    data object ScreenOff : CameraForegroundObservation

    /** Screen is interactive, but no visible app task is active (e.g. un-occluded lockscreen). */
    data object NoVisibleApp : CameraForegroundObservation

    /** Foreground state could not be queried (e.g. platform blocked all probe strategies). */
    data object Unknown : CameraForegroundObservation
}

/** High-level lifecycle decision returned by [CameraPreviewForegroundGuard.evaluate]. */
enum class CameraForegroundDecision {
    /** Camera app is visibly in the foreground; push preview frames to the watch. */
    ALLOW_STREAMING,

    /**
     * Camera app is not currently visible, but still within the startup launch wait window
     * or brief background grace window; immediately suppress frames without terminating yet.
     */
    HOLD_STREAMING,

    /**
     * Camera app moved to the background past the grace window (or never entered foreground
     * during startup); tear down preview streaming and notify the watch.
     */
    STOP_SESSION,
}

/** Result of evaluating a single [CameraForegroundObservation] tick. */
data class CameraForegroundEvaluation(
    val decision: CameraForegroundDecision,
    val streamingAllowed: Boolean,
    val becameAllowed: Boolean,
    val becameBlocked: Boolean,
    val stopReason: String? = null,
)

/** Parsed control-socket `RECONNECT` arguments sent from WearBridge to the preview daemon. */
data class PreviewReconnectArgs(
    val mac: String? = null,
    val sessionGeneration: Long = 0L,
    val pluginPackage: String? = null,
    val cameraPackages: Set<String> = emptySet(),
)

/**
 * Pure-JVM state machine ensuring the phone's live preview stream only transmits frames while
 * the camera app is visibly in the foreground.
 *
 * Behavior:
 * 1. **Startup wait**: When a session begins or reconnects, non-camera frames (launcher,
 *    lockscreen, previous app) are held back until a camera package enters foreground. If no
 *    camera appears within [startupWaitMs], the session terminates with
 *    [MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT].
 * 2. **Instant privacy gate**: Once the camera has been observed in foreground, any transition
 *    to another app, un-occluded lockscreen, or screen-off **immediately** sets
 *    `streamingAllowed = false` so zero phone UI frames leak to the watch.
 * 3. **Transient grace window**: If the camera stays out of foreground for [backgroundGraceMs],
 *    the guard emits [CameraForegroundDecision.STOP_SESSION] so the daemon sends `EOS_`,
 *    notifies WearBridge (`on-camera-terminated`), and shuts down. Brief transitions (< grace,
 *    such as Photo/Video switches or foldable display handoffs) resume cleanly when camera returns.
 * 4. **Probe fail-open**: If the platform blocks all foreground probes ([CameraForegroundObservation.Unknown]),
 *    streaming remains allowed rather than breaking preview completely.
 */
class CameraPreviewForegroundGuard(
    private val startupWaitMs: Long = DEFAULT_STARTUP_WAIT_MS,
    private val backgroundGraceMs: Long = DEFAULT_BACKGROUND_GRACE_MS,
) {
    private var allowedPackages: Set<String> = emptySet()
    private var sessionStartedAtMs: Long = Long.MIN_VALUE
    private var hasObservedCameraForeground: Boolean = false
    private var cameraLostSinceMs: Long? = null
    private var lastLossReason: String = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED
    private var streamingAllowed: Boolean = false
    private var terminated: Boolean = false

    fun currentAllowedPackages(): Set<String> {
        return allowedPackages
    }

    fun isStreamingAllowed(): Boolean {
        return streamingAllowed
    }

    fun hasSeenCameraForeground(): Boolean {
        return hasObservedCameraForeground
    }

    fun resetForNewSession(
        nowMs: Long,
        cameraPackages: Set<String>,
    ) {
        val sanitized = cameraPackages.filterTo(LinkedHashSet()) { isSafePackageName(it) }
        allowedPackages = sanitized
        sessionStartedAtMs = nowMs
        hasObservedCameraForeground = false
        cameraLostSinceMs = null
        lastLossReason = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED
        terminated = false
        // If no camera package allowlist is known at all, fail open rather than deadlocking preview.
        streamingAllowed = sanitized.isEmpty()
    }

    fun updateAllowedPackagesIfEmpty(cameraPackages: Set<String>) {
        if (allowedPackages.isNotEmpty()) {
            return
        }
        val sanitized = cameraPackages.filterTo(LinkedHashSet()) { isSafePackageName(it) }
        if (sanitized.isNotEmpty()) {
            allowedPackages = sanitized
            if (!hasObservedCameraForeground) {
                streamingAllowed = false
            }
        }
    }

    fun evaluate(
        observation: CameraForegroundObservation,
        nowMs: Long,
    ): CameraForegroundEvaluation {
        if (terminated) {
            return CameraForegroundEvaluation(
                decision = CameraForegroundDecision.STOP_SESSION,
                streamingAllowed = false,
                becameAllowed = false,
                becameBlocked = false,
                stopReason = lastLossReason,
            )
        }
        if (sessionStartedAtMs == Long.MIN_VALUE) {
            sessionStartedAtMs = nowMs
        }

        val prevAllowed = streamingAllowed

        // Screen-off always stops preview regardless of package allowlist availability.
        if (observation is CameraForegroundObservation.ScreenOff) {
            return handleUnavailable(
                nowMs = nowMs,
                prevAllowed = prevAllowed,
                lossReason = MediaBridgeContract.REASON_SCREEN_OFF,
            )
        }

        if (allowedPackages.isEmpty() || observation is CameraForegroundObservation.Unknown) {
            cameraLostSinceMs = null
            streamingAllowed = true
            return CameraForegroundEvaluation(
                decision = CameraForegroundDecision.ALLOW_STREAMING,
                streamingAllowed = true,
                becameAllowed = !prevAllowed,
                becameBlocked = false,
            )
        }

        val isCameraVisible = observation is CameraForegroundObservation.VisibleApp &&
            observation.packageName in allowedPackages

        if (isCameraVisible) {
            hasObservedCameraForeground = true
            cameraLostSinceMs = null
            streamingAllowed = true
            return CameraForegroundEvaluation(
                decision = CameraForegroundDecision.ALLOW_STREAMING,
                streamingAllowed = true,
                becameAllowed = !prevAllowed,
                becameBlocked = false,
            )
        }

        return handleUnavailable(
            nowMs = nowMs,
            prevAllowed = prevAllowed,
            lossReason = MediaBridgeContract.REASON_CAMERA_BACKGROUNDED,
        )
    }

    private fun handleUnavailable(
        nowMs: Long,
        prevAllowed: Boolean,
        lossReason: String,
    ): CameraForegroundEvaluation {
        streamingAllowed = false
        val becameBlocked = prevAllowed

        if (!hasObservedCameraForeground) {
            val startupElapsed = (nowMs - sessionStartedAtMs).coerceAtLeast(0L)
            if (startupElapsed >= startupWaitMs) {
                terminated = true
                lastLossReason = MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT
                return CameraForegroundEvaluation(
                    decision = CameraForegroundDecision.STOP_SESSION,
                    streamingAllowed = false,
                    becameAllowed = false,
                    becameBlocked = becameBlocked,
                    stopReason = MediaBridgeContract.REASON_CAMERA_LAUNCH_TIMEOUT,
                )
            }
            return CameraForegroundEvaluation(
                decision = CameraForegroundDecision.HOLD_STREAMING,
                streamingAllowed = false,
                becameAllowed = false,
                becameBlocked = becameBlocked,
            )
        }

        val lostSince = cameraLostSinceMs ?: nowMs.also { cameraLostSinceMs = it }
        lastLossReason = lossReason
        val lostElapsed = (nowMs - lostSince).coerceAtLeast(0L)
        if (lostElapsed >= backgroundGraceMs) {
            terminated = true
            return CameraForegroundEvaluation(
                decision = CameraForegroundDecision.STOP_SESSION,
                streamingAllowed = false,
                becameAllowed = false,
                becameBlocked = becameBlocked,
                stopReason = lossReason,
            )
        }

        return CameraForegroundEvaluation(
            decision = CameraForegroundDecision.HOLD_STREAMING,
            streamingAllowed = false,
            becameAllowed = false,
            becameBlocked = becameBlocked,
        )
    }

    companion object {
        const val DEFAULT_STARTUP_WAIT_MS: Long = 8_000L
        const val DEFAULT_BACKGROUND_GRACE_MS: Long = 1_500L

        private val SAFE_PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")
        private val DISPLAY_HEADER_REGEX = Regex("""mDisplayId=(\d+)""")
        private val CURRENT_FOCUS_REGEX = Regex("""mCurrentFocus=Window\{[^}]*\s+u\d+\s+([^\s}]+)\}""")
        private val FOCUSED_APP_REGEX = Regex("""mFocusedApp=ActivityRecord\{[^}]*\s+u\d+\s+([^\s/}]+)""")

        /** Validates a safe Android package name free of whitespace and shell metacharacters. */
        fun isSafePackageName(pkg: String?): Boolean {
            if (pkg.isNullOrBlank()) {
                return false
            }
            return SAFE_PACKAGE_REGEX.matches(pkg) && !pkg.contains("..")
        }

        /** Parses a comma-separated list of package names, dropping invalid entries. */
        fun parsePackageList(raw: String?): Set<String> {
            if (raw.isNullOrBlank()) {
                return emptySet()
            }
            val result = LinkedHashSet<String>()
            for (part in raw.split(',')) {
                val trimmed = part.trim()
                if (trimmed != "android" && isSafePackageName(trimmed)) {
                    result.add(trimmed)
                }
            }
            return result
        }

        /** Formats sanitized package names as a deterministic comma-separated list. */
        fun formatPackageList(packages: Collection<String>): String {
            val sanitized = LinkedHashSet<String>()
            for (pkg in packages) {
                val trimmed = pkg.trim()
                if (trimmed != "android" && isSafePackageName(trimmed)) {
                    sanitized.add(trimmed)
                }
            }
            return sanitized.joinToString(",")
        }

        /**
         * Builds a single-line control-socket `RECONNECT` command carrying validated optional
         * Bluetooth MAC, session generation, watch plugin package, and camera package allowlist.
         */
        fun formatReconnectCommand(
            mac: String? = null,
            sessionGeneration: Long = 0L,
            pluginPackage: String? = null,
            cameraPackages: Collection<String> = emptyList(),
        ): String {
            val parts = ArrayList<String>(5)
            parts.add("RECONNECT")
            val cleanMac = mac?.trim()?.takeIf { CameraProtocolCodec.isValidBluetoothMac(it) }
            if (cleanMac != null) {
                parts.add("mac=$cleanMac")
            }
            if (sessionGeneration > 0L) {
                parts.add("gen=$sessionGeneration")
            }
            val cleanPlugin = pluginPackage?.trim()?.takeIf { isSafePackageName(it) }
            if (cleanPlugin != null) {
                parts.add("plugin=$cleanPlugin")
            }
            val cleanPkgs = formatPackageList(cameraPackages)
            if (cleanPkgs.isNotEmpty()) {
                parts.add("pkgs=$cleanPkgs")
            }
            return parts.joinToString(" ")
        }

        /**
         * Parses both legacy (`RECONNECT` / `RECONNECT AA:BB:CC:DD:EE:FF`) and structured
         * (`RECONNECT mac=... gen=... plugin=... pkgs=...`) control-socket commands.
         */
        fun parseReconnectCommand(line: String): PreviewReconnectArgs {
            val tokens = line.trim().split(' ').filter { it.isNotEmpty() }
            if (tokens.isEmpty() || !tokens[0].equals("RECONNECT", ignoreCase = true)) {
                return PreviewReconnectArgs()
            }
            var mac: String? = null
            var gen = 0L
            var plugin: String? = null
            var pkgs: Set<String> = emptySet()

            for (idx in 1 until tokens.size) {
                val token = tokens[idx]
                when {
                    token.startsWith("mac=", ignoreCase = true) -> {
                        val candidate = token.substringAfter('=').trim()
                        if (CameraProtocolCodec.isValidBluetoothMac(candidate)) {
                            mac = candidate
                        }
                    }

                    token.startsWith("gen=", ignoreCase = true) -> {
                        val parsed = token.substringAfter('=').trim().toLongOrNull()
                        if (parsed != null && parsed > 0L) {
                            gen = parsed
                        }
                    }

                    token.startsWith("plugin=", ignoreCase = true) -> {
                        val candidate = token.substringAfter('=').trim()
                        if (isSafePackageName(candidate)) {
                            plugin = candidate
                        }
                    }

                    token.startsWith("pkgs=", ignoreCase = true) -> {
                        pkgs = parsePackageList(token.substringAfter('='))
                    }

                    CameraProtocolCodec.isValidBluetoothMac(token) -> {
                        mac = token
                    }
                }
            }

            return PreviewReconnectArgs(
                mac = mac,
                sessionGeneration = gen,
                pluginPackage = plugin,
                cameraPackages = pkgs,
            )
        }

        /**
         * Parses `dumpsys window displays` output as a last-resort foreground probe fallback.
         * Prefers the section matching [preferredDisplayId], falling back to any active focused
         * display section when the preferred display has no focus.
         */
        fun parseDumpsysWindowFocus(
            dumpsysOutput: String,
            preferredDisplayId: Int = 0,
        ): CameraForegroundObservation {
            if (dumpsysOutput.isBlank()) {
                return CameraForegroundObservation.Unknown
            }

            var currentDisplayId = -1
            var preferredCurrentFocus: String? = null
            var preferredFocusedApp: String? = null
            var anyCurrentFocus: String? = null
            var anyFocusedApp: String? = null
            var sawFocusField = false

            for (rawLine in dumpsysOutput.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty()) {
                    continue
                }

                if (line.startsWith("Display:") || line.contains("mDisplayId=")) {
                    val displayMatch = DISPLAY_HEADER_REGEX.find(line)
                    if (displayMatch != null) {
                        currentDisplayId = displayMatch.groupValues[1].toIntOrNull() ?: currentDisplayId
                    }
                }

                if (line.contains("mCurrentFocus=")) {
                    sawFocusField = true
                    if (!line.contains("mCurrentFocus=null")) {
                        val focusMatch = CURRENT_FOCUS_REGEX.find(line)
                        if (focusMatch != null) {
                            val token = focusMatch.groupValues[1].trim()
                            val pkgOrWindow = token.substringBefore('/')
                            if (pkgOrWindow.isNotEmpty()) {
                                if (currentDisplayId == preferredDisplayId && preferredCurrentFocus == null) {
                                    preferredCurrentFocus = pkgOrWindow
                                }
                                if (anyCurrentFocus == null) {
                                    anyCurrentFocus = pkgOrWindow
                                }
                            }
                        }
                    }
                }

                if (line.contains("mFocusedApp=")) {
                    sawFocusField = true
                    if (!line.contains("mFocusedApp=null")) {
                        val appMatch = FOCUSED_APP_REGEX.find(line)
                        if (appMatch != null) {
                            val pkg = appMatch.groupValues[1].trim()
                            if (pkg.isNotEmpty()) {
                                if (currentDisplayId == preferredDisplayId && preferredFocusedApp == null) {
                                    preferredFocusedApp = pkg
                                }
                                if (anyFocusedApp == null) {
                                    anyFocusedApp = pkg
                                }
                            }
                        }
                    }
                }
            }

            val resolvedFocus = preferredCurrentFocus ?: anyCurrentFocus
            if (resolvedFocus != null) {
                return if (isSystemOverlayWindowTitle(resolvedFocus)) {
                    CameraForegroundObservation.NoVisibleApp
                } else {
                    CameraForegroundObservation.VisibleApp(resolvedFocus)
                }
            }

            val resolvedApp = preferredFocusedApp ?: anyFocusedApp
            if (resolvedApp != null) {
                return CameraForegroundObservation.VisibleApp(resolvedApp)
            }

            return if (sawFocusField) {
                CameraForegroundObservation.NoVisibleApp
            } else {
                CameraForegroundObservation.Unknown
            }
        }

        private fun isSystemOverlayWindowTitle(token: String): Boolean {
            return !token.contains('.') ||
                token.equals("NotificationShade", ignoreCase = true) ||
                token.equals("StatusBar", ignoreCase = true) ||
                token.equals("Keyguard", ignoreCase = true) ||
                token.equals("Bouncer", ignoreCase = true)
        }
    }
}
