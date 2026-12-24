package com.alfred.wearbridge.data.platform

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityAvailability
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.CapabilityResolution
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformAdaptersTest {

    @Test
    fun romPowerAdapter_enablesMiuiAppOpsStrictlyForXiaomiRomsAndAutostartForOemRoms() {
        for (family in RomFamily.entries) {
            val adapter = RomPowerAdapter.forFamily(family)
            val expectedMiuiOps = family == RomFamily.HYPER_OS || family == RomFamily.MIUI
            assertEquals(
                if (expectedMiuiOps) RomPowerAdapter.MIUI_EXTRA_APPOPS else emptyList(),
                adapter.extraKeepAliveAppOps,
            )
            val expectedAutostart = family != RomFamily.PIXEL_AOSP && family != RomFamily.OTHER_AOSP
            assertEquals(expectedAutostart, adapter.hasAutostartPage)
        }

        val colorOs = RomPowerAdapter.forFamily(RomFamily.COLOR_OS)
        assertTrue(
            colorOs.perAppBatteryComponents.contains(
                "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerControlActivity",
            ),
        )
        assertTrue(
            colorOs.globalBatteryComponents.contains(
                "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
            ),
        )
        assertTrue(
            colorOs.autostartComponents.contains(
                "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
            ),
        )
        assertTrue(
            colorOs.autostartComponents.contains(
                "com.oplus.safe" to "com.oplus.safe.permission.startup.StartupAppListActivity",
            ),
        )
        assertTrue(
            colorOs.autostartComponents.contains(
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
            ),
        )
    }

    @Test
    fun cameraAdapterRegistry_selectsXiaomiAdapterOnlyWhenProbedAndUsesGenericElsewhere() {
        val hyperCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.HYPER_OS, sdkInt = 35),
            items = mapOf(
                CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_XIAOMI_CAMERA,
                    hostPackage = PackageNames.CAMERA,
                ),
            ),
        )
        val xiaomiAdapter = CameraAdapterRegistry.resolve(hyperCaps)
        assertEquals(DeviceCapabilities.PROVIDER_XIAOMI_CAMERA, xiaomiAdapter.id)
        assertEquals("DCIM/Camera%", xiaomiAdapter.mediaStorePathPrefix)
        val xiaomiCmds = xiaomiAdapter.buildRootLaunchCommands("Photo", frontLens = false)
        assertTrue(xiaomiCmds[0].contains("-p ${PackageNames.CAMERA}"))
        assertTrue(xiaomiCmds[1].contains("com.android.camera/.Camera"))

        val pixelCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.PIXEL_AOSP, sdkInt = 35),
            items = mapOf(
                CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_DEFAULT_CAMERA,
                    hostPackage = "com.google.android.GoogleCamera",
                ),
            ),
        )
        val pixelAdapter = CameraAdapterRegistry.resolve(pixelCaps)
        assertEquals(DeviceCapabilities.PROVIDER_DEFAULT_CAMERA, pixelAdapter.id)
        assertEquals("com.google.android.GoogleCamera", pixelAdapter.targetPackage)
        assertEquals("DCIM/%", pixelAdapter.mediaStorePathPrefix)
        val pixelCmds = pixelAdapter.buildRootLaunchCommands("Video", frontLens = true)
        assertEquals(2, pixelCmds.size)
        assertTrue(pixelCmds[0].contains("-p com.google.android.GoogleCamera"))
        assertFalse(pixelCmds[1].contains("-p "))
        assertFalse(pixelCmds.any { it.contains("com.android.camera") })

        val implicitOnly = DefaultSystemCameraAdapter(resolvedPackage = "bad;pkg")
        assertNull(implicitOnly.targetPackage)
        val implicitCmds = implicitOnly.buildRootLaunchCommands("Photo", frontLens = false, secureLockscreen = true)
        assertEquals(1, implicitCmds.size)
        assertTrue(implicitCmds[0].contains("STILL_IMAGE_CAMERA_SECURE"))
        assertFalse(implicitCmds[0].contains("-p "))
    }
}
