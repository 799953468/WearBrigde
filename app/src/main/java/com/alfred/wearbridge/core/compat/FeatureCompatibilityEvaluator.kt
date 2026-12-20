package com.alfred.wearbridge.core.compat

/** Per-package compatibility slice reported inside [FeatureCompatibilitySummary]. */
data class PackageFeatureSlice(
    val packageName: String,
    val unitId: String,
    val state: HookAvailabilityState,
    val optionalPackage: Boolean,
)

/** Aggregated compatibility view for a user-facing [FeatureSpec]. */
data class FeatureCompatibilitySummary(
    val featureId: String,
    val state: HookAvailabilityState,
    val slices: List<PackageFeatureSlice>,
    val reasonDetails: List<String>,
)

/**
 * Pure-JVM cross-package feature readiness evaluator.
 *
 * Aggregation semantics:
 * - [FeatureUnitRequirement.PackageFamilyAnyInstalled]: evaluates across installed watch plugin
 *   package(s) only; uninstalled sibling plugins are ignored and never taint readiness.
 * - [FeatureUnitRequirement.OptionalIfPackageUninstalled]: ignored when target package is
 *   `NOT_INSTALLED` (e.g. `SPAY_GEAR` under `wearable_device_unlock`); if installed and
 *   unhealthy, downgrades an otherwise `AVAILABLE` feature to `DEGRADED` with explicit attribution.
 * - [FeatureUnitRequirement.RequiredOnPackage]: evaluated as required on that exact package.
 * - Precedence across required slices:
 *   `RUNTIME_FAILED > INCOMPATIBLE_STATIC > NOT_INSTALLED > PENDING_SCAN > USER_DISABLED > DEGRADED > AVAILABLE`.
 */
object FeatureCompatibilityEvaluator {

    fun evaluate(
        feature: FeatureSpec,
        installedPackages: Set<String>,
        unitStates: Map<Pair<String, String>, HookAvailabilityState>,
    ): FeatureCompatibilitySummary {
        val requiredStates = ArrayList<HookAvailabilityState>()
        val optionalInstalledUnhealthy = ArrayList<PackageFeatureSlice>()
        val slices = ArrayList<PackageFeatureSlice>()
        val reasons = ArrayList<String>()

        for (req in feature.requirements) {
            when (req) {
                is FeatureUnitRequirement.PackageFamilyAnyInstalled -> {
                    val installedFamily = req.packages.filter { it in installedPackages }.sorted()
                    if (installedFamily.isEmpty()) {
                        requiredStates.add(HookAvailabilityState.NOT_INSTALLED)
                        reasons.add("NO_PLUGIN_INSTALLED:${req.packages.sorted().joinToString(",")}")
                    } else {
                        for (pkg in installedFamily) {
                            for (unitId in req.unitIds.sorted()) {
                                val st = unitStates[pkg to unitId] ?: HookAvailabilityState.PENDING_SCAN
                                requiredStates.add(st)
                                slices.add(PackageFeatureSlice(pkg, unitId, st, optionalPackage = false))
                                if (st != HookAvailabilityState.AVAILABLE) {
                                    reasons.add("$pkg/$unitId=${st.name}")
                                }
                            }
                        }
                    }
                }
                is FeatureUnitRequirement.OptionalIfPackageUninstalled -> {
                    if (req.packageName !in installedPackages) {
                        continue
                    }
                    val st = unitStates[req.packageName to req.unitId] ?: HookAvailabilityState.PENDING_SCAN
                    val slice = PackageFeatureSlice(req.packageName, req.unitId, st, optionalPackage = true)
                    slices.add(slice)
                    if (st != HookAvailabilityState.AVAILABLE && st != HookAvailabilityState.USER_DISABLED) {
                        optionalInstalledUnhealthy.add(slice)
                        reasons.add("optional:${req.packageName}/${req.unitId}=${st.name}")
                    }
                }
                is FeatureUnitRequirement.RequiredOnPackage -> {
                    val st = if (req.packageName !in installedPackages) {
                        HookAvailabilityState.NOT_INSTALLED
                    } else {
                        unitStates[req.packageName to req.unitId] ?: HookAvailabilityState.PENDING_SCAN
                    }
                    requiredStates.add(st)
                    slices.add(PackageFeatureSlice(req.packageName, req.unitId, st, optionalPackage = false))
                    if (st != HookAvailabilityState.AVAILABLE) {
                        reasons.add("${req.packageName}/${req.unitId}=${st.name}")
                    }
                }
            }
        }

        val baseState = if (requiredStates.isEmpty()) {
            if (optionalInstalledUnhealthy.isNotEmpty()) {
                HookAvailabilityState.DEGRADED
            } else {
                HookAvailabilityState.AVAILABLE
            }
        } else {
            requiredStates.maxBy { requiredSeverityRank(it) }
        }

        val finalState = if (baseState == HookAvailabilityState.AVAILABLE && optionalInstalledUnhealthy.isNotEmpty()) {
            HookAvailabilityState.DEGRADED
        } else {
            baseState
        }

        return FeatureCompatibilitySummary(
            featureId = feature.featureId,
            state = finalState,
            slices = slices,
            reasonDetails = reasons,
        )
    }

    private fun requiredSeverityRank(state: HookAvailabilityState): Int = when (state) {
        HookAvailabilityState.AVAILABLE -> 0
        HookAvailabilityState.DEGRADED -> 1
        HookAvailabilityState.USER_DISABLED -> 2
        HookAvailabilityState.PENDING_SCAN -> 3
        HookAvailabilityState.NOT_INSTALLED -> 4
        HookAvailabilityState.INCOMPATIBLE_STATIC -> 5
        HookAvailabilityState.RUNTIME_FAILED -> 6
    }
}
