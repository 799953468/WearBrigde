package com.alfred.wearbridge.core.platform

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePlatformContractTest {

    @Test
    fun deviceProfile_classifiesRomFamilyFromSystemProperties_notHardwareBrand() {
        // Xiaomi hardware running AOSP/LineageOS must NOT be classified as MIUI/HyperOS.
        val xiaomiAosp = DeviceProfile.detectFromProperties(
            props = emptyMap(),
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            model = "23116PN5BC",
            sdkInt = 35,
        )
        assertEquals(RomFamily.OTHER_AOSP, xiaomiAosp.romFamily)
        assertFalse(xiaomiAosp.isXiaomiRom)
        assertFalse(xiaomiAosp.supportsHyperOsFocus)
        assertEquals("Android 15 (Xiaomi)", xiaomiAosp.displayLabel)

        val hyperOs = DeviceProfile.detectFromProperties(
            props = mapOf(
                "ro.mi.os.version.name" to "OS2.0.102.0",
                "ro.miui.ui.version.name" to "V816",
            ),
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            model = "24129PN74C",
            sdkInt = 35,
        )
        assertEquals(RomFamily.HYPER_OS, hyperOs.romFamily)
        assertTrue(hyperOs.isXiaomiRom)
        assertTrue(hyperOs.supportsHyperOsFocus)
        assertEquals("HyperOS 2.0.102.0", hyperOs.displayLabel)

        val miui = DeviceProfile.detectFromProperties(
            props = mapOf("ro.miui.ui.version.name" to "V140"),
            manufacturer = "Xiaomi",
            sdkInt = 34,
        )
        assertEquals(RomFamily.MIUI, miui.romFamily)
        assertTrue(miui.isXiaomiRom)
        assertFalse(miui.supportsHyperOsFocus)
        assertEquals("MIUI 140", miui.displayLabel)

        val colorOs = DeviceProfile.detectFromProperties(
            props = mapOf("ro.build.version.oplusrom" to "V15.0.0"),
            manufacturer = "OnePlus",
            sdkInt = 35,
        )
        assertEquals(RomFamily.COLOR_OS, colorOs.romFamily)
        assertFalse(colorOs.isXiaomiRom)
        assertEquals("ColorOS 15.0.0", colorOs.displayLabel)

        val originOs = DeviceProfile.detectFromProperties(
            props = mapOf("ro.vivo.os.version" to "5.0"),
            manufacturer = "vivo",
            sdkInt = 35,
        )
        assertEquals(RomFamily.ORIGIN_OS, originOs.romFamily)
        assertEquals("OriginOS 5.0", originOs.displayLabel)

        val flyme = DeviceProfile.detectFromProperties(
            props = mapOf("ro.flyme.version.id" to "11.0"),
            manufacturer = "Meizu",
            sdkInt = 34,
        )
        assertEquals(RomFamily.FLYME, flyme.romFamily)
        assertEquals("Flyme 11.0", flyme.displayLabel)

        val magicOs = DeviceProfile.detectFromProperties(
            props = mapOf("ro.build.version.magic" to "MagicOS 9.0"),
            manufacturer = "HONOR",
            sdkInt = 35,
        )
        assertEquals(RomFamily.MAGIC_OS, magicOs.romFamily)
        assertEquals("MagicOS 9.0", magicOs.displayLabel)

        val nothingOs = DeviceProfile.detectFromProperties(
            props = mapOf("ro.nothing.version.id" to "3.0"),
            manufacturer = "Nothing",
            brand = "Nothing",
            sdkInt = 36,
        )
        assertEquals(RomFamily.NOTHING_OS, nothingOs.romFamily)
        assertEquals("Nothing OS 3.0", nothingOs.displayLabel)
        assertTrue(nothingOs.supportsAndroidLiveUpdates)
        assertTrue(nothingOs.supportsLiveChargingCapsule)

        val pixel = DeviceProfile.detectFromProperties(
            props = emptyMap(),
            manufacturer = "Google",
            brand = "google",
            model = "Pixel 9 Pro",
            sdkInt = 36,
        )
        assertEquals(RomFamily.PIXEL_AOSP, pixel.romFamily)
        assertFalse(pixel.isXiaomiRom)
        assertEquals("Android 16 (Pixel)", pixel.displayLabel)
    }

    @Test
    fun deviceCapabilities_unknownIsConservative() {
        val unknown = DeviceCapabilities.unknown(sdkInt = 35)
        assertEquals(RomFamily.OTHER_AOSP, unknown.profile.romFamily)
        assertFalse(unknown.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH))
        assertFalse(unknown.isAvailable(CapabilityId.CLOCK_ALARM_BRIDGE))
        assertFalse(unknown.isAvailable(CapabilityId.HYPEROS_DEVICE_CENTER))
        assertNull(unknown.providerOf(CapabilityId.CLOCK_ALARM_BRIDGE))
        assertNull(unknown.hostPackageOf(CapabilityId.BT_BATTERY_BROADCAST))
        assertEquals(
            CapabilityAvailability.MISSING_PREREQUISITE,
            unknown.availabilityOf(CapabilityId.HYPEROS_FOCUS_NOTIFICATION),
        )
    }

    @Test
    fun effectiveConfig_gatesUpgradingNonXiaomiUserWithoutMutatingRawSyncConfig() {
        val legacyRaw = SyncConfig() // Upgrading user with legacy all-true defaults.
        val pixelCaps = buildPixelCapabilities()
        val effective = EffectiveConfig(raw = legacyRaw, capabilities = pixelCaps)

        // Raw user config remains untouched.
        assertTrue(effective.raw.miHealthSync)
        assertTrue(effective.raw.alarmSync)
        assertTrue(effective.raw.watchDeviceCenterBridge)
        assertTrue(effective.raw.voiceRecorderMiImport)

        // Effective execution flags gracefully degrade to false on Pixel.
        assertFalse(effective.miHealthSync)
        assertFalse(effective.healthAutoSync)
        assertFalse(effective.alarmSync)
        assertFalse(effective.alarmAlertSync)
        assertFalse(effective.alarmWatchControl)
        assertFalse(effective.timerSyncEnabled)
        assertFalse(effective.worldClockSyncEnabled)
        assertFalse(effective.watchDeviceCenterBridge)
        assertFalse(effective.voiceRecorderMiImport)
        assertFalse(effective.voiceRecorderAutoArchive)
        assertFalse(effective.hyperOsFocusNotification)

        // Universal Bluetooth battery & camera remain available on Pixel.
        assertTrue(effective.watchBluetoothBatteryBridge)
        assertEquals(PackageNames.GOOGLE_BLUETOOTH, effective.bluetoothHostPackage)
        assertEquals("", effective.clockProviderId)
        assertEquals("", effective.clockHostPackage)
        assertEquals("", effective.clockBridgeAuthority)

        val snapshot = effective.toCapabilitySnapshot()
        assertEquals(EffectiveConfig.CAP_SCHEMA_VERSION, snapshot[EffectiveConfig.KEY_CAP_SCHEMA_VERSION])
        assertEquals(RomFamily.PIXEL_AOSP.name, snapshot[EffectiveConfig.KEY_CAP_ROM_FAMILY])
        assertEquals("", snapshot[EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID])
        assertEquals("", snapshot[EffectiveConfig.KEY_CAP_CLOCK_PACKAGE])
        assertEquals("", snapshot[EffectiveConfig.KEY_CAP_CLOCK_AUTHORITY])
        assertEquals(PackageNames.GOOGLE_BLUETOOTH, snapshot[EffectiveConfig.KEY_CAP_BT_PACKAGE])
        assertEquals(false, snapshot[EffectiveConfig.KEY_CAP_HEALTH_SINK_READY])
        assertEquals(false, snapshot[EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY])
    }

    @Test
    fun effectiveConfig_enablesAllBridgesAndPublishesFullSnapshotOnHyperOs() {
        val hyperCaps = buildHyperOsCapabilities()
        val effective = EffectiveConfig(raw = SyncConfig(), capabilities = hyperCaps)

        assertTrue(effective.miHealthSync)
        assertTrue(effective.healthAutoSync)
        assertTrue(effective.alarmSync)
        assertTrue(effective.alarmAlertSync)
        assertTrue(effective.alarmWatchControl)
        assertTrue(effective.timerSyncEnabled)
        assertTrue(effective.worldClockSyncEnabled)
        assertTrue(effective.watchDeviceCenterBridge)
        assertTrue(effective.voiceRecorderMiImport)
        assertTrue(effective.watchBluetoothBatteryBridge)
        assertTrue(effective.hyperOsFocusNotification)
        assertFalse(effective.cameraControllerEnabled) // opt-in raw default is false

        val snapshot = effective.toCapabilitySnapshot()
        assertEquals(RomFamily.HYPER_OS.name, snapshot[EffectiveConfig.KEY_CAP_ROM_FAMILY])
        assertEquals(
            DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
            snapshot[EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID],
        )
        assertEquals(PackageNames.DESKCLOCK, snapshot[EffectiveConfig.KEY_CAP_CLOCK_PACKAGE])
        assertEquals(
            AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY,
            snapshot[EffectiveConfig.KEY_CAP_CLOCK_AUTHORITY],
        )
        assertEquals(PackageNames.BLUETOOTH, snapshot[EffectiveConfig.KEY_CAP_BT_PACKAGE])
        assertEquals(true, snapshot[EffectiveConfig.KEY_CAP_HEALTH_SINK_READY])
        assertEquals(true, snapshot[EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY])
    }

    @Test
    fun syncConfigDefaultsFor_disablesXiaomiFeaturesOnPixel_andPreservesAllOnHyperOs() {
        val pixelDefaults = SyncConfig.defaultsFor(buildPixelCapabilities())
        // Xiaomi/HyperOS-bound defaults off
        assertFalse(pixelDefaults.miHealthSync)
        assertFalse(pixelDefaults.healthAutoSync)
        assertFalse(pixelDefaults.alarmSync)
        assertFalse(pixelDefaults.timerSyncEnabled)
        assertFalse(pixelDefaults.worldClockSyncEnabled)
        assertFalse(pixelDefaults.watchDeviceCenterBridge)
        assertFalse(pixelDefaults.voiceRecorderMiImport)
        // Universal features remain on
        assertTrue(pixelDefaults.syncEnabled)
        assertTrue(pixelDefaults.sleepToDnd)
        assertTrue(pixelDefaults.phoneDndToWatch)
        assertTrue(pixelDefaults.calendarEnhanceEnabled)
        assertTrue(pixelDefaults.voiceRecorderEnhanceEnabled)
        assertTrue(pixelDefaults.watchBatteryTelemetry)
        assertTrue(pixelDefaults.watchBluetoothBatteryBroadcast)
        assertTrue(pixelDefaults.wifiConfigSyncEnabled)
        assertEquals(SyncConfig.TOTAL_UNLOCK_SWITCHES, pixelDefaults.enabledUnlockCount)
        assertFalse(pixelDefaults.cameraControllerEnabled)

        val hyperDefaults = SyncConfig.defaultsFor(buildHyperOsCapabilities())
        assertEquals(SyncConfig(), hyperDefaults)
    }

    @Test
    fun packageNames_declaresBluetoothFamilyAndInspectedPackagesConsistently() {
        assertEquals(listOf(PackageNames.BLUETOOTH, PackageNames.GOOGLE_BLUETOOTH), PackageNames.BLUETOOTH_PACKAGES)
        assertTrue(PackageNames.isBluetoothPackage(PackageNames.BLUETOOTH))
        assertTrue(PackageNames.isBluetoothPackage(PackageNames.GOOGLE_BLUETOOTH))
        assertFalse(PackageNames.isBluetoothPackage(PackageNames.DESKCLOCK))
        assertEquals(12, PackageNames.ALL_HOOK_SCOPES.size)
        assertTrue(PackageNames.GOOGLE_BLUETOOTH in PackageNames.ALL_HOOK_SCOPES)
        assertTrue(PackageNames.ALL_INSPECTED_PACKAGES.containsAll(PackageNames.ALL_HOOK_SCOPES))
        assertEquals(PackageNames.ALL_INSPECTED_PACKAGES.size, PackageNames.ALL_INSPECTED_PACKAGES.toSet().size)
        assertTrue(PackageNames.WEARABLE in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.GMS in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.MILINK_SERVICE in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.COLOROS_SOUND_RECORDER in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.FLYME_SOUND_RECORDER in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.VIVO_SOUND_RECORDER in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.COLOROS_CAMERA in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.GOOGLE_CAMERA in PackageNames.ALL_INSPECTED_PACKAGES)
        assertTrue(PackageNames.HEALTH_CONNECT in PackageNames.ALL_INSPECTED_PACKAGES)
    }

    @Test
    fun effectiveConfig_enablesHealthConnectAndFlymeOriginOsRecorderPresets() {
        val pixelHcCaps = buildPixelCapabilities().copy(
            items = buildPixelCapabilities().items + mapOf(
                CapabilityId.HEALTH_SINK_HEALTH_CONNECT to CapabilityResolution(
                    id = CapabilityId.HEALTH_SINK_HEALTH_CONNECT,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_HEALTH_CONNECT,
                    hostPackage = PackageNames.HEALTH_CONNECT,
                ),
            ),
        )
        val hcEffective = EffectiveConfig(
            raw = SyncConfig(miHealthSync = false, healthConnectSync = true, healthAutoSync = true),
            capabilities = pixelHcCaps,
        )
        assertFalse(hcEffective.miHealthSync)
        assertTrue(hcEffective.healthConnectSync)
        assertTrue(hcEffective.anyHealthSinkEnabled)
        assertTrue(hcEffective.healthAutoSync)
        assertEquals(true, hcEffective.toCapabilitySnapshot()[EffectiveConfig.KEY_CAP_HEALTH_SINK_READY])

        val flymeCaps = buildPixelCapabilities().copy(
            profile = DeviceProfile(romFamily = RomFamily.FLYME, romVersion = "11.0", sdkInt = 35),
            items = buildPixelCapabilities().items + mapOf(
                CapabilityId.RECORDER_EXPORT_GENERIC to CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_FLYME_RECORDER,
                    hostPackage = PackageNames.FLYME_SOUND_RECORDER,
                ),
            ),
        )
        val flymeDefaults = SyncConfig.defaultsFor(flymeCaps)
        assertTrue(flymeDefaults.voiceRecorderMiImport)
        val flymeEffective = EffectiveConfig(raw = flymeDefaults, capabilities = flymeCaps)
        assertTrue(flymeEffective.hasFlymeRecorderPreset)
        assertEquals(
            MediaBridgeContract.DEFAULT_FLYME_SOUND_RECORDER_DIR,
            flymeEffective.resolvedVoiceRecorderExportDir,
        )

        val originCaps = buildPixelCapabilities().copy(
            profile = DeviceProfile(romFamily = RomFamily.ORIGIN_OS, romVersion = "5.0", sdkInt = 35),
            items = buildPixelCapabilities().items + mapOf(
                CapabilityId.RECORDER_EXPORT_GENERIC to CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_VIVO_RECORDER,
                    hostPackage = PackageNames.VIVO_SOUND_RECORDER,
                ),
            ),
        )
        val originDefaults = SyncConfig.defaultsFor(originCaps)
        assertTrue(originDefaults.voiceRecorderMiImport)
        val originEffective = EffectiveConfig(raw = originDefaults, capabilities = originCaps)
        assertTrue(originEffective.hasVivoRecorderPreset)
        assertEquals(
            MediaBridgeContract.DEFAULT_VIVO_SOUND_RECORDER_DIR,
            originEffective.resolvedVoiceRecorderExportDir,
        )
    }

    @Test
    fun effectiveConfig_andDefaults_supportColorOsRecorderPresetAndCustomTargetDir() {
        val colorOsCaps = buildPixelCapabilities().copy(
            profile = DeviceProfile(
                romFamily = RomFamily.COLOR_OS,
                romVersion = "V17.0.1",
                manufacturer = "realme",
                model = "RMX8899",
                sdkInt = 37,
            ),
            items = buildPixelCapabilities().items + mapOf(
                CapabilityId.RECORDER_EXPORT_GENERIC to CapabilityResolution(
                    id = CapabilityId.RECORDER_EXPORT_GENERIC,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_COLOROS_RECORDER,
                    hostPackage = PackageNames.COLOROS_SOUND_RECORDER,
                ),
            ),
        )

        val colorOsDefaults = SyncConfig.defaultsFor(colorOsCaps)
        assertTrue(colorOsDefaults.voiceRecorderMiImport)

        val colorOsEffective = EffectiveConfig(raw = colorOsDefaults, capabilities = colorOsCaps)
        assertFalse(colorOsEffective.voiceRecorderMiImport)
        assertTrue(colorOsEffective.hasColorOsRecorderPreset)
        assertTrue(colorOsEffective.voiceRecorderAutoArchive)
        assertEquals(
            MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR,
            colorOsEffective.resolvedVoiceRecorderExportDir,
        )
        assertEquals(
            true,
            colorOsEffective.toCapabilitySnapshot()[EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY],
        )

        // Custom directory activates generic recorder export on Pixel/AOSP while invalid paths stay rejected.
        val pixelCaps = buildPixelCapabilities()
        val pixelCustom = EffectiveConfig(
            raw = SyncConfig(
                voiceRecorderMiImport = true,
                voiceRecorderExportDir = "/sdcard/Music/WatchNotes/",
            ),
            capabilities = pixelCaps,
        )
        assertTrue(pixelCustom.voiceRecorderAutoArchive)
        assertEquals("/sdcard/Music/WatchNotes", pixelCustom.resolvedVoiceRecorderExportDir)
        assertEquals(
            true,
            pixelCustom.toCapabilitySnapshot()[EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY],
        )

        val pixelInvalidCustom = EffectiveConfig(
            raw = SyncConfig(
                voiceRecorderMiImport = true,
                voiceRecorderExportDir = "/data/local/tmp",
            ),
            capabilities = pixelCaps,
        )
        assertFalse(pixelInvalidCustom.voiceRecorderAutoArchive)
        assertEquals(
            false,
            pixelInvalidCustom.toCapabilitySnapshot()[EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY],
        )
    }

    private fun buildPixelCapabilities(): DeviceCapabilities = DeviceCapabilities(
        profile = DeviceProfile(
            romFamily = RomFamily.PIXEL_AOSP,
            manufacturer = "Google",
            model = "Pixel 9",
            sdkInt = 35,
        ),
        items = mapOf(
            CapabilityId.CLOCK_ALARM_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_ALARM_BRIDGE,
                availability = CapabilityAvailability.MISSING_HOST_APP,
            ),
            CapabilityId.CLOCK_TIMER_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_TIMER_BRIDGE,
                availability = CapabilityAvailability.MISSING_HOST_APP,
            ),
            CapabilityId.CLOCK_WORLDCLOCK_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_WORLDCLOCK_BRIDGE,
                availability = CapabilityAvailability.MISSING_HOST_APP,
            ),
            CapabilityId.HEALTH_SINK_MI_HEALTH to CapabilityResolution(
                id = CapabilityId.HEALTH_SINK_MI_HEALTH,
                availability = CapabilityAvailability.MISSING_HOST_APP,
            ),
            CapabilityId.RECORDER_EXPORT_MIUI to CapabilityResolution(
                id = CapabilityId.RECORDER_EXPORT_MIUI,
                availability = CapabilityAvailability.UNSUPPORTED_ROM,
            ),
            CapabilityId.RECORDER_EXPORT_GENERIC to CapabilityResolution(
                id = CapabilityId.RECORDER_EXPORT_GENERIC,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_GENERIC_RECORDER,
            ),
            CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                id = CapabilityId.CAMERA_CONTROLLER,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_DEFAULT_CAMERA,
            ),
            CapabilityId.BT_BATTERY_BROADCAST to CapabilityResolution(
                id = CapabilityId.BT_BATTERY_BROADCAST,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_AOSP_BLUETOOTH,
                hostPackage = PackageNames.GOOGLE_BLUETOOTH,
            ),
            CapabilityId.HYPEROS_FOCUS_NOTIFICATION to CapabilityResolution(
                id = CapabilityId.HYPEROS_FOCUS_NOTIFICATION,
                availability = CapabilityAvailability.UNSUPPORTED_ROM,
            ),
            CapabilityId.HYPEROS_DEVICE_CENTER to CapabilityResolution(
                id = CapabilityId.HYPEROS_DEVICE_CENTER,
                availability = CapabilityAvailability.UNSUPPORTED_ROM,
            ),
            CapabilityId.ROM_AUTOSTART_SETTINGS to CapabilityResolution(
                id = CapabilityId.ROM_AUTOSTART_SETTINGS,
                availability = CapabilityAvailability.UNSUPPORTED_ROM,
            ),
            CapabilityId.ROM_MIUI_APPOPS to CapabilityResolution(
                id = CapabilityId.ROM_MIUI_APPOPS,
                availability = CapabilityAvailability.UNSUPPORTED_ROM,
            ),
        ),
    )

    private fun buildHyperOsCapabilities(): DeviceCapabilities = DeviceCapabilities(
        profile = DeviceProfile(
            romFamily = RomFamily.HYPER_OS,
            romVersion = "OS2.0",
            manufacturer = "Xiaomi",
            model = "Xiaomi 15",
            sdkInt = 35,
        ),
        items = mapOf(
            CapabilityId.CLOCK_ALARM_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_ALARM_BRIDGE,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                hostPackage = PackageNames.DESKCLOCK,
            ),
            CapabilityId.CLOCK_TIMER_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_TIMER_BRIDGE,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                hostPackage = PackageNames.DESKCLOCK,
            ),
            CapabilityId.CLOCK_WORLDCLOCK_BRIDGE to CapabilityResolution(
                id = CapabilityId.CLOCK_WORLDCLOCK_BRIDGE,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                hostPackage = PackageNames.DESKCLOCK,
            ),
            CapabilityId.HEALTH_SINK_MI_HEALTH to CapabilityResolution(
                id = CapabilityId.HEALTH_SINK_MI_HEALTH,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_MI_HEALTH,
                hostPackage = PackageNames.MI_HEALTH,
            ),
            CapabilityId.RECORDER_EXPORT_MIUI to CapabilityResolution(
                id = CapabilityId.RECORDER_EXPORT_MIUI,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_RECORDER,
                hostPackage = PackageNames.SOUND_RECORDER,
            ),
            CapabilityId.RECORDER_EXPORT_GENERIC to CapabilityResolution(
                id = CapabilityId.RECORDER_EXPORT_GENERIC,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_GENERIC_RECORDER,
            ),
            CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                id = CapabilityId.CAMERA_CONTROLLER,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_CAMERA,
                hostPackage = PackageNames.CAMERA,
            ),
            CapabilityId.BT_BATTERY_BROADCAST to CapabilityResolution(
                id = CapabilityId.BT_BATTERY_BROADCAST,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_AOSP_BLUETOOTH,
                hostPackage = PackageNames.BLUETOOTH,
            ),
            CapabilityId.HYPEROS_FOCUS_NOTIFICATION to CapabilityResolution(
                id = CapabilityId.HYPEROS_FOCUS_NOTIFICATION,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_HYPEROS_FOCUS,
            ),
            CapabilityId.HYPEROS_DEVICE_CENTER to CapabilityResolution(
                id = CapabilityId.HYPEROS_DEVICE_CENTER,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_HYPEROS_DEVICE_CENTER,
                hostPackage = PackageNames.MILINK_SERVICE,
            ),
            CapabilityId.ROM_AUTOSTART_SETTINGS to CapabilityResolution(
                id = CapabilityId.ROM_AUTOSTART_SETTINGS,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_MIUI_POWER,
            ),
            CapabilityId.ROM_MIUI_APPOPS to CapabilityResolution(
                id = CapabilityId.ROM_MIUI_APPOPS,
                availability = CapabilityAvailability.AVAILABLE,
                providerId = DeviceCapabilities.PROVIDER_MIUI_POWER,
            ),
        ),
    )
}
