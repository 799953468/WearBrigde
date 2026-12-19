package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.TriState
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reactive persistent store for live Galaxy Watch telemetry (battery, charging, PSM, connection,
 * wearing state, and theater mode).
 *
 * Uses synchronous `commit()` writes so background broadcast receiver updates survive immediate
 * HyperOS process freeze.
 */
class WatchTelemetryStore(
    context: Context? = null,
    prefsOverride: SharedPreferences? = null,
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(context) { "Either context or prefsOverride must be provided" }
            .applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<WatchTelemetryState> = _state.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _state.value = load()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun current(): WatchTelemetryState = _state.value

    @Synchronized
    fun save(next: WatchTelemetryState) {
        prefs.edit()
            .putInt(KEY_BATTERY_LEVEL, next.batteryLevel)
            .putString(KEY_CHARGING_STATE, next.chargingState.name)
            .putInt(KEY_REMAINING_TIME_MS, next.remainingTimeMs)
            .putInt(KEY_REMAINING_TIME_PSM_MS, next.remainingTimeInPsmMs)
            .putBoolean(KEY_IS_PSM, next.isPsm)
            .putBoolean(KEY_IS_PROTECTED_FULL, next.isProtectedFully)
            .putString(KEY_CONNECTION_TYPE, next.connectionType.name)
            .putInt(KEY_IS_WEARING, TriState.encode(next.isWearing))
            .putInt(KEY_WRIST_DETECTION, TriState.encode(next.wristDetectionEnabled))
            .putInt(KEY_THEATER_MODE, TriState.encode(next.theaterModeEnabled))
            .putString(KEY_DEVICE_ID, next.deviceId)
            .putString(KEY_DEVICE_NAME, next.deviceName)
            .putString(KEY_NODE_ID, next.nodeId)
            .putLong(KEY_UPDATED_AT_MS, next.updatedAtMs)
            .putLong(KEY_LAST_DISCONNECTED_AT_MS, next.lastDisconnectedAtMs)
            .putLong(KEY_LAST_FULL_ALERT_AT_MS, next.lastFullChargeAlertAtMs)
            .putBoolean(KEY_FULL_ALERTED_CYCLE, next.fullChargeAlertedForCycle)
            .commit()
        _state.value = next
    }

    @Synchronized
    fun updateWearing(
        isWearing: Boolean? = null,
        wristDetectionEnabled: Boolean? = null,
        nodeId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): WatchTelemetryState {
        val prev = current()
        val next = prev.copy(
            isWearing = isWearing ?: prev.isWearing,
            wristDetectionEnabled = wristDetectionEnabled ?: prev.wristDetectionEnabled,
            nodeId = nodeId?.takeIf { it.isNotBlank() } ?: prev.nodeId,
            updatedAtMs = nowMs,
        )
        save(next)
        return next
    }

    @Synchronized
    fun updateTheaterMode(
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): WatchTelemetryState {
        val next = current().copy(
            theaterModeEnabled = enabled,
            updatedAtMs = nowMs,
        )
        save(next)
        return next
    }

    private fun load(): WatchTelemetryState = WatchTelemetryState(
        batteryLevel = prefs.getInt(KEY_BATTERY_LEVEL, -1),
        chargingState = WatchChargingState.fromName(prefs.getString(KEY_CHARGING_STATE, null)),
        remainingTimeMs = prefs.getInt(KEY_REMAINING_TIME_MS, -1),
        remainingTimeInPsmMs = prefs.getInt(KEY_REMAINING_TIME_PSM_MS, -1),
        isPsm = prefs.getBoolean(KEY_IS_PSM, false),
        isProtectedFully = prefs.getBoolean(KEY_IS_PROTECTED_FULL, false),
        connectionType = WatchConnectionType.fromName(prefs.getString(KEY_CONNECTION_TYPE, null)),
        isWearing = TriState.decode(prefs.getInt(KEY_IS_WEARING, TriState.UNKNOWN)),
        wristDetectionEnabled = TriState.decode(prefs.getInt(KEY_WRIST_DETECTION, TriState.UNKNOWN)),
        theaterModeEnabled = TriState.decode(prefs.getInt(KEY_THEATER_MODE, TriState.UNKNOWN)),
        deviceId = prefs.getString(KEY_DEVICE_ID, null),
        deviceName = prefs.getString(KEY_DEVICE_NAME, null),
        nodeId = prefs.getString(KEY_NODE_ID, null),
        updatedAtMs = prefs.getLong(KEY_UPDATED_AT_MS, 0L),
        lastDisconnectedAtMs = prefs.getLong(KEY_LAST_DISCONNECTED_AT_MS, 0L),
        lastFullChargeAlertAtMs = prefs.getLong(KEY_LAST_FULL_ALERT_AT_MS, 0L),
        fullChargeAlertedForCycle = prefs.getBoolean(KEY_FULL_ALERTED_CYCLE, false),
    )

    companion object {
        private const val PREFS_NAME = "watch_telemetry"
        private const val KEY_BATTERY_LEVEL = "battery_level"
        private const val KEY_CHARGING_STATE = "charging_state"
        private const val KEY_REMAINING_TIME_MS = "remaining_time_ms"
        private const val KEY_REMAINING_TIME_PSM_MS = "remaining_time_psm_ms"
        private const val KEY_IS_PSM = "is_psm"
        private const val KEY_IS_PROTECTED_FULL = "is_protected_full"
        private const val KEY_CONNECTION_TYPE = "connection_type"
        private const val KEY_IS_WEARING = "is_wearing"
        private const val KEY_WRIST_DETECTION = "wrist_detection"
        private const val KEY_THEATER_MODE = "theater_mode"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_NODE_ID = "node_id"
        private const val KEY_UPDATED_AT_MS = "updated_at_ms"
        private const val KEY_LAST_DISCONNECTED_AT_MS = "last_disconnected_at_ms"
        private const val KEY_LAST_FULL_ALERT_AT_MS = "last_full_alert_at_ms"
        private const val KEY_FULL_ALERTED_CYCLE = "full_alerted_cycle"
    }
}
