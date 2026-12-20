package com.alfred.wearbridge.core.compat

/** Result of evaluating a [HookUnitSpec]'s static scan points, SDK bounds, and dependencies. */
data class StaticUnitEvaluation(
    val status: StaticUnitStatus,
    val summaryReason: String? = null,
)

/** Inputs required to compute a unit's effective runtime & UI state orthogonally. */
data class UnitEvaluationInput(
    val packageInstalled: Boolean = true,
    val userEnabled: Boolean = true,
    val configGatingMode: ConfigGatingMode = ConfigGatingMode.LIVE_PER_CALL,
    val cacheHit: Boolean = true,
    val staticStatus: StaticUnitStatus? = StaticUnitStatus.AVAILABLE,
    val staticReason: String? = null,
    val allRequiredAllowFallback: Boolean = false,
    val trippedRecord: TrippedRecord? = null,
    val currentFastKey: String = "",
    val currentResetGen: Int = 0,
    val override: UnitOverride? = null,
    val runtimeOptionalTripped: Boolean = false,
)

/**
 * Deterministic install & UI state decision produced by [HookAvailabilityPolicy.evaluateEffectiveState].
 *
 * - [shouldInstall] is `false` whenever the unit must be skipped **before `HookRuntime.hook()`**
 *   is ever called.
 * - [allowRuntimeProbeOnly] is `true` only when `override == FORCE_ENABLE` overrides an
 *   `INCOMPATIBLE_STATIC` / `SDK_UNSUPPORTED` unit, permitting safe `RUNTIME_PROBE` attempts
 *   without ever hooking unresolved `null` targets.
 */
data class UnitEvaluationDecision(
    val effectiveState: HookAvailabilityState,
    val shouldInstall: Boolean,
    val allowRuntimeProbeOnly: Boolean = false,
    val reason: String? = null,
)

/**
 * Pure-JVM policy engine for computing static unit compatibility and orthogonal runtime
 * availability / install gating.
 */
object HookAvailabilityPolicy {

    /**
     * Evaluates the [StaticUnitStatus] for [spec] given its scanned [pointResults], host
     * [androidSdkInt], and already-evaluated [dependencyStatuses].
     */
    fun evaluateStaticUnitStatus(
        spec: HookUnitSpec,
        pointResults: Map<String, ResolvedPointRecord>,
        androidSdkInt: Int,
        dependencyStatuses: Map<String, StaticUnitStatus> = emptyMap(),
    ): StaticUnitEvaluation {
        if (androidSdkInt !in spec.minSdk..spec.maxSdk) {
            return StaticUnitEvaluation(
                status = StaticUnitStatus.SDK_UNSUPPORTED,
                summaryReason = "SDK_UNSUPPORTED:sdk=$androidSdkInt,supported=${spec.minSdk}..${spec.maxSdk}",
            )
        }

        for (depId in spec.dependsOnUnits) {
            val depStatus = dependencyStatuses[depId]
            if (depStatus != StaticUnitStatus.AVAILABLE && depStatus != StaticUnitStatus.DEGRADED) {
                return StaticUnitEvaluation(
                    status = StaticUnitStatus.INCOMPATIBLE_STATIC,
                    summaryReason = "DEPENDENCY_UNAVAILABLE:$depId(${depStatus ?: "MISSING"})",
                )
            }
        }

        val missingOptionalCapabilities = ArrayList<String>()

        for (point in spec.points) {
            val record = pointResults[point.pointId]
            val resolved = record != null &&
                (record.status == PointResolveStatus.RESOLVED || record.status == PointResolveStatus.RUNTIME_DEFERRED)
            if (resolved) continue

            val statusTag = record?.status?.name ?: "UNSCANNED"
            when (point.importance) {
                PointImportance.REQUIRED -> {
                    return StaticUnitEvaluation(
                        status = StaticUnitStatus.INCOMPATIBLE_STATIC,
                        summaryReason = "$statusTag:${point.pointId}",
                    )
                }
                PointImportance.SAFETY_GUARD -> {
                    return StaticUnitEvaluation(
                        status = StaticUnitStatus.INCOMPATIBLE_STATIC,
                        summaryReason = "MISSING_GUARD:${point.pointId}($statusTag)",
                    )
                }
                PointImportance.OPTIONAL_CAPABILITY -> {
                    missingOptionalCapabilities.add(point.pointId)
                }
                PointImportance.OPTIONAL_LEGACY -> {
                    // Legacy-only hooks (e.g. SHM 1.3 ECG TNC) do not degrade modern versions.
                }
            }
        }

        return if (missingOptionalCapabilities.isNotEmpty()) {
            StaticUnitEvaluation(
                status = StaticUnitStatus.DEGRADED,
                summaryReason = "MISSING_OPTIONAL:${missingOptionalCapabilities.joinToString(",")}",
            )
        } else {
            StaticUnitEvaluation(status = StaticUnitStatus.AVAILABLE, summaryReason = null)
        }
    }

