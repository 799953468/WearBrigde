package com.alfred.wearbridge.data.compat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.alfred.wearbridge.core.contract.PackageNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Dynamic package-change listener registered in `AppContainer.init` while the Companion App
 * process is alive (required on Android 14+ / targetSdk 37 because manifest-declared
 * `ACTION_PACKAGE_REPLACED` / `ADDED` / `REMOVED` are silently dropped on API 26+).
 *
 * - Listens to all [PackageNames.ALL_INSPECTED_PACKAGES] (12 Hook scope packages + non-hook
 *   companion/system packages like Galaxy Wearable, GMS, MiLink, Camera).
 * - Triggers [onScanPackage] / [onRemovePackage] strictly for [PackageNames.ALL_HOOK_SCOPES].
 * - Triggers optional [onInspectedPackageChanged] for every inspected package so platform
 *   capability probes and adaptation UI stay fresh when companion apps are installed or removed.
 * - Ignores `ACTION_PACKAGE_REMOVED` when `Intent.EXTRA_REPLACING == true` (upgrade in progress).
 * - Debounces 500ms per package so Play/Galaxy Store multi-split installs settle before scanning.
 */
class PackageChangeReceiver(
    private val onScanPackage: (String) -> Unit,
    private val onRemovePackage: (String) -> Unit,
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : BroadcastReceiver() {

    /** Optional hook for refreshing [DeviceCapabilityProbe] / adaptation state on any inspected package change. */
    @Volatile
    var onInspectedPackageChanged: ((String) -> Unit)? = null

    private val pendingJobs = ConcurrentHashMap<String, Job>()

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val pkg = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
        handlePackageEvent(action = action, packageName = pkg, isReplacing = replacing)
    }

    /** Pure-JVM testable entry point for package install/replace/remove events. */
    fun handlePackageEvent(action: String, packageName: String, isReplacing: Boolean) {
        if (packageName !in PackageNames.ALL_INSPECTED_PACKAGES) return
        val isHookScope = packageName in PackageNames.ALL_HOOK_SCOPES
        when (action) {
            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REPLACED,
            -> scheduleDebounced(packageName) {
                onInspectedPackageChanged?.invoke(packageName)
                if (isHookScope) onScanPackage(packageName)
            }

            Intent.ACTION_PACKAGE_REMOVED -> {
                if (isReplacing) return
                scheduleDebounced(packageName) {
                    onInspectedPackageChanged?.invoke(packageName)
                    if (isHookScope) onRemovePackage(packageName)
                }
            }
        }
    }

    private fun scheduleDebounced(packageName: String, task: () -> Unit) {
        pendingJobs.remove(packageName)?.cancel()
        val job = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            task()
        }
        pendingJobs[packageName] = job
        job.invokeOnCompletion { pendingJobs.remove(packageName, job) }
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 500L

        fun intentFilter(): IntentFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
    }
}
