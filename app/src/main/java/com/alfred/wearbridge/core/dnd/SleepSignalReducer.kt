package com.alfred.wearbridge.core.dnd

import com.alfred.wearbridge.core.config.SyncConfig

/** Watch wearable data-layer channels that can trigger phone DND. */
enum class WatchChannel(val dataPath: String) {
    /** Watch sleep mode / bedtime mode. */
    BEDTIME("/w_module_sec_watch_setting/bedtime/turn_on_now"),

    /** Watch manual DND toggle (some models also route sleep mode here). */
    WATCH_DND("/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now"),
    ;

    companion object {
        fun fromPath(path: String?): WatchChannel? =
            path?.let { p -> entries.firstOrNull { it.dataPath == p } }
    }
}

/** Latest observed raw values of the watch channels (null = not observed yet). */
data class WatchChannelSnapshot(
    val bedtime: Boolean? = null,
    val watchDnd: Boolean? = null,
)

/** Concrete transition that the caller should apply via [DndController]. */
data class ApplyDirective(
    val sleeping: Boolean,
    /** False when a wake event arrives before this process ever observed a sleeping state. */
    val wasSleeping: Boolean,
)

/** Side-effect instructions returned by [SleepSignalReducer.onChannelUpdate]. */
data class WatchSignalOutcome(
    val rawStateChanged: Boolean,
    val snapshot: WatchChannelSnapshot,
    val cancelPendingOff: Boolean = false,
    val scheduleOffDelayMs: Long? = null,
    val offToken: Long = 0L,
    val applyNow: ApplyDirective? = null,
)

/**
 * Pure JVM-testable state machine aggregating dual watch channels (`BEDTIME` and `WATCH_DND`)
 * with immediate ON transitions and debounced OFF transitions.
 */
class SleepSignalReducer {
    private val lock = Any()
    private val rawValues = HashMap<WatchChannel, Boolean>(2)
    private var pendingOffToken: Long? = null
    private var nextToken: Long = 0L
    private var lastSent: Boolean? = null

    fun snapshot(): WatchChannelSnapshot = synchronized(lock) { currentSnapshotLocked() }

    /** Evaluates whether the currently observed watch channels count as "sleeping" under [config]. */
    fun isEffectiveSleeping(config: SyncConfig): Boolean = synchronized(lock) {
        isEffectiveSleepingLocked(config)
    }

    /**
     * Records a new raw boolean value for [channel] and computes the required action.
     *
     * Turning ON is immediate and cancels any pending OFF timer; turning OFF schedules a debounced
     * timer carrying a monotonic [WatchSignalOutcome.offToken] to filter watch flapping.
     */
    fun onChannelUpdate(
        channel: WatchChannel,
        value: Boolean,
        config: SyncConfig,
    ): WatchSignalOutcome = synchronized(lock) {
        if (rawValues.put(channel, value) == value) {
            return WatchSignalOutcome(
                rawStateChanged = false,
                snapshot = currentSnapshotLocked(),
            )
        }
        val snap = currentSnapshotLocked()
        if (!config.syncEnabled) {
            return WatchSignalOutcome(rawStateChanged = true, snapshot = snap)
        }

        val sleeping = isEffectiveSleepingLocked(config)
        if (sleeping) {
            val hadPending = pendingOffToken != null
            pendingOffToken = null
            val directive = if (lastSent != true) {
                lastSent = true
                ApplyDirective(sleeping = true, wasSleeping = false)
            } else {
                null
            }
            return WatchSignalOutcome(
                rawStateChanged = true,
                snapshot = snap,
                cancelPendingOff = hadPending,
                applyNow = directive,
            )
        }

        if (pendingOffToken != null) {
            return WatchSignalOutcome(rawStateChanged = true, snapshot = snap)
        }

        val token = ++nextToken
        pendingOffToken = token
        return WatchSignalOutcome(
            rawStateChanged = true,
            snapshot = snap,
            scheduleOffDelayMs = config.offDelayMs,
            offToken = token,
        )
    }

    /**
     * Invoked when a previously scheduled OFF debounce timer fires with [token].
     *
     * Returns an [ApplyDirective] if the timer is still current and the watch is still awake,
     * or null if it was cancelled, superseded, or the watch went back to sleep.
     */
    fun onOffTimerFired(token: Long, config: SyncConfig): ApplyDirective? = synchronized(lock) {
        if (pendingOffToken != token) return null
        pendingOffToken = null
        if (!config.syncEnabled || isEffectiveSleepingLocked(config)) return null
        // Do not skip when lastSent != true: the plugin process may have restarted during sleep,
        // so DndController's persisted managed flag makes the final turn-off decision.
        val wasSleeping = lastSent == true
        lastSent = false
        return ApplyDirective(sleeping = false, wasSleeping = wasSleeping)
    }

    private fun currentSnapshotLocked(): WatchChannelSnapshot = WatchChannelSnapshot(
        bedtime = rawValues[WatchChannel.BEDTIME],
        watchDnd = rawValues[WatchChannel.WATCH_DND],
    )

    private fun isEffectiveSleepingLocked(config: SyncConfig): Boolean =
        (config.sleepToDnd && rawValues[WatchChannel.BEDTIME] == true) ||
            (config.watchDndToDnd && rawValues[WatchChannel.WATCH_DND] == true)

    companion object {
        /**
         * Suppresses noisy "awake + unchanged" reports right after plugin startup before the
         * process has ever observed a sleeping state.
         */
        fun shouldReportWatchToPhone(
            sleeping: Boolean,
            wasSleeping: Boolean,
            result: DndApplyResult,
        ): Boolean = !(!sleeping && !wasSleeping && result == DndApplyResult.UNCHANGED)
    }
}
