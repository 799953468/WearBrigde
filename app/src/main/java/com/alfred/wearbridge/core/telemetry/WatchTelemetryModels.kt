package com.alfred.wearbridge.core.telemetry

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily

/** Active live charging notification/capsule engine selected for the host ROM & Android SDK. */
enum class ChargingCapsuleMode(val displayLabel: String) {
    HYPEROS_FOCUS("HyperOS 超级岛 / 焦点通知"),
    COLOROS_FLUID_CLOUD("ColorOS 流体云 / 实时更新"),
    ORIGINOS_ATOMIC_ISLAND("OriginOS 原子岛"),
    ANDROID_LIVE_UPDATE("Android 实时更新胶囊"),
    STANDARD_PROGRESS("标准常驻进度通知"),
}

/**
 * Samsung `MainBatteryInfo.chargingState` codes verified against
 * `com.samsung.android.companionservice.service.MainBatteryCompanion`.
 */
enum class WatchChargingState(val samsungCode: Int, val label: String) {
    UNKNOWN(-1, "未知"),
    CHARGING(2, "充电中"),
    DISCHARGING(3, "未充电"),
    PROTECTED_FULL(4, "充电保护已满"),
    FULL(5, "已充满"),
    ;

    val isPlugged: Boolean
        get() = this == CHARGING || this == PROTECTED_FULL || this == FULL

    val isFullState: Boolean
        get() = this == PROTECTED_FULL || this == FULL

    companion object {
        fun fromSamsung(code: Int): WatchChargingState =
            entries.firstOrNull { it.samsungCode == code } ?: UNKNOWN

        fun fromName(name: String?): WatchChargingState =
            name?.let { target -> entries.firstOrNull { it.name == target } } ?: UNKNOWN
    }
}

/**
 * Samsung `MainBatteryInfo.connectionType` codes verified against
 * `MainBatteryCompanion` (`CONNECTED_BT = 1`, `CONNECTED_CLOUD = 2`, `DISCONNECTED = 3`).
 */
enum class WatchConnectionType(val samsungCode: Int, val label: String) {
    UNKNOWN(-1, "未知"),
    BLUETOOTH(1, "蓝牙已连接"),
    CLOUD(2, "云端连接"),
    DISCONNECTED(3, "已断开"),
    ;

    val isConnected: Boolean
        get() = this == BLUETOOTH || this == CLOUD

    companion object {
        fun fromSamsung(code: Int): WatchConnectionType =
            entries.firstOrNull { it.samsungCode == code } ?: UNKNOWN

        fun fromName(name: String?): WatchConnectionType =
            name?.let { target -> entries.firstOrNull { it.name == target } } ?: UNKNOWN
    }
}

/** Snapshot of watch battery, charging, wearing, theater-mode, and connection telemetry. */
data class WatchTelemetryState(
    val batteryLevel: Int = -1,
    val chargingState: WatchChargingState = WatchChargingState.UNKNOWN,
    val remainingTimeMs: Int = -1,
    val remainingTimeInPsmMs: Int = -1,
    val isPsm: Boolean = false,
    val isProtectedFully: Boolean = false,
    val connectionType: WatchConnectionType = WatchConnectionType.UNKNOWN,
    val isWearing: Boolean? = null,
    val wristDetectionEnabled: Boolean? = null,
    val theaterModeEnabled: Boolean? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val nodeId: String? = null,
    val updatedAtMs: Long = 0L,
    val lastDisconnectedAtMs: Long = 0L,
    val lastFullChargeAlertAtMs: Long = 0L,
    val fullChargeAlertedForCycle: Boolean = false,
) {
    val hasBatteryLevel: Boolean
        get() = batteryLevel in 0..100

    val isCharging: Boolean
        get() = chargingState.isPlugged

    val isEffectivelyFull: Boolean
        get() = chargingState.isFullState || isProtectedFully

    val isDisconnected: Boolean
        get() = connectionType == WatchConnectionType.DISCONNECTED

    val effectiveRemainingTimeMs: Int
        get() = if (isPsm && remainingTimeInPsmMs > 0) remainingTimeInPsmMs else remainingTimeMs
}

