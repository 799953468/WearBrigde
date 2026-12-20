package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HookAvailabilityPolicyTest {

    private fun pointSpec(
        id: String,
        importance: PointImportance,
        fallback: Boolean = false,
    ) = HookPointSpec(
        pointId = id,
        kind = MemberKind.METHOD,
        role = PointRole.HOOK_TARGET,
        importance = importance,
        allowInProcessFallback = fallback,
        strategies = listOf(ResolutionStrategy.RuntimeProbe("probe_$id")),
    )

    private fun resolved(status: PointResolveStatus = PointResolveStatus.RESOLVED) =
        ResolvedPointRecord(status = status, strategyUsed = StrategyKind.EXACT, candidatesFound = 1)

    @Test
    fun staticEvaluation_handlesRequiredGuardOptionalAndLegacyPoints() {
        val unit = HookUnitSpec(
            unitId = "plugin.wearable.device_core",
            featureId = "wearable_device_unlock",
            targetPackages = setOf("com.samsung.wearable.watchuniteplugin"),
            processScope = ProcessScope.ALL_PROCESSES,
            installPhase = InstallPhase.AFTER_APP_CREATE,
            minSdk = 34,
            maxSdk = 37,
            dependsOnUnits = setOf("plugin.guard_support_api"),
            points = listOf(
                pointSpec("main_spoof", PointImportance.REQUIRED),
                pointSpec("crash_guard", PointImportance.SAFETY_GUARD),
                pointSpec("extra_unlock", PointImportance.OPTIONAL_CAPABILITY),
                pointSpec("legacy_tnc", PointImportance.OPTIONAL_LEGACY),
            ),
        )
        val healthyDeps = mapOf("plugin.guard_support_api" to StaticUnitStatus.AVAILABLE)

        // All resolved -> AVAILABLE.
        val ok = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = mapOf(
                "main_spoof" to resolved(),
                "crash_guard" to resolved(),
                "extra_unlock" to resolved(),
                "legacy_tnc" to resolved(),
            ),
            androidSdkInt = 36,
            dependencyStatuses = healthyDeps,
        )
        assertEquals(StaticUnitStatus.AVAILABLE, ok.status)

        // Missing OPTIONAL_LEGACY still stays AVAILABLE.
        val missingLegacy = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = mapOf(
                "main_spoof" to resolved(),
                "crash_guard" to resolved(),
                "extra_unlock" to resolved(),
                "legacy_tnc" to resolved(PointResolveStatus.MISSING_OPTIONAL),
            ),
            androidSdkInt = 36,
            dependencyStatuses = healthyDeps,
        )
        assertEquals(StaticUnitStatus.AVAILABLE, missingLegacy.status)

        // Missing OPTIONAL_CAPABILITY degrades to DEGRADED.
        val degraded = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = mapOf(
                "main_spoof" to resolved(),
                "crash_guard" to resolved(),
                "extra_unlock" to resolved(PointResolveStatus.MISSING_OPTIONAL),
            ),
            androidSdkInt = 36,
            dependencyStatuses = healthyDeps,
        )
        assertEquals(StaticUnitStatus.DEGRADED, degraded.status)

        // Missing SAFETY_GUARD refuses installation -> INCOMPATIBLE_STATIC.
        val missingGuard = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = mapOf(
                "main_spoof" to resolved(),
                "crash_guard" to resolved(PointResolveStatus.MISSING_GUARD),
                "extra_unlock" to resolved(),
            ),
            androidSdkInt = 36,
            dependencyStatuses = healthyDeps,
        )
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, missingGuard.status)
        assertTrue(missingGuard.summaryReason!!.contains("MISSING_GUARD:crash_guard"))

        // SDK out of bounds -> SDK_UNSUPPORTED.
        val wrongSdk = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = emptyMap(),
            androidSdkInt = 33,
            dependencyStatuses = healthyDeps,
        )
        assertEquals(StaticUnitStatus.SDK_UNSUPPORTED, wrongSdk.status)

        // Unavailable dependency -> INCOMPATIBLE_STATIC.
        val badDep = HookAvailabilityPolicy.evaluateStaticUnitStatus(
            spec = unit,
            pointResults = mapOf(
                "main_spoof" to resolved(),
                "crash_guard" to resolved(),
                "extra_unlock" to resolved(),
            ),
            androidSdkInt = 36,
            dependencyStatuses = mapOf("plugin.guard_support_api" to StaticUnitStatus.INCOMPATIBLE_STATIC),
        )
        assertEquals(StaticUnitStatus.INCOMPATIBLE_STATIC, badDep.status)
    }

    @Test
    fun effectiveState_enforcesSkipBeforeHookAndOverrideRules() {
        val fk = "com.pkg|hash|m=11|s=1|r=12345678|sdk=36"

        // Statically incompatible -> never installs.
        val incompat = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(staticStatus = StaticUnitStatus.INCOMPATIBLE_STATIC),
        )
        assertEquals(HookAvailabilityState.INCOMPATIBLE_STATIC, incompat.effectiveState)
        assertFalse(incompat.shouldInstall)

        // FORCE_ENABLE on INCOMPATIBLE_STATIC only allows safe RUNTIME_PROBE.
        val forceProbe = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(
                staticStatus = StaticUnitStatus.INCOMPATIBLE_STATIC,
                override = UnitOverride.FORCE_ENABLE,
            ),
        )
        assertTrue(forceProbe.shouldInstall)
        assertTrue(forceProbe.allowRuntimeProbeOnly)
        assertEquals(HookAvailabilityState.DEGRADED, forceProbe.effectiveState)

        // FORCE_DISABLE skips unconditionally.
        val forceOff = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(override = UnitOverride.FORCE_DISABLE),
        )
        assertEquals(HookAvailabilityState.USER_DISABLED, forceOff.effectiveState)
        assertFalse(forceOff.shouldInstall)

        // Active circuit trip skips before hook(), but stale trip (or incremented resetGen) self-heals.
        val tripped = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(
                currentFastKey = fk,
                currentResetGen = 1,
                trippedRecord = TrippedRecord(fk, 1, "LINKAGE", 100L),
            ),
        )
        assertEquals(HookAvailabilityState.RUNTIME_FAILED, tripped.effectiveState)
        assertFalse(tripped.shouldInstall)

        val afterReset = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(
                currentFastKey = fk,
                currentResetGen = 2,
                trippedRecord = TrippedRecord(fk, 1, "LINKAGE", 100L),
            ),
        )
        assertEquals(HookAvailabilityState.AVAILABLE, afterReset.effectiveState)
        assertTrue(afterReset.shouldInstall)

        // Cache miss: R8 unit enters PENDING_SCAN (skip), fallback-safe unit runs immediately.
        val r8Miss = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(cacheHit = false, allRequiredAllowFallback = false),
        )
        assertEquals(HookAvailabilityState.PENDING_SCAN, r8Miss.effectiveState)
        assertFalse(r8Miss.shouldInstall)

        val safeMiss = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(cacheHit = false, allRequiredAllowFallback = true),
        )
        assertEquals(HookAvailabilityState.AVAILABLE, safeMiss.effectiveState)
        assertTrue(safeMiss.shouldInstall)

        // User-disabled LIVE_PER_CALL stays installed-dormant when compatible, INSTALL_TIME skips.
        val liveUserOff = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(userEnabled = false, configGatingMode = ConfigGatingMode.LIVE_PER_CALL),
        )
        assertEquals(HookAvailabilityState.USER_DISABLED, liveUserOff.effectiveState)
        assertTrue(liveUserOff.shouldInstall)

        val installUserOff = HookAvailabilityPolicy.evaluateEffectiveState(
            UnitEvaluationInput(userEnabled = false, configGatingMode = ConfigGatingMode.INSTALL_TIME),
        )
        assertEquals(HookAvailabilityState.USER_DISABLED, installUserOff.effectiveState)
        assertFalse(installUserOff.shouldInstall)
    }
}
