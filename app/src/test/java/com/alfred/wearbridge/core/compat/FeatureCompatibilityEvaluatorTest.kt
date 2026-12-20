package com.alfred.wearbridge.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureCompatibilityEvaluatorTest {

    private val pluginPackages = setOf(
        "com.samsung.wearable.watchuniteplugin",
        "com.samsung.wearable.watch7plugin",
        "com.samsung.android.waterplugin",
    )
    private val spayPkg = "com.samsung.android.samsungpay.gear"
    private val deskClockPkg = "com.android.deskclock"

    private val wearableDeviceFeature = FeatureSpec(
        featureId = "wearable_device_unlock",
        displayName = "Wearable Device Unlock",
        configSwitchKey = "wearable_device_unlock",
        requirements = listOf(
            FeatureUnitRequirement.PackageFamilyAnyInstalled(
                unitIds = setOf("plugin.wearable.device_core"),
                packages = pluginPackages,
            ),
            FeatureUnitRequirement.OptionalIfPackageUninstalled(
                unitId = "spay.device_unlock",
                packageName = spayPkg,
            ),
        ),
    )

    private val alarmFeature = FeatureSpec(
        featureId = "alarm_sync",
        displayName = "Alarm Sync",
        configSwitchKey = "alarm_sync",
        requirements = listOf(
            FeatureUnitRequirement.PackageFamilyAnyInstalled(
                unitIds = setOf("plugin.alarm.bridge"),
                packages = pluginPackages,
            ),
            FeatureUnitRequirement.RequiredOnPackage(
                unitId = "deskclock.alarm.bridge",
                packageName = deskClockPkg,
            ),
        ),
    )

    @Test
    fun pluginFamilyAndOptionalSpay_uninstalledSiblingsNeverTaintAvailability() {
        val summary = FeatureCompatibilityEvaluator.evaluate(
            feature = wearableDeviceFeature,
            installedPackages = setOf("com.samsung.wearable.watchuniteplugin"),
            unitStates = mapOf(
                ("com.samsung.wearable.watchuniteplugin" to "plugin.wearable.device_core") to
                    HookAvailabilityState.AVAILABLE,
            ),
        )
        assertEquals(HookAvailabilityState.AVAILABLE, summary.state)
        assertEquals(1, summary.slices.size)
        assertTrue(summary.reasonDetails.isEmpty())
    }

    @Test
    fun optionalSpayInstalledAndBroken_downgradesFeatureToDegradedNotFailed() {
        val summary = FeatureCompatibilityEvaluator.evaluate(
            feature = wearableDeviceFeature,
            installedPackages = setOf("com.samsung.wearable.watchuniteplugin", spayPkg),
            unitStates = mapOf(
                ("com.samsung.wearable.watchuniteplugin" to "plugin.wearable.device_core") to
                    HookAvailabilityState.AVAILABLE,
                (spayPkg to "spay.device_unlock") to HookAvailabilityState.INCOMPATIBLE_STATIC,
            ),
        )
        assertEquals(HookAvailabilityState.DEGRADED, summary.state)
        assertTrue(summary.reasonDetails.any { it.contains(spayPkg) })
    }

    @Test
    fun noPluginInstalled_reportsNotInstalled() {
        val summary = FeatureCompatibilityEvaluator.evaluate(
            feature = wearableDeviceFeature,
            installedPackages = emptySet(),
            unitStates = emptyMap(),
        )
        assertEquals(HookAvailabilityState.NOT_INSTALLED, summary.state)
    }

    @Test
    fun crossPackageRequired_respectsSeverityPrecedence() {
        val incompat = FeatureCompatibilityEvaluator.evaluate(
            feature = alarmFeature,
            installedPackages = setOf("com.samsung.wearable.watch7plugin", deskClockPkg),
            unitStates = mapOf(
                ("com.samsung.wearable.watch7plugin" to "plugin.alarm.bridge") to HookAvailabilityState.AVAILABLE,
                (deskClockPkg to "deskclock.alarm.bridge") to HookAvailabilityState.INCOMPATIBLE_STATIC,
            ),
        )
        assertEquals(HookAvailabilityState.INCOMPATIBLE_STATIC, incompat.state)

        val runtimeFailedWins = FeatureCompatibilityEvaluator.evaluate(
            feature = alarmFeature,
            installedPackages = setOf("com.samsung.wearable.watch7plugin", deskClockPkg),
            unitStates = mapOf(
                ("com.samsung.wearable.watch7plugin" to "plugin.alarm.bridge") to HookAvailabilityState.RUNTIME_FAILED,
                (deskClockPkg to "deskclock.alarm.bridge") to HookAvailabilityState.INCOMPATIBLE_STATIC,
            ),
        )
        assertEquals(HookAvailabilityState.RUNTIME_FAILED, runtimeFailedWins.state)
    }
}
