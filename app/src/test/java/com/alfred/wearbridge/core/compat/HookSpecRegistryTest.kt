package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HookSpecRegistryTest {

    private fun simplePoint(
        pointId: String = "p1",
        anchorRef: String? = null,
        str: String = "s",
    ) = HookPointSpec(
        pointId = pointId,
        kind = MemberKind.METHOD,
        role = PointRole.HOOK_TARGET,
        importance = PointImportance.REQUIRED,
        allowInProcessFallback = false,
        strategies = listOf(
            ResolutionStrategy.DexStructuralSignature(
                anchorRef = anchorRef,
                usingStrings = listOf(str),
            ),
        ),
    )

    private fun simpleUnit(
        unitId: String,
        phase: InstallPhase = InstallPhase.AFTER_APP_CREATE,
        dependsOn: Set<String> = emptySet(),
        points: List<HookPointSpec> = listOf(simplePoint()),
        processScope: ProcessScope = ProcessScope.MAIN_ONLY,
        processSuffix: String? = null,
    ) = HookUnitSpec(
        unitId = unitId,
        featureId = "feat_a",
        targetPackages = setOf("com.example.target"),
        processScope = processScope,
        processSuffix = processSuffix,
        installPhase = phase,
        dependsOnUnits = dependsOn,
        points = points,
    )

    @Test
    fun topologicalSort_ordersDependenciesFirstAndComputesDeterministicSpecRevision() {
        val guard = simpleUnit("plugin.guard_support_api", phase = InstallPhase.EARLY_PACKAGE_READY)
        val camera = simpleUnit(
            "plugin.camera.controller",
            phase = InstallPhase.EARLY_PACKAGE_READY,
            dependsOn = setOf("plugin.guard_support_api"),
        )
        val device = simpleUnit(
            "plugin.wearable.device",
            phase = InstallPhase.AFTER_APP_CREATE,
            dependsOn = setOf("plugin.guard_support_api"),
        )
        val feat = FeatureSpec(
            featureId = "feat_a",
            displayName = "Test",
            configSwitchKey = null,
            requirements = listOf(
                FeatureUnitRequirement.RequiredOnPackage("plugin.camera.controller", "com.example.target"),
            ),
        )

        val reg1 = HookSpecRegistry(listOf(feat), listOf(device, camera, guard))
        val reg2 = HookSpecRegistry(listOf(feat), listOf(guard, device, camera))

        assertEquals(
            listOf("plugin.guard_support_api", "plugin.camera.controller", "plugin.wearable.device"),
            reg1.topologicalUnits().map { it.unitId },
        )
        assertEquals(8, reg1.specRevision.length)
        assertEquals(reg1.specRevision, reg2.specRevision)

        // Modifying any strategy string changes specRevision immediately.
        val modifiedGuard = guard.copy(points = listOf(simplePoint(str = "changed")))
        val reg3 = HookSpecRegistry(listOf(feat), listOf(device, camera, modifiedGuard))
        assertNotEquals(reg1.specRevision, reg3.specRevision)
    }

    @Test
    fun validation_rejectsPhaseInversionEarlyDependingOnAfterAppCreate() {
        val lateGuard = simpleUnit("plugin.late_guard", phase = InstallPhase.AFTER_APP_CREATE)
        val earlyCamera = simpleUnit(
            "plugin.camera",
            phase = InstallPhase.EARLY_PACKAGE_READY,
            dependsOn = setOf("plugin.late_guard"),
        )
        val err = assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(emptyList(), listOf(lateGuard, earlyCamera))
        }
        assertTrue(err.message!!.contains("Phase inversion"))
    }

    @Test
    fun validation_rejectsDependencyCyclesAndUnknownDependencies() {
        val a = simpleUnit("unit.a", dependsOn = setOf("unit.b"))
        val b = simpleUnit("unit.b", dependsOn = setOf("unit.a"))
        val cycleErr = assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(emptyList(), listOf(a, b))
        }
        assertTrue(cycleErr.message!!.contains("cycle"))

        val dangling = simpleUnit("unit.x", dependsOn = setOf("unit.missing"))
        assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(emptyList(), listOf(dangling))
        }
    }

    @Test
    fun validation_enforcesAnchorOrderingWithinUnit() {
        // Valid: second point anchors to first point.
        val valid = simpleUnit(
            "shm.core",
            points = listOf(
                simplePoint("onboarding_class"),
                simplePoint("saved_country", anchorRef = "onboarding_class"),
            ),
        )
        HookSpecRegistry(emptyList(), listOf(valid))

        // Invalid: forward anchor reference.
        val forwardAnchor = simpleUnit(
            "shm.bad",
            points = listOf(
                simplePoint("saved_country", anchorRef = "onboarding_class"),
                simplePoint("onboarding_class"),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(emptyList(), listOf(forwardAnchor))
        }
    }

    @Test
    fun validation_rejectsExactSuffixWithoutSuffixAndUnknownFeatureUnit() {
        assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(
                emptyList(),
                listOf(simpleUnit("u1", processScope = ProcessScope.EXACT_SUFFIX, processSuffix = null)),
            )
        }

        val badFeature = FeatureSpec(
            featureId = "f1",
            displayName = "Bad",
            configSwitchKey = null,
            requirements = listOf(FeatureUnitRequirement.RequiredOnPackage("ghost.unit", "com.example.target")),
        )
        assertThrows(IllegalArgumentException::class.java) {
            HookSpecRegistry(listOf(badFeature), listOf(simpleUnit("u1")))
        }
    }
}