/** Incoming battery/connection update payload parsed from a hook broadcast. */
data class WatchBatterySample(
    val batteryLevel: Int = -1,
    val chargingState: WatchChargingState = WatchChargingState.UNKNOWN,
    val remainingTimeMs: Int = -1,
    val remainingTimeInPsmMs: Int = -1,
    val isPsm: Boolean? = null,
    val isProtectedFully: Boolean = false,
    val connectionType: WatchConnectionType = WatchConnectionType.UNKNOWN,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val nodeId: String? = null,
)

/** Pure-JVM notification & automation transition produced by [WatchTelemetryPolicy]. */
data class WatchTelemetryTransition(
    val nextState: WatchTelemetryState,
    val showChargingOngoing: Boolean = false,
    val cancelChargingOngoing: Boolean = false,
    val triggerFullChargeAlert: Boolean = false,
    val cancelFullChargeAlert: Boolean = false,
    val triggerDisconnectAlert: Boolean = false,
    val cancelDisconnectAlert: Boolean = false,
    val connectionChangedTo: WatchConnectionType? = null,
    val psmChangedTo: Boolean? = null,
)

/**
 * Pure JVM-testable policy engine for watch battery telemetry, full-charge alerts,
 * disconnection alerts, and HyperOS Focus Notification JSON generation.
 */
object WatchTelemetryPolicy {
    const val DISCONNECT_ALERT_COOLDOWN_MS = 15_000L
    private const val FULL_CHARGE_HYSTERESIS_PERCENT = 5

