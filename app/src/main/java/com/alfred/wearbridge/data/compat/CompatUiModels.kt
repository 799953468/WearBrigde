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
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationEvaluation
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.compat.adaptation.AppCategory
import com.alfred.wearbridge.core.compat.adaptation.CapabilityNote
import com.alfred.wearbridge.core.compat.adaptation.HostPlatform
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceProfile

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

/**
 * Unified read-only UI state for the "Software Adaptation Range & Current Environment Check"
 * workbench, already filtered and projected into 3 stable display groups for Stage 3 UI.
 */
data class AppAdaptationUiState(
    val catalogVersion: String = "",
    val romProfile: DeviceProfile = DeviceProfile.unknown(),
    val evaluations: List<AppAdaptationEvaluation> = emptyList(),
    val notes: List<CapabilityNote> = emptyList(),
    val lastEvaluatedAtMs: Long = 0L,
) {
    /** All evaluations visible on the current device (Xiaomi-exclusive items already hidden on non-Xiaomi ROMs). */
    val visibleEvaluations: List<AppAdaptationEvaluation>
        get() = evaluations.filter { !it.hiddenOnCurrentDevice }

    /** Group 1: Watch plugin family (5-choose-1 required). */
    val watchPluginGroup: List<AppAdaptationEvaluation>
        get() = visibleEvaluations.filter { it.spec.familyId == WATCH_PLUGIN_FAMILY_ID }

    /** Group 2: Samsung core (non-plugin) + Samsung ecosystem + WatchLink wear companion. */
    val samsungEcosystemGroup: List<AppAdaptationEvaluation>
        get() = visibleEvaluations.filter {
            it.spec.familyId != WATCH_PLUGIN_FAMILY_ID && (
                it.spec.category == AppCategory.SAMSUNG_CORE ||
                    it.spec.category == AppCategory.SAMSUNG_ECOSYSTEM ||
                    it.spec.category == AppCategory.WATCH_COMPANION
                )
        }

    /** Group 3: Platform system integrations & applicable OEM extensions. */
    val systemAndOemGroup: List<AppAdaptationEvaluation>
        get() = visibleEvaluations.filter {
            it.spec.category == AppCategory.PLATFORM_SYSTEM ||
                it.spec.category == AppCategory.OEM_INTEGRATION
        }

    val totalCount: Int
        get() = visibleEvaluations.count {
            it.state != AppAdaptationState.NOT_INSTALLED_SIBLING &&
                it.state != AppAdaptationState.NOT_APPLICABLE_ROM
        }

    val readyCount: Int
        get() = visibleEvaluations.count {
            it.state == AppAdaptationState.COMPATIBLE_VERIFIED ||
                it.state == AppAdaptationState.COMPATIBLE_BEYOND_TESTED
        }

    val issueCount: Int
        get() = visibleEvaluations.count {
            it.state == AppAdaptationState.NOT_INSTALLED_REQUIRED ||
                it.state == AppAdaptationState.INCOMPATIBLE_VERSION ||
                it.state == AppAdaptationState.INCOMPATIBLE_BYTECODE ||
                it.state == AppAdaptationState.RUNTIME_CIRCUIT_OPEN ||
                it.state == AppAdaptationState.UNSUPPORTED_VARIANT ||
                it.state == AppAdaptationState.MISSING_LSPOSED_SCOPE
        }

    val missingRequiredCount: Int
        get() = visibleEvaluations.count { it.state == AppAdaptationState.NOT_INSTALLED_REQUIRED }

    fun evaluationById(appId: String): AppAdaptationEvaluation? =
        evaluations.firstOrNull { it.appId == appId }

    fun evaluationByPackage(packageName: String): AppAdaptationEvaluation? =
        evaluations.firstOrNull {
            it.spec.platform == HostPlatform.PHONE_ANDROID && it.spec.packageName == packageName
        }

    companion object {
        const val WATCH_PLUGIN_FAMILY_ID = "galaxy_watch_plugin"
    }
}

/** Human-readable neutral labels for all scoped and inspected packages in WearBridge. */
object TargetPackageLabels {
    fun displayName(packageName: String): String = when (packageName) {
        PackageNames.PLUGIN -> "Galaxy Watch 插件 (Watch8+)"
        PackageNames.PLUGIN_WATCH7 -> "Galaxy Watch7 插件"
        PackageNames.PLUGIN_WATCH6 -> "Galaxy Watch6 插件"
        PackageNames.HEART_PLUGIN -> "Galaxy Watch5 插件"
        PackageNames.WATER_PLUGIN -> "Galaxy Watch 插件 (Watch4/FE)"
        PackageNames.WEARABLE -> "Galaxy Wearable"
        PackageNames.SAMSUNG_ACCESSORY -> "Samsung Accessory Service"
        PackageNames.SPAY_GEAR -> "三星智能卡 (Gear)"
        PackageNames.SHM -> "三星健康监测器"
        PackageNames.SHEALTH -> "三星健康"
        PackageNames.MI_HEALTH -> "小米运动健康"
        PackageNames.DESKCLOCK -> "系统时钟"
        PackageNames.BLUETOOTH -> "系统蓝牙"
        PackageNames.GOOGLE_BLUETOOTH -> "系统蓝牙 (Google)"
        PackageNames.GMS -> "Google Play 服务"
        PackageNames.CAMERA -> "系统相机"
        PackageNames.COLOROS_CAMERA -> "ColorOS 相机"
        PackageNames.GOOGLE_CAMERA -> "Google 相机"
        PackageNames.SOUND_RECORDER -> "录音机"
        PackageNames.COLOROS_SOUND_RECORDER -> "ColorOS 录音机"
        PackageNames.FLYME_SOUND_RECORDER -> "Flyme 录音机"
        PackageNames.VIVO_SOUND_RECORDER -> "vivo 录音机"
        PackageNames.PIXEL_RECORDER -> "Pixel 录音机"
        PackageNames.HEALTH_CONNECT -> "Android Health Connect"
        PackageNames.CALENDAR -> "系统日历"
        PackageNames.MILINK_SERVICE -> "互联互通服务 (MiLink)"
        PackageNames.VOICENOTE -> "三星语音录制"
        else -> packageName
    }
}
