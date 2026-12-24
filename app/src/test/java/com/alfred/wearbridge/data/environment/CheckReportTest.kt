package com.alfred.wearbridge.data.environment

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.shell.BatchedRootChecks
import com.alfred.wearbridge.data.shell.SystemGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckReportTest {

    @Test
    fun emptyReportIsUncheckedAndNotReady() {
        val report = CheckReport()
        assertFalse(report.isChecked)
        assertFalse(report.dndOk)
        assertFalse(report.requiredOk)
        assertFalse(report.allOk)
        assertEquals(0, report.readyCount)
        assertEquals(CheckItem.entries.size, report.totalCount)
    }

    @Test
    fun dndOkRequiresEitherPluginOrAppPath() {
        val baseRequired = mapOf(
            CheckItem.ROOT to true,
            CheckItem.MODULE to true,
            CheckItem.PLUGIN to true,
            CheckItem.DND_PLUGIN to false,
            CheckItem.DND_APP to false,
            CheckItem.BATTERY_PLUGIN to false,
            CheckItem.BATTERY_APP to false,
        )
        assertFalse(CheckReport(baseRequired).dndOk)
        assertFalse(CheckReport(baseRequired).requiredOk)

        val withPluginDnd = CheckReport(baseRequired + (CheckItem.DND_PLUGIN to true))
        assertTrue(withPluginDnd.dndOk)
        assertTrue(withPluginDnd.requiredOk)
        assertFalse(withPluginDnd.allOk)
        assertEquals(4, withPluginDnd.readyCount)

        val withAppDnd = CheckReport(baseRequired + (CheckItem.DND_APP to true))
        assertTrue(withAppDnd.dndOk)
        assertTrue(withAppDnd.requiredOk)
    }

    @Test
    fun missingRequiredItemFailsRequiredOkEvenWhenDndOk() {
        val results = CheckItem.entries.associateWith { true } + (CheckItem.MODULE to false)
        val report = CheckReport(results)
        assertTrue(report.dndOk)
        assertFalse(report.requiredOk)
        assertFalse(report.allOk)
        assertEquals(6, report.readyCount)
    }

    @Test
    fun allPassedYieldsAllOk() {
        val results = CheckItem.entries.associateWith { true }
        val report = CheckReport(results, pluginVersion = "2.2.15", moduleApi = 102)
        assertTrue(report.isChecked)
        assertTrue(report.requiredOk)
        assertTrue(report.allOk)
        assertEquals(7, report.readyCount)
    }

    @Test
    fun parsesBatchedRootCheckOutputAccurately() {
        val output = """
            ${SystemGateway.MARKER_UID}
            0
            ${SystemGateway.MARKER_DND}
            cn.com.nameidi.wearbridge:${PackageNames.PLUGIN}:com.example.other
            ${SystemGateway.MARKER_DOZE}
            system,com.android.vending,10100
            user,${PackageNames.PLUGIN},10250
        """.trimIndent()

        val parsed = SystemGateway.parseBatchedRootChecks(output, PackageNames.PLUGIN)
        assertEquals(
            BatchedRootChecks(
                rootGranted = true,
                pluginHasDndAccess = true,
                pluginInDozeWhitelist = true,
            ),
            parsed,
        )

        val noRoot = SystemGateway.parseBatchedRootChecks(
            "${SystemGateway.MARKER_UID}\n2000\n${SystemGateway.MARKER_DND}\n${PackageNames.PLUGIN}",
            PackageNames.PLUGIN,
        )
        assertEquals(BatchedRootChecks(), noRoot)

        val rootOnly = SystemGateway.parseBatchedRootChecks(
            "${SystemGateway.MARKER_UID}\n0\n${SystemGateway.MARKER_DND}\nnull\n${SystemGateway.MARKER_DOZE}\n",
            PackageNames.PLUGIN,
        )
        assertEquals(
            BatchedRootChecks(
                rootGranted = true,
                pluginHasDndAccess = false,
                pluginInDozeWhitelist = false,
            ),
            rootOnly,
        )
    }

    @Test
    fun parsesAndroid17NotificationDumpsysDndAccessAndIgnoresOtherUsers() {
        val output = """
            ${SystemGateway.MARKER_UID}
            0
            ${SystemGateway.MARKER_DND}
            null
            Allowed condition providers:
              cn.com.nameidi.wearbridge:${PackageNames.PLUGIN_WATCH7} (user: 0 isPrimary: true)
              com.heytap.mcs (user: 999 isPrimary: false)
            ${SystemGateway.MARKER_DOZE}
            user,${PackageNames.PLUGIN_WATCH7},10557
        """.trimIndent()

        val parsed = SystemGateway.parseBatchedRootChecks(output, PackageNames.PLUGIN_WATCH7)
        assertEquals(
            BatchedRootChecks(
                rootGranted = true,
                pluginHasDndAccess = true,
                pluginInDozeWhitelist = true,
            ),
            parsed,
        )

        val wrongUserOutput = """
            ${SystemGateway.MARKER_UID}
            0
            ${SystemGateway.MARKER_DND}
            null
            Allowed condition providers:
              ${PackageNames.PLUGIN_WATCH7} (user: 999 isPrimary: false)
            ${SystemGateway.MARKER_DOZE}
        """.trimIndent()

        val wrongUser = SystemGateway.parseBatchedRootChecks(wrongUserOutput, PackageNames.PLUGIN_WATCH7)
        assertFalse(wrongUser.pluginHasDndAccess)
    }

    @Test
    fun matchesSupportedWatchPluginPackages() {
        assertTrue(PackageNames.isWatchPlugin(PackageNames.PLUGIN))
        assertTrue(PackageNames.isWatchPlugin(PackageNames.PLUGIN_WATCH7))
        assertFalse(PackageNames.isWatchPlugin(PackageNames.SHM))
    }

    @Test
    fun multiPluginRootChecksRequireEveryInstalledPluginToBeWhitelisted() {
        val partialOutput = """
            ${SystemGateway.MARKER_UID}
            0
            ${SystemGateway.MARKER_DND}
            ${PackageNames.PLUGIN}
            ${SystemGateway.MARKER_DOZE}
            user,${PackageNames.PLUGIN},10250
        """.trimIndent()

        val partial = SystemGateway.parseBatchedRootChecks(
            partialOutput,
            listOf(PackageNames.PLUGIN, PackageNames.PLUGIN_WATCH7),
        )
        assertTrue(partial.rootGranted)
        assertFalse(partial.pluginHasDndAccess)
        assertFalse(partial.pluginInDozeWhitelist)

        val fullOutput = """
            ${SystemGateway.MARKER_UID}
            0
            ${SystemGateway.MARKER_DND}
            ${PackageNames.PLUGIN}:${PackageNames.PLUGIN_WATCH7}
            ${SystemGateway.MARKER_DOZE}
            user,${PackageNames.PLUGIN},10250
            user,${PackageNames.PLUGIN_WATCH7},10251
        """.trimIndent()
        val full = SystemGateway.parseBatchedRootChecks(
            fullOutput,
            listOf(PackageNames.PLUGIN, PackageNames.PLUGIN_WATCH7),
        )
        assertTrue(full.rootGranted)
        assertTrue(full.pluginHasDndAccess)
        assertTrue(full.pluginInDozeWhitelist)
    }
}
