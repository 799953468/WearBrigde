package com.alfred.wearbridge.core

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConfigTest {

    @Test
    fun emptyPrefsYieldDefaults() {
        assertEquals(SyncConfig(), SyncConfig.from(FakePrefs()))
    }

    @Test
    fun writeThenReadRoundTrips() {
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
            watchVendorSpoof = false,
        )
        val prefs = FakePrefs()
        config.writeTo(prefs.edit()).apply()
        assertEquals(config, SyncConfig.from(prefs))
    }

    @Test
    fun outOfRangeDelaysAreClamped() {
        val prefs = FakePrefs()
        prefs.edit()
            .putLong(SyncConfig.KEY_OFF_DELAY_MS, 999_999L)
            .putLong(SyncConfig.KEY_SUPPRESS_WINDOW_MS, -5L)
            .apply()
        val config = SyncConfig.from(prefs)
        assertEquals(60_000L, config.offDelayMs)
        assertEquals(0L, config.suppressWindowMs)
    }

    @Test
    fun unknownDndLevelFallsBackToDefault() {
        val prefs = FakePrefs()
        prefs.edit().putString(SyncConfig.KEY_DND_LEVEL, "BOGUS").apply()
        assertEquals(SyncConfig().dndLevel, SyncConfig.from(prefs).dndLevel)
    }

    @Test
    fun defaultChoicesAreOffered() {
        val defaults = SyncConfig()
        assertTrue(defaults.offDelayMs in SyncConfig.OFF_DELAY_CHOICES)
        assertTrue(defaults.suppressWindowMs in SyncConfig.SUPPRESS_WINDOW_CHOICES)
    }

    /** Minimal in-memory SharedPreferences; android.jar stubs can't be used in local unit tests. */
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
