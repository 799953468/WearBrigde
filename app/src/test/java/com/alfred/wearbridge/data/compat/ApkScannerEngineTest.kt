package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.ApkFileStat
import com.alfred.wearbridge.core.compat.ApkFingerprintCalculator
import com.alfred.wearbridge.core.compat.ExactSymbolTarget
import com.alfred.wearbridge.core.compat.HookPointSpec
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.core.compat.InstallPhase
import com.alfred.wearbridge.core.compat.MemberKind
import com.alfred.wearbridge.core.compat.MemberValidator
import com.alfred.wearbridge.core.compat.PointImportance
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.PointRole
import com.alfred.wearbridge.core.compat.ProcessScope
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.StrategyKind
import com.alfred.wearbridge.core.compat.VersionProfileEntry
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkScannerEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun dexStrippedSystemApk_entersReflectOnlyFallbackWithoutDisablingFallbackUnits() {
        val strippedApk = createZipFile("Bluetooth.apk", listOf("AndroidManifest.xml", "resources.arsc"))
        val inspection = ZipDexInspector.inspect(listOf(strippedApk.absolutePath))
        assertEquals(0, inspection.totalDexEntries)
        assertTrue(inspection.dexBearingApks.isEmpty())

        val btUnit = HookUnitSpec(
            unitId = "bt.battery.announcer",
            featureId = "bt_battery",
            targetPackages = setOf(PackageNames.BLUETOOTH),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.BOTH,
            points = listOf(
                HookPointSpec(
                    pointId = "adapter_service",
                    kind = MemberKind.CLASS,
                    role = PointRole.HOOK_TARGET,
                    importance = PointImportance.REQUIRED,
                    allowInProcessFallback = true,
                    strategies = listOf(
                        ResolutionStrategy.ExactSymbol(ExactSymbolTarget("com.android.bluetooth.btservice.AdapterService")),
                    ),
                ),
            ),
        )
        val r8OnlyUnit = HookUnitSpec(
            unitId = "bt.r8_only",
            featureId = "bt_r8",
            targetPackages = setOf(PackageNames.BLUETOOTH),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.AFTER_APP_CREATE,
            points = listOf(
                HookPointSpec(
                    pointId = "obfuscated_sym",
                    kind = MemberKind.METHOD,
                    role = PointRole.HOOK_TARGET,
                    importance = PointImportance.REQUIRED,
                    allowInProcessFallback = false,
                    strategies = listOf(
                        ResolutionStrategy.DexStructuralSignature(usingStrings = listOf("secret")),
                    ),
                ),
            ),
        )
        val registry = HookSpecRegistry(emptyList(), listOf(btUnit, r8OnlyUnit))
        val engine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult {
                    val insp = ZipDexInspector.inspect(apkPaths)
                    return if (insp.totalDexEntries == 0) {
                        DexSessionOpenResult.Fallback(ScanFallbackReason.DEX_STRIPPED_APK, "0 dex")
                    } else {
                        error("should not open dex")
                    }
                }
            },
            apkAccessProvider = DefaultApkAccessProvider(tempFolder.newFolder("stage"), 10000, shell = null),
            moduleVersionCode = 11,
            androidSdkInt = 35,
            clockMs = { 1_000L },
        )

        val manifest = engine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.BLUETOOTH,
                longVersionCode = 350000L,
                versionName = "15",
                lastUpdateTime = 5000L,
                sourceDir = strippedApk.absolutePath,
            ),
            generation = 1L,
        )

        assertEquals(ScanMode.REFLECT_ONLY_FALLBACK, manifest.scanMode)
        assertEquals(ScanFallbackReason.DEX_STRIPPED_APK, manifest.scanFallbackReason)
        assertEquals(StaticUnitStatus.AVAILABLE, manifest.units["bt.battery.announcer"]?.status)
        assertEquals(
            PointResolveStatus.RUNTIME_DEFERRED,
            manifest.units["bt.battery.announcer"]?.points?.get("adapter_service")?.status,
        )
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, manifest.units["bt.r8_only"]?.status)
    }

    @Test
    fun versionProfiledMap_anchorRef_andExactOneAmbiguityRejection() {
        val fakeApk = createZipFile("shm.apk", listOf("classes.dex"))

        val unit = HookUnitSpec(
            unitId = "shm.region.core",
            featureId = "shm_region",
            targetPackages = setOf(PackageNames.SHM),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.AFTER_APP_CREATE,
            points = listOf(
                // Anchor class resolved via Tier 3 with HasEnumConstant validator
                HookPointSpec(
                    pointId = "onboarding_anchor",
                    kind = MemberKind.METHOD,
                    role = PointRole.HOOK_TARGET,
                    importance = PointImportance.REQUIRED,
                    allowInProcessFallback = false,
                    strategies = listOf(
                        ResolutionStrategy.DexStructuralSignature(
                            searchPackages = listOf("com.samsung.shm.util"),
                            returnTypeSuffix = "SupportedType",
                        ),
                    ),
                    postValidators = listOf(MemberValidator.HasEnumConstant("ALL_SUPPORT")),
                ),
                // Child point referencing anchorRef
                HookPointSpec(
                    pointId = "saved_country",
                    kind = MemberKind.METHOD,
                    role = PointRole.HOOK_TARGET,
                    importance = PointImportance.REQUIRED,
                    allowInProcessFallback = false,
                    strategies = listOf(
                        ResolutionStrategy.VersionProfiledMap(
                            listOf(
                                VersionProfileEntry(
                                    packageName = PackageNames.SHM,
                                    minVersionCode = 100L,
                                    maxVersionCode = 199L,
                                    target = ExactSymbolTarget("com.samsung.shm.util.OldO", "D", "()Ljava/lang/String;", true),
                                ),
                            ),
                        ),
                        ResolutionStrategy.DexStructuralSignature(
                            anchorRef = "onboarding_anchor",
                            returnType = "java.lang.String",
                            usingStrings = listOf("SAVED_COUNTRY"),
                        ),
                    ),
                ),
                // Optional point that matches >1 candidates -> AMBIGUOUS -> unit DEGRADED
                HookPointSpec(
                    pointId = "ambiguous_optional",
                    kind = MemberKind.METHOD,
                    role = PointRole.HOOK_TARGET,
                    importance = PointImportance.OPTIONAL_CAPABILITY,
                    allowInProcessFallback = false,
                    strategies = listOf(
                        ResolutionStrategy.DexStructuralSignature(usingStrings = listOf("DUP_TAG")),
                    ),
                ),
            ),
        )

        val fakeSession = FakeDexQuerySession(
            structuralMethods = { sig, anchorOwner, _ ->
                when {
                    sig.returnTypeSuffix == "SupportedType" -> listOf(
                        DexMethodCandidate(
                            owner = "com.samsung.shm.util.q",
                            name = "f",
                            descriptor = "()Lcom/samsung/shm/SupportedType;",
                            isStatic = true,
                            returnTypeDescriptor = "Lcom/samsung/shm/SupportedType;",
                            paramCount = 0,
                            returnTypeEnumConstants = setOf("ALL_SUPPORT", "NOT_SUPPORT"),
                        ),
                    )
                    anchorOwner == "com.samsung.shm.util.q" && "SAVED_COUNTRY" in sig.usingStrings -> listOf(
                        DexMethodCandidate(
                            owner = "com.samsung.shm.util.q",
                            name = "h",
                            descriptor = "()Ljava/lang/String;",
                            isStatic = true,
                            returnTypeDescriptor = "Ljava/lang/String;",
                            paramCount = 0,
                        ),
                    )
                    "DUP_TAG" in sig.usingStrings -> listOf(
                        DexMethodCandidate("a.b", "m1", "()Z", true, "Z", 0),
                        DexMethodCandidate("a.b", "m2", "()Z", true, "Z", 0),
                    )
                    else -> emptyList()
                }
            },
        )

        val registry = HookSpecRegistry(emptyList(), listOf(unit))
        val engine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    DexSessionOpenResult.Opened(fakeSession)
            },
            apkAccessProvider = DefaultApkAccessProvider(tempFolder.newFolder("stage2"), 10000, shell = null),
            moduleVersionCode = 11,
            androidSdkInt = 35,
        )

        // Version 250 is outside [100..199], so Tier 2 skips and Tier 3 resolves using anchorOwner!
        val manifest = engine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.SHM,
                longVersionCode = 250L,
                versionName = "1.5.0",
                lastUpdateTime = 9000L,
                sourceDir = fakeApk.absolutePath,
            ),
            generation = 2L,
        )

        assertEquals(ScanMode.DEXKIT_STATIC, manifest.scanMode)
        assertNull(manifest.scanFallbackReason)
        val scanned = manifest.units["shm.region.core"]!!
        assertEquals(StaticUnitStatus.DEGRADED, scanned.status)
        assertEquals(PointResolveStatus.RESOLVED, scanned.points["onboarding_anchor"]?.status)
        assertEquals(StrategyKind.DEX_SIGNATURE, scanned.points["saved_country"]?.strategyUsed)
        assertEquals("com.samsung.shm.util.q", scanned.points["saved_country"]?.members?.first()?.owner)
        assertEquals("h", scanned.points["saved_country"]?.members?.first()?.name)
        assertEquals(PointResolveStatus.AMBIGUOUS, scanned.points["ambiguous_optional"]?.status)
        assertEquals(2, scanned.points["ambiguous_optional"]?.candidatesFound)
    }

    @Test
    fun rootStagingFallback_preservesOriginalWholeSecondStatAndCleansUpTempDir() {
        val stagingRoot = tempFolder.newFolder("compat_stage")
        val fakeOrigPath = "/data/app/~~unreadable/com.sec.android.app.shealth/base.apk"
        val stagedPayload = createZipFile("source_copy.apk", listOf("classes.dex"))

        val fakeShell = object : ShellExecutor {
            override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                // Simulate cp by writing stagedPayload to the destination path referenced in `cp`.
                val cpCmd = commands.firstOrNull { it.startsWith("cp ") }
                if (cpCmd != null) {
                    val dstPath = cpCmd.split("'").filter { it.isNotBlank() }.last()
                    stagedPayload.copyTo(File(dstPath), overwrite = true)
                }
                val out = buildString {
                    appendLine(DefaultApkAccessProvider.STAT_START)
                    appendLine("123456 1730000123")
                    appendLine(DefaultApkAccessProvider.STAT_END)
                }
                return ShellResult(0, out)
            }
        }

        val provider = DefaultApkAccessProvider(
            stagingRootDir = stagingRoot,
            appUid = 10250,
            shell = fakeShell,
        )
        val input = InstalledPackageInput(
            packageName = PackageNames.SHEALTH,
            longVersionCode = 70104003L,
            versionName = "7.1.4.003",
            lastUpdateTime = 1730000123_000L,
            sourceDir = fakeOrigPath,
        )

        val prepared = provider.prepare(input)
        assertTrue(prepared is PreparedApkAccess.Ready)
        prepared as PreparedApkAccess.Ready
        assertEquals(1, prepared.originalStats.size)
        assertEquals(
            ApkFileStat(path = fakeOrigPath, sizeBytes = 123456L, mtimeSec = 1730000123L),
            prepared.originalStats[0],
        )
        assertTrue(File(prepared.scanApkPaths[0]).isFile)

        // Verify statOriginalApks produces identical hash without staging.
        val statOnly = provider.statOriginalApks(input)
        assertEquals(
            ApkFingerprintCalculator.computeApkSetHash(prepared.originalStats),
            ApkFingerprintCalculator.computeApkSetHash(statOnly),
        )

        // Cleanup removes staged APK files.
        prepared.cleanup()
        assertFalse(File(prepared.scanApkPaths[0]).exists())
    }

    @Test
    fun unreadableApkWithoutRoot_returnsApkUnreadableFallback() {
        val provider = DefaultApkAccessProvider(tempFolder.newFolder("stage3"), 10000, shell = null)
        val registry = HookSpecRegistry(
            emptyList(),
            listOf(
                HookUnitSpec(
                    unitId = "shealth.r8",
                    featureId = "shealth",
                    targetPackages = setOf(PackageNames.SHEALTH),
                    processScope = ProcessScope.ALL_PROCESSES,
                    installPhase = InstallPhase.AFTER_APP_CREATE,
                    points = listOf(
                        HookPointSpec(
                            pointId = "china_acc",
                            kind = MemberKind.METHOD,
                            role = PointRole.HOOK_TARGET,
                            importance = PointImportance.REQUIRED,
                            allowInProcessFallback = false,
                            strategies = listOf(ResolutionStrategy.DexStructuralSignature(usingStrings = listOf("CN"))),
                        ),
                    ),
                ),
            ),
        )
        val engine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    error("must not invoke dex engine for unreadable APK")
            },
            apkAccessProvider = provider,
            moduleVersionCode = 11,
            androidSdkInt = 35,
        )

        val manifest = engine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.SHEALTH,
                longVersionCode = 1L,
                versionName = "7.0",
                lastUpdateTime = 1L,
                sourceDir = "/nonexistent/restricted/base.apk",
            ),
            generation = 1L,
        )
        assertEquals(ScanMode.REFLECT_ONLY_FALLBACK, manifest.scanMode)
        assertEquals(ScanFallbackReason.APK_UNREADABLE, manifest.scanFallbackReason)
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, manifest.units["shealth.r8"]?.status)
    }

    @Test
    fun deskClockAnchor_resolvesClassWithoutDeclaredCallOverrideAndAllowsStrippedDexFallback() {
        val dexApk = createZipFile("MIUIDeskClock.apk", listOf("classes.dex"))
        val strippedApk = createZipFile("MIUIDeskClock_stripped.apk", listOf("AndroidManifest.xml"))
        val registry = WearBridgeHookCatalog.registry
        val provider = DefaultApkAccessProvider(tempFolder.newFolder("stage_dc"), 10000, shell = null)

        // 1. Real Xiaomi DeskClock DEX: AdditionProvider inherits ContentProvider.call() without overriding it.
        val xiaomiSession = FakeDexQuerySession(
            exactClasses = mapOf(
                "com.android.deskclock.addition.AdditionProvider" to DexClassCandidate(
                    owner = "com.android.deskclock.addition.AdditionProvider",
                ),
            ),
        )
        val xiaomiEngine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    DexSessionOpenResult.Opened(xiaomiSession)
            },
            apkAccessProvider = provider,
            moduleVersionCode = 16,
            androidSdkInt = 37,
        )
        val xiaomiManifest = xiaomiEngine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.DESKCLOCK,
                longVersionCode = 1306003700L,
                versionName = "18.37.0",
                lastUpdateTime = 1000L,
                sourceDir = dexApk.absolutePath,
            ),
            generation = 1L,
        )
        val xiaomiUnit = xiaomiManifest.units[WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR]!!
        assertEquals(ScanMode.DEXKIT_STATIC, xiaomiManifest.scanMode)
        assertEquals(StaticUnitStatus.AVAILABLE, xiaomiUnit.status)
        val xiaomiPoint = xiaomiUnit.points["deskclock_addition_provider"]!!
        assertEquals(PointResolveStatus.RESOLVED, xiaomiPoint.status)
        assertEquals(MemberKind.CLASS, xiaomiPoint.members.single().kind)
        assertEquals("com.android.deskclock.addition.AdditionProvider", xiaomiPoint.members.single().owner)

        // 2. Non-Xiaomi DeskClock DEX lacking AdditionProvider remains INCOMPATIBLE_STATIC.
        val aospEngine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult =
                    DexSessionOpenResult.Opened(FakeDexQuerySession())
            },
            apkAccessProvider = provider,
            moduleVersionCode = 16,
            androidSdkInt = 37,
        )
        val aospManifest = aospEngine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.DESKCLOCK,
                longVersionCode = 1500L,
                versionName = "15.0",
                lastUpdateTime = 1000L,
                sourceDir = dexApk.absolutePath,
            ),
            generation = 2L,
        )
        val aospUnit = aospManifest.units[WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR]!!
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, aospUnit.status)
        assertEquals(
            PointResolveStatus.MISSING_REQUIRED,
            aospUnit.points["deskclock_addition_provider"]?.status,
        )

        // 3. Dexpreopt-stripped system DeskClock APK falls back to runtime reflection cleanly.
        val strippedEngine = ApkScannerEngine(
            registry = registry,
            dexQueryEngine = object : DexQueryEngine {
                override fun open(apkPaths: List<String>): DexSessionOpenResult {
                    val insp = ZipDexInspector.inspect(apkPaths)
                    if (insp.totalDexEntries == 0) {
                        return DexSessionOpenResult.Fallback(ScanFallbackReason.DEX_STRIPPED_APK, "0 dex")
                    } else {
                        error("expected stripped APK")
                    }
                }
            },
            apkAccessProvider = provider,
            moduleVersionCode = 16,
            androidSdkInt = 37,
        )
        val strippedManifest = strippedEngine.scanPackage(
            InstalledPackageInput(
                packageName = PackageNames.DESKCLOCK,
                longVersionCode = 1306003700L,
                versionName = "18.37.0",
                lastUpdateTime = 1000L,
                sourceDir = strippedApk.absolutePath,
            ),
            generation = 3L,
        )
        val strippedUnit = strippedManifest.units[WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR]!!
        assertEquals(ScanMode.REFLECT_ONLY_FALLBACK, strippedManifest.scanMode)
        assertEquals(ScanFallbackReason.DEX_STRIPPED_APK, strippedManifest.scanFallbackReason)
        assertEquals(StaticUnitStatus.AVAILABLE, strippedUnit.status)
        assertEquals(
            PointResolveStatus.RUNTIME_DEFERRED,
            strippedUnit.points["deskclock_addition_provider"]?.status,
        )
    }

    private fun createZipFile(name: String, entryNames: List<String>): File {
        val file = tempFolder.newFile(name)
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            for (entry in entryNames) {
                zos.putNextEntry(ZipEntry(entry))
                zos.write(byteArrayOf(1, 2, 3))
                zos.closeEntry()
            }
        }
        return file
    }

    private class FakeDexQuerySession(
        private val exactClasses: Map<String, DexClassCandidate> = emptyMap(),
        private val exactMethods: (String, String, String, Boolean?) -> List<DexMethodCandidate> = { _, _, _, _ -> emptyList() },
        private val structuralMethods: (ResolutionStrategy.DexStructuralSignature, String?, Boolean) -> List<DexMethodCandidate> = { _, _, _ -> emptyList() },
    ) : DexQuerySession {
        override fun findExactClass(owner: String): DexClassCandidate? = exactClasses[owner]
        override fun findExactMethods(owner: String, name: String, descriptor: String, isStatic: Boolean?): List<DexMethodCandidate> =
            exactMethods(owner, name, descriptor, isStatic)
        override fun findExactConstructors(owner: String, descriptor: String): List<DexMethodCandidate> = emptyList()
        override fun findExactFields(owner: String, name: String, descriptor: String, isStatic: Boolean?): List<DexFieldCandidate> = emptyList()
        override fun findClasses(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?): List<DexClassCandidate> = emptyList()
        override fun findMethods(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?, isConstructor: Boolean): List<DexMethodCandidate> =
            structuralMethods(signature, anchorOwner, isConstructor)
        override fun findFields(signature: ResolutionStrategy.DexStructuralSignature, anchorOwner: String?): List<DexFieldCandidate> = emptyList()
        override fun close() = Unit
    }
}
