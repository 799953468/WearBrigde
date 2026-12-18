package com.alfred.wearbridge.core.dnd

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames

/** Persisted ownership marker for wearing-state notification volume muting. */
data class WearingMuteState(
    val mutedByBridge: Boolean = false,
    val savedNotificationVolume: Int = UNSET_VOLUME,
) {
    companion object {
        const val UNSET_VOLUME = -1
    }
}

/** Outcome of evaluating/applying wearing-state auto-mute. */
enum class WearingMuteResult {
    MUTED,
    RESTORED,
    UNCHANGED,
    FAILED,
}

/** Pure decision returned by [WearingMutePolicy.decide]. */
data class WearingMuteDecision(
    val result: WearingMuteResult,
    val targetNotificationVolume: Int? = null,
    val nextState: WearingMuteState,
)

/**
 * Pure JVM-testable policy for "mute phone notification volume while watch is worn and screen is
 * off, and always restore cleanly when removed, screen wakes, watch disconnects, or feature is
 * toggled off".
 */
object WearingMutePolicy {

    fun shouldMuteNow(
        enabled: Boolean,
        isWearing: Boolean?,
        isScreenOn: Boolean,
        isConnected: Boolean,
    ): Boolean = enabled && isConnected && isWearing == true && !isScreenOn

    fun decide(
        enabled: Boolean,
        isWearing: Boolean?,
        isScreenOn: Boolean,
        isConnected: Boolean,
        currentNotificationVolume: Int,
        maxNotificationVolume: Int,
        currentRingerModeNormal: Boolean,
        currentState: WearingMuteState,
    ): WearingMuteDecision {
        val wantMute = shouldMuteNow(
            enabled = enabled,
            isWearing = isWearing,
            isScreenOn = isScreenOn,
            isConnected = isConnected,
        )

        if (wantMute) {
            if (currentState.mutedByBridge) {
                return WearingMuteDecision(
                    result = WearingMuteResult.UNCHANGED,
                    nextState = currentState,
                )
            }
            // Do not take ownership if the phone is already silent/vibrate or volume is already 0.
            if (!currentRingerModeNormal || currentNotificationVolume <= 0) {
                return WearingMuteDecision(
                    result = WearingMuteResult.UNCHANGED,
                    nextState = currentState,
                )
            }
            return WearingMuteDecision(
                result = WearingMuteResult.MUTED,
                targetNotificationVolume = 0,
                nextState = WearingMuteState(
                    mutedByBridge = true,
                    savedNotificationVolume = currentNotificationVolume,
                ),
            )
        }

        // Not wanting mute -> restore if and only if WearBridge muted it.
        if (!currentState.mutedByBridge) {
            return WearingMuteDecision(
                result = WearingMuteResult.UNCHANGED,
                nextState = currentState,
            )
        }

        val clearedState = WearingMuteState(
            mutedByBridge = false,
            savedNotificationVolume = WearingMuteState.UNSET_VOLUME,
        )

        // If the user manually raised notification volume while muted, respect their manual change.
        if (currentNotificationVolume > 0) {
            return WearingMuteDecision(
                result = WearingMuteResult.UNCHANGED,
                nextState = clearedState,
            )
        }

        val restoreVol = currentState.savedNotificationVolume
            .takeIf { it > 0 }
            ?.coerceAtMost(maxNotificationVolume.coerceAtLeast(1))
            ?: return WearingMuteDecision(
                result = WearingMuteResult.UNCHANGED,
                nextState = clearedState,
            )

        return WearingMuteDecision(
            result = WearingMuteResult.RESTORED,
            targetNotificationVolume = restoreVol,
            nextState = clearedState,
        )
    }
}

/** Pure policy for watch Theater Mode -> phone DND/mute coordination with sleep mode. */
enum class TheaterModeAction {
    ENABLE_DND,
    DISABLE_DND,
    NO_OP,
}

object TheaterModePolicy {
    fun decideDndAction(
        theaterModeSyncEnabled: Boolean,
        theaterModeOn: Boolean,
        isWatchSleeping: Boolean,
    ): TheaterModeAction {
        if (!theaterModeSyncEnabled) return TheaterModeAction.NO_OP
        return if (theaterModeOn) {
            TheaterModeAction.ENABLE_DND
        } else if (isWatchSleeping) {
            // Keep sleep DND active if the watch is currently in bedtime/sleep mode.
            TheaterModeAction.NO_OP
        } else {
            TheaterModeAction.DISABLE_DND
        }
    }
}

/** Testable abstraction over Android `AudioManager` / `PowerManager` queries and volume writes. */
interface AudioVolumeGateway {
    fun isScreenInteractive(): Boolean
    fun isRingerModeNormal(): Boolean
    fun getNotificationVolume(): Int
    fun getMaxNotificationVolume(): Int
    fun setNotificationVolume(volume: Int): Boolean
}

/** Production AOSP `AudioManager` + `PowerManager` gateway. */
class AndroidAudioVolumeGateway(context: Context) : AudioVolumeGateway {
    private val appContext = context.applicationContext

