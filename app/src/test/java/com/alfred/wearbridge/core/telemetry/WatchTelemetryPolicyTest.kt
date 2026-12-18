package com.alfred.wearbridge.core.telemetry

import android.content.SharedPreferences
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.telemetry.WatchTelemetryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTelemetryPolicyTest {

    @Test
    fun chargingShowsOngoingAndTriggersFullAlertOncePerCycle() {
        val config = SyncConfig(
            watchBatteryTelemetry = true,
            watchFullChargeAlert = true,
            watchFullChargeThreshold = 95,
        )
        val initial = WatchTelemetryState(connectionType = WatchConnectionType.BLUETOOTH)

        // Charging at 80% -> show ongoing, no full alert.
        val t1 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = initial,
            sample = WatchBatterySample(
                batteryLevel = 80,
                chargingState = WatchChargingState.CHARGING,
                remainingTimeMs = 30 * 60_000,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 1_000L,
        )
        assertTrue(t1.showChargingOngoing)
        assertFalse(t1.triggerFullChargeAlert)
        assertFalse(t1.nextState.fullChargeAlertedForCycle)

        // Charging crosses 95% threshold -> fires full-charge alert ONCE.
        val t2 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = t1.nextState,
            sample = WatchBatterySample(
                batteryLevel = 95,
                chargingState = WatchChargingState.CHARGING,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 2_000L,
        )
        assertTrue(t2.showChargingOngoing)
        assertTrue(t2.triggerFullChargeAlert)
        assertTrue(t2.nextState.fullChargeAlertedForCycle)

        // Subsequent update at 100% FULL in same charging cycle -> does NOT fire again.
        val t3 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = t2.nextState,
            sample = WatchBatterySample(
                batteryLevel = 100,
                chargingState = WatchChargingState.FULL,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 3_000L,
        )
        assertTrue(t3.showChargingOngoing)
        assertFalse(t3.triggerFullChargeAlert)

        // Unplugging cancels ongoing & resets latch.
        val t4 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = t3.nextState,
            sample = WatchBatterySample(
                batteryLevel = 99,
                chargingState = WatchChargingState.DISCHARGING,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 4_000L,
        )
        assertFalse(t4.showChargingOngoing)
        assertTrue(t4.cancelChargingOngoing)
        assertTrue(t4.cancelFullChargeAlert)
        assertFalse(t4.nextState.fullChargeAlertedForCycle)
    }

    @Test
    fun protectedFullAt85PercentTriggersAlertRegardlessOf100Threshold() {
        val config = SyncConfig(
            watchBatteryTelemetry = true,
            watchFullChargeAlert = true,
            watchFullChargeThreshold = 100,
        )
        val t = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = WatchTelemetryState(connectionType = WatchConnectionType.BLUETOOTH),
            sample = WatchBatterySample(
                batteryLevel = 85,
                chargingState = WatchChargingState.PROTECTED_FULL,
                isProtectedFully = true,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 10_000L,
        )
        assertTrue(t.triggerFullChargeAlert)
        assertTrue(t.nextState.isProtectedFully)
        val (title, _) = WatchTelemetryPolicy.buildFullChargeCopy(t.nextState)
        assertTrue(title.contains("85%"))
        assertTrue(title.contains("保护"))
    }

    @Test
    fun disconnectAlertFiresOnDropAndHonorsCooldownAndReconnectCancel() {
        val config = SyncConfig(watchDisconnectAlert = true)
        val connected = WatchTelemetryState(
            batteryLevel = 72,
            connectionType = WatchConnectionType.BLUETOOTH,
        )

        val dropped = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = connected,
            sample = WatchBatterySample(connectionType = WatchConnectionType.DISCONNECTED),
            config = config,
            nowMs = 100_000L,
        )
        assertTrue(dropped.triggerDisconnectAlert)
        assertEquals(WatchConnectionType.DISCONNECTED, dropped.connectionChangedTo)
        assertTrue(dropped.cancelChargingOngoing)

        // Explicit disconnect message within cooldown window is suppressed.
        val dup = WatchTelemetryPolicy.evaluateExplicitDisconnectAlert(
            previous = dropped.nextState,
            config = config,
            nowMs = 105_000L,
        )
        assertFalse(dup.triggerDisconnectAlert)

        // Reconnect cancels disconnect alert and reports connection change.
        val reconnected = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = dropped.nextState,
            sample = WatchBatterySample(connectionType = WatchConnectionType.BLUETOOTH),
            config = config,
            nowMs = 120_000L,
        )
        assertTrue(reconnected.cancelDisconnectAlert)
        assertEquals(WatchConnectionType.BLUETOOTH, reconnected.connectionChangedTo)
    }

    @Test
    fun hyperOsFocusPayloadContainsValidProgressAndIslandFields() {
        val state = WatchTelemetryState(
            batteryLevel = 64,
            chargingState = WatchChargingState.CHARGING,
            remainingTimeMs = 85 * 60_000,
            connectionType = WatchConnectionType.BLUETOOTH,
        )
        assertEquals("1 小时 25 分", WatchTelemetryPolicy.formatRemainingDuration(85 * 60_000))
        assertEquals("45 分钟", WatchTelemetryPolicy.formatRemainingDuration(45 * 60_000))
        assertEquals("2 小时", WatchTelemetryPolicy.formatRemainingDuration(120 * 60_000))
        assertNull(WatchTelemetryPolicy.formatRemainingDuration(0))

        val payload = WatchTelemetryPolicy.buildHyperOsFocusPayload(state)
        assertTrue(payload.contains("\"param_v2\""))
        assertTrue(payload.contains("\"progress\":64"))
        assertTrue(payload.contains("\"param_island\""))
        assertTrue(payload.contains("64%"))
    }

    @Test
    fun watchTelemetryStoreRoundTripsFullState() {
        val prefs = FakePrefs()
        val store = WatchTelemetryStore(prefsOverride = prefs)
        val saved = WatchTelemetryState(
            batteryLevel = 88,
            chargingState = WatchChargingState.CHARGING,
            remainingTimeMs = 1_200_000,
            remainingTimeInPsmMs = 2_400_000,
            isPsm = true,
            isProtectedFully = false,
            connectionType = WatchConnectionType.BLUETOOTH,
            isWearing = true,
            wristDetectionEnabled = true,
            theaterModeEnabled = false,
            deviceId = "AA:BB:CC:DD:EE:FF",
            nodeId = "node-1",
            updatedAtMs = 999_000L,
            lastDisconnectedAtMs = 500_000L,
            lastFullChargeAlertAtMs = 400_000L,
            fullChargeAlertedForCycle = true,
        )
        store.save(saved)

        val reloaded = WatchTelemetryStore(prefsOverride = prefs)
        assertEquals(saved, reloaded.current())
    }

    private class FakePrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()
        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) = map[key] as? Set<String> ?: defValues
        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clear) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                pending.clear()
            }
        }
    }
}
