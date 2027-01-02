package com.alfred.wearbridge.hook.compat

import com.alfred.wearbridge.core.compat.ApkFingerprint
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.CompatManifestCodec
import com.alfred.wearbridge.core.compat.CompatReportCodec
import com.alfred.wearbridge.core.compat.CompatReportType
import com.alfred.wearbridge.core.compat.ConfigGatingMode
import com.alfred.wearbridge.core.compat.ExactSymbolTarget
import com.alfred.wearbridge.core.compat.FailOpenMode
import com.alfred.wearbridge.core.compat.FaultPhase
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.HookPointSpec
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.core.compat.InstallPhase
import com.alfred.wearbridge.core.compat.MemberKind
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.PointImportance
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.PointRole
import com.alfred.wearbridge.core.compat.ProcessScope
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.ResolvedMemberDescriptor
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.ScannedUnitResult
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.StrategyKind
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Executable

class HookOrchestratorTest {

    @Suppress("unused")
    class SyntheticHost {
        fun checkDevice(): Boolean = false
        fun guardInit(): String = "sem_init"
        fun syntheticCall(method: String): String = "host_call:$method"
    }

    private class FakeHookRecord(
        val id: String,
        val origin: Executable,
        val interceptor: (HookChainInvocation) -> Any?,
    ) {
        var unhooked: Boolean = false
    }

    private class FakeHookBackend : HookBackend {
        val records = ArrayList<FakeHookRecord>()

        override fun installHook(
            origin: Executable,
            id: String,
            priority: Int,
            interceptor: (HookChainInvocation) -> Any?,
        ): ManagedHookHandle {
            val rec = FakeHookRecord(id, origin, interceptor)
            records.add(rec)
            return object : ManagedHookHandle {
                override fun unhook() {
                    rec.unhooked = true
                }
            }
        }
    }

    private class MapRemoteReader : CompatRemoteReader {
        val ints = HashMap<String, Int>()
        val strings = HashMap<String, String>()
        val files = HashMap<String, String>()
        override fun readIndexInt(key: String, defaultValue: Int): Int = ints[key] ?: defaultValue
        override fun readIndexString(key: String): String? = strings[key]
        override fun readRemoteFileText(fileName: String): String? = files[fileName]
        override fun readPrefsFallbackText(groupName: String): String? = null
    }

    private val pkg = "com.samsung.wearable.watchuniteplugin"
    private val hostClass = SyntheticHost::class.java
    private val hostCl = hostClass.classLoader!!
    private val fk = "$pkg|0123456789abcdef|m=11|s=1|r=12345678|sdk=36"

    private fun methodDescriptor(name: String, desc: String) = ResolvedMemberDescriptor(
        kind = MemberKind.METHOD,
        owner = hostClass.name,
        name = name,
        descriptor = desc,
        isStatic = false,
    )

