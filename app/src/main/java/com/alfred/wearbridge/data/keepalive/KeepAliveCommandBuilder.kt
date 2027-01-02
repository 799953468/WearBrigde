package com.alfred.wearbridge.data.keepalive

/**
 * Pure JVM-testable shell script generator for Root process keep-alive operations.
 *
 * All package names and ContentProvider authorities are strictly validated before interpolation
 * to prevent shell injection, and non-universal commands (such as MIUI/HyperOS AppOps) degrade
 * silently on other ROMs.
 */
object KeepAliveCommandBuilder {

    internal const val MARKER_UID = "__WB_KA_UID__"
    internal const val MARKER_DOZE = "__WB_KA_DOZE__"
    internal const val MARKER_PROCS = "__WB_KA_PROCS__"
    internal const val MARKER_PKG_PREFIX = "__WB_KA_PKG__:"
    internal const val MARKER_EVENTS = "__WB_KA_EVENTS__"

    internal const val PREFIX_PROC = "PROC|"
    internal const val PREFIX_BUCKET = "BUCKET|"
    internal const val PREFIX_APPOPS = "APPOPS|"
    internal const val PREFIX_OOM = "OOM|"
    internal const val PREFIX_THAWED = "THAWED|"
    internal const val PREFIX_REVIVED = "REVIVED|"

    internal const val PING_METHOD = "__wb_keepalive_ping__"
    private const val FALLBACK_PLUGIN_SERVICE =
        "com.samsung.android.companionservice.settings.SettingsWearableListenerService"
    private const val PS_PID_UID_NAME =
        "(ps -Aw -o PID,UID,NAME 2>/dev/null || ps -Aw -o PID,UID,ARGS 2>/dev/null || " +
            "ps -A -o PID,UID,NAME 2>/dev/null || ps -A -o PID,UID,ARGS 2>/dev/null)"
    private const val PS_NAME_ONLY =
        "(ps -Aw -o NAME 2>/dev/null || ps -Aw -o ARGS 2>/dev/null || " +
            "ps -A -o NAME 2>/dev/null || ps -A -o ARGS 2>/dev/null)"

    private val SAFE_PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")
    private val SAFE_AUTHORITY_REGEX = Regex("^[a-zA-Z0-9._:-]+$")
    private val SAFE_APPOP_REGEX = Regex("^[A-Z0-9_]+$")

    private val STANDARD_APPOPS = listOf(
        "RUN_IN_BACKGROUND",
        "RUN_ANY_IN_BACKGROUND",
        "WAKE_LOCK",
        "START_FOREGROUND",
    )

    fun isValidPackageName(packageName: String): Boolean =
        packageName.isNotBlank() && SAFE_PACKAGE_REGEX.matches(packageName)

    fun isValidAuthority(authority: String): Boolean =
        authority.isNotBlank() && SAFE_AUTHORITY_REGEX.matches(authority)

    fun isValidAppOp(appOp: String): Boolean =
        appOp.isNotBlank() && SAFE_APPOP_REGEX.matches(appOp)

