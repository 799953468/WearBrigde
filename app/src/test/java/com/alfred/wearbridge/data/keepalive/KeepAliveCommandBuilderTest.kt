package com.alfred.wearbridge.data.keepalive

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.platform.RomPowerAdapter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveCommandBuilderTest {

    @Test
    fun validatesPackageNamesAndAuthoritiesStrictly() {
        assertTrue(KeepAliveCommandBuilder.isValidPackageName(PackageNames.MODULE))
        assertTrue(KeepAliveCommandBuilder.isValidPackageName(PackageNames.PLUGIN))
        assertTrue(KeepAliveCommandBuilder.isValidPackageName("com.example.app_1"))
        assertFalse(KeepAliveCommandBuilder.isValidPackageName(""))
        assertFalse(KeepAliveCommandBuilder.isValidPackageName("com.bad;rm -rf /"))
        assertFalse(KeepAliveCommandBuilder.isValidPackageName("com.bad \$(id)"))
        assertFalse(KeepAliveCommandBuilder.isValidPackageName("com.bad|cat"))

        assertTrue(KeepAliveCommandBuilder.isValidAuthority("com.samsung.wearable.watchuniteplugin.provider"))
        assertTrue(KeepAliveCommandBuilder.isValidAuthority("com.example:auth-1"))
        assertFalse(KeepAliveCommandBuilder.isValidAuthority(""))
        assertFalse(KeepAliveCommandBuilder.isValidAuthority("auth;id"))
        assertFalse(KeepAliveCommandBuilder.isValidAuthority("auth`id`"))
    }

    @Test
    fun buildInspectScriptEmitsMarkersAndFiltersUnsafePackages() {
        val script = KeepAliveCommandBuilder.buildInspectScript(
            listOf(PackageNames.MODULE, PackageNames.PLUGIN, "evil;rm -rf /"),
        ).joinToString("\n")

        assertTrue(script.contains(KeepAliveCommandBuilder.MARKER_UID))
        assertTrue(script.contains(KeepAliveCommandBuilder.MARKER_DOZE))
        assertTrue(script.contains(KeepAliveCommandBuilder.MARKER_PROCS))
        assertTrue(script.contains("${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${PackageNames.MODULE}"))
        assertTrue(script.contains("${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${PackageNames.PLUGIN}"))
        assertFalse(script.contains("evil"))
        assertTrue(script.contains("ps -Aw -o PID,UID,NAME"))
        assertTrue(script.contains("/sys/fs/cgroup/uid_\$nuid/pid_\$pid/cgroup.freeze"))
        assertTrue(script.contains("/sys/fs/cgroup/uid_\$nuid/cgroup.freeze"))
        assertTrue(script.contains("${PackageNames.PLUGIN}|${PackageNames.PLUGIN}:*"))
        assertTrue(script.contains("am get-standby-bucket ${PackageNames.PLUGIN}"))
        assertTrue(script.contains("cmd appops get ${PackageNames.PLUGIN} RUN_ANY_IN_BACKGROUND"))
    }

    @Test
    fun buildApplyScriptCoversPoliciesOomThawAndHeadlessRevive() {
        val script = KeepAliveCommandBuilder.buildApplyScript(
            packages = listOf(PackageNames.MODULE, PackageNames.PLUGIN),
            protectOom = true,
            oomScoreAdj = -700,
            reviveAuthorities = mapOf(
                PackageNames.PLUGIN to "com.samsung.wearable.watchuniteplugin.syncprovider",
            ),
        ).joinToString("\n")

        assertTrue(script.contains("dumpsys deviceidle whitelist +${PackageNames.MODULE}"))
        assertTrue(script.contains("dumpsys deviceidle whitelist +${PackageNames.PLUGIN}"))
        assertTrue(script.contains("am set-inactive ${PackageNames.PLUGIN} false"))
        assertTrue(script.contains("am set-standby-bucket ${PackageNames.PLUGIN} active"))
        assertTrue(script.contains("cmd usagestats set-standby-bucket ${PackageNames.PLUGIN} active"))
        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} RUN_IN_BACKGROUND allow"))
        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} RUN_ANY_IN_BACKGROUND allow"))
        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} WAKE_LOCK allow"))
        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} START_FOREGROUND allow"))
        // Default (non-Xiaomi) script must NEVER emit MIUI private numeric AppOps.
        assertFalse(script.contains("cmd appops set ${PackageNames.PLUGIN} 10008 allow"))
        assertFalse(script.contains("cmd appops set ${PackageNames.PLUGIN} 10021 allow"))

        // Headless ContentProvider ping uses wide ps, matches exact main process (not :subprocess),
        // and only emits REVIVED| when wake command actually succeeds.
        assertTrue(script.contains("ps -Aw -o NAME"))
        assertTrue(script.contains("ps -Aw -o PID,UID,NAME"))
        assertTrue(
            script.contains(
                "content call --uri content://com.samsung.wearable.watchuniteplugin.syncprovider " +
                    "--method ${KeepAliveCommandBuilder.PING_METHOD}",
            ),
        )
        assertTrue(script.contains("com\\.samsung\\.wearable\\.watchuniteplugin($|[[:space:]])"))
        assertFalse(script.contains("com\\.samsung\\.wearable\\.watchuniteplugin(:|$|[[:space:]])"))
        assertTrue(script.contains("if (content call"))
        assertTrue(script.contains("; then wb_revived=1; echo \"${KeepAliveCommandBuilder.PREFIX_REVIVED}${PackageNames.PLUGIN}\"; fi;"))

        // Targeted per-PID and per-UID cgroup thaw + OOM adj -700 check.
        assertTrue(script.contains("/sys/fs/cgroup/uid_\$nuid/pid_\$pid/cgroup.freeze"))
        assertTrue(script.contains("/sys/fs/cgroup/uid_\$nuid/cgroup.freeze"))
        assertTrue(script.contains("echo -700 > \"/proc/\$pid/oom_score_adj\""))
        assertTrue(script.contains("-gt -700"))
    }

    @Test
    fun buildApplyScriptOmitsOomWhenDisabledAndClampsExtremeAdj() {
        val noOom = KeepAliveCommandBuilder.buildApplyScript(
            packages = listOf(PackageNames.MODULE),
            protectOom = false,
        ).joinToString("\n")
        assertFalse(noOom.contains("oom_score_adj"))

        val clamped = KeepAliveCommandBuilder.buildApplyScript(
            packages = listOf(PackageNames.MODULE),
            protectOom = true,
            oomScoreAdj = -1000,
        ).joinToString("\n")
        assertTrue(clamped.contains("echo -850 > \"/proc/\$pid/oom_score_adj\""))
        assertFalse(clamped.contains("-1000"))
    }

    @Test
    fun buildApplyScriptFallsBackToServiceWhenAuthorityMissingOrUnsafe() {
        val script = KeepAliveCommandBuilder.buildApplyScript(
            packages = listOf(PackageNames.PLUGIN_WATCH7),
            protectOom = true,
            reviveAuthorities = mapOf(PackageNames.PLUGIN_WATCH7 to "bad;authority"),
        ).joinToString("\n")

        assertFalse(script.contains("content call"))
        assertTrue(script.contains("am start-service -n ${PackageNames.PLUGIN_WATCH7}/"))
    }

    @Test
    fun buildApplyScriptEmitsValidatedExtraAppOpsOnlyWhenProvided() {
        val script = KeepAliveCommandBuilder.buildApplyScript(
            packages = listOf(PackageNames.PLUGIN),
            protectOom = false,
            extraAppOps = RomPowerAdapter.MIUI_EXTRA_APPOPS + listOf("10008;rm -rf /", "bad op"),
        ).joinToString("\n")

        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} 10008 allow"))
        assertTrue(script.contains("cmd appops set ${PackageNames.PLUGIN} 10021 allow"))
        assertFalse(script.contains("rm -rf"))
        assertFalse(script.contains("bad op"))
    }

    @Test
    fun buildRestoreDefaultsScriptRevertsPoliciesCleanlyWithoutKillingOrResettingAllAppOps() {
        val defaultScript = KeepAliveCommandBuilder.buildRestoreDefaultsScript(
            listOf(PackageNames.MODULE, PackageNames.PLUGIN),
        ).joinToString("\n")

        assertTrue(defaultScript.contains("dumpsys deviceidle whitelist -${PackageNames.MODULE}"))
        assertTrue(defaultScript.contains("dumpsys deviceidle whitelist -${PackageNames.PLUGIN}"))
        assertTrue(defaultScript.contains("am set-standby-bucket ${PackageNames.PLUGIN} working_set"))
        assertTrue(defaultScript.contains("cmd appops set ${PackageNames.PLUGIN} RUN_ANY_IN_BACKGROUND default"))
        assertFalse(defaultScript.contains("cmd appops set ${PackageNames.PLUGIN} 10008 default"))
        assertFalse(defaultScript.contains("force-stop"))
        assertFalse(defaultScript.contains("appops reset"))

        val xiaomiScript = KeepAliveCommandBuilder.buildRestoreDefaultsScript(
            packages = listOf(PackageNames.PLUGIN),
            extraAppOps = RomPowerAdapter.MIUI_EXTRA_APPOPS,
        ).joinToString("\n")
        assertTrue(xiaomiScript.contains("cmd appops set ${PackageNames.PLUGIN} 10008 default"))
        assertTrue(xiaomiScript.contains("cmd appops set ${PackageNames.PLUGIN} 10021 default"))
    }
}