    private fun publishManifest(reader: MapRemoteReader, units: Map<String, ScannedUnitResult>) {
        val manifest = PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = 1L,
            scannedAtMs = 1_000L,
            scanDurationMs = 10L,
            scanMode = ScanMode.DEXKIT_STATIC,
            fingerprint = ApkFingerprint(
                packageName = pkg,
                longVersionCode = 1L,
                versionName = "1.0",
                lastUpdateTime = 1_000L,
                apkSetHash = "0123456789abcdef",
                splitNames = emptyList(),
                moduleVersionCode = 11,
                scanSchemaVersion = 1,
                specRevision = "12345678",
                androidSdkInt = 36,
                fastKey = fk,
            ),
            units = units,
        )
        val fileName = CompatIndexKeys.remoteFileName(pkg, 1L)
        reader.ints[CompatIndexKeys.KEY_SCHEMA_VERSION] = 1
        reader.strings[CompatIndexKeys.fpKey(pkg)] = fk
        reader.strings[CompatIndexKeys.fileKey(pkg)] = fileName
        reader.files[fileName] = CompatManifestCodec.encode(manifest)
    }

    private fun point(
        id: String,
        importance: PointImportance,
        allowFallback: Boolean = false,
        failOpenMode: FailOpenMode = FailOpenMode.PROCEED_ORIGINAL,
    ) = HookPointSpec(
        pointId = id,
        kind = MemberKind.METHOD,
        role = PointRole.HOOK_TARGET,
        importance = importance,
        allowInProcessFallback = allowFallback,
        failOpenMode = failOpenMode,
        strategies = listOf(ResolutionStrategy.ExactSymbol(ExactSymbolTarget(hostClass.name, "checkDevice", "()Z"))),
    )

    @Test
    fun skipsIncompatibleStaticAndSafetyGuardMiss_installsAvailableAndDegraded() {
        val unitAvailable = HookUnitSpec(
            unitId = "u.available",
            featureId = "f.1",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(point("check", PointImportance.REQUIRED)),
        )
        val unitIncompat = HookUnitSpec(
            unitId = "u.incompat",
            featureId = "f.2",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(
                point("check", PointImportance.REQUIRED),
                point("guard", PointImportance.SAFETY_GUARD),
            ),
        )
        val unitDegraded = HookUnitSpec(
            unitId = "u.degraded",
            featureId = "f.3",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(
                point("check", PointImportance.REQUIRED),
                point("opt", PointImportance.OPTIONAL_CAPABILITY),
            ),
        )

        val reader = MapRemoteReader()
        publishManifest(
            reader,
            mapOf(
                "u.available" to ScannedUnitResult(
                    unitId = "u.available",
                    featureId = "f.1",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                    ),
                ),
                "u.incompat" to ScannedUnitResult(
                    unitId = "u.incompat",
                    featureId = "f.2",
                    status = StaticUnitStatus.INCOMPATIBLE_STATIC,
                    summaryReason = "MISSING_GUARD:guard",
                    points = mapOf(
                        "check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                        "guard" to ResolvedPointRecord(status = PointResolveStatus.MISSING_GUARD),
                    ),
                ),
                "u.degraded" to ScannedUnitResult(
                    unitId = "u.degraded",
                    featureId = "f.3",
                    status = StaticUnitStatus.DEGRADED,
                    summaryReason = "MISSING_OPTIONAL:opt",
                    points = mapOf(
                        "check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                        "opt" to ResolvedPointRecord(status = PointResolveStatus.MISSING_OPTIONAL),
                    ),
                ),
            ),
        )

        val backend = FakeHookBackend()
        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(1L)
        }
        var incompatInstallerCalled = false

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(unitAvailable, unitIncompat, unitDegraded)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "u.available"
                    override fun install(context: ResolvedHookContext) {
                        context.hook("check", onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                    }
                },
                object : ManagedHookModule {
                    override val unitId = "u.incompat"
                    override fun install(context: ResolvedHookContext) {
                        incompatInstallerCalled = true
                    }
                },
                object : ManagedHookModule {
                    override val unitId = "u.degraded"
                    override fun install(context: ResolvedHookContext) {
                        context.hook("check", onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                    }
                },
            ),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(pkg, pkg, hostCl, fastKey = fk, isFirstPackage = true))

        assertFalse(incompatInstallerCalled)
        assertEquals(2, backend.records.size)
        assertEquals(listOf("u.available:check", "u.degraded:check"), backend.records.map { it.id })

        val summary = CompatReportCodec.decodeInstallSummary(sentReports.single().payloadJson)!!
        val stateByUnit = summary.units.associate { it.unitId to it.state }
        assertEquals(HookAvailabilityState.AVAILABLE, stateByUnit["u.available"])
        assertEquals(HookAvailabilityState.INCOMPATIBLE_STATIC, stateByUnit["u.incompat"])
        assertEquals(HookAvailabilityState.DEGRADED, stateByUnit["u.degraded"])
    }

    @Test
    fun installFailure_rollsBackPreviouslyInstalledHandlesAndSkipsDependentUnit() {
        val guardUnit = HookUnitSpec(
            unitId = "u.guard",
            featureId = "f.1",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(point("guard", PointImportance.REQUIRED)),
        )
        val dependentUnit = HookUnitSpec(
            unitId = "u.dependent",
            featureId = "f.1",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            dependsOnUnits = setOf("u.guard"),
            points = listOf(point("check", PointImportance.REQUIRED)),
        )

        val reader = MapRemoteReader()
        publishManifest(
            reader,
            mapOf(
                "u.guard" to ScannedUnitResult(
                    unitId = "u.guard",
                    featureId = "f.1",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "guard" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("guardInit", "()Ljava/lang/String;")),
                        ),
                    ),
                ),
                "u.dependent" to ScannedUnitResult(
                    unitId = "u.dependent",
                    featureId = "f.1",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                    ),
                ),
            ),
        )

        val backend = FakeHookBackend()
        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(1L)
        }
        var dependentInstalled = false

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(dependentUnit, guardUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "u.guard"
                    override fun install(context: ResolvedHookContext) {
                        context.hook("guard", onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit("ok") })
                        throw NoSuchMethodException("second hook drifted")
                    }
                },
                object : ManagedHookModule {
                    override val unitId = "u.dependent"
                    override fun install(context: ResolvedHookContext) {
                        dependentInstalled = true
                    }
                },
            ),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(pkg, pkg, hostCl, fastKey = fk))

        // First hook installed by u.guard was atomically rolled back (unhooked)!
        assertEquals(1, backend.records.size)
        assertTrue(backend.records[0].unhooked)
        assertFalse(dependentInstalled)

        val faultReport = sentReports.first { it.reportType == CompatReportType.RUNTIME_FAULT }
        val fault = CompatReportCodec.decodeRuntimeFault(faultReport.payloadJson)!!
        assertEquals("u.guard", fault.unitId)
        assertEquals(FaultPhase.INSTALL, fault.phase)
        assertTrue(fault.tripped)
    }

    @Test
    fun runtimeInvocation_separatesHostExceptions_tripsAndUnhooksOnLinkageDrift_andSupportsCustomFallback() {
        val unitProceed = HookUnitSpec(
            unitId = "u.runtime",
            featureId = "f.1",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(point("check", PointImportance.REQUIRED, failOpenMode = FailOpenMode.PROCEED_ORIGINAL)),
        )
        val unitSynthetic = HookUnitSpec(
            unitId = "u.synthetic",
            featureId = "f.2",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(point("call", PointImportance.REQUIRED, failOpenMode = FailOpenMode.CUSTOM_FALLBACK)),
        )

        val reader = MapRemoteReader()
        publishManifest(
            reader,
            mapOf(
                "u.runtime" to ScannedUnitResult(
                    unitId = "u.runtime",
                    featureId = "f.1",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "check" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                    ),
                ),
                "u.synthetic" to ScannedUnitResult(
                    unitId = "u.synthetic",
                    featureId = "f.2",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "call" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("syntheticCall", "(Ljava/lang/String;)Ljava/lang/String;")),
                        ),
                    ),
                ),
            ),
        )

        val backend = FakeHookBackend()
        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(1L)
        }
        var shouldThrowHookFault = false

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(unitProceed, unitSynthetic)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "u.runtime"
                    override fun install(context: ResolvedHookContext) {
                        context.hook(
                            pointId = "check",
                            onBefore = {
                                if (shouldThrowHookFault) throw NoSuchMethodException("drifted helper")
                                CircuitBreakerEngine.BeforeResult.Proceed
                            },
                        )
                    }
                },
                object : ManagedHookModule {
                    override val unitId = "u.synthetic"
                    override fun install(context: ResolvedHookContext) {
                        context.hook(
                            pointId = "call",
                            onBefore = { throw NoSuchFieldException("drifted provider") },
                            onFaultFallback = { _, err -> "bundle_error:${err.javaClass.simpleName}" },
                        )
                    }
                },
            ),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(pkg, pkg, hostCl, fastKey = fk))

        val runtimeHook = backend.records.first { it.id == "u.runtime:check" }
        // 1. Host proceed() exception propagates untouched and NEVER unhooks!
        assertThrows(IllegalStateException::class.java) {
            val unused = runtimeHook.interceptor(
                object : HookChainInvocation {
                    override val thisObject = SyntheticHost()
                    override val args = emptyList<Any?>()
                    override fun proceed(): Any? = throw IllegalStateException("host failure")
                    override fun proceedWith(vararg newArgs: Any?): Any? = proceed()
                },
            )
            assertEquals(null, unused)
        }
        assertFalse(runtimeHook.unhooked)

        // 2. WearBridge hook-body reflective drift trips breaker, unhooks handle, and fails open to host result.
        shouldThrowHookFault = true
        val fallbackVal = runtimeHook.interceptor(
            object : HookChainInvocation {
                override val thisObject = SyntheticHost()
                override val args = emptyList<Any?>()
                override fun proceed(): Any? = false
                override fun proceedWith(vararg newArgs: Any?): Any? = false
            },
        )
        assertEquals(false, fallbackVal)
        assertTrue(runtimeHook.unhooked)

        // 3. Synthetic provider hook uses CUSTOM_FALLBACK and NEVER calls host proceed().
        val syntheticHook = backend.records.first { it.id == "u.synthetic:call" }
        var hostProceeded = false
        val synthResult = syntheticHook.interceptor(
            object : HookChainInvocation {
                override val thisObject = SyntheticHost()
                override val args = listOf("__wearbridge_dump__")
                override fun proceed(): Any? {
                    hostProceeded = true
                    return "wrong_host_path"
                }
                override fun proceedWith(vararg newArgs: Any?): Any? = proceed()
            },
        )
        assertFalse(hostProceeded)
        assertEquals("bundle_error:NoSuchFieldException", synthResult)
        assertTrue(syntheticHook.unhooked)
    }

    @Test
    fun cacheMiss_skipsR8UnitAsPendingScan_runsFallbackSafeUnit_andEmitsCacheMiss() {
        val r8Unit = HookUnitSpec(
            unitId = "u.r8",
            featureId = "f.r8",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            configGatingMode = ConfigGatingMode.INSTALL_TIME,
            points = listOf(point("p", PointImportance.REQUIRED, allowFallback = false)),
        )
        val safeUnit = HookUnitSpec(
            unitId = "u.safe",
            featureId = "f.safe",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            points = listOf(point("p", PointImportance.REQUIRED, allowFallback = true)),
        )

        val emptyReader = MapRemoteReader()
        val backend = FakeHookBackend()
        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(1L)
        }
        var r8Called = false
        var safeUsedFallback = false

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(r8Unit, safeUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "u.r8"
                    override fun install(context: ResolvedHookContext) {
                        r8Called = true
                    }
                },
                object : ManagedHookModule {
                    override val unitId = "u.safe"
                    override fun install(context: ResolvedHookContext) {
                        safeUsedFallback = context.usingFallback
                        val m = hostClass.getDeclaredMethod("checkDevice")
                        context.hookExecutable("p", m, onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                    }
                },
            ),
            loader = FastManifestLoader(emptyReader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(pkg, pkg, hostCl, fastKey = fk))

        assertFalse(r8Called)
        assertTrue(safeUsedFallback)
        assertEquals(1, backend.records.size)
        assertTrue(sentReports.any { it.reportType == CompatReportType.CACHE_MISS })
        val summary = CompatReportCodec.decodeInstallSummary(
            sentReports.first { it.reportType == CompatReportType.INSTALL_SUMMARY }.payloadJson,
        )!!
        val map = summary.units.associate { it.unitId to it.state }
        assertEquals(HookAvailabilityState.PENDING_SCAN, map["u.r8"])
        assertEquals(HookAvailabilityState.AVAILABLE, map["u.safe"])
    }

    @Test
    fun lateLoadedPackage_requireFirstPackageFalse_deliversAfterAppCreateOnce() {
        val spayPkg = "com.samsung.android.samsungpay.gear"
        val spayUnit = HookUnitSpec(
            unitId = "spay.device_unlock",
            featureId = "wearable_device_unlock",
            targetPackages = setOf(spayPkg),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.AFTER_APP_CREATE,
            requireFirstPackage = false,
            points = listOf(point("check", PointImportance.REQUIRED, allowFallback = true)),
        )

        val backend = FakeHookBackend()
        val reporter = HookCompatReporter(sender = { _, _, _ -> }).apply { markReadyForTest(1L) }
        var installCount = 0
        var hookRegistrationCount = 0
        var capturedHookCallback: ((android.app.Application) -> Unit)? = null

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(spayUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "spay.device_unlock"
                    override fun install(context: ResolvedHookContext) {
                        installCount++
                        val m = hostClass.getDeclaredMethod("checkDevice")
                        context.hookExecutable("check", m, onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                    }
                },
            ),
            loader = FastManifestLoader(MapRemoteReader()),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
            currentAppResolver = { null },
            afterAppCreateHooker = { cb ->
                hookRegistrationCount++
                capturedHookCallback = cb
            },
        )

        val lateTarget = HookTarget(
            packageName = spayPkg,
            processName = "com.samsung.android.host",
            classLoader = hostCl,
            fastKey = "$spayPkg|abc|m=11|s=1|r=12345678|sdk=36",
            isFirstPackage = false,
        )
        // Calling onPackageReady twice before Application.onCreate registers only ONE onCreate hook.
        orchestrator.onPackageReady(lateTarget)
        orchestrator.onPackageReady(lateTarget)
        assertEquals(0, installCount)
        assertEquals(1, hookRegistrationCount)
        val callback = capturedHookCallback
        assertTrue(callback != null)

        // Simulate Application.onCreate firing twice -> unit installs strictly once per (pkg, proc).
        val fakeApp = android.app.Application()
        callback!!.invoke(fakeApp)
        callback.invoke(fakeApp)
        assertEquals(1, installCount)
        assertEquals(1, backend.records.size)

        // Also verify immediate delivery when ActivityThread.currentApplication() is already non-null.
        var immediateInstallCount = 0
        var hookedOnCreate = false
        val immediateOrchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(spayUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "spay.device_unlock"
                    override fun install(context: ResolvedHookContext) {
                        immediateInstallCount++
                    }
                },
            ),
            loader = FastManifestLoader(MapRemoteReader()),
            reporter = HookCompatReporter(sender = { _, _, _ -> }).apply { markReadyForTest(1L) },
            hookBackend = FakeHookBackend(),
            configProvider = { SyncConfig() },
            currentAppResolver = { fakeApp },
            afterAppCreateHooker = { hookedOnCreate = true },
        )
        immediateOrchestrator.onPackageReady(lateTarget)
        immediateOrchestrator.onPackageReady(lateTarget)
        assertEquals(1, immediateInstallCount)
        assertFalse(hookedOnCreate)
    }

    @Test
    fun cachedReflectOnlyFallbackManifest_setsUsingFallbackTrue() {
        val btPkg = "com.android.bluetooth"
        val btFk = "$btPkg|0123456789abcdef|m=11|s=1|r=12345678|sdk=36"
        val btUnit = HookUnitSpec(
            unitId = "bt.battery.announcer",
            featureId = "bluetooth_battery",
            targetPackages = setOf(btPkg),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.EARLY_PACKAGE_READY,
            requireFirstPackage = false,
            points = listOf(point("adapter", PointImportance.REQUIRED, allowFallback = true)),
        )

        val reader = MapRemoteReader()
        val manifest = PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = 1L,
            scannedAtMs = 1_000L,
            scanDurationMs = 2L,
            scanMode = ScanMode.REFLECT_ONLY_FALLBACK,
            scanFallbackReason = ScanFallbackReason.DEX_STRIPPED_APK,
            fingerprint = ApkFingerprint(
                packageName = btPkg,
                longVersionCode = 36L,
                versionName = "16",
                lastUpdateTime = 1_000L,
                apkSetHash = "0123456789abcdef",
                splitNames = emptyList(),
                moduleVersionCode = 11,
                scanSchemaVersion = 1,
                specRevision = "12345678",
                androidSdkInt = 36,
                fastKey = btFk,
            ),
            units = mapOf(
                "bt.battery.announcer" to ScannedUnitResult(
                    unitId = "bt.battery.announcer",
                    featureId = "bluetooth_battery",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "adapter" to ResolvedPointRecord(
                            status = PointResolveStatus.RUNTIME_DEFERRED,
                            strategyUsed = StrategyKind.RUNTIME_PROBE,
                            candidatesFound = 0,
                            members = emptyList(),
                        ),
                    ),
                ),
            ),
        )
        val fileName = CompatIndexKeys.remoteFileName(btPkg, 1L)
        reader.ints[CompatIndexKeys.KEY_SCHEMA_VERSION] = 1
        reader.strings[CompatIndexKeys.fpKey(btPkg)] = btFk
        reader.strings[CompatIndexKeys.fileKey(btPkg)] = fileName
        reader.files[fileName] = CompatManifestCodec.encode(manifest)

        val backend = FakeHookBackend()
        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(36L)
        }
        var observedUsingFallback = false

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(btUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "bt.battery.announcer"
                    override fun install(context: ResolvedHookContext) {
                        observedUsingFallback = context.usingFallback
                        val m = hostClass.getDeclaredMethod("checkDevice")
                        context.hookExecutable("adapter", m, onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                    }
                },
            ),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(btPkg, btPkg, hostCl, fastKey = btFk, isFirstPackage = true))
        assertTrue(observedUsingFallback)
        assertEquals(1, backend.records.size)
        val summary = CompatReportCodec.decodeInstallSummary(sentReports.single().payloadJson)!!
        assertTrue(summary.units.single().fallbackUsed)
        assertEquals(HookAvailabilityState.AVAILABLE, summary.units.single().state)
    }

    @Test
    fun installPhaseBoth_lateFailureRollsBackEarlyAndLateHandlesAtomically() {
        val bothUnit = HookUnitSpec(
            unitId = "u.both",
            featureId = "f.both",
            targetPackages = setOf(pkg),
            processScope = ProcessScope.MAIN_ONLY,
            installPhase = InstallPhase.BOTH,
            points = listOf(
                point("early_pt", PointImportance.REQUIRED),
                point("late_pt", PointImportance.REQUIRED),
            ),
        )

        val reader = MapRemoteReader()
        publishManifest(
            reader,
            mapOf(
                "u.both" to ScannedUnitResult(
                    unitId = "u.both",
                    featureId = "f.both",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "early_pt" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("guardInit", "()Ljava/lang/String;")),
                        ),
                        "late_pt" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(methodDescriptor("checkDevice", "()Z")),
                        ),
                    ),
                ),
            ),
        )

        val backend = FakeHookBackend()
        val reporter = HookCompatReporter(sender = { _, _, _ -> }).apply { markReadyForTest(1L) }
        var onCreateCb: ((android.app.Application) -> Unit)? = null

        val orchestrator = HookOrchestrator(
            registry = HookSpecRegistry(emptyList(), listOf(bothUnit)),
            modules = listOf(
                object : ManagedHookModule {
                    override val unitId = "u.both"
                    override fun install(context: ResolvedHookContext) {
                        if (context.app == null) {
                            context.hook("early_pt", onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit("ok") })
                        } else {
                            context.hook("late_pt", onBefore = { CircuitBreakerEngine.BeforeResult.ShortCircuit(true) })
                            throw NoSuchMethodException("late hook failed")
                        }
                    }
                },
            ),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = backend,
            configProvider = { SyncConfig() },
            currentAppResolver = { null },
            afterAppCreateHooker = { cb -> onCreateCb = cb },
        )

        orchestrator.onPackageReady(HookTarget(pkg, pkg, hostCl, fastKey = fk))
        assertEquals(1, backend.records.size)
        assertFalse(backend.records[0].unhooked)

        // When APP_CREATE fails, BOTH the EARLY handle and the LATE handle are rolled back atomically.
        onCreateCb!!.invoke(android.app.Application())
        assertEquals(2, backend.records.size)
        assertTrue(backend.records[0].unhooked)
        assertTrue(backend.records[1].unhooked)
    }

    @Test
    fun deskClockProbeOnlyManagedModule_verifiesBoundClassAnchorWithoutMethodOverride() {
        val dcPkg = PackageNames.DESKCLOCK
        val dcFk = "$dcPkg|5bed1752891448ab|m=16|s=1|r=${WearBridgeHookCatalog.specRevision}|sdk=37"
        val reader = MapRemoteReader()
        val manifest = PackageScanManifest(
            schemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            generation = 1L,
            scannedAtMs = 1_000L,
            scanDurationMs = 10L,
            scanMode = ScanMode.DEXKIT_STATIC,
            scanFallbackReason = null,
            fingerprint = ApkFingerprint(
                packageName = dcPkg,
                longVersionCode = 1306003700L,
                versionName = "18.37.0",
                lastUpdateTime = 1_000L,
                apkSetHash = "5bed1752891448ab",
                splitNames = emptyList(),
                moduleVersionCode = 16,
                scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
                specRevision = WearBridgeHookCatalog.specRevision,
                androidSdkInt = 37,
                fastKey = dcFk,
            ),
            units = mapOf(
                WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR to ScannedUnitResult(
                    unitId = WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR,
                    featureId = "alarm_sync",
                    status = StaticUnitStatus.AVAILABLE,
                    points = mapOf(
                        "deskclock_addition_provider" to ResolvedPointRecord(
                            status = PointResolveStatus.RESOLVED,
                            strategyUsed = StrategyKind.EXACT,
                            candidatesFound = 1,
                            members = listOf(
                                ResolvedMemberDescriptor(
                                    kind = MemberKind.CLASS,
                                    owner = hostClass.name,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val fileName = CompatIndexKeys.remoteFileName(dcPkg, 1L)
        reader.ints[CompatIndexKeys.KEY_SCHEMA_VERSION] = CompatIndexKeys.SCHEMA_VERSION
        reader.strings[CompatIndexKeys.fpKey(dcPkg)] = dcFk
        reader.strings[CompatIndexKeys.fileKey(dcPkg)] = fileName
        reader.files[fileName] = CompatManifestCodec.encode(manifest)

        val sentReports = ArrayList<PendingCompatReport>()
        val reporter = HookCompatReporter(sender = { _, r, _ -> sentReports.add(r) }).apply {
            markReadyForTest(37L)
        }
        val orchestrator = HookOrchestrator(
            registry = WearBridgeHookCatalog.registry,
            modules = ProbeOnlyManagedModules.all(),
            loader = FastManifestLoader(reader),
            reporter = reporter,
            hookBackend = FakeHookBackend(),
            configProvider = { SyncConfig() },
        )

        orchestrator.onPackageReady(HookTarget(dcPkg, dcPkg, hostCl, fastKey = dcFk, isFirstPackage = true))
        val installSummaryReport = sentReports.single { it.reportType == CompatReportType.INSTALL_SUMMARY }
        val summary = CompatReportCodec.decodeInstallSummary(installSummaryReport.payloadJson)!!
        assertEquals(1, summary.units.size)
        assertEquals(WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR, summary.units[0].unitId)
        assertEquals(HookAvailabilityState.AVAILABLE, summary.units[0].state)
        assertFalse(summary.units[0].fallbackUsed)
    }
}