    /**
     * Builds a single batched Root script that inspects Doze whitelist, running processes
     * (PID, OOM adj, wchan, cgroup freeze state), standby bucket, and background AppOps for all
     * valid [packages].
     */
    fun buildInspectScript(packages: List<String>): Array<String> {
        val safePackages = packages.filter(::isValidPackageName).distinct()
        val cmds = mutableListOf<String>()
        cmds += "echo '$MARKER_UID'"
        cmds += "id -u"
        cmds += "echo '$MARKER_DOZE'"
        cmds += "dumpsys deviceidle whitelist 2>/dev/null || true"
        cmds += "echo '$MARKER_PROCS'"
        if (safePackages.isNotEmpty()) {
            val casePattern = buildProcessCasePattern(safePackages)
            cmds += "$PS_PID_UID_NAME | " +
                "while read -r pid uid name rest; do " +
                "case \"\$name\" in $casePattern) " +
                "adj=\$(cat \"/proc/\$pid/oom_score_adj\" 2>/dev/null || echo ''); " +
                "wchan=\$(cat \"/proc/\$pid/wchan\" 2>/dev/null || echo ''); " +
                "nuid=\$(stat -c %u \"/proc/\$pid\" 2>/dev/null || echo \"\$uid\"); " +
                "cgrel=\$(sed -n 's/^0:://p' \"/proc/\$pid/cgroup\" 2>/dev/null | head -n 1); " +
                "cgcur=''; " +
                "if [ -n \"\$cgrel\" ] && [ \"\$cgrel\" != \"/\" ]; then cgcur=\"/sys/fs/cgroup\$cgrel/cgroup.freeze\"; fi; " +
                "frz=''; " +
                "if [ -n \"\$nuid\" ]; then " +
                "for f in \"\$cgcur\" " +
                "\"/sys/fs/cgroup/apps/uid_\$nuid/pid_\$pid/cgroup.freeze\" " +
                "\"/sys/fs/cgroup/apps/uid_\$nuid/cgroup.freeze\" " +
                "\"/sys/fs/cgroup/uid_\$nuid/pid_\$pid/cgroup.freeze\" " +
                "\"/sys/fs/cgroup/uid_\$nuid/cgroup.freeze\"; do " +
                "if [ -n \"\$f\" ] && [ -r \"\$f\" ] && [ \"\$(cat \"\$f\" 2>/dev/null)\" = \"1\" ]; then frz=1; break; fi; " +
                "done; " +
                "fi; " +
                "echo \"${PREFIX_PROC}\$name|\$pid|\$adj|\$wchan|\$frz\"; " +
                ";; esac; done"
        }
        for (pkg in safePackages) {
            cmds += "echo '$MARKER_PKG_PREFIX$pkg'"
            cmds += "b=\$(am get-standby-bucket $pkg 2>/dev/null | head -n 1 || true); echo \"${PREFIX_BUCKET}\$b\""
            cmds += "o=\$(cmd appops get $pkg RUN_ANY_IN_BACKGROUND 2>/dev/null | tr '\\n' ' ' || true); echo \"${PREFIX_APPOPS}\$o\""
        }
        return cmds.toTypedArray()
    }

