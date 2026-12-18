package com.alfred.wearbridge.core.clock

import com.alfred.wearbridge.core.health.PureJson
import java.util.Locale

/**
 * Snapshot of a ringing phone timer sent from `DeskClockTimerHook` to `WatchTimerHook`.
 */
data class BridgeTimerAlert(
    val inputTimerMillis: Long,
    val label: String,
    val alertStartedAtMs: Long,
    val completedTimers: Int = 1,
)

/**
 * Snapshot of Xiaomi DeskClock's persisted timer state (`TimerDao.getTimer`).
 */
data class BridgeTimerState(
    val state: Int,
    val durationMs: Long,
    val remainMs: Long,
    val endTimeMs: Long,
    val label: String,
) {
    companion object {
        const val STATE_STOP = 0
        const val STATE_RUNNING = 1
        const val STATE_PAUSE = 2
        const val STATE_TIME_OFF = 3
    }
}

/**
 * Commands sent by the Galaxy Watch over DataLayer `/w_timer/` paths.
 */
enum class WatchTimerCommand {
    DISMISS,
    RESTART,
    FORWARD_TO_PHONE,
}

/**
 * Pure-JVM presentation model for a live countdown notification bridged to the watch
 * immediately when a phone timer starts or pauses.
 */
data class TimerLiveCardSpec(
    val title: String,
    val text: String,
    val shortCriticalText: String,
    val showChronometer: Boolean,
    val chronometerCountDown: Boolean,
    val whenMs: Long,
    val isPaused: Boolean,
    val needsShortCountdownTicker: Boolean = false,
    val primaryActionCmd: String,
    val primaryActionTitle: String,
    val secondaryActionCmd: String,
    val secondaryActionTitle: String,
)

/**
 * Pure-JVM codec and protocol mapper between Xiaomi DeskClock timers and Samsung Watch
 * `TimerDataLayerUtil` / `TimerSyncService` payloads.
 */
object TimerProtocolCodec {
    const val PATH_WATCH_TIMER_DISMISS = "/w_timer/dismiss"
    const val PATH_WATCH_TIMER_RESTART = "/w_timer/restart"
    const val PATH_WATCH_TIMER_FORWARD_TO_PHONE = "/w_timer/for_phone"

    const val SAMSUNG_TIMER_STOPPED_PAYLOAD = "Timer Stopped case"
    const val SAMSUNG_TIMER_MUTED_PAYLOAD = "Timer Muted case"

    /** Matches Xiaomi `TimerDao.TIMER_MIN_LENGTH` and `TimerDao.TIMER_MAX_LENGTH`. */
    const val MIN_TIMER_DURATION_MS = 1_000L
    const val MAX_TIMER_DURATION_MS = 86_400_000L

    /**
     * Samsung One UI Watch `SecClockworkSysUi` (`wh/a.setupLiveUpdateChronometer`) checks
     * `(when - now) / 60_000L > 0` with integer division. Adding a 5-second margin guarantees
     * that a 1-minute timer arriving after BLE latency (~59.7s) uses our live short-text ticker
     * instead of showing no time at all, while >= 65s timers use the watch's native zero-traffic
     * `%tH:%tM:%tS` chronometer.
     */
    const val NATIVE_WATCH_CHRONOMETER_MIN_REMAINING_MS = 65_000L

    fun parseWatchPath(path: String?): WatchTimerCommand? = when (path) {
        PATH_WATCH_TIMER_DISMISS -> WatchTimerCommand.DISMISS
        PATH_WATCH_TIMER_RESTART -> WatchTimerCommand.RESTART
        PATH_WATCH_TIMER_FORWARD_TO_PHONE -> WatchTimerCommand.FORWARD_TO_PHONE
        else -> null
    }

    /**
     * Builds the exact JSON payload expected by Samsung's
     * `TimerDataLayerUtil.Companion.sendMessageAllTimerStarted(context, data, listener)`
     * (verified against `TimerActionReceiver.handleTimerStartedAction` and `TImerConstants`).
     */
    fun toSamsungTimerStartedJson(alert: BridgeTimerAlert): String {
        val sb = StringBuilder(128)
        sb.append('{')
        PureJson.appendKey(sb, "inputTimerMillis", first = true)
        sb.append(alert.inputTimerMillis.coerceAtLeast(0L))
        PureJson.appendKey(sb, "onGoingTimerName")
        PureJson.appendString(sb, alert.label)
        PureJson.appendKey(sb, "currentTime")
        sb.append(alert.alertStartedAtMs.coerceAtLeast(0L))
        PureJson.appendKey(sb, "completedTimers")
        sb.append(alert.completedTimers.coerceAtLeast(1))
        sb.append('}')
        return sb.toString()
    }

    fun encodeBridgeAlert(alert: BridgeTimerAlert): String = toSamsungTimerStartedJson(alert)

    fun decodeBridgeAlert(json: String?): BridgeTimerAlert? {
        if (json.isNullOrBlank()) return null
        val root = try {
            PureJson.parse(json) as? Map<*, *>
        } catch (_: Throwable) {
            null
        } ?: return null
        val inputTimerMillis = (root["inputTimerMillis"] as? Number)?.toLong() ?: 0L
        val label = (root["onGoingTimerName"] as? String).orEmpty()
        val currentTime = (root["currentTime"] as? Number)?.toLong() ?: 0L
        val completedTimers = ((root["completedTimers"] as? Number)?.toInt() ?: 1).coerceAtLeast(1)
        return BridgeTimerAlert(
            inputTimerMillis = inputTimerMillis.coerceAtLeast(0L),
            label = label,
            alertStartedAtMs = currentTime.coerceAtLeast(0L),
            completedTimers = completedTimers,
        )
    }