    fun evaluateBatteryUpdate(
        previous: WatchTelemetryState,
        sample: WatchBatterySample,
        config: SyncConfig,
        nowMs: Long,
    ): WatchTelemetryTransition {
        val nextLevel = when {
            sample.batteryLevel in 0..100 -> sample.batteryLevel
            else -> previous.batteryLevel
        }
        val nextConnection = when {
            sample.connectionType != WatchConnectionType.UNKNOWN -> sample.connectionType
            else -> previous.connectionType
        }
        val nextCharging = when {
            nextConnection == WatchConnectionType.DISCONNECTED -> WatchChargingState.UNKNOWN
            sample.chargingState != WatchChargingState.UNKNOWN -> sample.chargingState
            else -> previous.chargingState
        }
        val nextRemaining = if (sample.remainingTimeMs >= 0) sample.remainingTimeMs else previous.remainingTimeMs
        val nextRemainingPsm = if (sample.remainingTimeInPsmMs >= 0) {
            sample.remainingTimeInPsmMs
        } else {
            previous.remainingTimeInPsmMs
        }
        val nextPsm = sample.isPsm ?: previous.isPsm
        val nextProtectedFull = if (nextCharging == WatchChargingState.DISCHARGING || nextConnection == WatchConnectionType.DISCONNECTED) {
            false
        } else {
            sample.isProtectedFully || nextCharging == WatchChargingState.PROTECTED_FULL
        }

        val threshold = config.watchFullChargeThreshold.coerceIn(
            SyncConfig.MIN_WATCH_FULL_CHARGE_THRESHOLD,
            SyncConfig.MAX_WATCH_FULL_CHARGE_THRESHOLD,
        )

        // Reset the once-per-charge-cycle latch when unplugged, disconnected, or actively charging
        // from below hysteresis. Never reset while the watch still reports FULL / PROTECTED_FULL,
        // otherwise natural trickle-down under a lower watch-side charge cap (e.g. 90% -> 88%)
        // re-triggers the full-charge alert on every telemetry tick.
        val isStillFullOrProtected = nextCharging.isFullState || nextProtectedFull
        val cycleReset = nextCharging == WatchChargingState.DISCHARGING ||
            nextConnection == WatchConnectionType.DISCONNECTED ||
            (!isStillFullOrProtected && nextLevel in 0 until (threshold - FULL_CHARGE_HYSTERESIS_PERCENT))

        val alreadyAlerted = if (cycleReset) false else previous.fullChargeAlertedForCycle

        val reachedFull = nextConnection != WatchConnectionType.DISCONNECTED &&
            (nextCharging.isFullState || nextProtectedFull ||
                (nextCharging == WatchChargingState.CHARGING && nextLevel >= threshold))

        val triggerFullAlert = config.watchBatteryTelemetry &&
            config.watchFullChargeAlert &&
            reachedFull &&
            !alreadyAlerted

        val cancelFullAlert = nextCharging == WatchChargingState.DISCHARGING ||
            nextConnection == WatchConnectionType.DISCONNECTED

        val connectionChanged = nextConnection != WatchConnectionType.UNKNOWN &&
            nextConnection != previous.connectionType

        val wasConnected = previous.connectionType.isConnected
        val cooldownElapsed = previous.lastDisconnectedAtMs == 0L ||
            (nowMs - previous.lastDisconnectedAtMs) >= DISCONNECT_ALERT_COOLDOWN_MS

        val triggerDisconnect = config.watchDisconnectAlert &&
            nextConnection == WatchConnectionType.DISCONNECTED &&
            wasConnected &&
            cooldownElapsed

        val cancelDisconnect = nextConnection.isConnected && previous.isDisconnected

        val showCharging = config.watchBatteryTelemetry &&
            nextConnection != WatchConnectionType.DISCONNECTED &&
            nextCharging.isPlugged &&
            nextLevel in 0..100

        val nextState = previous.copy(
            batteryLevel = nextLevel,
            chargingState = nextCharging,
            remainingTimeMs = nextRemaining,
            remainingTimeInPsmMs = nextRemainingPsm,
            isPsm = nextPsm,
            isProtectedFully = nextProtectedFull,
            connectionType = nextConnection,
            deviceId = sample.deviceId?.takeIf { it.isNotBlank() } ?: previous.deviceId,
            deviceName = sample.deviceName?.takeIf { it.isNotBlank() } ?: previous.deviceName,
            nodeId = sample.nodeId?.takeIf { it.isNotBlank() } ?: previous.nodeId,
            updatedAtMs = nowMs,
            lastDisconnectedAtMs = if (triggerDisconnect) nowMs else previous.lastDisconnectedAtMs,
            lastFullChargeAlertAtMs = if (triggerFullAlert) nowMs else previous.lastFullChargeAlertAtMs,
            fullChargeAlertedForCycle = alreadyAlerted || triggerFullAlert,
        )

        val psmChanged = if (sample.isPsm != null && sample.isPsm != previous.isPsm) {
            sample.isPsm
        } else {
            null
        }

        return WatchTelemetryTransition(
            nextState = nextState,
            showChargingOngoing = showCharging,
            cancelChargingOngoing = !showCharging,
            triggerFullChargeAlert = triggerFullAlert,
            cancelFullChargeAlert = cancelFullAlert,
            triggerDisconnectAlert = triggerDisconnect,
            cancelDisconnectAlert = cancelDisconnect,
            connectionChangedTo = if (connectionChanged) nextConnection else null,
            psmChangedTo = psmChanged,
        )
    }

    /** Handles an explicit `/disconnection_alert/message_to_gw` signal from the watch. */
    fun evaluateExplicitDisconnectAlert(
        previous: WatchTelemetryState,
        config: SyncConfig,
        nowMs: Long,
    ): WatchTelemetryTransition {
        val cooldownElapsed = previous.lastDisconnectedAtMs == 0L ||
            (nowMs - previous.lastDisconnectedAtMs) >= DISCONNECT_ALERT_COOLDOWN_MS
        val trigger = config.watchDisconnectAlert && cooldownElapsed
        val nextState = previous.copy(
            connectionType = WatchConnectionType.DISCONNECTED,
            chargingState = WatchChargingState.UNKNOWN,
            isProtectedFully = false,
            updatedAtMs = nowMs,
            lastDisconnectedAtMs = if (trigger) nowMs else previous.lastDisconnectedAtMs,
        )
        return WatchTelemetryTransition(
            nextState = nextState,
            showChargingOngoing = false,
            cancelChargingOngoing = true,
            triggerDisconnectAlert = trigger,
            connectionChangedTo = if (previous.connectionType != WatchConnectionType.DISCONNECTED) {
                WatchConnectionType.DISCONNECTED
            } else {
                null
            },
        )
    }

