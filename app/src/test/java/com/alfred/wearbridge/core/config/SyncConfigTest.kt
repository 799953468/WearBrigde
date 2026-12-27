package com.alfred.wearbridge.core.config

import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConfigTest {

    @Test
    fun emptyPrefsYieldDefaults() {
        assertEquals(SyncConfig(), SyncConfig.from(FakePrefs()))
    }

    @Test
    fun writeThenReadRoundTripsAllFields() {
        val config = SyncConfig(
            syncEnabled = false,
            sleepToDnd = false,
            watchDndToDnd = false,
            phoneDndToWatch = false,
            dndLevel = DndLevel.ALARMS,
            offDelayMs = 5_000L,
            onlyRestoreOwn = false,
            suppressWindowMs = 30_000L,
            reportEvents = false,
            syncToast = true,
            miHealthSync = false,
            shmRegionUnlock = false,
            shealthRegionUnlock = false,
            watchVendorSpoof = false,
            wearableDeviceUnlock = false,
            wearableRegionUnlock = false,
            spayUpdateCheckDisabled = false,
            spaySkipAccountCheck = false,
            healthAutoSync = false,
            healthSyncIntervalMin = 120,
            alarmSync = false,
            alarmAlertSync = false,
            alarmWatchControl = false,
            unlockShmAgeGate = true,
            unlockSHealthAdvanced = false,
            watchBatteryTelemetry = false,
            watchFullChargeAlert = false,
            watchFullChargeThreshold = 85,
            watchDisconnectAlert = false,
            watchBluetoothBatteryBroadcast = false,
            watchDeviceCenterBridge = false,
            theaterModeSync = false,
            wearingAutoMutePhone = true,
            wifiConfigSyncEnabled = false,
            timerSyncEnabled = false,
            worldClockSyncEnabled = false,
            calendarEnhanceEnabled = false,
            voiceRecorderEnhanceEnabled = false,
            voiceRecorderMiImport = false,
            voiceRecorderExportDir = "/sdcard/Music/Recordings/Standard Recordings",
            cameraControllerEnabled = true,
        )
        val prefs = FakePrefs()
        config.writeTo(prefs.edit()).apply()
        assertEquals(config, SyncConfig.from(prefs))
        // Verify exact coordinated remote pref keys used by Wave 1 & Wave 2 hooks.
        assertTrue(prefs.getBoolean("unlock_shm_age_gate", false))
        assertFalse(prefs.getBoolean("unlock_shealth_advanced", true))
        assertFalse(prefs.getBoolean("timer_sync_enabled", true))
        assertFalse(prefs.getBoolean("world_clock_sync_enabled", true))
        assertFalse(prefs.getBoolean("calendar_enhance_enabled", true))
        assertFalse(prefs.getBoolean("voice_recorder_enhance_enabled", true))
        assertFalse(prefs.getBoolean("voice_recorder_mi_import", true))
        assertEquals(
            "/sdcard/Music/Recordings/Standard Recordings",
            prefs.getString("voice_recorder_export_dir", ""),
        )
        assertTrue(prefs.getBoolean("camera_controller_enabled", false))
        assertFalse(prefs.getBoolean("watch_bt_battery_broadcast", true))
        assertFalse(prefs.getBoolean("watch_device_center_bridge", true))
    }

    @Test
    fun outOfRangeDelaysAreClampedOnReadAndWrite() {
        val prefs = FakePrefs()
        prefs.edit()
            .putLong(SyncConfig.KEY_OFF_DELAY_MS, 999_999L)
            .putLong(SyncConfig.KEY_SUPPRESS_WINDOW_MS, -5L)
            .putInt(SyncConfig.KEY_HEALTH_SYNC_INTERVAL_MIN, 9_999)
            .apply()
        val config = SyncConfig.from(prefs)
        assertEquals(SyncConfig.MAX_OFF_DELAY_MS, config.offDelayMs)
        assertEquals(SyncConfig.MIN_SUPPRESS_WINDOW_MS, config.suppressWindowMs)
        assertEquals(SyncConfig.MAX_HEALTH_SYNC_INTERVAL_MIN, config.healthSyncIntervalMin)

        val negativeIntervalPrefs = FakePrefs()
        negativeIntervalPrefs.edit()
            .putInt(SyncConfig.KEY_HEALTH_SYNC_INTERVAL_MIN, -15)
            .apply()
        assertEquals(
            SyncConfig.MIN_HEALTH_SYNC_INTERVAL_MIN,
            SyncConfig.from(negativeIntervalPrefs).healthSyncIntervalMin,
        )

        val outPrefs = FakePrefs()
        SyncConfig(
            offDelayMs = -100L,
            suppressWindowMs = 500_000L,
            healthSyncIntervalMin = -30,
        )
            .writeTo(outPrefs.edit())
            .apply()
        assertEquals(SyncConfig.MIN_OFF_DELAY_MS, outPrefs.getLong(SyncConfig.KEY_OFF_DELAY_MS, -1L))
        assertEquals(
            SyncConfig.MAX_SUPPRESS_WINDOW_MS,
            outPrefs.getLong(SyncConfig.KEY_SUPPRESS_WINDOW_MS, -1L),
        )
        assertEquals(
            SyncConfig.MIN_HEALTH_SYNC_INTERVAL_MIN,
            outPrefs.getInt(SyncConfig.KEY_HEALTH_SYNC_INTERVAL_MIN, -1),
        )

        val maxOutPrefs = FakePrefs()
        SyncConfig(healthSyncIntervalMin = 1_440)
            .writeTo(maxOutPrefs.edit())
            .apply()
        assertEquals(
            SyncConfig.MAX_HEALTH_SYNC_INTERVAL_MIN,
            maxOutPrefs.getInt(SyncConfig.KEY_HEALTH_SYNC_INTERVAL_MIN, -1),
        )

        val lowThresholdPrefs = FakePrefs()
        lowThresholdPrefs.edit()
            .putInt(SyncConfig.KEY_WATCH_FULL_CHARGE_THRESHOLD, 50)
            .apply()
        assertEquals(
            SyncConfig.MIN_WATCH_FULL_CHARGE_THRESHOLD,
            SyncConfig.from(lowThresholdPrefs).watchFullChargeThreshold,
        )

        val highThresholdPrefs = FakePrefs()
        SyncConfig(watchFullChargeThreshold = 150)
            .writeTo(highThresholdPrefs.edit())
            .apply()
        assertEquals(
            SyncConfig.MAX_WATCH_FULL_CHARGE_THRESHOLD,
            highThresholdPrefs.getInt(SyncConfig.KEY_WATCH_FULL_CHARGE_THRESHOLD, -1),
        )
    }

    @Test
    fun waterPluginIncludedInSupportedWatchPlugins() {
        assertTrue(PackageNames.isWatchPlugin(PackageNames.PLUGIN_WATCH6))
        assertTrue(PackageNames.PLUGIN_WATCH6 in PackageNames.PLUGIN_PACKAGES)
        assertTrue(PackageNames.PLUGIN_WATCH6 in PackageNames.ALL_HOOK_SCOPES)
        assertTrue(PackageNames.isWatchPlugin(PackageNames.HEART_PLUGIN))
        assertTrue(PackageNames.HEART_PLUGIN in PackageNames.PLUGIN_PACKAGES)
        assertTrue(PackageNames.HEART_PLUGIN in PackageNames.ALL_HOOK_SCOPES)
        assertTrue(PackageNames.isWatchPlugin(PackageNames.WATER_PLUGIN))
        assertTrue(PackageNames.WATER_PLUGIN in PackageNames.PLUGIN_PACKAGES)
        assertTrue(PackageNames.WATER_PLUGIN in PackageNames.ALL_HOOK_SCOPES)
        assertTrue(PackageNames.BLUETOOTH in PackageNames.ALL_HOOK_SCOPES)
    }

    @Test
    fun scopeListMatchesAllHookScopes() {
        val stream = javaClass.classLoader!!.getResourceAsStream("META-INF/xposed/scope.list")
        val declared = stream!!.bufferedReader().readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(PackageNames.ALL_HOOK_SCOPES, declared)
    }

    @Test
    fun unknownDndLevelFallsBackToDefault() {
        val prefs = FakePrefs()
        prefs.edit().putString(SyncConfig.KEY_DND_LEVEL, "BOGUS").apply()
        assertEquals(SyncConfig().dndLevel, SyncConfig.from(prefs).dndLevel)
        assertNull(DndLevel.fromName("BOGUS"))
    }

    @Test
    fun defaultChoicesAreOffered() {
        val defaults = SyncConfig()
        assertTrue(defaults.offDelayMs in SyncConfig.OFF_DELAY_CHOICES)
        assertTrue(defaults.suppressWindowMs in SyncConfig.SUPPRESS_WINDOW_CHOICES)
        assertTrue(defaults.healthAutoSync)
        assertEquals(60, defaults.healthSyncIntervalMin)
        assertTrue(defaults.timerSyncEnabled)
        assertTrue(defaults.worldClockSyncEnabled)
        assertTrue(defaults.calendarEnhanceEnabled)
        assertTrue(defaults.voiceRecorderEnhanceEnabled)
        assertTrue(defaults.voiceRecorderMiImport)
        assertFalse(defaults.cameraControllerEnabled)
        val intervalMinutes = SyncConfig.HEALTH_SYNC_INTERVAL_CHOICES.map { it.first }
        assertEquals(listOf(0, 30, 60, 120, 360), intervalMinutes)
        assertTrue(defaults.healthSyncIntervalMin in intervalMinutes)
        assertTrue(
            intervalMinutes.all {
                it in SyncConfig.MIN_HEALTH_SYNC_INTERVAL_MIN..SyncConfig.MAX_HEALTH_SYNC_INTERVAL_MIN
            },
        )
        assertTrue(SyncConfig.HEALTH_SYNC_INTERVAL_CHOICES.all { it.second.isNotBlank() })
    }

    @Test
    fun derivedHelpersReflectFlags() {
        val defaults = SyncConfig()
        assertTrue(defaults.anyWatchToPhone)
        assertEquals(SyncConfig.TOTAL_UNLOCK_SWITCHES, defaults.enabledUnlockCount)

        val noWatchToPhone = defaults.copy(sleepToDnd = false, watchDndToDnd = false)
        assertFalse(noWatchToPhone.anyWatchToPhone)

        val partialUnlock = defaults.copy(
            shmRegionUnlock = false,
            spaySkipAccountCheck = false,
        )
        assertEquals(5, partialUnlock.enabledUnlockCount)
    }

    @Test
    fun themeModeRoundTripsLegacyIntegers() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPrefValue(0))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromPrefValue(1))
        assertEquals(ThemeMode.DARK, ThemeMode.fromPrefValue(2))
        assertEquals(ThemeMode.MONET, ThemeMode.fromPrefValue(3))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPrefValue(99))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromPrefValue(-1))
    }

    /** Minimal in-memory SharedPreferences for pure JVM unit tests. */
    private class FakePrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) =
            map[key] as? Set<String> ?: defValues

        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(
            l: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            l: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) =
                apply { pending[key] = values }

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
