package com.alfred.wearbridge.data.platform

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityAvailability
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.CapabilityResolution
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import com.alfred.wearbridge.data.shell.SystemGateway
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
            val expectedAutostart = family != RomFamily.PIXEL_AOSP &&
                family != RomFamily.OTHER_AOSP &&
                family != RomFamily.NOTHING_OS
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
    fun colorOsPowerAdapter_buildsVerifiedColorOs17RootCommandsAndAssociateStartRoutes() {
        for (family in RomFamily.entries) {
            val adapter = RomPowerAdapter.forFamily(family)
            val isColorOs = family == RomFamily.COLOR_OS
            assertEquals(isColorOs, adapter.hasAssociateStartPage)
            if (!isColorOs) {
                assertTrue(adapter.buildRootAssociateStartCommands().isEmpty())
            }
            val hasRootPowerRoutes = family == RomFamily.COLOR_OS ||
                family == RomFamily.ORIGIN_OS ||
                family == RomFamily.FLYME ||
                family == RomFamily.MAGIC_OS
            assertEquals(
                hasRootPowerRoutes,
                adapter.buildRootBatteryConfigCommands(PackageNames.SHEALTH, "App").isNotEmpty(),
            )
            assertEquals(
                hasRootPowerRoutes,
                adapter.buildRootAutostartCommands().isNotEmpty(),
            )
        }

        val colorOs = RomPowerAdapter.forFamily(RomFamily.COLOR_OS)
        assertTrue(
            colorOs.associateStartComponents.contains(
                "com.oplus.battery" to "com.oplus.startupapp.view.AssociateStartActivity",
            ),
        )

        val batteryCmds = colorOs.buildRootBatteryConfigCommands(PackageNames.SHEALTH, "三星'健康")
        assertTrue(batteryCmds.isNotEmpty())
        assertEquals(
            "am start --user 0 -n com.oplus.battery/com.oplus.powermanager.fuelgaue.PowerControlActivity " +
                "--es pkgName com.sec.android.app.shealth " +
                "--es packageName com.sec.android.app.shealth " +
                "--es package_name com.sec.android.app.shealth " +
                "--es title '三星'\"'\"'健康' " +
                "--es drainType 'APP'",
            batteryCmds.first(),
        )
        assertTrue(colorOs.buildRootBatteryConfigCommands("bad;pkg", "App").isEmpty())

        val autostartCmds = colorOs.buildRootAutostartCommands()
        assertEquals(
            "am start --user 0 -n com.oplus.battery/com.oplus.startupapp.view.StartupAppListActivity",
            autostartCmds.first(),
        )

        val associateCmds = colorOs.buildRootAssociateStartCommands()
        assertEquals(
            "am start --user 0 -a com.oplus.battery.permission.startup.AssociateStartActivity",
            associateCmds.first(),
        )
        assertTrue(
            associateCmds.contains(
                "am start --user 0 -n com.oplus.battery/com.oplus.startupapp.view.AssociateStartActivity",
            ),
        )

        assertEquals(
            "'三星'\"'\"'健康 1 2'",
            RomPowerAdapter.shellSingleQuote("三星'健康\u0000\n1\t2"),
        )

        assertTrue(
            SystemGateway.isAmStartSuccess(
                ShellResult(0, "Starting: Intent { cmp=com.oplus.battery/.Test }"),
            ),
        )
        assertTrue(
            SystemGateway.isAmStartSuccess(
                ShellResult(
                    0,
                    "Starting: Intent { cmp=com.oplus.battery/.Test }\n" +
                        "Warning: Activity not started, intent has been delivered to currently running top-most instance.",
                ),
            ),
        )
        assertTrue(
            SystemGateway.isAmStartSuccess(
                ShellResult(
                    0,
                    "Starting: Intent { cmp=com.oplus.battery/.Test }\n" +
                        "Warning: Activity not started, its current task has been brought to the front",
                ),
            ),
        )
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "am: not found")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "Error type 3\nError: Activity class does not exist")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "Error: Activity class {a/b} does not exist.")))
        assertFalse(
            SystemGateway.isAmStartSuccess(
                ShellResult(0, "Starting: Intent { cmp=a/b }\nerror: activity class does not exist"),
            ),
        )
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "java.lang.SecurityException: Permission Denial")))
        assertFalse(
            SystemGateway.isAmStartSuccess(
                ShellResult(0, "Starting: Intent { cmp=a/b }\nPermission Denial: starting Intent"),
            ),
        )
        assertFalse(
            SystemGateway.isAmStartSuccess(
                ShellResult(0, "Starting: Intent { cmp=a/b }\nError: Not allowed to start background user activity"),
            ),
        )
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "Unable to resolve Intent { act=foo }")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(1, "Starting: Intent { cmp=a/b }")))

        // Candidate runner: stops on first success, falls through on missing component,
        // and aborts immediately on Root timeout or su auth failure.
        run {
            val executed = mutableListOf<String>()
            val shell = object : ShellExecutor {
                override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                    val cmd = commands.single()
                    executed += cmd
                    return if (executed.size == 1) {
                        ShellResult(0, "Starting: Intent { cmp=a/b }\nError type 3\nError: Activity class does not exist")
                    } else {
                        ShellResult(0, "Starting: Intent { cmp=c/d }")
                    }
                }
            }
            assertTrue(
                SystemGateway.execRootActivityCandidates(
                    shell,
                    listOf("am start -n a/b", "am start -n c/d", "am start -n e/f"),
                ),
            )
            assertEquals(listOf("am start -n a/b", "am start -n c/d"), executed)
        }

        run {
            val executed = mutableListOf<String>()
            val timeoutShell = object : ShellExecutor {
                override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                    executed += commands.single()
                    return ShellResult(-2, "执行超时（8s）")
                }
            }
            assertFalse(
                SystemGateway.execRootActivityCandidates(
                    timeoutShell,
                    listOf("am start -n a/b", "am start -n c/d"),
                ),
            )
            assertEquals(listOf("am start -n a/b"), executed)
        }

        run {
            val executed = mutableListOf<String>()
            val deniedShell = object : ShellExecutor {
                override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                    executed += commands.single()
                    return ShellResult(13, "Permission denied")
                }
            }
            assertFalse(
                SystemGateway.execRootActivityCandidates(
                    deniedShell,
                    listOf("am start -n a/b", "am start -n c/d"),
                ),
            )
            assertEquals(listOf("am start -n a/b"), executed)
        }

        run {
            val executed = mutableListOf<String>()
            val emptyOutputShell = object : ShellExecutor {
                override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                    executed += commands.single()
                    return ShellResult(0, "")
                }
            }
            assertFalse(
                SystemGateway.execRootActivityCandidates(
                    emptyOutputShell,
                    listOf("am start -n a/b", "am start -n c/d"),
                ),
            )
            assertEquals(listOf("am start -n a/b", "am start -n c/d"), executed)
        }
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

        // HyperOS secure lockscreen MUST pin explicit component `-n com.android.camera/.Camera`
        // to avoid ResolverActivity disambiguation between `.Camera` and `.AssistantCamera`.
        val xiaomiLockCmds = xiaomiAdapter.buildRootLaunchCommands(
            mode = "Photo",
            frontLens = false,
            secureLockscreen = true,
        )
        assertEquals(3, xiaomiLockCmds.size)
        assertTrue(xiaomiLockCmds[0].contains("STILL_IMAGE_CAMERA_SECURE"))
        assertTrue(xiaomiLockCmds[0].contains("-n com.android.camera/.Camera"))
        assertFalse(xiaomiLockCmds[0].contains("-p com.android.camera"))
        assertTrue(xiaomiLockCmds[1].contains("STILL_IMAGE_CAMERA"))
        assertTrue(xiaomiLockCmds[2].contains("com.android.camera/.Camera"))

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
        assertEquals(2, implicitCmds.size)
        assertTrue(implicitCmds[0].contains("STILL_IMAGE_CAMERA_SECURE"))
        assertTrue(implicitCmds[1].contains("STILL_IMAGE_CAMERA"))
        assertFalse(implicitCmds[1].contains("STILL_IMAGE_CAMERA_SECURE"))
        assertFalse(implicitCmds[0].contains("-p "))

        val colorOsCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.COLOR_OS, sdkInt = 36),
            items = mapOf(
                CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_COLOROS_CAMERA,
                    hostPackage = PackageNames.COLOROS_CAMERA,
                ),
            ),
        )
        val colorOsAdapter = CameraAdapterRegistry.resolve(colorOsCaps)
        assertEquals(DeviceCapabilities.PROVIDER_COLOROS_CAMERA, colorOsAdapter.id)
        assertEquals(PackageNames.COLOROS_CAMERA, colorOsAdapter.targetPackage)
        assertEquals("DCIM/Camera%", colorOsAdapter.mediaStorePathPrefix)
        assertTrue(
            colorOsAdapter.buildRootLaunchCommands("Photo", frontLens = false)[0]
                .contains("-p ${PackageNames.COLOROS_CAMERA}"),
        )

        val gcamCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.PIXEL_AOSP, sdkInt = 36),
            items = mapOf(
                CapabilityId.CAMERA_CONTROLLER to CapabilityResolution(
                    id = CapabilityId.CAMERA_CONTROLLER,
                    availability = CapabilityAvailability.AVAILABLE,
                    providerId = DeviceCapabilities.PROVIDER_GOOGLE_CAMERA,
                    hostPackage = PackageNames.GOOGLE_CAMERA,
                ),
            ),
        )
        val gcamAdapter = CameraAdapterRegistry.resolve(gcamCaps)
        assertEquals(DeviceCapabilities.PROVIDER_GOOGLE_CAMERA, gcamAdapter.id)
        assertEquals(PackageNames.GOOGLE_CAMERA, gcamAdapter.targetPackage)
        assertEquals("DCIM/Camera%", gcamAdapter.mediaStorePathPrefix)
    }
}