    /** Formats a positive millisecond duration into concise Chinese text (e.g. "1 小时 25 分"). */
    fun formatRemainingDuration(durationMs: Int): String? {
        if (durationMs <= 0) return null
        val totalMinutes = (durationMs / 60_000).coerceAtLeast(1)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "$hours 小时 $minutes 分"
            hours > 0 -> "$hours 小时"
            else -> "$minutes 分钟"
        }
    }

    fun buildChargingNotificationCopy(state: WatchTelemetryState): Pair<String, String> {
        val level = state.batteryLevel.coerceIn(0, 100)
        val title = when {
            state.isProtectedFully || state.chargingState == WatchChargingState.PROTECTED_FULL ->
                "手表充电保护已满 · $level%"
            state.chargingState == WatchChargingState.FULL || level >= 100 ->
                "手表已充满 · $level%"
            else -> "手表正在充电 · $level%"
        }
        val parts = ArrayList<String>(3)
        if (!state.isEffectivelyFull) {
            formatRemainingDuration(state.effectiveRemainingTimeMs)?.let { remaining ->
                if (state.chargingState == WatchChargingState.CHARGING) {
                    parts.add("预计还需 $remaining 充满")
                } else {
                    parts.add("预计续航/剩余 $remaining")
                }
            }
        }
        if (state.isPsm) {
            parts.add("省电模式已开启")
        }
        if (state.connectionType == WatchConnectionType.CLOUD) {
            parts.add("云端连接")
        }
        val content = if (parts.isEmpty()) {
            if (state.isEffectivelyFull) "可取下手表佩戴" else "Galaxy Watch 电量实时同步中"
        } else {
            parts.joinToString(" · ")
        }
        return title to content
    }

    fun buildFullChargeCopy(state: WatchTelemetryState): Pair<String, String> {
        val level = state.batteryLevel.coerceIn(0, 100)
        val title = if (state.isProtectedFully || state.chargingState == WatchChargingState.PROTECTED_FULL) {
            "手表已达到充电保护上限（$level%）"
        } else {
            "手表已充满电（$level%）"
        }
        val content = if (state.isPsm) {
            "电量已充至 $level%，当前仍处于省电模式，可取下手表"
        } else {
            "Galaxy Watch 电量已达 $level%，可以取下佩戴了"
        }
        return title to content
    }

    fun buildDisconnectCopy(state: WatchTelemetryState): Pair<String, String> {
        val title = "手表蓝牙连接已断开"
        val content = if (state.hasBatteryLevel) {
            "Galaxy Watch 已与手机断开连接（断连前电量 ${state.batteryLevel}%）"
        } else {
            "Galaxy Watch 已与手机断开连接，请检查手表是否在身边"
        }
        return title to content
    }

    /** Minimum interval between OriginOS Atomic Island updates (system enforces 10s rate limit). */
    const val ORIGINOS_MIN_UPDATE_INTERVAL_MS = 10_000L

    /** Resolves which live charging notification/capsule channel should be used on [profile]. */
    fun resolveChargingCapsuleMode(profile: DeviceProfile): ChargingCapsuleMode {
        return when {
            profile.supportsHyperOsFocus -> ChargingCapsuleMode.HYPEROS_FOCUS
            profile.romFamily == RomFamily.COLOR_OS && profile.supportsAndroidLiveUpdates -> {
                ChargingCapsuleMode.COLOROS_FLUID_CLOUD
            }
            profile.supportsOriginOsAtomicIsland -> ChargingCapsuleMode.ORIGINOS_ATOMIC_ISLAND
            profile.supportsAndroidLiveUpdates -> ChargingCapsuleMode.ANDROID_LIVE_UPDATE
            else -> ChargingCapsuleMode.STANDARD_PROGRESS
        }
    }

    /**
     * Concise status-bar pill label for Android 16+ Live Updates (`setShortCriticalText`),
     * staying well within the status-chip character budget.
     */
    fun buildLiveUpdateShortCriticalText(state: WatchTelemetryState): String {
        val level = state.batteryLevel.coerceIn(0, 100)
        return if (state.isEffectivelyFull) {
            "满$level%"
        } else {
            "$level%"
        }
    }

    /**
     * Returns true when an intermediate OriginOS Atomic Island update should be skipped to stay
     * within the system's 10-second update cadence limit without suppressing initial creation or
     * full-charge transitions.
     */
    fun shouldThrottleOriginOsAtomicUpdate(
        lastSentAtMs: Long,
        nowMs: Long,
        previousLevel: Int,
        currentLevel: Int,
        previousFull: Boolean,
        currentFull: Boolean,
    ): Boolean {
        if (lastSentAtMs <= 0L) {
            return false
        }
        if (currentFull && !previousFull) {
            return false
        }
        if (currentLevel == previousLevel && currentFull == previousFull) {
            return true
        }
        return (nowMs - lastSentAtMs) < ORIGINOS_MIN_UPDATE_INTERVAL_MS
    }

    /**
     * Builds the Xiaomi HyperOS Focus Notification (`miui.focus.param`) JSON payload for live
     * watch charging/battery status. Pure-JVM string construction avoids Android `org.json` stubs.
     */
    fun buildHyperOsFocusPayload(state: WatchTelemetryState): String {
        val level = state.batteryLevel.coerceIn(0, 100)
        val (title, content) = buildChargingNotificationCopy(state)
        val eta = if (!state.isEffectivelyFull && state.chargingState == WatchChargingState.CHARGING) {
            formatRemainingDuration(state.effectiveRemainingTimeMs)
        } else {
            null
        }
        val shortLabel = if (state.isEffectivelyFull) {
            "满电 $level%"
        } else if (eta != null) {
            "充电 $level% · 剩 $eta"
        } else {
            "充电 $level%"
        }
        val watchLabel = state.deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: "Galaxy Watch"
        val islandRightSub = when {
            state.isEffectivelyFull -> "已满"
            eta != null -> "剩$eta"
            else -> "充电中"
        }
        val accentHex = if (state.isEffectivelyFull) "#FF2E7D32" else "#FF0D84FF"
        return buildString {
            append("{\"param_v2\":{")
            append("\"business\":\"wearbridge_watch_battery\",")
            append("\"ticker\":\"").append(escapeJson(shortLabel)).append("\",")
            append("\"enableFloat\":false,")
            append("\"updatable\":true,")
            append("\"baseInfo\":{")
            append("\"type\":1,")
            append("\"title\":\"").append(escapeJson(title)).append("\",")
            append("\"content\":\"").append(escapeJson(content)).append("\",")
            append("\"colorTitle\":\"").append(accentHex).append("\"")
            append("},")
            append("\"progressInfo\":{")
            append("\"progress\":").append(level).append(",")
            append("\"colorProgress\":\"").append(accentHex).append("\"")
            append("},")
            append("\"param_island\":{")
            append("\"islandProperty\":1,")
            append("\"highlightColor\":\"").append(accentHex).append("\",")
            append("\"smallIslandArea\":{")
            append("\"combinePicInfo\":{\"title\":\"").append(escapeJson("$level%")).append("\"}")
            append("},")
            append("\"bigIslandArea\":{")
            append("\"imageTextInfoLeft\":{\"textInfo\":{\"title\":\"").append(escapeJson(watchLabel)).append("\"")
            if (eta != null) {
                append(",\"content\":\"").append(escapeJson("预计还需 $eta")).append("\"")
            }
            append("}},")
            append("\"sameWidthDigitInfo\":{\"digit\":\"").append(level).append("%\",\"content\":\"")
                .append(escapeJson(islandRightSub)).append("\"}")
            append("}")
            append("}")
            append("}}")
        }
    }

    private fun escapeJson(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        append(ch)
                    }
                }
            }
        }
    }
}
