package com.alfred.wearbridge.data.compat

import android.os.Process
import android.util.Log
import com.alfred.wearbridge.core.compat.ApkFingerprintCalculator
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.HookSpecRegistry
import com.alfred.wearbridge.core.compat.PackageScanManifest
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Outcome of scanning a single target package in [CompatScanOrchestrator]. */
sealed interface PackageScanOutcome {
    data class Scanned(
        val manifest: PackageScanManifest,
        val publishResult: ManifestPublishResult,
    ) : PackageScanOutcome

    data class UpToDate(val manifest: PackageScanManifest) : PackageScanOutcome
    data object NotInstalled : PackageScanOutcome
    data class Failed(val error: String) : PackageScanOutcome
}

/**
 * Coordinates background APK compatibility scanning with:
 * - Per-package [Mutex] single-flight coalescing (prevents duplicate concurrent scans).
 * - Single-threaded background scan dispatcher (`THREAD_PRIORITY_BACKGROUND`) so at most ONE
 *   `DexKitBridge` instance allocates native RAM at a time (~30–60 MB peak).
 * - Mid-scan APK mutation race guard (`fastKeyBefore != fastKeyAfter` -> retry once).
 * - `XposedService` bind reconciliation (syncs local manifests/control-plane, updates LSPosed
 *   scope state, GCs orphan RemoteFiles, and scans stale/missing packages).
 */
