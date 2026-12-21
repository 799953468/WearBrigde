package com.alfred.wearbridge.data.compat

import com.alfred.wearbridge.core.compat.FeatureCompatibilitySummary
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.ResolvedPointRecord
import com.alfred.wearbridge.core.compat.RuntimeFaultPayload
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.ScanMode
import com.alfred.wearbridge.core.compat.StaticUnitStatus
import com.alfred.wearbridge.core.compat.TrippedRecord
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.contract.PackageNames

/** Runtime install observation merged by `(packageName, unitId)` across multi-process hosts. */
data class RuntimeUnitObservation(
    val packageName: String,
    val unitId: String,
    val processName: String,
    val state: HookAvailabilityState,
    val installedHooks: Int,
    val elapsedMs: Long,
    val fallbackUsed: Boolean,
    val reportedAtMs: Long,
    val fastKey: String,
)

/** Recorded runtime fault event from a hooked target process (capped ring buffer). */
data class RuntimeFaultRecord(
    val packageName: String,
    val processName: String,
    val fastKey: String,
    val timestampMs: Long,
    val payload: RuntimeFaultPayload,
)

/** UI-ready compatibility snapshot of a single [HookUnitSpec] within a target package. */
data class UnitCompatUiItem(
    val unitId: String,
    val featureId: String,
    val packageName: String,
    val staticStatus: StaticUnitStatus?,
    val effectiveState: HookAvailabilityState,
    val summaryReason: String?,
    val userEnabled: Boolean,
    val trippedRecord: TrippedRecord?,
    val override: UnitOverride?,
    val resetGen: Int,
    val runtimeObservation: RuntimeUnitObservation?,
    val points: Map<String, ResolvedPointRecord>,
)

/** UI-ready compatibility summary of one scoped target package. */
data class PackageCompatUiSummary(
    val packageName: String,
    val displayName: String,
    val installed: Boolean,
    val versionName: String? = null,
    val longVersionCode: Long? = null,
    val splitCount: Int = 0,
    val inLspScope: Boolean? = null,
    val isScanning: Boolean = false,
    val scanMode: ScanMode? = null,
    val scanFallbackReason: ScanFallbackReason? = null,
    val scannedAtMs: Long = 0L,
    val scanDurationMs: Long = 0L,
    val fastKey: String? = null,
    val units: List<UnitCompatUiItem> = emptyList(),
    val recentFaults: List<RuntimeFaultRecord> = emptyList(),
) {
    val availableCount: Int
        get() = units.count { it.effectiveState == HookAvailabilityState.AVAILABLE }

    val degradedCount: Int
        get() = units.count { it.effectiveState == HookAvailabilityState.DEGRADED }

    val incompatibleCount: Int
        get() = units.count { it.effectiveState == HookAvailabilityState.INCOMPATIBLE_STATIC }

    val runtimeFailedCount: Int
        get() = units.count { it.effectiveState == HookAvailabilityState.RUNTIME_FAILED }

    val autoDisabledCount: Int
        get() = incompatibleCount + runtimeFailedCount

    val overallState: HookAvailabilityState
        get() = when {
            !installed -> HookAvailabilityState.NOT_INSTALLED
            isScanning -> HookAvailabilityState.PENDING_SCAN
            runtimeFailedCount > 0 -> HookAvailabilityState.RUNTIME_FAILED
            incompatibleCount > 0 -> HookAvailabilityState.INCOMPATIBLE_STATIC
            degradedCount > 0 -> HookAvailabilityState.DEGRADED
            scannedAtMs <= 0L -> HookAvailabilityState.PENDING_SCAN
            else -> HookAvailabilityState.AVAILABLE
        }
}

/** UI-ready cross-package feature summary aggregating [FeatureCompatibilitySummary]. */
data class FeatureCompatUiSummary(
    val featureId: String,
    val displayName: String,
    val configSwitchKey: String?,
    val summary: FeatureCompatibilitySummary,
)

/**
 * Top-level immutable compatibility state exposed by [CompatRepository] for Phase 1B Miuix UI
 * (`DashboardScreen`, `SetupScreen`, `ExtensionsScreen`, `SyncRulesScreen`, `SystemScreen`).
 */
data class HookCompatUiState(
    val isScanningAny: Boolean = false,
    val lspScopeKnown: Boolean = false,
    val packages: Map<String, PackageCompatUiSummary> = emptyMap(),
    val features: Map<String, FeatureCompatUiSummary> = emptyMap(),
    val recentFaults: List<RuntimeFaultRecord> = emptyList(),
    val lastUpdatedAtMs: Long = 0L,
) {
    val installedPackageCount: Int
        get() = packages.values.count { it.installed }

    val totalAutoDisabledUnits: Int
        get() = packages.values.sumOf { it.autoDisabledCount }

    val totalDegradedUnits: Int
        get() = packages.values.sumOf { it.degradedCount }

    val totalRuntimeFailedUnits: Int
        get() = packages.values.sumOf { it.runtimeFailedCount }

    fun featureForSwitchKey(configSwitchKey: String): FeatureCompatUiSummary? =
        features.values.firstOrNull { it.configSwitchKey == configSwitchKey }

    fun packageSummary(packageName: String): PackageCompatUiSummary? = packages[packageName]
}

/** Human-readable labels for all scoped target packages in WearBridge. */
object TargetPackageLabels {
    fun displayName(packageName: String): String = when (packageName) {
        PackageNames.PLUGIN -> "Galaxy Watch 插件 (Watch8+)"
        PackageNames.PLUGIN_WATCH7 -> "Galaxy Watch7 插件"
        PackageNames.PLUGIN_WATCH6 -> "Galaxy Watch6 插件"
        PackageNames.HEART_PLUGIN -> "Galaxy Watch5 插件"
        PackageNames.WATER_PLUGIN -> "Galaxy Watch 插件 (Watch4/FE)"
        PackageNames.SPAY_GEAR -> "三星智能卡 (Gear)"
        PackageNames.SHM -> "三星健康监测器"
        PackageNames.SHEALTH -> "三星健康"
        PackageNames.MI_HEALTH -> "小米运动健康"
        PackageNames.DESKCLOCK -> "系统时钟 (小米时钟)"
        PackageNames.BLUETOOTH -> "系统蓝牙"
        else -> packageName
    }
}