    /**
     * Builds a single batched Root script that applies keep-alive policies, optionally revives
     * dead watch plugin packages headlessly, thaws frozen target UID cgroups, and lowers
     * `/proc/<pid>/oom_score_adj` to [oomScoreAdj] without weakening stronger existing protection.
     */
    fun buildApplyScript(
        packages: List<String>,
        protectOom: Boolean,
        oomScoreAdj: Int = KeepAliveConfig.TARGET_OOM_ADJ,
        reviveAuthorities: Map<String, String?> = emptyMap(),
        extraAppOps: List<String> = emptyList(),
    ): Array<String> {
        val safePackages = packages.filter(::isValidPackageName).distinct()
        val safeExtraOps = extraAppOps.filter(::isValidAppOp).distinct()
        val safeAdj = oomScoreAdj.coerceIn(-850, 0)
        val cmds = mutableListOf<String>()

        cmds += "echo '$MARKER_UID'"
        cmds += "id -u"
        cmds += "echo '$MARKER_EVENTS'"

        if (safePackages.isEmpty()) return cmds.toTypedArray()

        // 1. System battery, standby bucket, and AppOps policies (idempotent).
        for (pkg in safePackages) {
            cmds += "dumpsys deviceidle whitelist +$pkg >/dev/null 2>&1 || true"
            cmds += "am set-inactive $pkg false >/dev/null 2>&1 || true"
            cmds += "am set-standby-bucket $pkg active >/dev/null 2>&1 || " +
                "cmd usagestats set-standby-bucket $pkg active >/dev/null 2>&1 || true"
            for (op in STANDARD_APPOPS) {
                cmds += "cmd appops set $pkg $op allow >/dev/null 2>&1 || true"
            }
            for (op in safeExtraOps) {
                cmds += "cmd appops set $pkg $op allow >/dev/null 2>&1 || true"
            }
        }

        // 2. Headless plugin revival when the plugin's main process is currently not running.
        val validRevives = reviveAuthorities.entries
            .filter { (pkg, _) -> pkg in safePackages }
        if (validRevives.isNotEmpty()) {
            cmds += "wb_revived=0"
            for ((pkg, rawAuthority) in validRevives) {
                val authority = rawAuthority?.takeIf(::isValidAuthority)
                val wakeCmd = if (authority != null) {
                    "(content call --uri content://$authority --method $PING_METHOD >/dev/null 2>&1 || " +
                        "am start-service -n $pkg/$FALLBACK_PLUGIN_SERVICE >/dev/null 2>&1)"
                } else {
                    "am start-service -n $pkg/$FALLBACK_PLUGIN_SERVICE >/dev/null 2>&1"
                }
                cmds += "if ! $PS_NAME_ONLY | " +
                    "grep -qE '(^|[[:space:]])${escapeRegexForShell(pkg)}($|[[:space:]])'; then " +
                    "if $wakeCmd; then " +
                    "wb_revived=1; " +
                    "echo \"${PREFIX_REVIVED}$pkg\"; " +
                    "fi; " +
                    "fi"
            }
            cmds += "if [ \"\$wb_revived\" = \"1\" ]; then sleep 1; fi"
        }

        // 3. Targeted per-PID & per-UID cgroup thaw + optional OOM adjustment for every matching process.
        val casePattern = buildProcessCasePattern(safePackages)
        val oomBlock = if (protectOom) {
            "cur=\$(cat \"/proc/\$pid/oom_score_adj\" 2>/dev/null || echo ''); " +
                "case \"\$cur\" in ''|*[!0-9-]*) ;; *) " +
                "if [ \"\$cur\" -gt $safeAdj ] 2>/dev/null; then " +
                "echo $safeAdj > \"/proc/\$pid/oom_score_adj\" 2>/dev/null && " +
                "echo \"${PREFIX_OOM}\$name|\$pid|$safeAdj\"; " +
                "fi ;; esac; "
        } else {
            ""
        }
        cmds += "$PS_PID_UID_NAME | " +
            "while read -r pid uid name rest; do " +
            "case \"\$name\" in $casePattern) " +
            "nuid=\$(stat -c %u \"/proc/\$pid\" 2>/dev/null || echo \"\$uid\"); " +
            "cgrel=\$(sed -n 's/^0:://p' \"/proc/\$pid/cgroup\" 2>/dev/null | head -n 1); " +
            "cgcur=''; " +
            "if [ -n \"\$cgrel\" ] && [ \"\$cgrel\" != \"/\" ]; then cgcur=\"/sys/fs/cgroup\$cgrel/cgroup.freeze\"; fi; " +
            "thawed=0; " +
            "if [ -n \"\$nuid\" ]; then " +
            "for f in \"\$cgcur\" " +
            "\"/sys/fs/cgroup/apps/uid_\$nuid/pid_\$pid/cgroup.freeze\" " +
            "\"/sys/fs/cgroup/apps/uid_\$nuid/cgroup.freeze\" " +
            "\"/sys/fs/cgroup/uid_\$nuid/pid_\$pid/cgroup.freeze\" " +
            "\"/sys/fs/cgroup/uid_\$nuid/cgroup.freeze\"; do " +
            "if [ -n \"\$f\" ] && [ -w \"\$f\" ] && [ \"\$(cat \"\$f\" 2>/dev/null)\" = \"1\" ]; then " +
            "echo 0 > \"\$f\" 2>/dev/null && thawed=1; " +
            "fi; " +
            "done; " +
            "fi; " +
            "if [ \"\$thawed\" = \"1\" ]; then echo \"${PREFIX_THAWED}\$name|\$pid\"; fi; " +
            oomBlock +
            ";; esac; done"

        return cmds.toTypedArray()
    }

    /**
     * Builds a clean, reversible teardown script restoring AppOps, standby bucket, and Doze
     * whitelist entries for [packages] without killing running processes or wiping unrelated
     * runtime permissions.
     */
    fun buildRestoreDefaultsScript(
        packages: List<String>,
        extraAppOps: List<String> = emptyList(),
    ): Array<String> {
        val safePackages = packages.filter(::isValidPackageName).distinct()
        val safeExtraOps = extraAppOps.filter(::isValidAppOp).distinct()
        val cmds = mutableListOf<String>()
        cmds += "echo '$MARKER_UID'"
        cmds += "id -u"
        for (pkg in safePackages) {
            cmds += "dumpsys deviceidle whitelist -$pkg >/dev/null 2>&1 || true"
            cmds += "am set-standby-bucket $pkg working_set >/dev/null 2>&1 || " +
                "cmd usagestats set-standby-bucket $pkg working_set >/dev/null 2>&1 || true"
            for (op in STANDARD_APPOPS) {
                cmds += "cmd appops set $pkg $op default >/dev/null 2>&1 || true"
            }
            for (op in safeExtraOps) {
                cmds += "cmd appops set $pkg $op default >/dev/null 2>&1 || true"
            }
        }
        return cmds.toTypedArray()
    }

    private fun buildProcessCasePattern(packages: List<String>): String =
        packages.joinToString("|") { pkg -> "$pkg|$pkg:*" }

    private fun escapeRegexForShell(pkg: String): String =
        pkg.replace(".", "\\.")
}
