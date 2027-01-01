package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFileStat
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.core.compat.InstallPhase
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.ProcessScope
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.adaptation.AdaptationCatalog
import com.alfred.wearbridge.core.compat.adaptation.AppCategory
import com.alfred.wearbridge.core.compat.adaptation.AppVariantSpec
import com.alfred.wearbridge.core.compat.adaptation.RequirementTier
import com.alfred.wearbridge.core.compat.adaptation.RomApplicability
import com.alfred.wearbridge.core.compat.adaptation.SupportedAppSpec
import com.alfred.wearbridge.core.compat.adaptation.VariantProbeRule
import com.alfred.wearbridge.core.compat.adaptation.VersionRangeSpec
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CompatEnhancementsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun compatScanSchedulerAssignsDistinctPerPackageJobIds() {
        val ids = PackageNames.ALL_HOOK_SCOPES.map { CompatScanScheduler.jobIdForPackage(it) }
        assertEquals(
            "Every scoped package must receive a unique job ID to avoid JobScheduler clobbering",
            PackageNames.ALL_HOOK_SCOPES.size,
            ids.toSet().size,
        )
        for (id in ids) {
            assertTrue(CompatScanScheduler.isPackageScanJobId(id))
            assertFalse(id == CompatScanScheduler.JOB_ID_COMPAT_SCAN)
            assertFalse(id == CompatScanScheduler.JOB_ID_COMPAT_PERIODIC)
        }
        assertFalse(CompatScanScheduler.isPackageScanJobId(CompatScanScheduler.JOB_ID_COMPAT_SCAN))
        assertFalse(CompatScanScheduler.isPackageScanJobId(CompatScanScheduler.JOB_ID_COMPAT_PERIODIC))
    }

    @Test
    fun dexClassOrStringVariantProbeEndToEndIdentifiesSamsungHealthCnVariant() {
        val cnMarker = "com.sec.android.app.shealth.china"
        val cnProbe = VariantProbeRule.DexClassOrStringExists(
            stringLiteral = cnMarker,
        )
        val fakeApk = tempFolder.newFile("shealth.apk").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val fakeDexEngine = object : DexQueryEngine {
            override fun open(apkPaths: List<String>): DexSessionOpenResult =
                DexSessionOpenResult.Opened(
                    object : DexQuerySession {
                        override fun findExactClass(owner: String): DexClassCandidate? = null
                        override fun findExactMethods(owner: String, name: String, descriptor: String, isStatic: Boolean?): List<DexMethodCandidate> = emptyList()
                        override fun findExactConstructors(owner: String, descriptor: String): List<DexMethodCandidate> = emptyList()
                        override fun findExactFields(owner: String, name: String, descriptor: String, isStatic: Boolean?): List<DexFieldCandidate> = emptyList()
                        override fun findClasses(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?): List<DexClassCandidate> = emptyList()
                        override fun findMethods(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?, isConstructor: Boolean): List<DexMethodCandidate> = emptyList()
                        override fun findFields(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?): List<DexFieldCandidate> = emptyList()
                        override fun hasStringLiteral(literal: String): Boolean = literal == cnMarker
                        override fun close() = Unit
                    },
                )
        }
        val fakeAccess = object : ApkAccessProvider {
            override fun prepare(input: InstalledPackageInput): PreparedApkAccess = PreparedApkAccess.Ready(
                scanApkPaths = listOf(fakeApk.absolutePath),
                originalStats = listOf(ApkFileStat(fakeApk.absolutePath, 4L, 1_700_000_000L)),
            )
        }

        // Include a probe-only dummy unit so ApkScannerEngine opens DexQuerySession.
        val dummyUnit = HookUnitSpec(
            unitId = "test_shealth_probe",
            featureId = "shealth_region",
            targetPackages = setOf(PackageNames.SHEALTH),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.AFTER_APP_CREATE,
            configSwitchKey = null,
            points = emptyList(),
        )
        val scannerRegistry = HookSpecRegistry(features = emptyList(), units = listOf(dummyUnit))
        val scanner = ApkScannerEngine(
            registry = scannerRegistry,
            dexQueryEngine = fakeDexEngine,
            apkAccessProvider = fakeAccess,
            moduleVersionCode = 13,
            androidSdkInt = 35,
            variantProbesProvider = { pkg -> if (pkg == PackageNames.SHEALTH) listOf(cnProbe) else emptyList() },
        )

        val scanned: PackageScanManifest = scanner.scanPackage(
            input = InstalledPackageInput(
                packageName = PackageNames.SHEALTH,
                longVersionCode = 7140003L,
                versionName = "7.1.4.003",
                lastUpdateTime = 1_700_000_000_000L,
                sourceDir = fakeApk.absolutePath,
            ),
            generation = 1L,
        )
        assertTrue(cnMarker in scanned.dexObservedStrings)

        // Verify JSON round-trip preserves dexObservedStrings.
        val decoded = CompatManifestCodec.decode(CompatManifestCodec.encode(scanned))
        assertNotNull(decoded)
        assertEquals(setOf(cnMarker), decoded!!.dexObservedStrings)

        // Verify CompatRepository.evaluateAdaptations fuses dexObservedStrings to match "cn" variant.
        val localDir = tempFolder.newFolder("compat_local")
        val remoteStore = CompatRemoteStore(localDir, InMemoryKvStore())
        val snapshot = InstalledPackageSnapshot(
            packageName = PackageNames.SHEALTH,
            versionName = "7.1.4.003",
            longVersionCode = 7140003L,
            lastUpdateTime = 1_700_000_000_000L,
            sourceDir = fakeApk.absolutePath,
        )
        val fakeCatalog = object : TargetPackageCatalog {
            override fun queryInstalled(packageName: String): InstalledPackageSnapshot? =
                if (packageName == PackageNames.SHEALTH) snapshot else null
        }
        val repo = CompatRepository(
            remoteStore = remoteStore,
            packageCatalog = fakeCatalog,
            registryProvider = { HookSpecRegistry.EMPTY },
        )
        repo.recordScanResult(decoded)

        val adaptationCatalog = AdaptationCatalog(
            catalogVersion = "1.0.0",
            apps = listOf(
                SupportedAppSpec(
                    appId = "shealth",
                    packageName = PackageNames.SHEALTH,
                    displayName = "三星健康",
                    category = AppCategory.SAMSUNG_ECOSYSTEM,
                    tier = RequirementTier.FEATURE_OPTIONAL,
                    romApplicability = RomApplicability.ANY_ANDROID_14_PLUS,
                    versionRange = VersionRangeSpec(),
                    variants = listOf(
                        AppVariantSpec(
                            variantId = "cn",
                            displayLabel = "国行版 (CN)",
                            supported = true,
                            probes = listOf(cnProbe),
                        ),
                        AppVariantSpec(
                            variantId = "global",
                            displayLabel = "国际版 (Global)",
                            supported = true,
                            probes = emptyList(),
                        ),
                    ),
                ),
            ),
        )
        val caps = DeviceCapabilities(
            profile = DeviceProfile(
                romFamily = RomFamily.HYPER_OS,
                manufacturer = "Xiaomi",
                model = "Test",
                sdkInt = 35,
            ),
            items = emptyMap(),
        )
        val uiState = repo.evaluateAdaptations(
            capabilities = caps,
            catalogOverride = adaptationCatalog,
        )
        val shealthEval = uiState.evaluations.single { it.appId == "shealth" }
        assertEquals("cn", shealthEval.detectedVariantId)
    }
}
