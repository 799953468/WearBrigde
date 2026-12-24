package com.alfred.wearbridge.hook.compat

import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect

/**
 * Lightweight probe-only [ManagedHookModule] for legacy-hooked host packages whose business hooks
 * have not yet been migrated to [HookOrchestrator].
 *
 * Installs ZERO duplicate hooks; it verifies that the anchor symbol exists (from the pre-scanned
 * DexKit manifest or via runtime reflection fallback for dex-stripped APEX packages like Bluetooth)
 * so [HookOrchestrator] emits an authoritative `INSTALL_SUMMARY` observation and eliminates
 * `units.isEmpty()` false positives.
 */
internal class ProbeOnlyManagedModule(
    override val unitId: String,
    private val anchorPointId: String,
    private val fallbackClassName: String,
    private val expectClassAnchor: Boolean = false,
) : ManagedHookModule {

    override fun install(context: ResolvedHookContext) {
        val verified = if (expectClassAnchor) {
            context.optionalClass(anchorPointId) != null ||
                (context.usingFallback && Reflect.loadClassOrNull(fallbackClassName, context.target.classLoader) != null)
        } else {
            context.optionalMethod(anchorPointId) != null ||
                (context.usingFallback && Reflect.loadClassOrNull(fallbackClassName, context.target.classLoader) != null)
        }
        if (!verified) {
            throw ClassNotFoundException("Anchor probe failed for $unitId ($fallbackClassName)")
        }
        HookLog.i("anchor probe verified for $unitId in ${context.target.processName} (fallback=${context.usingFallback})")
    }
}

/** Factory exposing all built-in probe-only anchor modules registered in [HookOrchestrator]. */
internal object ProbeOnlyManagedModules {
    fun all(): List<ManagedHookModule> = listOf(
        ProbeOnlyManagedModule(
            unitId = WearBridgeHookCatalog.UNIT_MI_HEALTH_ANCHOR,
            anchorPointId = "mi_health_data_provider",
            fallbackClassName = "com.xiaomi.fitness.dataprovider.DataContentProvider",
            expectClassAnchor = false,
        ),
        ProbeOnlyManagedModule(
            unitId = WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR,
            anchorPointId = "deskclock_addition_provider",
            fallbackClassName = "com.android.deskclock.addition.AdditionProvider",
            expectClassAnchor = false,
        ),
        ProbeOnlyManagedModule(
            unitId = WearBridgeHookCatalog.UNIT_BLUETOOTH_ANCHOR,
            anchorPointId = "bt_adapter_service",
            fallbackClassName = "com.android.bluetooth.btservice.AdapterService",
            expectClassAnchor = true,
        ),
    )
}
