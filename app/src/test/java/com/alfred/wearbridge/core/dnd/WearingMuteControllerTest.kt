package com.alfred.wearbridge.core.dnd

import android.content.SharedPreferences
import com.alfred.wearbridge.core.config.SyncConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearingMuteControllerTest {

    @Test
    fun mutesWhenWearingAndScreenOffAndRestoresOnScreenOn() {
        val gateway = FakeAudioGateway(screenOn = false, ringerNormal = true, volume = 5)
        val controller = WearingMuteController(
            audioGateway = gateway,
            prefsOverride = FakePrefs(),
        )
        val config = SyncConfig(wearingAutoMutePhone = true)

        val muteResult = controller.evaluateAndApply(config, isWearing = true, isConnected = true)
        assertEquals(WearingMuteResult.MUTED, muteResult)
        assertEquals(0, gateway.volume)
        assertTrue(controller.currentState().mutedByBridge)
        assertEquals(5, controller.currentState().savedNotificationVolume)

        // Screen wakes -> restores exact previous notification volume.
        gateway.screenOn = true
        val restoreResult = controller.evaluateAndApply(config, isWearing = true, isConnected = true)
        assertEquals(WearingMuteResult.RESTORED, restoreResult)
        assertEquals(5, gateway.volume)
        assertFalse(controller.currentState().mutedByBridge)
    }

    @Test
    fun restoresCleanlyWhenWatchRemovedDisconnectedOrToggledOff() {
        val scenarios = listOf(
            Triple(SyncConfig(wearingAutoMutePhone = true), false, true),  // watch removed
            Triple(SyncConfig(wearingAutoMutePhone = true), true, false),  // watch disconnected
            Triple(SyncConfig(wearingAutoMutePhone = false), true, true),  // feature toggled off
        )
        for ((nextConfig, nextWearing, nextConnected) in scenarios) {
            val gateway = FakeAudioGateway(screenOn = false, ringerNormal = true, volume = 6)
            val controller = WearingMuteController(audioGateway = gateway, prefsOverride = FakePrefs())
            assertEquals(
                WearingMuteResult.MUTED,
                controller.evaluateAndApply(
                    SyncConfig(wearingAutoMutePhone = true),
                    isWearing = true,
                    isConnected = true,
                ),
            )
            assertEquals(0, gateway.volume)

            val restored = controller.evaluateAndApply(
                config = nextConfig,
                isWearing = nextWearing,
                isConnected = nextConnected,
            )
            assertEquals(WearingMuteResult.RESTORED, restored)
            assertEquals(6, gateway.volume)
            assertFalse(controller.currentState().mutedByBridge)
        }
    }

    @Test
    fun doesNotTakeOwnershipWhenAlreadySilentOrUserManuallyRaisedVolume() {
        val silentGateway = FakeAudioGateway(screenOn = false, ringerNormal = false, volume = 5)
        val silentController = WearingMuteController(audioGateway = silentGateway, prefsOverride = FakePrefs())
        assertEquals(
            WearingMuteResult.UNCHANGED,
            silentController.evaluateAndApply(
                SyncConfig(wearingAutoMutePhone = true),
                isWearing = true,
                isConnected = true,
            ),
        )
        assertFalse(silentController.currentState().mutedByBridge)

        // User manually raises volume while muted -> restore clears ownership without overwriting.
        val gateway = FakeAudioGateway(screenOn = false, ringerNormal = true, volume = 4)
        val controller = WearingMuteController(audioGateway = gateway, prefsOverride = FakePrefs())
        assertEquals(
            WearingMuteResult.MUTED,
            controller.evaluateAndApply(
                SyncConfig(wearingAutoMutePhone = true),
                isWearing = true,
                isConnected = true,
            ),
        )
        gateway.volume = 7 // User manually raised volume.
        gateway.screenOn = true
        val res = controller.evaluateAndApply(
            SyncConfig(wearingAutoMutePhone = true),
            isWearing = true,
            isConnected = true,
        )
        assertEquals(WearingMuteResult.UNCHANGED, res)
        assertEquals(7, gateway.volume)
        assertFalse(controller.currentState().mutedByBridge)
    }

    @Test
    fun theaterModePolicyRespectsSleepDndAndFeatureToggle() {
        assertEquals(
            TheaterModeAction.ENABLE_DND,
            TheaterModePolicy.decideDndAction(
                theaterModeSyncEnabled = true,
                theaterModeOn = true,
                isWatchSleeping = false,
            ),
        )
        assertEquals(
            TheaterModeAction.DISABLE_DND,
            TheaterModePolicy.decideDndAction(
                theaterModeSyncEnabled = true,
                theaterModeOn = false,
                isWatchSleeping = false,
            ),
        )
        assertEquals(
            TheaterModeAction.NO_OP,
            TheaterModePolicy.decideDndAction(
                theaterModeSyncEnabled = true,
                theaterModeOn = false,
                isWatchSleeping = true,
            ),
        )
        assertEquals(
            TheaterModeAction.NO_OP,
            TheaterModePolicy.decideDndAction(
                theaterModeSyncEnabled = false,
                theaterModeOn = true,
                isWatchSleeping = false,
            ),
        )
    }

    @Test
    fun purePolicyClampsRestoredVolumeToMax() {
        val decision = WearingMutePolicy.decide(
            enabled = true,
            isWearing = false,
            isScreenOn = false,
            isConnected = true,
            currentNotificationVolume = 0,
            maxNotificationVolume = 7,
            currentRingerModeNormal = true,
            currentState = WearingMuteState(mutedByBridge = true, savedNotificationVolume = 15),
        )
        assertEquals(WearingMuteResult.RESTORED, decision.result)
        assertEquals(7, decision.targetNotificationVolume)
        assertFalse(decision.nextState.mutedByBridge)
    }

    @Test
    fun purePolicyNoOpsWhenWearingUnknown() {
        val decision = WearingMutePolicy.decide(
            enabled = true,
            isWearing = null,
            isScreenOn = false,
            isConnected = true,
            currentNotificationVolume = 5,
            maxNotificationVolume = 7,
            currentRingerModeNormal = true,
            currentState = WearingMuteState(),
        )
        assertEquals(WearingMuteResult.UNCHANGED, decision.result)
        assertNull(decision.targetNotificationVolume)
    }

    private class FakeAudioGateway(
        var screenOn: Boolean,
        var ringerNormal: Boolean,
        var volume: Int,
        var maxVolume: Int = 7,
    ) : AudioVolumeGateway {
        override fun isScreenInteractive(): Boolean = screenOn
        override fun isRingerModeNormal(): Boolean = ringerNormal
        override fun getNotificationVolume(): Int = volume
        override fun getMaxNotificationVolume(): Int = maxVolume
        override fun setNotificationVolume(volume: Int): Boolean {
            this.volume = volume
            return true
        }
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
