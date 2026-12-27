package com.alfred.wearbridge.hook.runtime

import android.content.SharedPreferences
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HookCapabilitiesTest {

    private class FakeSharedPreferences(
        private val values: Map<String, Any?> = emptyMap(),
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String?, defValue: String?): String? =
            if (key != null && values.containsKey(key)) values[key] as? String else defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key != null && values.containsKey(key)) values[key] as? MutableSet<String> else defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (values[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (values[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (values[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (values[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = key != null && values.containsKey(key)
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    @Test
    fun isAdaptedXiaomiDeskClock_returnsFalseWhenAdditionProviderClassAbsent() {
        val loader = HookCapabilitiesTest::class.java.classLoader!!
        assertFalse(HookCapabilities.isAdaptedXiaomiDeskClock(loader))
    }

    @Test
    fun resolveClockBridge_honorsExplicitXiaomiProviderAndCustomFields() {
        var fallbackCalled = false
        val prefs = FakeSharedPreferences(
            mapOf(
                EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID to DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                EffectiveConfig.KEY_CAP_CLOCK_PACKAGE to PackageNames.DESKCLOCK,
                EffectiveConfig.KEY_CAP_CLOCK_AUTHORITY to AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY,
            ),
        )
        val target = HookCapabilities.resolveClockBridge(prefs) {
            fallbackCalled = true
            false
        }
        assertNotNull(target)
        assertEquals(DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK, target!!.providerId)
        assertEquals(PackageNames.DESKCLOCK, target.packageName)
        assertEquals(AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY, target.authority)
        assertEquals(AlarmBridgeContract.DESKCLOCK_BRIDGE_URI, target.bridgeUri)
        assertFalse("Fallback must not run when cap_clock_provider_id is present", fallbackCalled)
    }

    @Test
    fun resolveClockBridge_returnsNullWithoutFallbackWhenExplicitlyEmptyOrUnadapted() {
        var fallbackCalls = 0
        val emptyPrefs = FakeSharedPreferences(
            mapOf(EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID to ""),
        )
        assertNull(
            HookCapabilities.resolveClockBridge(emptyPrefs) {
                fallbackCalls++
                true
            },
        )

        val otherPrefs = FakeSharedPreferences(
            mapOf(EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID to "aosp_deskclock"),
        )
        assertNull(
            HookCapabilities.resolveClockBridge(otherPrefs) {
                fallbackCalls++
                true
            },
        )
        assertEquals(0, fallbackCalls)
    }

    @Test
    fun resolveClockBridge_usesColdStartFallbackWhenKeyMissing() {
        val legacyPrefs = FakeSharedPreferences(emptyMap())

        val xiaomiResolved = HookCapabilities.resolveClockBridge(legacyPrefs) { true }
        assertNotNull(xiaomiResolved)
        assertEquals(DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK, xiaomiResolved!!.providerId)
        assertEquals(PackageNames.DESKCLOCK, xiaomiResolved.packageName)
        assertEquals(AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY, xiaomiResolved.authority)

        assertNull(HookCapabilities.resolveClockBridge(legacyPrefs) { false })
        assertNull(HookCapabilities.resolveClockBridge(legacyPrefs) { null })
        assertNull(HookCapabilities.resolveClockBridge(null) { false })
    }

    @Test
    fun isHealthSinkReady_respectsExplicitSnapshotAndFallsBackWhenMissing() {
        var fallbackCalls = 0
        val readyPrefs = FakeSharedPreferences(
            mapOf(EffectiveConfig.KEY_CAP_HEALTH_SINK_READY to true),
        )
        val notReadyPrefs = FakeSharedPreferences(
            mapOf(EffectiveConfig.KEY_CAP_HEALTH_SINK_READY to false),
        )
        assertTrue(HookCapabilities.isHealthSinkReady(readyPrefs) { fallbackCalls++; false })
        assertFalse(HookCapabilities.isHealthSinkReady(notReadyPrefs) { fallbackCalls++; true })
        assertEquals(0, fallbackCalls)

        val missingPrefs = FakeSharedPreferences(emptyMap())
        assertTrue(HookCapabilities.isHealthSinkReady(missingPrefs) { true })
        assertFalse(HookCapabilities.isHealthSinkReady(missingPrefs) { false })
        assertFalse(HookCapabilities.isHealthSinkReady(null) { false })
    }

    @Test
    fun voiceRecorderMiImport_requiresSwitchAndXiaomiRomOrLegacyMissingKey() {
        // HyperOS & MIUI with switch on -> true
        for (family in listOf(RomFamily.HYPER_OS, RomFamily.MIUI)) {
            val prefs = FakeSharedPreferences(
                mapOf(
                    MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true,
                    EffectiveConfig.KEY_CAP_ROM_FAMILY to family.name,
                ),
            )
            assertTrue("Expected true for $family", HookCapabilities.shouldTriggerVoiceRecorderMiImport(prefs))
        }

        // Non-Xiaomi ROM families with switch on -> false
        for (family in listOf(
            RomFamily.PIXEL_AOSP,
            RomFamily.COLOR_OS,
            RomFamily.ORIGIN_OS,
            RomFamily.FLYME,
            RomFamily.OTHER_AOSP,
        )) {
            val prefs = FakeSharedPreferences(
                mapOf(
                    MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true,
                    EffectiveConfig.KEY_CAP_ROM_FAMILY to family.name,
                ),
            )
            assertFalse("Expected false for $family", HookCapabilities.shouldTriggerVoiceRecorderMiImport(prefs))
        }

        // HyperOS with switch explicitly disabled -> false
        val disabledOnHyperOs = FakeSharedPreferences(
            mapOf(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to false,
                EffectiveConfig.KEY_CAP_ROM_FAMILY to RomFamily.HYPER_OS.name,
            ),
        )
        assertFalse(HookCapabilities.shouldTriggerVoiceRecorderMiImport(disabledOnHyperOs))

        // Legacy upgrade: cap_rom_family absent -> preserves switch behavior
        val legacyOn = FakeSharedPreferences(
            mapOf(MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true),
        )
        val legacyOff = FakeSharedPreferences(
            mapOf(MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to false),
        )
        assertTrue(HookCapabilities.shouldTriggerVoiceRecorderMiImport(legacyOn))
        assertFalse(HookCapabilities.shouldTriggerVoiceRecorderMiImport(legacyOff))
        assertTrue(HookCapabilities.shouldTriggerVoiceRecorderMiImport(null))
    }

    @Test
    fun voiceRecorderExport_honorsExplicitRecorderExportReadySnapshotAcrossAllRoms() {
        val colorOsReady = FakeSharedPreferences(
            mapOf(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true,
                EffectiveConfig.KEY_CAP_ROM_FAMILY to RomFamily.COLOR_OS.name,
                EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY to true,
            ),
        )
        assertTrue(HookCapabilities.shouldTriggerVoiceRecorderMiImport(colorOsReady))

        val pixelCustomReady = FakeSharedPreferences(
            mapOf(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true,
                EffectiveConfig.KEY_CAP_ROM_FAMILY to RomFamily.PIXEL_AOSP.name,
                EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY to true,
            ),
        )
        assertTrue(HookCapabilities.shouldTriggerVoiceRecorderMiImport(pixelCustomReady))

        val colorOsNotReady = FakeSharedPreferences(
            mapOf(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to true,
                EffectiveConfig.KEY_CAP_ROM_FAMILY to RomFamily.COLOR_OS.name,
                EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY to false,
            ),
        )
        assertFalse(HookCapabilities.shouldTriggerVoiceRecorderMiImport(colorOsNotReady))

        val colorOsSwitchOff = FakeSharedPreferences(
            mapOf(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT to false,
                EffectiveConfig.KEY_CAP_ROM_FAMILY to RomFamily.COLOR_OS.name,
                EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY to true,
            ),
        )
        assertFalse(HookCapabilities.shouldTriggerVoiceRecorderMiImport(colorOsSwitchOff))
    }
}