    /**
     * Composes orthogonal state dimensions (`packageInstalled`, `override`, `userEnabled`,
     * `staticStatus`, `trippedRecord`, `cacheHit`) into a single [UnitEvaluationDecision].
     */
    fun evaluateEffectiveState(input: UnitEvaluationInput): UnitEvaluationDecision {
        if (!input.packageInstalled) {
            return UnitEvaluationDecision(
                effectiveState = HookAvailabilityState.NOT_INSTALLED,
                shouldInstall = false,
                reason = "PACKAGE_NOT_INSTALLED",
            )
        }

        if (input.override == UnitOverride.FORCE_DISABLE) {
            return UnitEvaluationDecision(
                effectiveState = HookAvailabilityState.USER_DISABLED,
                shouldInstall = false,
                reason = "OVERRIDE_FORCE_DISABLE",
            )
        }

        val forceEnable = input.override == UnitOverride.FORCE_ENABLE
        val isActiveTrip = input.trippedRecord?.matches(input.currentFastKey, input.currentResetGen) == true

        // Compatibility & trip gates take precedence for `shouldInstall` so incompatible or tripped
        // hooks are NEVER installed even if a LIVE_PER_CALL switch is toggled later.
        if (input.cacheHit) {
            val staticStatus = input.staticStatus
            if (staticStatus == StaticUnitStatus.INCOMPATIBLE_STATIC ||
                staticStatus == StaticUnitStatus.SDK_UNSUPPORTED
            ) {
                if (!forceEnable) {
                    val effective = if (!input.userEnabled && input.configGatingMode == ConfigGatingMode.INSTALL_TIME) {
                        HookAvailabilityState.USER_DISABLED
                    } else {
                        HookAvailabilityState.INCOMPATIBLE_STATIC
                    }
                    return UnitEvaluationDecision(
                        effectiveState = effective,
                        shouldInstall = false,
                        reason = input.staticReason ?: staticStatus.name,
                    )
                }
                // FORCE_ENABLE on statically incompatible unit only permits safe RUNTIME_PROBE.
                val effective = if (!input.userEnabled) {
                    HookAvailabilityState.USER_DISABLED
                } else {
                    HookAvailabilityState.DEGRADED
                }
                return UnitEvaluationDecision(
                    effectiveState = effective,
                    shouldInstall = input.configGatingMode == ConfigGatingMode.LIVE_PER_CALL || input.userEnabled,
                    allowRuntimeProbeOnly = true,
                    reason = "OVERRIDE_FORCE_ENABLE_PROBE_ONLY",
                )
            }
        }

        if (isActiveTrip && !forceEnable) {
            return UnitEvaluationDecision(
                effectiveState = HookAvailabilityState.RUNTIME_FAILED,
                shouldInstall = false,
                reason = "CIRCUIT_TRIPPED:${input.trippedRecord.reasonCode}",
            )
        }

        if (!input.cacheHit) {
            if (!input.allRequiredAllowFallback) {
                val effective = if (!input.userEnabled) {
                    HookAvailabilityState.USER_DISABLED
                } else {
                    HookAvailabilityState.PENDING_SCAN
                }
                return UnitEvaluationDecision(
                    effectiveState = effective,
                    shouldInstall = false,
                    reason = "PENDING_COMPANION_SCAN",
                )
            }
            if (!input.userEnabled) {
                return UnitEvaluationDecision(
                    effectiveState = HookAvailabilityState.USER_DISABLED,
                    shouldInstall = input.configGatingMode == ConfigGatingMode.LIVE_PER_CALL,
                    reason = "USER_DISABLED_FALLBACK_READY",
                )
            }
            return UnitEvaluationDecision(
                effectiveState = if (input.runtimeOptionalTripped) {
                    HookAvailabilityState.DEGRADED
                } else {
                    HookAvailabilityState.AVAILABLE
                },
                shouldInstall = true,
                reason = "IN_PROCESS_FALLBACK",
            )
        }

        if (!input.userEnabled) {
            return UnitEvaluationDecision(
                effectiveState = HookAvailabilityState.USER_DISABLED,
                shouldInstall = input.configGatingMode == ConfigGatingMode.LIVE_PER_CALL,
                reason = "USER_DISABLED",
            )
        }

        val degraded = input.staticStatus == StaticUnitStatus.DEGRADED || input.runtimeOptionalTripped
        return UnitEvaluationDecision(
            effectiveState = if (degraded) HookAvailabilityState.DEGRADED else HookAvailabilityState.AVAILABLE,
            shouldInstall = true,
            reason = if (degraded) input.staticReason ?: "OPTIONAL_DEGRADED" else null,
        )
    }
}