    private fun audioManager(): AudioManager? =
        appContext.getSystemService(AudioManager::class.java)

    override fun isScreenInteractive(): Boolean =
        appContext.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    override fun isRingerModeNormal(): Boolean =
        audioManager()?.ringerMode == AudioManager.RINGER_MODE_NORMAL

    override fun getNotificationVolume(): Int =
        audioManager()?.getStreamVolume(AudioManager.STREAM_NOTIFICATION) ?: 0

    override fun getMaxNotificationVolume(): Int =
        audioManager()?.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION) ?: 7

    override fun setNotificationVolume(volume: Int): Boolean {
        val am = audioManager() ?: return false
        if (am.isVolumeFixed) return false
        return try {
            am.setStreamVolume(AudioManager.STREAM_NOTIFICATION, volume, 0)
            true
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "setNotificationVolume($volume) failed", t)
            false
        }
    }
}

/**
 * Stateful AOSP controller that coordinates wearing-state auto-mute (via `AudioManager`) and
 * watch Theater Mode -> phone DND/silence transitions.
 */
class WearingMuteController(
    private val context: Context? = null,
    private val audioGateway: AudioVolumeGateway = AndroidAudioVolumeGateway(
        requireNotNull(context) { "Either context or audioGateway must be provided" },
    ),
    prefsOverride: SharedPreferences? = null,
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(context) { "Either context or prefsOverride must be provided" }
            .applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun currentState(): WearingMuteState = WearingMuteState(
        mutedByBridge = prefs.getBoolean(KEY_MUTED, false),
        savedNotificationVolume = prefs.getInt(KEY_SAVED_VOLUME, WearingMuteState.UNSET_VOLUME),
    )

    @Synchronized
    fun evaluateAndApply(
        config: SyncConfig,
        isWearing: Boolean?,
        isConnected: Boolean,
        screenOnOverride: Boolean? = null,
    ): WearingMuteResult {
        val currentState = currentState()
        val isScreenOn = screenOnOverride ?: audioGateway.isScreenInteractive()
        val decision = WearingMutePolicy.decide(
            enabled = config.wearingAutoMutePhone,
            isWearing = isWearing,
            isScreenOn = isScreenOn,
            isConnected = isConnected,
            currentNotificationVolume = audioGateway.getNotificationVolume(),
            maxNotificationVolume = audioGateway.getMaxNotificationVolume(),
            currentRingerModeNormal = audioGateway.isRingerModeNormal(),
            currentState = currentState,
        )

        val targetVolume = decision.targetNotificationVolume
        if (targetVolume != null) {
            val applied = audioGateway.setNotificationVolume(targetVolume)
            if (!applied) {
                return WearingMuteResult.FAILED
            }
        }

        if (decision.nextState != currentState) {
            saveState(decision.nextState)
        }
        return decision.result
    }

    /** Force-restores notification volume if WearBridge currently holds a mute session. */
    @Synchronized
    fun forceRestoreIfMuted(): WearingMuteResult {
        val currentState = currentState()
        if (!currentState.mutedByBridge) return WearingMuteResult.UNCHANGED
        return evaluateAndApply(
            config = SyncConfig(wearingAutoMutePhone = false),
            isWearing = false,
            isConnected = false,
            screenOnOverride = true,
        )
    }

    /**
     * Applies watch Theater Mode to phone DND (using [DndController] when Notification Policy
     * access is available, otherwise falling back to muting/restoring notification volume).
     */
    fun applyTheaterMode(
        config: SyncConfig,
        theaterModeOn: Boolean,
        isWatchSleeping: Boolean,
    ): DndApplyResult {
        val ctx = context ?: return DndApplyResult.UNCHANGED
        val action = TheaterModePolicy.decideDndAction(
            theaterModeSyncEnabled = config.theaterModeSync,
            theaterModeOn = theaterModeOn,
            isWatchSleeping = isWatchSleeping,
        )
        return when (action) {
            TheaterModeAction.NO_OP -> DndApplyResult.UNCHANGED
            TheaterModeAction.ENABLE_DND -> {
                // Temporarily bypass syncEnabled gate if theaterModeSync itself is explicitly enabled.
                val effectiveConfig = if (config.syncEnabled) config else config.copy(syncEnabled = true)
                DndController.apply(ctx, sleeping = true, config = effectiveConfig)
            }
            TheaterModeAction.DISABLE_DND -> {
                val effectiveConfig = if (config.syncEnabled) config else config.copy(syncEnabled = true)
                DndController.apply(ctx, sleeping = false, config = effectiveConfig)
            }
        }
    }

    private fun saveState(state: WearingMuteState) {
        prefs.edit()
            .putBoolean(KEY_MUTED, state.mutedByBridge)
            .putInt(KEY_SAVED_VOLUME, state.savedNotificationVolume)
            .commit()
    }

    companion object {
        private const val PREFS_NAME = "wearbridge_wearing_mute"
        private const val KEY_MUTED = "muted_by_bridge"
        private const val KEY_SAVED_VOLUME = "saved_notification_volume"
    }
}
