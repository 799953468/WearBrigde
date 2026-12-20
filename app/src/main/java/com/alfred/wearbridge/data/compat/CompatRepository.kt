package com.alfred.wearbridge.data.compat

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.compat.FeatureCompatibilityEvaluator
import com.alfred.wearbridge.core.compat.HookAvailabilityPolicy
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.InstallSummaryPayload
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitEvaluationInput
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Snapshot of installed target APK metadata resolved from [PackageManager] or test fakes. */
data class InstalledPackageSnapshot(
    val packageName: String,
    val versionName: String,
    val longVersionCode: Long,
    val lastUpdateTime: Long,
    val sourceDir: String,
    val splitSourceDirs: List<String> = emptyList(),
    val splitNames: List<String> = emptyList(),
) {
    fun toScannerInput(): InstalledPackageInput = InstalledPackageInput(
        packageName = packageName,
        longVersionCode = longVersionCode,
        versionName = versionName,
        lastUpdateTime = lastUpdateTime,
        sourceDir = sourceDir,
        splitSourceDirs = splitSourceDirs,
        splitNames = splitNames,
    )
}

/** Abstraction over [PackageManager] queries so [CompatRepository] and orchestrator are pure-JVM testable. */
interface TargetPackageCatalog {
    fun queryInstalled(packageName: String): InstalledPackageSnapshot?

    fun queryAllScopedInstalled(): Map<String, InstalledPackageSnapshot> {
        val result = LinkedHashMap<String, InstalledPackageSnapshot>()
        for (pkg in PackageNames.ALL_HOOK_SCOPES) {
            queryInstalled(pkg)?.let { result[pkg] = it }
        }
        return result
    }
}

/** Production [TargetPackageCatalog] backed by Android [PackageManager]. */
class AndroidTargetPackageCatalog(
    context: Context,
) : TargetPackageCatalog {
    private val pm: PackageManager = context.applicationContext.packageManager

    override fun queryInstalled(packageName: String): InstalledPackageSnapshot? = try {
        val info: PackageInfo = pm.getPackageInfo(packageName, 0)
        val appInfo = info.applicationInfo ?: return null
        val sourceDir = appInfo.sourceDir ?: return null
        val rawSplitNames: Array<String>? = info.splitNames
        InstalledPackageSnapshot(
            packageName = packageName,
            versionName = info.versionName ?: "?",
            longVersionCode = info.longVersionCode,
            lastUpdateTime = info.lastUpdateTime,
            sourceDir = sourceDir,
            splitSourceDirs = appInfo.splitSourceDirs?.toList().orEmpty(),
            splitNames = rawSplitNames?.toList().orEmpty(),
        )
    } catch (_: Throwable) {
        null
    }
}

/**
 * Authoritative companion-side repository for per-APK compatibility manifests, multi-process
 * `INSTALL_SUMMARY` observations (keyed by `(packageName, unitId)`), bounded `recentFaults`
 * (cap 50), circuit-breaker trips/resets, developer overrides, and `XposedService` scope status.
 */
