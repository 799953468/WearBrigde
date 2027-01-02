package com.alfred.wearbridge.core.compat

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.compat.DexKitQueryEngine
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.hook.compat.HookOrchestrator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearBridgeHookCatalogTest {

    @Test
    fun catalogRegistry_isValidDagWithCompleteManagedModuleBindings() {
        val registry = WearBridgeHookCatalog.registry
        assertEquals(16, registry.units.size)
        assertEquals(8, registry.features.size)
        assertEquals("手表遥控相机", registry.featureById(WearBridgeHookCatalog.FEATURE_CAMERA_CONTROLLER)!!.displayName)
        assertEquals(8, WearBridgeHookCatalog.specRevision.length)
        assertNotEquals(HookSpecRegistry.EMPTY.specRevision, WearBridgeHookCatalog.specRevision)

        // Topological ordering places shared guard before camera controller and shm.core before shm.age_gate.
        val order = registry.topologicalUnits().map { it.unitId }
        assertTrue(
            order.indexOf(WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API) <
                order.indexOf(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER),
        )
        assertTrue(
            order.indexOf(WearBridgeHookCatalog.UNIT_SHM_CORE) <
                order.indexOf(WearBridgeHookCatalog.UNIT_SHM_AGE_GATE),
        )

        // Every unit declared in the catalog has an exact 1:1 ManagedHookModule binding.
        val catalogUnitIds = registry.units.map { it.unitId }.toSet()
        val moduleUnitIds = HookOrchestrator.defaultManagedModules().map { it.unitId }.toSet()
        assertEquals(catalogUnitIds, moduleUnitIds)

        // All 5 watch plugins + 2 system Bluetooth packages + all 12 scoped & 19 inspected packages are covered.
        assertEquals(5, PackageNames.PLUGIN_PACKAGES.size)
        assertEquals(12, PackageNames.ALL_HOOK_SCOPES.size)
        assertTrue(PackageNames.PLUGIN_WATCH6 in registry.unitById(WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API)!!.targetPackages)
        assertTrue(PackageNames.PLUGIN_WATCH6 in registry.unitById(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER)!!.targetPackages)
        assertTrue(PackageNames.HEART_PLUGIN in registry.unitById(WearBridgeHookCatalog.UNIT_PLUGIN_GUARD_SUPPORT_API)!!.targetPackages)
        assertTrue(PackageNames.HEART_PLUGIN in registry.unitById(WearBridgeHookCatalog.UNIT_PLUGIN_CAMERA_CONTROLLER)!!.targetPackages)

        val btAnchor = registry.unitById(WearBridgeHookCatalog.UNIT_BLUETOOTH_ANCHOR)!!
        assertTrue(PackageNames.BLUETOOTH in btAnchor.targetPackages)
        assertTrue(PackageNames.GOOGLE_BLUETOOTH in btAnchor.targetPackages)
        assertTrue(btAnchor.allRequiredAllowInProcessFallback())

        assertTrue(PackageNames.MI_HEALTH in registry.unitById(WearBridgeHookCatalog.UNIT_MI_HEALTH_ANCHOR)!!.targetPackages)

        val deskClockAnchor = registry.unitById(WearBridgeHookCatalog.UNIT_DESKCLOCK_ANCHOR)!!
        assertTrue(PackageNames.DESKCLOCK in deskClockAnchor.targetPackages)
        assertTrue(deskClockAnchor.allRequiredAllowInProcessFallback())
        val deskClockPoint = deskClockAnchor.points.single()
        assertEquals("deskclock_addition_provider", deskClockPoint.pointId)
        assertEquals(MemberKind.CLASS, deskClockPoint.kind)
        assertEquals(
            ResolutionStrategy.ExactSymbol(
                ExactSymbolTarget(owner = "com.android.deskclock.addition.AdditionProvider"),
            ),
            deskClockPoint.strategies.single(),
        )

        for (pkg in PackageNames.ALL_INSPECTED_PACKAGES) {
            assertNotEquals("Missing TargetPackageLabels entry for $pkg", pkg, TargetPackageLabels.displayName(pkg))
        }
    }

    @Test
    fun switchEvaluation_handlesCompositeGuardAndAllFeatureSwitches() {
        val allOff = SyncConfig(
            wearableDeviceUnlock = false,
            cameraControllerEnabled = false,
            shealthRegionUnlock = false,
            unlockSHealthAdvanced = true,
            shmRegionUnlock = false,
            unlockShmAgeGate = true,
        )
        assertFalse(WearBridgeHookCatalog.isSwitchEnabled(WearBridgeHookCatalog.SWITCH_WEARABLE_OR_CAMERA, allOff))
        assertTrue(
            WearBridgeHookCatalog.isSwitchEnabled(
                WearBridgeHookCatalog.SWITCH_WEARABLE_OR_CAMERA,
                allOff.copy(cameraControllerEnabled = true),
            ),
        )
        assertTrue(
            WearBridgeHookCatalog.isSwitchEnabled(
                WearBridgeHookCatalog.SWITCH_WEARABLE_OR_CAMERA,
                allOff.copy(wearableDeviceUnlock = true),
            ),
        )
        // Advanced / age-gate unlocks respect parent unlock switches.
        assertFalse(WearBridgeHookCatalog.isSwitchEnabled(SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED, allOff))
        assertFalse(WearBridgeHookCatalog.isSwitchEnabled(SyncConfig.KEY_UNLOCK_SHM_AGE_GATE, allOff))
        assertTrue(
            WearBridgeHookCatalog.isSwitchEnabled(
                SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
                allOff.copy(shealthRegionUnlock = true, unlockSHealthAdvanced = true),
            ),
        )

        // Every feature configSwitchKey in the catalog is non-blank and matches SyncConfig.KEY_*.
        val expectedKeys = setOf(
            SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK,
            SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED,
            SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
            SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
            SyncConfig.KEY_SHM_REGION_UNLOCK,
            SyncConfig.KEY_UNLOCK_SHM_AGE_GATE,
            SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED,
            SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK,
        )
        assertEquals(expectedKeys, WearBridgeHookCatalog.registry.features.mapNotNull { it.configSwitchKey }.toSet())
    }

    @Test
    fun dexKitTypeNameNormalization_handlesPrimitivesObjectsAndArrays() {
        assertEquals("boolean", DexKitQueryEngine.toDexKitTypeName("Z"))
        assertEquals("int", DexKitQueryEngine.toDexKitTypeName("I"))
        assertEquals("void", DexKitQueryEngine.toDexKitTypeName("V"))
        assertEquals("android.content.Context", DexKitQueryEngine.toDexKitTypeName("Landroid/content/Context;"))
        assertEquals("byte[]", DexKitQueryEngine.toDexKitTypeName("[B"))
        assertEquals("byte[][]", DexKitQueryEngine.toDexKitTypeName("[[B"))
        assertEquals("java.lang.Integer[]", DexKitQueryEngine.toDexKitTypeName("[Ljava/lang/Integer;"))
        assertEquals("android.content.Context", DexKitQueryEngine.toDexKitTypeName("android.content.Context"))
    }
}
