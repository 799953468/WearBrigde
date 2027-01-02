package com.alfred.wearbridge.core.watchlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchPluginCapabilityPolicyTest {

    private fun stateForProfile(
        profile: WatchLockedTargetProfile,
        reportedTarget: String = profile.code,
        verified: Boolean = true,
    ): WatchPluginUiState {
        return WatchPluginUiState(
            connected = true,
            model = profile.model,
            sdk = 37,
            appVersion = "2.1.0",
            appVersionCode = 4,
            buildDisplay = profile.buildDisplay,
            fingerprint = profile.fingerprint,
            androidRelease = profile.androidRelease,
            securityPatch = profile.securityPatch,
            kernelRelease = profile.kernelRelease,
            reportedTargetProfile = reportedTarget,
            deviceMetaVerified = verified,
        )
    }

    @Test
    fun resolveSupport_handlesDisconnectedSecurityLegacyUnsupportedAzj3AndAzl2() {
        assertEquals(
            WatchTargetSupport.DISCONNECTED,
            WatchPluginCapabilityPolicy.resolveSupport(WatchPluginUiState(connected = false)),
        )
        assertEquals(
            WatchTargetSupport.SECURITY_ERROR,
            WatchPluginCapabilityPolicy.resolveSupport(
                WatchPluginUiState(connected = true, securityError = "bad sig"),
            ),
        )
        assertEquals(
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA,
            WatchPluginCapabilityPolicy.resolveSupport(
                WatchPluginUiState(
                    connected = true,
                    model = "SM-L350",
                    sdk = 37,
                    deviceMetaVerified = false,
                ),
            ),
        )
        assertEquals(
            WatchTargetSupport.SUPPORTED_AZJ3,
            WatchPluginCapabilityPolicy.resolveSupport(stateForProfile(WatchPluginCapabilityPolicy.PROFILE_AZJ3)),
        )
        assertEquals(
            WatchTargetSupport.SUPPORTED_AZL2,
            WatchPluginCapabilityPolicy.resolveSupport(stateForProfile(WatchPluginCapabilityPolicy.PROFILE_AZL2)),
        )
    }

    @Test
    fun resolveSupport_rejectsAnyLockedFieldMismatchOrContradictoryTargetClaim() {
        val azl2 = stateForProfile(WatchPluginCapabilityPolicy.PROFILE_AZL2)

        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(model = "SM-L310")),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(buildDisplay = "CP2A.260330.023.L350ZCU1AZM1")),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(fingerprint = azl2.fingerprint.replace("AZL2", "AZM1"))),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(androidRelease = "16")),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(securityPatch = "2026-12-05")),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(kernelRelease = "6.12.58-android16-6-abL350ZCU1AZM1-4k")),
        )
        // Contradictory watch target claim fails closed.
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(reportedTargetProfile = "UNSUPPORTED")),
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(azl2.copy(reportedTargetProfile = "AZJ3")),
        )
    }

    @Test
    fun azl2AllowsEveryCommandAndSubAction() {
        val azl2 = stateForProfile(WatchPluginCapabilityPolicy.PROFILE_AZL2)
        val snap = WatchPluginCapabilityPolicy.snapshot(azl2)
        assertEquals(WatchTargetSupport.SUPPORTED_AZL2, snap.support)
        assertTrue(snap.canRunNonRoot)
        assertTrue(snap.canRunPrivileged)
        assertTrue(snap.canRunAzl2)
        assertEquals("AZL2", snap.shortFirmwareLabel)
        assertEquals("AZL2 全功能", snap.statusPillText)
        assertNull(snap.restrictionCallout)
        assertNull(snap.privilegedRestrictionBadge)
        assertNull(snap.azl2RestrictionBadge)

        for (command in WatchPluginCommand.entries) {
            val decision = WatchPluginCapabilityPolicy.evaluateCommand(azl2, command, """{"action":"status"}""")
            assertTrue("Expected $command allowed on AZL2", decision.allowed)
        }
        assertTrue(
            WatchPluginCapabilityPolicy.evaluateCommand(
                azl2,
                WatchPluginCommand.BT_AUDIO_TUNE,
                """{"action":"enable_hd","ldac":true}""",
            ).allowed,
        )
        assertTrue(
            WatchPluginCapabilityPolicy.evaluateCommand(
                azl2,
                WatchPluginCommand.GMS_UNLOCK,
                """{"action":"apply_pro"}""",
            ).allowed,
        )
        assertTrue(
            WatchPluginCapabilityPolicy.evaluateCommand(
                azl2,
                WatchPluginCommand.OMC_UNLOCK,
                """{"action":"patch_csc"}""",
            ).allowed,
        )
    }

    @Test
    fun azj3AllowsSharedPrivilegedAndBtStatusButBlocksAzl2OnlyCommands() {
        val azj3 = stateForProfile(WatchPluginCapabilityPolicy.PROFILE_AZJ3)
        val snap = WatchPluginCapabilityPolicy.snapshot(azj3)
        assertEquals(WatchTargetSupport.SUPPORTED_AZJ3, snap.support)
        assertTrue(snap.canRunNonRoot)
        assertTrue(snap.canRunPrivileged)
        assertFalse(snap.canRunAzl2)
        assertEquals("AZJ3", snap.shortFirmwareLabel)
        assertEquals("AZJ3 部分可用", snap.statusPillText)
        assertNotNull(snap.restrictionCallout)
        assertNull(snap.privilegedRestrictionBadge)
        assertEquals("仅 AZL2", snap.azl2RestrictionBadge)

        val sharedPrivileged = listOf(
            WatchPluginCommand.UNLOCK_SLEEP_APNEA to "",
            WatchPluginCommand.SHM_TOOLKIT to """{"action":"unlock_all"}""",
            WatchPluginCommand.SHEALTH_LABS to """{"action":"unlock_all"}""",
            WatchPluginCommand.FOTA_GUARD to """{"action":"freeze"}""",
            WatchPluginCommand.NATIVE_APPS to """{"action":"enable_all"}""",
            WatchPluginCommand.PACKAGE_MANAGE to """{"action":"list"}""",
            WatchPluginCommand.POWER_OPTIMIZE to """{"action":"audit"}""",
            WatchPluginCommand.BATTERY_CTRL to """{"action":"charge_limit","percent":85}""",
            WatchPluginCommand.MODE_CONTROL to """{"action":"status"}""",
            WatchPluginCommand.SYSTEM_TWEAKS to """{"action":"home_keys"}""",
            WatchPluginCommand.CSC_SPOOF to """{"action":"spoof","salesCode":"XSP","countryIso":"SG"}""",
            WatchPluginCommand.DIAGNOSTICS to """{"action":"snapshot"}""",
            WatchPluginCommand.DIAGNOSTICS to """{"action":"export_logs_zip","transferId":"tx123456"}""",
            WatchPluginCommand.SILENT_INSTALL_APK to """{"transferId":"tx123456"}""",
            WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"status"}""",
            WatchPluginCommand.BT_AUDIO_TUNE to "",
        )
        for ((cmd, args) in sharedPrivileged) {
            val decision = WatchPluginCapabilityPolicy.evaluateCommand(azj3, cmd, args)
            assertTrue("Expected $cmd($args) allowed on AZJ3", decision.allowed)
        }

        val azl2OnlyCases = listOf(
            WatchPluginCommand.GMS_UNLOCK to """{"action":"status"}""",
            WatchPluginCommand.GMS_UNLOCK to """{"action":"apply_pro"}""",
            WatchPluginCommand.GMS_UNLOCK to """{"action":"components_status"}""",
            WatchPluginCommand.GMS_UNLOCK to """{"action":"nlp_switch","provider":"gms"}""",
            WatchPluginCommand.OMC_UNLOCK to """{"action":"status"}""",
            WatchPluginCommand.OMC_UNLOCK to """{"action":"patch_csc"}""",
            WatchPluginCommand.OMC_UNLOCK to """{"action":"overlays_apply"}""",
            WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"enable_hd","ldac":true}""",
            WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"set_max_devices","count":2}""",
            WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"le_audio","enabled":true}""",
            WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"restore"}""",
        )
        for ((cmd, args) in azl2OnlyCases) {
            val decision = WatchPluginCapabilityPolicy.evaluateCommand(azj3, cmd, args)
            assertFalse("Expected $cmd($args) blocked on AZJ3", decision.allowed)
            assertEquals("仅 AZL2", decision.badgeText)
            assertTrue(decision.reason.orEmpty().contains("AZL2"))
        }
    }

    @Test
    fun unsupportedAndLegacyPluginsFailClosedForPrivilegedWhileKeepingApkInstallAndLogExport() {
        val unsupported = WatchPluginUiState(
            connected = true,
            model = "SM-L310",
            sdk = 35,
            appVersion = "2.1.0",
            appVersionCode = 4,
            buildDisplay = "AP3A.250101.001.L310XXU1AYB1",
            fingerprint = "samsung/fresh7/fresh7:15/AP3A/L310XXU1AYB1:user/release-keys",
            androidRelease = "15",
            securityPatch = "2026-02-01",
            kernelRelease = "6.1.99-android14-11",
            reportedTargetProfile = "UNSUPPORTED",
            deviceMetaVerified = true,
        )
        val legacy = WatchPluginUiState(
            connected = true,
            model = "SM-L350",
            sdk = 37,
            appVersion = "2.0.0",
            appVersionCode = 3,
            deviceMetaVerified = false,
        )

        val unsupportedSnap = WatchPluginCapabilityPolicy.snapshot(unsupported)
        assertEquals(WatchTargetSupport.UNSUPPORTED_DEVICE, unsupportedSnap.support)
        assertTrue(unsupportedSnap.canRunNonRoot)
        assertFalse(unsupportedSnap.canRunPrivileged)
        assertFalse(unsupportedSnap.canRunAzl2)
        assertEquals("L310XXU1AYB1", unsupportedSnap.shortFirmwareLabel)
        assertEquals("未适配提权", unsupportedSnap.statusPillText)
        assertEquals("当前固件不支持", unsupportedSnap.privilegedRestrictionBadge)
        assertEquals("当前固件不支持", unsupportedSnap.azl2RestrictionBadge)

        val legacySnap = WatchPluginCapabilityPolicy.snapshot(legacy)
        assertEquals(WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA, legacySnap.support)
        assertTrue(legacySnap.canRunNonRoot)
        assertFalse(legacySnap.canRunPrivileged)
        assertFalse(legacySnap.canRunAzl2)
        assertEquals("固件未上报", legacySnap.shortFirmwareLabel)
        assertEquals("插件版本过旧", legacySnap.statusPillText)
        assertEquals("需更新插件", legacySnap.privilegedRestrictionBadge)
        assertEquals("需更新插件", legacySnap.azl2RestrictionBadge)

        for (state in listOf(unsupported, legacy)) {
            assertTrue(
                WatchPluginCapabilityPolicy.evaluateCommand(
                    state,
                    WatchPluginCommand.SILENT_INSTALL_APK,
                    """{"transferId":"tx123456"}""",
                ).allowed,
            )
            assertTrue(
                WatchPluginCapabilityPolicy.evaluateCommand(
                    state,
                    WatchPluginCommand.DIAGNOSTICS,
                    """{"action":"export_logs_zip","transferId":"tx123456"}""",
                ).allowed,
            )

            val blockedCases = listOf(
                WatchPluginCommand.UNLOCK_SLEEP_APNEA to "",
                WatchPluginCommand.SHM_TOOLKIT to """{"action":"status"}""",
                WatchPluginCommand.SHEALTH_LABS to """{"action":"status"}""",
                WatchPluginCommand.FOTA_GUARD to """{"action":"status"}""",
                WatchPluginCommand.NATIVE_APPS to """{"action":"status"}""",
                WatchPluginCommand.PACKAGE_MANAGE to """{"action":"list"}""",
                WatchPluginCommand.POWER_OPTIMIZE to """{"action":"audit"}""",
                WatchPluginCommand.BATTERY_CTRL to """{"action":"status"}""",
                WatchPluginCommand.MODE_CONTROL to """{"action":"status"}""",
                WatchPluginCommand.SYSTEM_TWEAKS to """{"action":"status"}""",
                WatchPluginCommand.CSC_SPOOF to """{"action":"status"}""",
                WatchPluginCommand.GMS_UNLOCK to """{"action":"status"}""",
                WatchPluginCommand.OMC_UNLOCK to """{"action":"status"}""",
                WatchPluginCommand.BT_AUDIO_TUNE to """{"action":"status"}""",
                WatchPluginCommand.DIAGNOSTICS to """{"action":"snapshot"}""",
                WatchPluginCommand.DIAGNOSTICS to "",
            )
            for ((cmd, args) in blockedCases) {
                val decision = WatchPluginCapabilityPolicy.evaluateCommand(state, cmd, args)
                assertFalse("Expected $cmd($args) blocked on ${state.model}", decision.allowed)
                assertNotNull(decision.reason)
            }
        }
    }
}
