package com.alfred.wearbridge.core.compat.adaptation

import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppAdaptationEvaluatorTest {

    private val pixelProfile = DeviceProfile(
        romFamily = RomFamily.PIXEL_AOSP,
        romVersion = "Android 15",
        manufacturer = "Google",
        model = "Pixel 9",
        sdkInt = 35,
    )

    private val hyperOsProfile = DeviceProfile(
        romFamily = RomFamily.HYPER_OS,
        romVersion = "2.0",
        manufacturer = "Xiaomi",
        model = "Xiaomi 15",
        sdkInt = 35,
    )

    private val baseline: AdaptationCatalog by lazy {
        val candidates = listOf(
            File("src/main/assets/compat/supported_apps_v1.json"),
            File("app/src/main/assets/compat/supported_apps_v1.json"),
        )
        val raw = candidates.first { it.isFile }.readText(Charsets.UTF_8)
        AdaptationCatalogCodec.decode(raw, currentModuleVersionCode = 12)!!
    }

    @Test
    fun nonXiaomiRomHidesXiaomiExclusiveItemsAndUninstalledMiHealth() {
        val results = AppAdaptationEvaluator.evaluateCatalog(
            catalog = baseline,
            deviceProfile = pixelProfile,
            installedByPackage = mapOf(
                "com.samsung.android.app.watchmanager" to InstalledAppFact(true, "2.2.60"),
                "com.samsung.wearable.watchuniteplugin" to InstalledAppFact(true, "2.2.15.2501"),
                // AOSP DeskClock present on Pixel, NOT ticked in LSPosed scope.
                "com.android.deskclock" to InstalledAppFact(true, "15.0"),
            ),
            staticScanByPackage = mapOf(
                "com.samsung.wearable.watchuniteplugin" to StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    unitStatuses = mapOf(
                        "plugin.wearable.guard_support_api" to StaticUnitStatus.AVAILABLE,
                        "plugin.camera.controller" to StaticUnitStatus.AVAILABLE,
                    ),
                ),
            ),
            runtimeByPackage = mapOf(
                "com.samsung.wearable.watchuniteplugin" to RuntimeTelemetryFact(
                    moduleActive = true,
                    inLspScope = true,
                ),
            ),
        ).associateBy { it.appId }

        // Xiaomi-exclusive apps are NOT_APPLICABLE_ROM and hidden on Pixel.
        assertEquals(AppAdaptationState.NOT_APPLICABLE_ROM, results["xiaomi_deskclock"]!!.state)
        assertTrue(results["xiaomi_deskclock"]!!.hiddenOnCurrentDevice)
        assertEquals(AppAdaptationState.NOT_APPLICABLE_ROM, results["milink_service"]!!.state)
        assertTrue(results["milink_service"]!!.hiddenOnCurrentDevice)
        assertEquals(AppAdaptationState.NOT_APPLICABLE_ROM, results["xiaomi_soundrecorder"]!!.state)
        assertTrue(results["xiaomi_soundrecorder"]!!.hiddenOnCurrentDevice)

        // Uninstalled Mi Health is hidden on non-Xiaomi ROM (zero noise).
        assertEquals(AppAdaptationState.NOT_INSTALLED_OPTIONAL, results["mi_health"]!!.state)
        assertTrue(results["mi_health"]!!.hiddenOnCurrentDevice)

        // Watch plugin family: installed watchuniteplugin -> VERIFIED; sibling plugins -> NOT_INSTALLED_SIBLING.
        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, results["watch_unite_plugin"]!!.state)
        assertEquals(AppAdaptationState.NOT_INSTALLED_SIBLING, results["watch7_plugin"]!!.state)
        assertEquals(AppAdaptationState.NOT_INSTALLED_SIBLING, results["watch4_water_plugin"]!!.state)

        // WatchLink unconnected -> WATCH_NOT_CONNECTED (never NOT_INSTALLED_REQUIRED).
        assertEquals(AppAdaptationState.WATCH_NOT_CONNECTED, results["watchlink_wear"]!!.state)
    }

    @Test
    fun manuallyInstalledMiHealthOnPixelIsShownAndEvaluatedNormally() {
        val miHealth = baseline.appById("mi_health")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = miHealth,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(true, "3.36.0"),
                staticScanFact = StaticScanFact(scanned = true, scanMode = ScanMode.DEXKIT_STATIC),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true, runtimeObservedUnits = 1),
            ),
        )
        assertFalse(eval.hiddenOnCurrentDevice)
        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, eval.state)
    }

    @Test
    fun aospDeskClockTickedInLsposedSurfacesUnsupportedVariantWithRemoveScopeAction() {
        val deskclock = baseline.appById("xiaomi_deskclock")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = deskclock,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(
                    installed = true,
                    versionName = "15.0",
                    providerClasses = setOf("com.android.deskclock.provider.ClockProvider"),
                ),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true),
            ),
        )
        assertEquals(AppAdaptationState.UNSUPPORTED_VARIANT, eval.state)
        assertFalse(eval.hiddenOnCurrentDevice)
        assertEquals(listOf(RemediationAction.REMOVE_LSP_SCOPE), eval.remediationActions)
    }

    @Test
    fun xiaomiDeskClockWithAdditionProviderIsRecognizedOnHyperOs() {
        val deskclock = baseline.appById("xiaomi_deskclock")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = deskclock,
            input = AppAdaptationInput(
                deviceProfile = hyperOsProfile,
                installedFact = InstalledAppFact(
                    installed = true,
                    versionName = "15.2.1",
                    providerClasses = setOf("com.android.deskclock.addition.AdditionProvider"),
                ),
                staticScanFact = StaticScanFact(scanned = true, scanMode = ScanMode.DEXKIT_STATIC),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true, runtimeObservedUnits = 1),
            ),
        )
        assertEquals("xiaomi_miui", eval.detectedVariantId)
        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, eval.state)
    }

    @Test
    fun aboveTestedMaxWithPassingDexKitYieldsCompatibleBeyondTested() {
        val shm = baseline.appById("shm")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = shm,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(true, "1.6.0.001"),
                staticScanFact = StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    unitStatuses = mapOf(
                        "shm.region.core" to StaticUnitStatus.AVAILABLE,
                        "shm.region.age_gate" to StaticUnitStatus.AVAILABLE,
                        "shm.region.sync_retry" to StaticUnitStatus.AVAILABLE,
                    ),
                ),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true),
            ),
        )
        assertEquals(VersionRangeMatchStatus.ABOVE_TESTED_MAX, eval.versionMatchStatus)
        assertEquals(AppAdaptationState.COMPATIBLE_BEYOND_TESTED, eval.state)
    }

    @Test
    fun bytecodeFailureOverridesInTestedVersionRange() {
        val shm = baseline.appById("shm")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = shm,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(true, "1.5.4.004"),
                staticScanFact = StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    unitStatuses = mapOf(
                        "shm.region.core" to StaticUnitStatus.INCOMPATIBLE_STATIC,
                    ),
                    summaryReason = "MISSING_REQUIRED:saved_country",
                ),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true),
            ),
        )
        assertEquals(VersionRangeMatchStatus.IN_TESTED_RANGE, eval.versionMatchStatus)
        assertEquals(AppAdaptationState.INCOMPATIBLE_BYTECODE, eval.state)
    }

    @Test
    fun runtimeCircuitOpenTakesPrecedenceOverEverythingForInstalledHookApp() {
        val shm = baseline.appById("shm")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = shm,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(true, "1.5.4.004"),
                staticScanFact = StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    unitStatuses = mapOf("shm.region.core" to StaticUnitStatus.AVAILABLE),
                ),
                runtimeFact = RuntimeTelemetryFact(
                    moduleActive = true,
                    inLspScope = true,
                    trippedUnitIds = setOf("shm.region.core"),
                ),
            ),
        )
        assertEquals(AppAdaptationState.RUNTIME_CIRCUIT_OPEN, eval.state)
        assertTrue(RemediationAction.RESET_CIRCUIT_BREAKER in eval.remediationActions)
    }

    @Test
    fun spay8xTriggersDegradedWarningWithDbRepairAction() {
        val spay = baseline.appById("samsung_pay_gear")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = spay,
            input = AppAdaptationInput(
                deviceProfile = hyperOsProfile,
                installedFact = InstalledAppFact(true, "8.0.12.1000"),
                staticScanFact = StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    unitStatuses = mapOf(
                        "spay.device_unlock" to StaticUnitStatus.AVAILABLE,
                        "spay.update_bypass" to StaticUnitStatus.AVAILABLE,
                        "spay.account_fix" to StaticUnitStatus.AVAILABLE,
                    ),
                ),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true),
            ),
        )
        assertEquals(VersionRangeMatchStatus.DENYLIST_WARNING, eval.versionMatchStatus)
        assertEquals(AppAdaptationState.COMPATIBLE_DEGRADED, eval.state)
        assertTrue(RemediationAction.REPAIR_SPAY_DB in eval.remediationActions)
    }

    @Test
    fun belowMinVersionReturnsIncompatibleVersion() {
        val shm = baseline.appById("shm")!!
        val eval = AppAdaptationEvaluator.evaluate(
            spec = shm,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                installedFact = InstalledAppFact(true, "1.2.1.001"),
                staticScanFact = StaticScanFact(scanned = true, scanMode = ScanMode.DEXKIT_STATIC),
                runtimeFact = RuntimeTelemetryFact(moduleActive = true, inLspScope = true),
            ),
        )
        assertEquals(VersionRangeMatchStatus.BELOW_MIN, eval.versionMatchStatus)
        assertEquals(AppAdaptationState.INCOMPATIBLE_VERSION, eval.state)
    }

    @Test
    fun googleBluetoothApexReflectFallbackAndSiblingExclusionWorkTogether() {
        val results = AppAdaptationEvaluator.evaluateCatalog(
            catalog = baseline,
            deviceProfile = pixelProfile,
            installedByPackage = mapOf(
                "com.google.android.bluetooth" to InstalledAppFact(true, "15"),
            ),
            staticScanByPackage = mapOf(
                "com.google.android.bluetooth" to StaticScanFact(
                    scanned = true,
                    scanMode = ScanMode.REFLECT_ONLY_FALLBACK,
                    scanFallbackReason = ScanFallbackReason.DEX_STRIPPED_APK,
                ),
            ),
            runtimeByPackage = mapOf(
                "com.google.android.bluetooth" to RuntimeTelemetryFact(
                    moduleActive = true,
                    inLspScope = true,
                    runtimeObservedUnits = 1,
                    runtimeInstalledHooks = 2,
                ),
            ),
        ).associateBy { it.appId }

        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, results["google_bluetooth"]!!.state)
        assertEquals(AppAdaptationState.NOT_INSTALLED_SIBLING, results["aosp_bluetooth"]!!.state)
    }

    @Test
    fun watchLinkEvaluatesConnectedProtocolAndOfflineStates() {
        val watchLink = baseline.appById("watchlink_wear")!!

        val offline = AppAdaptationEvaluator.evaluate(
            spec = watchLink,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                watchCompanionFact = WatchCompanionFact(connected = false, lastKnownVersion = "0.5.0"),
            ),
        )
        assertEquals(AppAdaptationState.WATCH_NOT_CONNECTED, offline.state)
        assertEquals("0.5.0", offline.installedVersionName)

        val connectedOk = AppAdaptationEvaluator.evaluate(
            spec = watchLink,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                watchCompanionFact = WatchCompanionFact(
                    connected = true,
                    appVersion = "0.5.0",
                    protocolVersion = 2,
                    certVerified = true,
                ),
            ),
        )
        assertEquals(AppAdaptationState.COMPATIBLE_VERIFIED, connectedOk.state)

        val badProto = AppAdaptationEvaluator.evaluate(
            spec = watchLink,
            input = AppAdaptationInput(
                deviceProfile = pixelProfile,
                watchCompanionFact = WatchCompanionFact(
                    connected = true,
                    appVersion = "0.2.0",
                    protocolVersion = 1,
                    certVerified = true,
                ),
            ),
        )
        assertEquals(AppAdaptationState.INCOMPATIBLE_VERSION, badProto.state)
    }
}