class CompatScanOrchestrator(
    private val repository: CompatRepository,
    private val scannerEngine: ApkScannerEngine,
    private val packageCatalog: TargetPackageCatalog,
    private val apkAccessProvider: ApkAccessProvider,
    private val moduleVersionCode: Int,
    private val androidSdkInt: Int,
    private val registryProvider: () -> HookSpecRegistry = { WearBridgeHookCatalog.registry },
    private val scanDispatcher: CoroutineDispatcher = defaultBackgroundScanDispatcher(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val packageMutexes = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(packageName: String): Mutex =
        packageMutexes.computeIfAbsent(packageName) { Mutex() }

    /**
     * Computes the current canonical `fastKey` for an installed [packageName], using whole Unix
     * seconds matching `ApkFingerprintCalculator` in hooked processes.
     */
    fun computeCurrentFastKey(packageName: String): String? {
        val installed = packageCatalog.queryInstalled(packageName) ?: return null
        return computeFastKey(installed)
    }

    /**
     * Scans [packageName] if its cached manifest is missing or its `fastKey` changed (or always
     * when [force] is `true`). Coalesced per package and serialized on [scanDispatcher].
     */
    suspend fun scanPackage(
        packageName: String,
        force: Boolean = false,
    ): PackageScanOutcome {
        if (packageName !in PackageNames.ALL_HOOK_SCOPES) {
            return PackageScanOutcome.NotInstalled
        }
        return mutexFor(packageName).withLock {
            withContext(scanDispatcher) {
                scanPackageLocked(packageName, force)
            }
        }
    }

    /**
     * Sweeps all 12 scoped packages: prunes manifests for uninstalled packages and scans any
     * installed package whose manifest is missing or stale (or all installed when [force] is true).
     */
    suspend fun scanStalePackages(force: Boolean = false): Map<String, PackageScanOutcome> {
        packageCatalog.invalidateAll()
        val results = LinkedHashMap<String, PackageScanOutcome>()
        for (pkg in PackageNames.ALL_HOOK_SCOPES) {
            results[pkg] = scanPackage(pkg, force = force)
        }
        val installed = packageCatalog.queryAllScopedInstalled().keys
        repository.remoteStore.gcOrphanRemoteFiles(installed)
        return results
    }

    /** Non-blocking fire-and-forget trigger for lifecycle events and broadcast receivers. */
    fun launchScanPackage(packageName: String, force: Boolean = false) {
        scope.launch {
            scanPackage(packageName, force = force)
        }
    }

    /** Non-blocking fire-and-forget trigger for full stale sweep. */
    fun launchStaleSweep(force: Boolean = false) {
        scope.launch {
            scanStalePackages(force = force)
        }
    }

    /**
     * Called when `XposedServiceHelper` binds [service]: attaches the remote backend, refreshes
     * live LSPosed scope membership, syncs all local manifests + control-plane keys, cleans up
     * orphan RemoteFiles, and kicks off a stale scan sweep.
     */
    fun onXposedServiceBound(service: XposedService) {
        val backend = XposedServiceRemoteBackend(service)
        repository.remoteStore.attachRemoteBackend(backend)
        scope.launch {
            withContext(scanDispatcher) {
                repository.updateLspScope(repository.remoteStore.currentScope())
                val installed = packageCatalog.queryAllScopedInstalled().keys
                repository.remoteStore.syncAllToRemote(installed)
            }
            scanStalePackages(force = false)
        }
    }

    fun onXposedServiceDied() {
        repository.remoteStore.attachRemoteBackend(null)
        repository.updateLspScope(null)
    }

    /** Refreshes `XposedService.getScope()` snapshot if currently bound. */
    fun refreshLspScope() {
        repository.updateLspScope(repository.remoteStore.currentScope())
    }

    private fun scanPackageLocked(
        packageName: String,
        force: Boolean,
    ): PackageScanOutcome {
        packageCatalog.invalidate(packageName)
        val installed = packageCatalog.queryInstalled(packageName)
        if (installed == null) {
            if (repository.manifestFor(packageName) != null) {
                repository.recordPackageRemoved(packageName)
            }
            return PackageScanOutcome.NotInstalled
        }

        // Skip DexKit scan for known same-package unsupported variants (e.g. AOSP DeskClock
        // lacking Xiaomi AdditionProvider) so non-Xiaomi devices never waste native scan RAM,
        // never count it as a scan failure, and never loop on unsupported packages.
        if (isUnsupportedVariant(installed)) {
            if (repository.manifestFor(packageName) != null) {
                repository.recordPackageRemoved(packageName)
            }
            return PackageScanOutcome.NotInstalled
        }

        val currentFastKey = computeFastKey(installed)
        val cached = repository.manifestFor(packageName)
        if (!force &&
            cached != null &&
            cached.schemaVersion == CompatIndexKeys.SCHEMA_VERSION &&
            cached.fingerprint.fastKey == currentFastKey
        ) {
            return PackageScanOutcome.UpToDate(cached)
        }

        repository.setPackageScanning(packageName, true)
        return try {
            // Up to 2 attempts to guard against APK replacement racing mid-scan.
            var attempt = 0
            var latestInstalled: InstalledPackageSnapshot = installed
            var latestFastKey = currentFastKey
            var finalOutcome: PackageScanOutcome? = null
            while (finalOutcome == null) {
                attempt++
                val gen = repository.remoteStore.nextGeneration(packageName)
                val manifest = scannerEngine.scanPackage(latestInstalled.toScannerInput(), generation = gen)
                val afterInstalled = packageCatalog.queryInstalled(packageName)
                if (afterInstalled == null) {
                    repository.recordPackageRemoved(packageName)
                    finalOutcome = PackageScanOutcome.NotInstalled
                } else {
                    val afterFastKey = computeFastKey(afterInstalled)
                    if (afterFastKey == latestFastKey || attempt >= MAX_MID_SCAN_ATTEMPTS) {
                        val publishResult = repository.recordScanResult(manifest)
                        finalOutcome = PackageScanOutcome.Scanned(manifest, publishResult)
                    } else {
                        latestInstalled = afterInstalled
                        latestFastKey = afterFastKey
                    }
                }
            }
            finalOutcome
        } catch (t: Throwable) {
            logWarn("scanPackage($packageName) failed", t)
            repository.setPackageScanning(packageName, false)
            PackageScanOutcome.Failed("${t.javaClass.simpleName}: ${t.message.orEmpty()}")
        }
    }

    private fun computeFastKey(installed: InstalledPackageSnapshot): String {
        val stats = apkAccessProvider.statOriginalApks(installed.toScannerInput())
        val hash = ApkFingerprintCalculator.computeApkSetHash(stats)
        return ApkFingerprintCalculator.computeFastKey(
            packageName = installed.packageName,
            apkSetHash = hash,
            moduleVersionCode = moduleVersionCode,
            scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            specRevision = registryProvider().specRevision,
            androidSdkInt = androidSdkInt,
        )
    }

    fun isUnsupportedVariant(installed: InstalledPackageSnapshot): Boolean {
        if (installed.packageName != PackageNames.DESKCLOCK) return false
        if (!installed.providersInspected && installed.providerClasses.isEmpty()) return false
        return DESKCLOCK_ADDITION_PROVIDER !in installed.providerClasses
    }

    private fun logWarn(msg: String, t: Throwable) {
        try {
            Log.w(TAG, msg, t)
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "CompatScanOrchestrator"
        private const val MAX_MID_SCAN_ATTEMPTS = 2
        internal const val DESKCLOCK_ADDITION_PROVIDER =
            "com.android.deskclock.addition.AdditionProvider"

        private fun defaultBackgroundScanDispatcher(): CoroutineDispatcher =
            Executors.newSingleThreadExecutor { runnable ->
                Thread({
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    } catch (_: Throwable) {
                        // Pure-JVM unit test environment.
                    }
                    runnable.run()
                }, "WearBridge-CompatScanner").apply { isDaemon = true }
            }.asCoroutineDispatcher()
    }
}
