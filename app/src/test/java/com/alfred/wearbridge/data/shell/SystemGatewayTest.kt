package com.alfred.wearbridge.data.shell

import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemGatewayTest {

    @Test
    fun buildGearDbCopyInCommandEnforcesFailFastNonEmptyAndCopiesWalSidecars() {
        val cmd = SystemGateway.buildGearDbCopyInCommand(
            packageName = PackageNames.SPAY_GEAR,
            cachePath = "/data/user/0/cn.com.nameidi.wearbridge/cache/spay_init.db",
            appUid = 10234,
        )
        assertTrue("must enable set -e", cmd.startsWith("set -e; "))
        assertTrue("must stop target app", cmd.contains("am force-stop '${PackageNames.SPAY_GEAR}'"))
        assertTrue("must verify non-empty source db", cmd.contains("test -s '/data/data/${PackageNames.SPAY_GEAR}/databases/spay.db'"))
        assertTrue("must copy optional -wal file", cmd.contains("spay.db-wal"))
        assertTrue("must copy optional -shm file", cmd.contains("spay.db-shm"))
        assertTrue("must chown to appUid", cmd.contains("chown 10234:10234"))
    }

    @Test
    fun buildGearDbCopyBackCommandEnforcesFailFastAndCreatesBackupBeforeReplacing() {
        val cmd = SystemGateway.buildGearDbCopyBackCommand(
            packageName = PackageNames.SPAY_GEAR,
            cachePath = "/data/user/0/cn.com.nameidi.wearbridge/cache/spay_init.db",
            gearUid = 10345,
        )
        assertTrue("must enable set -e", cmd.startsWith("set -e; "))
        assertTrue("must verify non-empty cache file", cmd.contains("test -s '/data/user/0/cn.com.nameidi.wearbridge/cache/spay_init.db'"))
        val bakIdx = cmd.indexOf("spay.db.bak")
        val rmIdx = cmd.indexOf("rm -f ")
        val cpIdx = cmd.indexOf("cp '/data/user/0/cn.com.nameidi.wearbridge/cache/spay_init.db'")
        assertTrue("must create spay.db.bak backup before rm/overwrite", bakIdx > 0 && bakIdx < rmIdx && rmIdx < cpIdx)
        assertTrue("must restore owner uid", cmd.contains("chown 10345:10345"))
        assertTrue("must chmod 660", cmd.contains("chmod 660"))
        assertTrue("must restorecon", cmd.contains("restorecon"))
    }

    @Test
    fun buildGearDbCommandsRejectShellInjectionPackageNamesAndNegativeUids() {
        val badPackages = listOf("", "com.bad; id", "com.bad\$(whoami)", "../etc/passwd", "singleword")
        for (pkg in badPackages) {
            var copyInFailed = false
            try {
                SystemGateway.buildGearDbCopyInCommand(pkg, "/tmp/spay.db", 1000)
            } catch (_: IllegalArgumentException) {
                copyInFailed = true
            }
            assertTrue("Expected copyIn rejection for '$pkg'", copyInFailed)

            var copyBackFailed = false
            try {
                SystemGateway.buildGearDbCopyBackCommand(pkg, "/tmp/spay.db", 1000)
            } catch (_: IllegalArgumentException) {
                copyBackFailed = true
            }
            assertTrue("Expected copyBack rejection for '$pkg'", copyBackFailed)
        }

        var negUidRejected = false
        try {
            SystemGateway.buildGearDbCopyInCommand(PackageNames.SPAY_GEAR, "/tmp/spay.db", -1)
        } catch (_: IllegalArgumentException) {
            negUidRejected = true
        }
        assertTrue(negUidRejected)
    }

    @Test
    fun parseBatchedRootChecksHandlesMultiPluginAndNonUserZeroLines() {
        val output = """
            __WB_UID__
            0
            __WB_DND__
              com.samsung.wearable.watchuniteplugin (user: 0)
              com.samsung.wearable.watch7plugin (user: 999)
            __WB_DOZE__
              user,com.samsung.wearable.watchuniteplugin,10301
              user,com.samsung.wearable.watch7plugin,10302
        """.trimIndent()

        val single = SystemGateway.parseBatchedRootChecks(output, PackageNames.PLUGIN)
        assertTrue(single.rootGranted)
        assertTrue(single.pluginHasDndAccess)
        assertTrue(single.pluginInDozeWhitelist)

        // Watch7 only had user: 999 DND entry, not user: 0.
        val multi = SystemGateway.parseBatchedRootChecks(
            output,
            listOf(PackageNames.PLUGIN, PackageNames.PLUGIN_WATCH7),
        )
        assertTrue(multi.rootGranted)
        assertFalse(multi.pluginHasDndAccess)
        assertTrue(multi.pluginInDozeWhitelist)
    }

    @Test
    fun isAmStartSuccessRejectsErrorsEvenOnZeroExitCode() {
        assertTrue(SystemGateway.isAmStartSuccess(ShellResult(0, "Starting: Intent { cmp=com.example/.Main }")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(1, "Starting: Intent {}")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "Error type 3: Activity class does not exist.")))
        assertFalse(SystemGateway.isAmStartSuccess(ShellResult(0, "SecurityException: Permission Denial: starting Intent")))
        assertEquals(false, SystemGateway.isAmStartSuccess(ShellResult(0, "Error: unable to resolve Intent")))
    }
}