    fun encodeTimerState(state: BridgeTimerState): String {
        val sb = StringBuilder(128)
        sb.append('{')
        PureJson.appendKey(sb, "state", first = true)
        sb.append(state.state)
        PureJson.appendKey(sb, "durationMs")
        sb.append(state.durationMs.coerceAtLeast(0L))
        PureJson.appendKey(sb, "remainMs")
        sb.append(state.remainMs.coerceAtLeast(0L))
        PureJson.appendKey(sb, "endTimeMs")
        sb.append(state.endTimeMs.coerceAtLeast(0L))
        PureJson.appendKey(sb, "label")
        PureJson.appendString(sb, state.label)
        sb.append('}')
        return sb.toString()
    }

    fun decodeTimerState(json: String?): BridgeTimerState? {
        if (json.isNullOrBlank()) return null
        val root = try {
            PureJson.parse(json) as? Map<*, *>
        } catch (_: Throwable) {
            null
        } ?: return null
        return BridgeTimerState(
            state = (root["state"] as? Number)?.toInt() ?: BridgeTimerState.STATE_STOP,
            durationMs = ((root["durationMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            remainMs = ((root["remainMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            endTimeMs = ((root["endTimeMs"] as? Number)?.toLong() ?: 0L).coerceAtLeast(0L),
            label = (root["label"] as? String).orEmpty(),
        )
    }

    /**
     * Picks a valid restart duration within Xiaomi `TimerDao`'s accepted range
     * (`1_000L..86_400_000L`), trying [preferredMs] first then [fallbackMs].
     */
    fun sanitizeRestartDurationMs(preferredMs: Long, fallbackMs: Long = 0L): Long? {
        if (preferredMs in MIN_TIMER_DURATION_MS..MAX_TIMER_DURATION_MS) return preferredMs
        if (fallbackMs in MIN_TIMER_DURATION_MS..MAX_TIMER_DURATION_MS) return fallbackMs
        return null
    }

    /** Formats a timer duration in ms as `MM:SS` or `H:MM:SS` for human-readable status/logs. */
    fun formatDurationLabel(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L) + 500L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Builds the watch live countdown card spec for [state], or returns `null` when [state]
     * represents a stopped/finished timer whose live card should be removed.
     */
    fun buildLiveCardSpec(
        state: BridgeTimerState,
        nowMs: Long = System.currentTimeMillis(),
    ): TimerLiveCardSpec? {
        val cleanLabel = state.label.trim()
        val title = cleanLabel.ifEmpty { "倒计时" }
        return when (state.state) {
            BridgeTimerState.STATE_RUNNING -> {
                val effectiveEndMs = when {
                    state.endTimeMs > nowMs -> state.endTimeMs
                    state.remainMs > 0L -> nowMs + state.remainMs
                    state.durationMs > 0L -> nowMs + state.durationMs
                    else -> return null
                }
                val remainingMs = (effectiveEndMs - nowMs).coerceAtLeast(0L)
                val totalMs = state.durationMs.takeIf { it > 0L } ?: remainingMs
                val totalLabel = formatDurationLabel(totalMs)
                val useNativeChronometer = remainingMs >= NATIVE_WATCH_CHRONOMETER_MIN_REMAINING_MS
                // Leave `shortCriticalText` blank for >= 65s timers so `SecClockworkSysUi` activates
                // its native live ticking `%tH:%tM:%tS` chronometer; for < 65s timers provide live
                // `MM:SS` text refreshed by `WatchTimerHook`'s short ticker.
                val shortText = if (useNativeChronometer) {
                    ""
                } else {
                    formatDurationLabel(remainingMs)
                }
                TimerLiveCardSpec(
                    title = title,
                    text = "计时中 · 共 $totalLabel",
                    shortCriticalText = shortText,
                    showChronometer = true,
                    chronometerCountDown = true,
                    whenMs = effectiveEndMs,
                    isPaused = false,
                    needsShortCountdownTicker = !useNativeChronometer && remainingMs > 0L,
                    primaryActionCmd = ClockBridgeContract.CMD_TIMER_PAUSE,
                    primaryActionTitle = "暂停",
                    secondaryActionCmd = ClockBridgeContract.CMD_TIMER_CANCEL,
                    secondaryActionTitle = "取消",
                )
            }

            BridgeTimerState.STATE_PAUSE -> {
                val remainMs = state.remainMs.coerceAtLeast(0L)
                val remainLabel = formatDurationLabel(remainMs)
                val totalPart = state.durationMs.takeIf { it > 0L }?.let {
                    " / ${formatDurationLabel(it)}"
                }.orEmpty()
                TimerLiveCardSpec(
                    title = title,
                    text = "已暂停 · 剩余 $remainLabel$totalPart",
                    shortCriticalText = "暂停 $remainLabel",
                    showChronometer = false,
                    chronometerCountDown = false,
                    whenMs = 0L,
                    isPaused = true,
                    primaryActionCmd = ClockBridgeContract.CMD_TIMER_RESUME,
                    primaryActionTitle = "继续",
                    secondaryActionCmd = ClockBridgeContract.CMD_TIMER_CANCEL,
                    secondaryActionTitle = "取消",
                )
            }

            else -> null
        }
    }
}
