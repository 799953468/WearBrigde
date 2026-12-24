package com.alfred.wearbridge.hook.compat

import android.app.Application
import com.alfred.wearbridge.core.compat.CircuitBreakerEngine
import com.alfred.wearbridge.core.compat.FaultPhase
import com.alfred.wearbridge.core.compat.HookAvailabilityPolicy
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.HookUnitSpec
import com.alfred.wearbridge.core.compat.InstallPhase
import com.alfred.wearbridge.core.compat.InstallSummaryUnit
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.UnitEvaluationInput
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.hook.camera.WatchCameraControllerHook
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import com.alfred.wearbridge.hook.unlock.SHealthRegionHook
import com.alfred.wearbridge.hook.unlock.SamsungPayGearHook
import com.alfred.wearbridge.hook.unlock.ShmRegionHook
import com.alfred.wearbridge.hook.unlock.SupportApiGuardHook
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Migrated hook module managed by [HookOrchestrator]. */
internal interface ManagedHookModule {
    val unitId: String
    fun install(context: ResolvedHookContext)
}

/**
 * Coordinates pre-hook compatibility gating, fast manifest binding, lifecycle phase dispatch,
 * atomic install-time rollback, and batched uplink reporting inside hooked processes.
 */
internal class HookOrchestrator(
    private val registry: HookSpecRegistry = WearBridgeHookCatalog.registry,
    modules: List<ManagedHookModule> = emptyList(),
    private val loader: FastManifestLoader = FastManifestLoader(),
    private val breaker: CircuitBreakerEngine = CircuitBreakerEngine(),
    val reporter: HookCompatReporter = HookCompatReporter(),
    private val hookBackend: HookBackend = XposedHookBackend,
    private val configProvider: () -> SyncConfig = { HookConfig.current() },
    private val currentAppResolver: () -> Application? = { defaultCurrentApplication() },
    private val afterAppCreateHooker: ((Application) -> Unit) -> Unit = { callback ->
        defaultHookApplicationOnCreate(callback)
    },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val modulesByUnitId: Map<String, ManagedHookModule> = modules.associateBy { it.unitId }
    private val manifestCache = ConcurrentHashMap<String, ManifestLoadOutcome>()
    private val earlyInstalledKeys = ConcurrentHashMap.newKeySet<String>()
    private val appCreateHookedKeys = ConcurrentHashMap.newKeySet<String>()
    private val appCreateDeliveredKeys = ConcurrentHashMap<String, AtomicBoolean>()
    private val unitResourceTrackers = ConcurrentHashMap<String, UnitResourceTracker>()
    private val unitInstallOutcomes = ConcurrentHashMap<String, HookAvailabilityState>()

    /**
     * Entry point called from `HookEntry.onPackageReady` for every non-self scoped package.
     * Runs `EARLY_PACKAGE_READY` units immediately and schedules `AFTER_APP_CREATE` units
     * (checking `ActivityThread.currentApplication()` first for late-loaded packages like `SPAY_GEAR`).
     */
    fun onPackageReady(target: HookTarget) {
        val pkgUnits = registry.unitsForPackage(target.packageName)
        if (pkgUnits.isEmpty()) return

        val eligibleUnits = pkgUnits.filter { unit ->
            (!unit.requireFirstPackage || target.isFirstPackage) &&
                unit.matchesProcess(target.packageName, target.processName)
        }
        if (eligibleUnits.isEmpty()) return

        val loadOutcome = loadOrCacheManifest(target)
        if (loadOutcome is ManifestLoadOutcome.Miss) {
            reporter.reportCacheMiss(
                packageName = target.packageName,
                processName = target.processName,
                fastKey = target.fastKey,
                reason = loadOutcome.reason,
            )
        }

        val earlyUnits = eligibleUnits.filter {
            it.installPhase == InstallPhase.EARLY_PACKAGE_READY || it.installPhase == InstallPhase.BOTH
        }
        val lateUnits = eligibleUnits.filter {
            it.installPhase == InstallPhase.AFTER_APP_CREATE || it.installPhase == InstallPhase.BOTH
        }

        val procPkgKey = "${target.packageName}|${target.processName}"
        if (earlyUnits.isNotEmpty() && earlyInstalledKeys.add(procPkgKey)) {
            installPhaseUnits(
                target = target,
                units = earlyUnits,
                loadOutcome = loadOutcome,
                app = null,
                phaseTag = "EARLY",
            )
        }

        if (lateUnits.isNotEmpty() || reporter.pendingCount() > 0) {
            scheduleAfterAppCreate(target, lateUnits, loadOutcome)
        }
    }

    /** Manually notifies the orchestrator when a non-Application host context becomes available (e.g. Bluetooth `AdapterService`). */
    fun attachContext(context: android.content.Context) {
        reporter.attachContext(context)
    }

    internal fun installPhaseUnits(
        target: HookTarget,
        units: List<HookUnitSpec>,
        loadOutcome: ManifestLoadOutcome,
        app: Application?,
        phaseTag: String,
    ): List<InstallSummaryUnit> {
        val config = configProvider()
        val manifest = (loadOutcome as? ManifestLoadOutcome.Hit)?.manifest
        val summaryUnits = ArrayList<InstallSummaryUnit>(units.size)

        for (unit in units) {
            val module = modulesByUnitId[unit.unitId] ?: continue
            val startMs = clockMs()
            val summary = evaluateAndInstallUnit(
                target = target,
                unit = unit,
                module = module,
                manifest = manifest,
                config = config,
                app = app,
                startMs = startMs,
            )
            unitInstallOutcomes["${target.packageName}|${unit.unitId}"] = summary.state
            summaryUnits.add(summary)
        }

        reporter.reportInstallSummary(
            packageName = target.packageName,
            processName = target.processName,
            fastKey = target.fastKey,
            phaseTag = phaseTag,
            units = summaryUnits,
        )
        return summaryUnits
    }

    private fun evaluateAndInstallUnit(
        target: HookTarget,
        unit: HookUnitSpec,
        module: ManagedHookModule,
        manifest: PackageScanManifest?,
        config: SyncConfig,
        app: Application?,
        startMs: Long,
    ): InstallSummaryUnit {
        // Skip if an earlier runtime dependency unit failed or did not install.
        for (depId in unit.dependsOnUnits) {
            val depState = unitInstallOutcomes["${target.packageName}|$depId"]
            if (depState != null &&
                depState != HookAvailabilityState.AVAILABLE &&
                depState != HookAvailabilityState.DEGRADED
            ) {
                HookLog.i("skipping ${unit.unitId}: dependency $depId state=$depState")
                return InstallSummaryUnit(
                    unitId = unit.unitId,
                    state = HookAvailabilityState.INCOMPATIBLE_STATIC,
                    installedHooks = 0,
                    elapsedMs = (clockMs() - startMs).coerceAtLeast(0L),
                    fallbackUsed = false,
                )
            }
        }

        val control = loader.readUnitControl(target.packageName, unit.unitId)
        val scannedUnit = manifest?.units?.get(unit.unitId)
        val cacheHit = manifest != null && scannedUnit != null
        val useFallback = !cacheHit || manifest.scanMode == ScanMode.REFLECT_ONLY_FALLBACK
        val userEnabled = WearBridgeHookCatalog.isSwitchEnabled(unit.configSwitchKey, config)

        val decision = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(
                packageInstalled = true,
                userEnabled = userEnabled,
                configGatingMode = unit.configGatingMode,
                cacheHit = cacheHit,
                staticStatus = scannedUnit?.status,
                staticReason = scannedUnit?.summaryReason,
                allRequiredAllowFallback = unit.allRequiredAllowInProcessFallback(),
                trippedRecord = control.trippedRecord,
                currentFastKey = target.fastKey,
                currentResetGen = control.resetGen,
                override = control.override,
            ),
        )

        if (!decision.shouldInstall) {
            HookLog.i("unit ${unit.unitId} skipped pre-hook (${decision.effectiveState}: ${decision.reason})")
            return InstallSummaryUnit(
                unitId = unit.unitId,
                state = decision.effectiveState,
                installedHooks = 0,
                elapsedMs = (clockMs() - startMs).coerceAtLeast(0L),
                fallbackUsed = useFallback,
            )
        }

        val boundPoints = if (scannedUnit != null) {
            scannedUnit.points.mapValues { (_, pointRecord) ->
                loader.bindPoint(pointRecord, target.classLoader)
            }
        } else {
            emptyMap()
        }

        val resourceTracker = unitResourceTrackers.computeIfAbsent(
            "${target.packageName}|${unit.unitId}",
        ) { UnitResourceTracker() }

        val ctx = ManagedHookContextImpl(
            target = target,
            unitSpec = unit,
            app = app,
            allowRuntimeProbeOnly = decision.allowRuntimeProbeOnly,
            usingFallback = useFallback,
            boundPoints = boundPoints,
            resetGen = control.resetGen,
            breaker = breaker,
            reporter = reporter,
            hookBackend = hookBackend,
            resourceTracker = resourceTracker,
        )

        return try {
            module.install(ctx)
            val finalState = if (breaker.isTripped(unit.unitId)) {
                HookAvailabilityState.RUNTIME_FAILED
            } else {
                decision.effectiveState
            }
            InstallSummaryUnit(
                unitId = unit.unitId,
                state = finalState,
                installedHooks = ctx.installedHookCount,
                elapsedMs = (clockMs() - startMs).coerceAtLeast(0L),
                fallbackUsed = useFallback,
            )
        } catch (t: Throwable) {
            val outcome = breaker.recordFault(
                unitId = unit.unitId,
                pointId = null,
                phase = FaultPhase.INSTALL,
                throwable = t,
                resetGen = control.resetGen,
                policy = unit.breakerPolicy,
            )
            ctx.rollbackAll()
            HookLog.e("unit ${unit.unitId} install failed; rolled back all handles", t)
            reporter.reportRuntimeFault(
                packageName = target.packageName,
                processName = target.processName,
                fastKey = target.fastKey,
                fault = outcome.faultPayload,
            )
            InstallSummaryUnit(
                unitId = unit.unitId,
                state = HookAvailabilityState.RUNTIME_FAILED,
                installedHooks = 0,
                elapsedMs = (clockMs() - startMs).coerceAtLeast(0L),
                fallbackUsed = useFallback,
            )
        }
    }

    private fun scheduleAfterAppCreate(
        target: HookTarget,
        lateUnits: List<HookUnitSpec>,
        loadOutcome: ManifestLoadOutcome,
    ) {
        val deliveryKey = "${target.packageName}|${target.processName}"
        val delivered = appCreateDeliveredKeys.computeIfAbsent(deliveryKey) { AtomicBoolean(false) }

        val deliver: (Application) -> Unit = { app ->
            if (delivered.compareAndSet(false, true)) {
                reporter.attachContext(app)
                if (lateUnits.isNotEmpty()) {
                    safely("orchestrator afterAppCreate ${target.packageName}") {
                        installPhaseUnits(
                            target = target,
                            units = lateUnits,
                            loadOutcome = loadOutcome,
                            app = app,
                            phaseTag = "APP_CREATE",
                        )
                    }
                }
            }
        }

        // Check ActivityThread.currentApplication() first for late-loaded packages (e.g. SPAY_GEAR).
        val existing = runOrNull { currentAppResolver() }
        if (existing != null) {
            deliver(existing)
            return
        }

        if (!appCreateHookedKeys.add(deliveryKey)) return
        safely("hook Application.onCreate for orchestrator ${target.packageName}") {
            afterAppCreateHooker(deliver)
        }
    }

    private fun loadOrCacheManifest(target: HookTarget): ManifestLoadOutcome {
        val cacheKey = "${target.packageName}|${target.fastKey}"
        return manifestCache.computeIfAbsent(cacheKey) {
            loader.loadManifest(target.packageName, target.fastKey)
        }
    }

    companion object {
        internal fun defaultManagedModules(): List<ManagedHookModule> = buildList {
            add(SupportApiGuardHook.managedModule)
            add(WatchCameraControllerHook.managedModule)
            addAll(SHealthRegionHook.managedModules)
            addAll(ShmRegionHook.managedModules)
            addAll(SamsungPayGearHook.managedModules)
            addAll(ProbeOnlyManagedModules.all())
        }

        val shared: HookOrchestrator by lazy {
            HookOrchestrator(
                registry = WearBridgeHookCatalog.registry,
                modules = defaultManagedModules(),
            )
        }

        private fun defaultCurrentApplication(): Application? = runOrNull {
            val activityThreadCls = Class.forName("android.app.ActivityThread")
            Reflect.callStaticMethod(activityThreadCls, "currentApplication") as? Application
        }

        private fun defaultHookApplicationOnCreate(onReady: (Application) -> Unit) {
            val onCreate = runOrNull { Application::class.java.getDeclaredMethod("onCreate") } ?: return
            HookRuntime.hook(onCreate).intercept { chain ->
                val result = chain.proceed()
                (chain.thisObject as? Application)?.let(onReady)
                result
            }
        }
    }
}