class CompatRepository(
    val remoteStore: CompatRemoteStore,
    private val packageCatalog: TargetPackageCatalog,
    private val registryProvider: () -> HookSpecRegistry = { WearBridgeHookCatalog.registry },
    private val configProvider: () -> SyncConfig = { SyncConfig() },
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    private val manifests = LinkedHashMap<String, PackageScanManifest>()
    private val runtimeObservations = LinkedHashMap<Pair<String, String>, RuntimeUnitObservation>()
    private val recentFaults = ArrayDeque<RuntimeFaultRecord>(MAX_RECENT_FAULTS)
    private val trippedRecords = LinkedHashMap<Pair<String, String>, TrippedRecord>()
    private val unitOverrides = LinkedHashMap<Pair<String, String>, UnitOverride>()
    private val resetGens = LinkedHashMap<Pair<String, String>, Int>()
    private val scanningPackages = LinkedHashSet<String>()

    private var lspScope: Set<String>? = null

    private val _state = MutableStateFlow(HookCompatUiState())
    val state: StateFlow<HookCompatUiState> = _state.asStateFlow()

    init {
        synchronized(lock) {
            manifests.putAll(remoteStore.loadAllLocalManifests())
            trippedRecords.putAll(remoteStore.loadAllTrippedRecords())
            unitOverrides.putAll(remoteStore.loadAllOverrides())
            resetGens.putAll(remoteStore.loadAllResetGens())
        }
        rebuildState()
    }

    fun manifestFor(packageName: String): PackageScanManifest? = synchronized(lock) {
        manifests[packageName]
    }

    fun allManifests(): Map<String, PackageScanManifest> = synchronized(lock) {
        LinkedHashMap(manifests)
    }

    fun currentInstalledPackages(): Map<String, InstalledPackageSnapshot> =
        packageCatalog.queryAllScopedInstalled()

    fun setPackageScanning(packageName: String, scanning: Boolean) {
        synchronized(lock) {
            if (scanning) scanningPackages.add(packageName) else scanningPackages.remove(packageName)
        }
        rebuildState()
    }

    fun updateLspScope(scope: Set<String>?) {
        synchronized(lock) {
            lspScope = scope
        }
        rebuildState()
    }

    /** Persists a freshly scanned manifest locally & remotely and prunes stale runtime observations. */
    fun recordScanResult(manifest: PackageScanManifest): ManifestPublishResult {
        val pkg = manifest.fingerprint.packageName
        val publishResult = remoteStore.saveAndPublishManifest(manifest)
        synchronized(lock) {
            manifests[pkg] = manifest
            scanningPackages.remove(pkg)
            // Prune stale trips and runtime observations belonging to previous APK versions.
            val newFastKey = manifest.fingerprint.fastKey
            trippedRecords.entries.removeAll { (k, rec) ->
                k.first == pkg && rec.fastKey != newFastKey
            }
            runtimeObservations.entries.removeAll { (k, obs) ->
                k.first == pkg && obs.fastKey != newFastKey
            }
        }
        rebuildState()
        return publishResult
    }

    /** Clears compatibility state for a fully uninstalled target package. */
    fun recordPackageRemoved(packageName: String) {
        remoteStore.removePackage(packageName)
        synchronized(lock) {
            manifests.remove(packageName)
            scanningPackages.remove(packageName)
            trippedRecords.entries.removeAll { it.key.first == packageName }
            runtimeObservations.entries.removeAll { it.key.first == packageName }
        }
        rebuildState()
    }

    /**
     * Merges a hooked process's [InstallSummaryPayload] into `runtimeObservations` keyed strictly
     * by `(packageName, unitId)` so multi-process hosts (`main` vs `:remote` / `:device` / `:persist`)
     * never clobber sibling processes' unit reports.
     */
    fun recordInstallSummary(
        packageName: String,
        processName: String,
        fastKey: String,
        timestampMs: Long,
        payload: InstallSummaryPayload,
    ) {
        synchronized(lock) {
            for (unit in payload.units) {
                runtimeObservations[packageName to unit.unitId] = RuntimeUnitObservation(
                    packageName = packageName,
                    unitId = unit.unitId,
                    processName = processName,
                    state = unit.state,
                    installedHooks = unit.installedHooks,
                    elapsedMs = unit.elapsedMs,
                    fallbackUsed = unit.fallbackUsed,
                    reportedAtMs = timestampMs,
                    fastKey = fastKey,
                )
            }
        }
        rebuildState()
    }

    /**
     * Records a validated [RuntimeFaultPayload] in the bounded fault ring buffer (cap 50), and
     * when `payload.tripped` is true persists `tripped:<pkg>:<unitId>` locally + remotely.
     */
    fun recordRuntimeFault(
        packageName: String,
        processName: String,
        fastKey: String,
        timestampMs: Long,
        payload: RuntimeFaultPayload,
    ) {
        val record = RuntimeFaultRecord(
            packageName = packageName,
            processName = processName,
            fastKey = fastKey,
            timestampMs = timestampMs,
            payload = payload,
        )
        var persistedTrip: TrippedRecord? = null
        synchronized(lock) {
            if (recentFaults.size >= MAX_RECENT_FAULTS) {
                recentFaults.removeLast()
            }
            recentFaults.addFirst(record)

            if (payload.tripped) {
                val currentResetGen = resetGens[packageName to payload.unitId] ?: 0
                if (payload.resetGen >= currentResetGen) {
                    val reasonCode = buildString {
                        append(payload.phase.name)
                        if (!payload.pointId.isNullOrBlank()) {
                            append(':').append(payload.pointId)
                        }
                        append(':').append(payload.errorClass.substringAfterLast('.'))
                    }
                    val trip = TrippedRecord(
                        fastKey = fastKey,
                        resetGen = payload.resetGen,
                        reasonCode = reasonCode,
                        timestampMs = timestampMs,
                    )
                    trippedRecords[packageName to payload.unitId] = trip
                    persistedTrip = trip
                }
            }
        }
        persistedTrip?.let { trip ->
            remoteStore.saveTrippedRecord(packageName, payload.unitId, trip)
        }
        rebuildState()
    }

    /** Increments `reset_gen:<pkg>:<unitId>` and clears any active circuit-breaker trip. */
    fun resetCircuitBreaker(packageName: String, unitId: String): Int {
        val nextGen = remoteStore.resetCircuitBreaker(packageName, unitId)
        synchronized(lock) {
            resetGens[packageName to unitId] = nextGen
            trippedRecords.remove(packageName to unitId)
        }
        rebuildState()
        return nextGen
    }

    /** Sets or clears a manual developer override (`FORCE_DISABLE` / `FORCE_ENABLE`). */
    fun setUnitOverride(packageName: String, unitId: String, override: UnitOverride?) {
        remoteStore.setUnitOverride(packageName, unitId, override)
        synchronized(lock) {
            if (override == null) {
                unitOverrides.remove(packageName to unitId)
            } else {
                unitOverrides[packageName to unitId] = override
            }
        }
        rebuildState()
    }

    /** Re-evaluates [state] against latest [SyncConfig] and installed packages. */
    fun refreshState(configOverride: SyncConfig? = null) {
        rebuildState(configOverride)
    }

    /** Returns a snapshot of the bounded recent runtime faults (newest first). */
    fun currentRecentFaults(): List<RuntimeFaultRecord> = synchronized(lock) {
        recentFaults.toList()
    }

    /** Returns a snapshot of runtime unit observations keyed by `(packageName, unitId)`. */
    fun currentRuntimeObservations(): Map<Pair<String, String>, RuntimeUnitObservation> = synchronized(lock) {
        LinkedHashMap(runtimeObservations)
    }

    private fun rebuildState(configOverride: SyncConfig? = null) {
        val registry = registryProvider()
        val config = configOverride ?: configProvider()
        val installed = packageCatalog.queryAllScopedInstalled()

        val nextState = synchronized(lock) {
            val scopeSnapshot = lspScope
            val unitEffectiveMap = LinkedHashMap<Pair<String, String>, HookAvailabilityState>()
            val packageSummaries = LinkedHashMap<String, PackageCompatUiSummary>()

            for (pkg in PackageNames.ALL_HOOK_SCOPES) {
                val installedInfo = installed[pkg]
                val manifest = manifests[pkg]
                val isScanning = pkg in scanningPackages
                val unitsForPkg = registry.unitsForPackage(pkg)
                val currentFastKey = manifest?.fingerprint?.fastKey.orEmpty()

                val uiUnits = ArrayList<UnitCompatUiItem>(unitsForPkg.size)
                for (spec in unitsForPkg) {
                    val scannedUnit = manifest?.units?.get(spec.unitId)
                    val userEnabled = WearBridgeHookCatalog.isSwitchEnabled(spec.configSwitchKey, config)
                    val trip = trippedRecords[pkg to spec.unitId]
                    val override = unitOverrides[pkg to spec.unitId]
                    val resetGen = resetGens[pkg to spec.unitId] ?: 0
                    val obs = runtimeObservations[pkg to spec.unitId]

                    val decision = HookAvailabilityPolicy.evaluateEffectiveState(
                        UnitEvaluationInput(
                            packageInstalled = installedInfo != null,
                            userEnabled = userEnabled,
                            configGatingMode = spec.configGatingMode,
                            cacheHit = scannedUnit != null,
                            staticStatus = scannedUnit?.status,
                            staticReason = scannedUnit?.summaryReason,
                            allRequiredAllowFallback = spec.allRequiredAllowInProcessFallback(),
                            trippedRecord = trip,
                            currentFastKey = currentFastKey,
                            currentResetGen = resetGen,
                            override = override,
                            runtimeOptionalTripped = obs?.state == HookAvailabilityState.DEGRADED,
                        ),
                    )
                    unitEffectiveMap[pkg to spec.unitId] = decision.effectiveState
                    uiUnits.add(
                        UnitCompatUiItem(
                            unitId = spec.unitId,
                            featureId = spec.featureId,
                            packageName = pkg,
                            staticStatus = scannedUnit?.status,
                            effectiveState = decision.effectiveState,
                            summaryReason = decision.reason ?: scannedUnit?.summaryReason,
                            userEnabled = userEnabled,
                            trippedRecord = trip?.takeIf { it.matches(currentFastKey, resetGen) },
                            override = override,
                            resetGen = resetGen,
                            runtimeObservation = obs,
                            points = scannedUnit?.points.orEmpty(),
                        ),
                    )
                }

                val pkgFaults = recentFaults.filter { it.packageName == pkg }
                packageSummaries[pkg] = PackageCompatUiSummary(
                    packageName = pkg,
                    displayName = TargetPackageLabels.displayName(pkg),
                    installed = installedInfo != null,
                    versionName = installedInfo?.versionName ?: manifest?.fingerprint?.versionName,
                    longVersionCode = installedInfo?.longVersionCode ?: manifest?.fingerprint?.longVersionCode,
                    splitCount = installedInfo?.splitSourceDirs?.size ?: manifest?.fingerprint?.splitNames?.size ?: 0,
                    inLspScope = scopeSnapshot?.let { pkg in it },
                    isScanning = isScanning,
                    scanMode = manifest?.scanMode,
                    scanFallbackReason = manifest?.scanFallbackReason,
                    scannedAtMs = manifest?.scannedAtMs ?: 0L,
                    scanDurationMs = manifest?.scanDurationMs ?: 0L,
                    fastKey = manifest?.fingerprint?.fastKey,
                    units = uiUnits,
                    recentFaults = pkgFaults,
                )
            }

            val installedKeys = installed.keys
            val featureSummaries = LinkedHashMap<String, FeatureCompatUiSummary>(registry.features.size)
            for (feature in registry.features) {
                val evaluated = FeatureCompatibilityEvaluator.evaluate(
                    feature = feature,
                    installedPackages = installedKeys,
                    unitStates = unitEffectiveMap,
                )
                featureSummaries[feature.featureId] = FeatureCompatUiSummary(
                    featureId = feature.featureId,
                    displayName = feature.displayName,
                    configSwitchKey = feature.configSwitchKey,
                    summary = evaluated,
                )
            }

            HookCompatUiState(
                isScanningAny = scanningPackages.isNotEmpty(),
                lspScopeKnown = scopeSnapshot != null,
                packages = packageSummaries,
                features = featureSummaries,
                recentFaults = recentFaults.toList(),
                lastUpdatedAtMs = clockMs(),
            )
        }

        _state.value = nextState
    }

    companion object {
        const val MAX_RECENT_FAULTS = 50
    }
}
