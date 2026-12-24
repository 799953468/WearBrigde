package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFingerprint
import com.alfred.wearbridge.core.compat.FaultPhase
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationEvaluation
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.compat.adaptation.AppCategory
import com.alfred.wearbridge.core.compat.adaptation.RequirementTier
import com.alfred.wearbridge.core.compat.adaptation.SupportedAppSpec
import com.alfred.wearbridge.core.compat.adaptation.VersionRangeMatchStatus
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DiagnosticDumpBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildsValidSanitizedJsonAndMarkdown_redactingMacAndCredentials() {
        val pkg = PackageNames.SHEALTH
        val state = HookCompatUiState(
            lspScopeKnown = true,
            packages = mapOf(
                pkg to PackageCompatUiSummary(
                    packageName = pkg,
                    displayName = TargetPackageLabels.displayName(pkg),
                    installed = true,
                    versionName = "7.2.0",
                    longVersionCode = 70200L,
                    splitCount = 2,
                    inLspScope = true,
                    scanMode = ScanMode.DEXKIT_STATIC,
                    scannedAtMs = 5000L,
                    units = listOf(
                        UnitCompatUiItem(
                            unitId = "shealth.region.china_account",
                            featureId = "shealth_region",
                            packageName = pkg,
                            staticStatus = StaticUnitStatus.INCOMPATIBLE_STATIC,
                            effectiveState = HookAvailabilityState.INCOMPATIBLE_STATIC,
                            summaryReason = "AMBIGUOUS:china_account",
                            userEnabled = true,
                            trippedRecord = null,
                            override = null,
                            resetGen = 0,
                            runtimeObservation = null,
                            points = mapOf(
                                "china_account" to ResolvedPointRecord(
                                    status = PointResolveStatus.AMBIGUOUS,
                                    candidatesFound = 2,
                                    diagnosticHint = "Found 2 candidates: abc.x, def.y",
                                ),
                            ),
                        ),
                    ),
                    recentFaults = listOf(
                        RuntimeFaultRecord(
                            packageName = pkg,
                            processName = pkg,
                            fastKey = "fp_sh",
                            timestampMs = 6000L,
                            payload = RuntimeFaultPayload(
                                unitId = "shealth.region.china_account",
                                pointId = "china_account",
                                phase = FaultPhase.INVOCATION,
                                tripped = true,
                                errorClass = "java.lang.NoSuchMethodError",
                                errorMessage = "watch AA:BB:CC:DD:EE:FF password=SuperSecret123 token=xyz999",
                                stackTop = "at SHealthRegionHook.kt:42",
                                failureCount = 1,
                                resetGen = 0,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val manifests = mapOf(
            pkg to PackageScanManifest(
                generation = 1L,
                scannedAtMs = 5000L,
                scanDurationMs = 200L,
                scanMode = ScanMode.DEXKIT_STATIC,
                fingerprint = ApkFingerprint(
                    packageName = pkg,
                    longVersionCode = 70200L,
                    versionName = "7.2.0",
                    lastUpdateTime = 4000L,
                    apkSetHash = "0123456789abcdef",
                    splitNames = listOf("config.arm64_v8a", "config.zh"),
                    moduleVersionCode = 11,
                    scanSchemaVersion = 1,
                    specRevision = "11223344",
                    androidSdkInt = 35,
                    fastKey = "fp_sh",
                ),
                units = emptyMap(),
            ),
        )

        val bundle = DiagnosticDumpBuilder.build(
            env = CompatDiagnosticEnv(
                moduleVersionName = "0.9.0",
                moduleVersionCode = 11,
                xposedApiVersion = 102,
                androidSdkInt = 35,
                deviceModel = "Xiaomi 15",
                specRevision = "11223344",
            ),
            state = state,
            manifests = manifests,
            generatedAtMs = 1_735_000_000_000L,
        )

        // Valid JSON parseable by PureJson.
        val parsed = PureJson.parse(bundle.json)
        assertTrue(parsed is Map<*, *>)

        // Sensitive strings redacted in BOTH JSON and Markdown.
        assertFalse(bundle.json.contains("AA:BB:CC:DD:EE:FF"))
        assertFalse(bundle.json.contains("SuperSecret123"))
        assertFalse(bundle.json.contains("xyz999"))
        assertTrue(bundle.json.contains("[REDACTED_MAC]"))
        assertTrue(bundle.json.contains("[REDACTED]"))
        assertTrue(bundle.json.contains("Found 2 candidates"))
        assertFalse(bundle.markdownSummary.contains("SuperSecret123"))
        assertTrue(bundle.markdownSummary.contains("shealth.region.china_account"))
    }

    @Test
    fun writeToCache_prunesOlderFilesKeepingLatestFive() {
        val cacheDir = tempFolder.newFolder("cache")
        val env = CompatDiagnosticEnv("0.9.0", 11, 102, 35, "Xiaomi", "abcd1234")
        val emptyState = HookCompatUiState()

        for (i in 1..7) {
            val bundle = DiagnosticDumpBuilder.build(
                env = env,
                state = emptyState,
                manifests = emptyMap(),
                generatedAtMs = 1_735_000_000_000L + i * 1_000L,
            )
            val file = DiagnosticDumpBuilder.writeToCache(cacheDir, bundle)
            file.setLastModified(1_735_000_000_000L + i * 1_000L)
        }

        val stored = File(cacheDir, "diagnostics").listFiles()?.toList().orEmpty()
        assertEquals(5, stored.size)
    }

    @Test
    fun includesRomProfileCatalogVersionAndAdaptationSummaryWhenProvided() {
        val pixel = DeviceProfile(
            romFamily = RomFamily.PIXEL_AOSP,
            manufacturer = "Google",
            model = "Pixel 9",
            sdkInt = 35,
        )
        val spec = SupportedAppSpec(
            appId = "samsung_health",
            packageName = PackageNames.SHEALTH,
            displayName = "三星健康",
            category = AppCategory.SAMSUNG_ECOSYSTEM,
            tier = RequirementTier.FEATURE_OPTIONAL,
            requiresLsposedScope = true,
        )
        val adaptState = AppAdaptationUiState(
            catalogVersion = "2026.12.1",
            romProfile = pixel,
            evaluations = listOf(
                AppAdaptationEvaluation(
                    appId = spec.appId,
                    spec = spec,
                    installed = true,
                    installedVersionName = "7.1.4.003",
                    installedVersionCode = 70104003L,
                    detectedVariantId = "global",
                    detectedVariantLabel = "国际版 (Global)",
                    versionMatchStatus = VersionRangeMatchStatus.IN_TESTED_RANGE,
                    state = AppAdaptationState.COMPATIBLE_VERIFIED,
                    layer1Summary = "v7.1.4.003 · 国际版",
                    layer2Summary = "DexKit 全部通过",
                    layer3Summary = "作用域已勾选",
                ),
            ),
        )
        val bundle = DiagnosticDumpBuilder.build(
            env = CompatDiagnosticEnv(
                moduleVersionName = "0.10.0",
                moduleVersionCode = 12,
                xposedApiVersion = 102,
                androidSdkInt = 35,
                deviceModel = "Pixel 9",
                specRevision = "abcd1234",
                romProfile = pixel,
            ),
            state = HookCompatUiState(),
            manifests = emptyMap(),
            adaptationState = adaptState,
            generatedAtMs = 1_735_000_000_000L,
        )

        val parsed = PureJson.parse(bundle.json)
        assertTrue(parsed is Map<*, *>)
        assertTrue(bundle.json.contains("\"catalogVersion\":\"2026.12.1\""))
        assertTrue(bundle.json.contains("\"romFamily\":\"PIXEL_AOSP\""))
        assertTrue(bundle.json.contains("\"appId\":\"samsung_health\""))
        assertTrue(bundle.json.contains("\"detectedVariant\":\"global\""))
        assertTrue(bundle.json.contains("\"adaptationState\":\"COMPATIBLE_VERIFIED\""))
        assertTrue(bundle.markdownSummary.contains("catalog=2026.12.1"))
        assertTrue(bundle.markdownSummary.contains("samsung_health"))
    }
}
