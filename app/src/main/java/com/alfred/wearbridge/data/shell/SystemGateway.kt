package com.alfred.wearbridge.data.shell

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.data.platform.RomPowerAdapter
import java.io.File

/** Snapshot of all Root-dependent environment checks obtained from a single `su` invocation. */
data class BatchedRootChecks(
    val rootGranted: Boolean = false,
    val pluginHasDndAccess: Boolean = false,
    val pluginInDozeWhitelist: Boolean = false,
)

/**
 * Gateway for Root system commands, PackageManager queries, and Android system settings navigation.
 *
 * Root-backed methods block and must be called from an IO dispatcher.
 */
class SystemGateway(
    private val appContext: Context,
    private val shell: ShellExecutor = RootShell,
    private val profileProvider: (() -> DeviceProfile)? = null,
) {
    private val managedTargets: List<String>
        get() = listOf(PackageNames.MODULE) +
            installedPluginPackages().ifEmpty { listOf(activePluginPackage()) }

    // ---------------------------------------------------------------- Checks

    /** Returns all installed Galaxy Watch plugin packages on this device (in priority order). */
    fun installedPluginPackages(): List<String> =
        PackageNames.PLUGIN_PACKAGES.filter { pkg ->
            try {
                appContext.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }

    fun activePluginPackage(): String =
        installedPluginPackages().firstOrNull() ?: PackageNames.PLUGIN

    fun pluginVersion(): String? {
        for (pkg in installedPluginPackages()) {
            try {
                return appContext.packageManager.getPackageInfo(pkg, 0).versionName ?: "?"
            } catch (_: PackageManager.NameNotFoundException) {
                // Try the next supported plugin package.
            } catch (_: Throwable) {
                return "?"
            }
        }
        return null
    }

    fun isIgnoringBatteryOptimizations(): Boolean =
        appContext.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(appContext.packageName) == true

    /**
     * Evaluates Root access, plugin DND policy access, and plugin Doze allowlist membership across
     * all installed watch plugins in a single `su -M` process spawn.
     */
    fun collectBatchedRootChecks(): BatchedRootChecks {
        val out = shell.exec(
            "echo '$MARKER_UID'",
            "id -u",
            "echo '$MARKER_DND'",
            "settings get secure enabled_notification_policy_access_packages 2>/dev/null || true",
            "dumpsys notification 2>/dev/null | grep -A 4 'Allowed condition providers:' || true",
            "echo '$MARKER_DOZE'",
            "dumpsys deviceidle whitelist 2>/dev/null || true",
            timeoutSec = 30L,
        )
        if (!out.ok) return BatchedRootChecks()
        val plugins = installedPluginPackages().ifEmpty { listOf(activePluginPackage()) }
        return parseBatchedRootChecks(out.text, plugins)
    }

    // ---------------------------------------------------------------- Root operations

    /** Grants notification policy (DND) access to both the companion app and the watch plugin. */
    fun grantDndAccess(): ShellResult =
        shell.exec(*managedTargets.map { "cmd notification allow_dnd $it" }.toTypedArray())

    /** Applies Doze allowlist + active standby bucket + background run permission for both targets. */
    fun applyBatteryWhitelist(): ShellResult = shell.exec(
        *managedTargets.flatMap { pkg ->
            listOf(
                "dumpsys deviceidle whitelist +$pkg",
                "am set-standby-bucket $pkg active 2>/dev/null || cmd usagestats set-standby-bucket $pkg active 2>/dev/null || true",
                "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow",
            )
        }.toTypedArray(),
    )

    /** Grants DND access and applies battery whitelist in one operation. */
    fun fixAllWithRoot(): ShellResult {
        val dnd = grantDndAccess()
        val battery = applyBatteryWhitelist()
        val combined = listOf(dnd.text, battery.text).filter { it.isNotBlank() }.joinToString("\n")
        return ShellResult(
            code = if (dnd.ok && battery.ok) 0 else 1,
            text = combined,
        )
    }

    /** Force-stops the watch plugin process so hooks reinstall on next launch. */
    fun stopPlugin(): ShellResult = shell.exec("am force-stop ${activePluginPackage()}")

    /** Force-stops a scoped target package via Root so hooks reload cleanly on next launch. */
    fun stopPackage(packageName: String): ShellResult {
        if (packageName !in PackageNames.ALL_HOOK_SCOPES) {
            return ShellResult(1, "不支持重启非作用域应用：$packageName")
        }
        return shell.exec("am force-stop $packageName")
    }

    /** Opens the watch plugin's internal (non-exported) firmware update page via Root. */
    fun openWatchSoftwareUpdate(): ShellResult {
        val base = "com.samsung.android.companionapps.softwareupdate"
        val pluginPkg = activePluginPackage()
        return shell.exec(
            "am broadcast -a $base.internal.SOFTWARE_UPDATE -n $pluginPkg/$base.internalintent.InternalEventReceiver",
            "am start -n $pluginPkg/$base.ui.activity.checkingforupdate.CheckingForUpdateActivity",
        )
    }

    /** Launches the LSPosed Manager via its official Zygisk shell activity entry point. */
    fun openLsposedManager(): ShellResult = shell.exec(
        "am start -c org.lsposed.manager.LAUNCH_MANAGER -a android.intent.action.MAIN " +
            "com.android.shell/.BugreportWarningActivity",
    )

    /**
     * Repairs Samsung Smart Card (Pay Gear) `spay.db` by ensuring the `inbox_message` table exists.
     *
     * Downgrading from 8.x to 5.x leaves a database lacking `inbox_message`, causing startup crashes.
     * Copies the database to cache, creates the table if missing, and restores UID/mode/SELinux
     * context while preserving all cards and account data.
     */
    fun initGearDatabase(): ShellResult {
        val packageName = PackageNames.SPAY_GEAR
        val gearInfo = try {
            appContext.packageManager.getApplicationInfo(packageName, 0)
        } catch (_: Throwable) {
            return ShellResult(1, "未安装三星智能卡（$packageName）")
        }

        val appUid = appContext.applicationInfo.uid
        val cacheFile = File(appContext.cacheDir, "spay_init.db")
        val cacheWal = File(appContext.cacheDir, "spay_init.db-wal")
        val cacheShm = File(appContext.cacheDir, "spay_init.db-shm")
        val cacheJournal = File(appContext.cacheDir, "spay_init.db-journal")
        val cleanupTempFiles: () -> Unit = {
            cacheFile.delete()
            cacheWal.delete()
            cacheShm.delete()
            cacheJournal.delete()
        }
        cleanupTempFiles()

        val copyIn = shell.exec(
            buildGearDbCopyInCommand(
                packageName = packageName,
                cachePath = cacheFile.absolutePath,
                appUid = appUid,
            ),
        )
        if (!copyIn.ok) {
            cleanupTempFiles()
            return ShellResult(copyIn.code, "复制数据库失败：${copyIn.text}")
        }
        if (!cacheFile.isFile || cacheFile.length() <= 0L) {
            cleanupTempFiles()
            return ShellResult(1, "复制数据库失败：源数据库不存在或为空，已中止以保护数据")
        }

        try {
            SQLiteDatabase.openDatabase(
                cacheFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE,
            ).use { db ->
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS inbox_message (" +
                        "_id INTEGER PRIMARY KEY, rcv_via_push INTEGER, rcv_via_inbox INTEGER, " +
                        "st_delete INTEGER, utms INTEGER)",
                )
                // Fold any copied WAL frames cleanly into the main DB file before copying back.
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (t: Throwable) {
            cleanupTempFiles()
            return ShellResult(1, "初始化数据库失败：${t.message}")
        }

        val copyBack = shell.exec(
            buildGearDbCopyBackCommand(
                packageName = packageName,
                cachePath = cacheFile.absolutePath,
                gearUid = gearInfo.uid,
            ),
        )
        cleanupTempFiles()
        return if (copyBack.ok) {
            ShellResult(0, "已初始化三星智能卡数据库（inbox_message）")
        } else {
            ShellResult(copyBack.code, "写回数据库失败：${copyBack.text}")
        }
    }

    // ---------------------------------------------------------------- Settings & App Intents

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Throwable) {
        false
    }

    fun openDndAccessSettings(context: Context = appContext): Boolean =
        launch(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))

    fun requestIgnoreBatteryOptimizations(context: Context = appContext): Boolean =
        launch(
            context,
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}"),
            ),
        ) || launch(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

    fun openAppDetails(context: Context = appContext, packageName: String): Boolean =
        launch(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )

    /** Opens the ROM-appropriate per-app battery/background configuration page, falling back to app details. */
    fun openBatteryConfig(
        context: Context = appContext,
        packageName: String,
        label: String,
    ): Boolean = powerAdapter().openBatteryConfig(context, packageName, label)

    /** Opens the ROM-appropriate autostart management page, falling back to battery optimization settings. */
    fun openAutostart(context: Context = appContext): Boolean =
        powerAdapter().openAutostart(context)

    /** Opens the ROM-appropriate associate-startup management page, falling back to autostart settings. */
    fun openAssociateStart(context: Context = appContext): Boolean =
        powerAdapter().openAssociateStart(context)

    fun hasRootBatteryConfigRoute(packageName: String, label: String): Boolean =
        powerAdapter().buildRootBatteryConfigCommands(packageName, label).isNotEmpty()

    fun hasRootAutostartRoute(): Boolean =
        powerAdapter().buildRootAutostartCommands().isNotEmpty()

    fun hasRootAssociateStartRoute(): Boolean =
        powerAdapter().buildRootAssociateStartCommands().isNotEmpty()

    fun openBatteryConfigViaRoot(packageName: String, label: String): Boolean =
        execRootActivityCandidates(powerAdapter().buildRootBatteryConfigCommands(packageName, label))

    fun openAutostartViaRoot(): Boolean =
        execRootActivityCandidates(powerAdapter().buildRootAutostartCommands())

    fun openAssociateStartViaRoot(): Boolean =
        execRootActivityCandidates(powerAdapter().buildRootAssociateStartCommands())

    private fun execRootActivityCandidates(commands: List<String>): Boolean =
        execRootActivityCandidates(shell, commands)

    private fun powerAdapter(): RomPowerAdapter =
        RomPowerAdapter.forProfile(profileProvider?.invoke() ?: DeviceProfile.unknown())

    fun openWearable(context: Context = appContext): Boolean =
        context.packageManager.getLaunchIntentForPackage(PackageNames.WEARABLE)
            ?.let { launch(context, it) }
            ?: false

    fun openUrl(context: Context = appContext, url: String): Boolean =
        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun openStore(context: Context = appContext, packageName: String): Boolean =
        launch(context, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) ||
            launch(
                context,
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$packageName"),
                ),
            )

    companion object {
        internal const val MARKER_UID = "__WB_UID__"
        internal const val MARKER_DND = "__WB_DND__"
        internal const val MARKER_DOZE = "__WB_DOZE__"

        internal fun execRootActivityCandidates(
            shell: ShellExecutor,
            commands: List<String>,
        ): Boolean {
            for (cmd in commands) {
                val res = shell.exec(cmd, timeoutSec = 8L)
                if (isAmStartSuccess(res)) return true
                if (isShellTransportOrAuthFailure(res)) return false
            }
            return false
        }

        internal fun isShellTransportOrAuthFailure(res: ShellResult): Boolean {
            if (res.code < 0) return true
            if (res.ok) return false
            val out = res.text
            return !out.contains("Starting:") &&
                !out.contains("Error", ignoreCase = true) &&
                !out.contains("Exception")
        }

        internal fun isAmStartSuccess(res: ShellResult): Boolean {
            if (!res.ok) return false
            val out = res.text
            if (!out.contains("Starting:")) return false
            return !out.contains("Error:", ignoreCase = true) &&
                !out.contains("Error type", ignoreCase = true) &&
                !out.contains("Exception") &&
                !out.contains("Permission Denial", ignoreCase = true) &&
                !out.contains("does not exist", ignoreCase = true) &&
                !out.contains("unable to resolve Intent", ignoreCase = true) &&
                !out.contains("Not allowed to start", ignoreCase = true)
        }

        private val PACKAGE_NAME_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        /**
         * Builds a fail-fast (`set -e`) Root command that stops [packageName], verifies `spay.db`
         * exists and is non-empty, copies `spay.db` plus any WAL/SHM sidecars into [cachePath],
         * and transfers ownership to [appUid].
         */
        internal fun buildGearDbCopyInCommand(
            packageName: String,
            cachePath: String,
            appUid: Int,
        ): String {
            require(PACKAGE_NAME_REGEX.matches(packageName)) { "Invalid package name: $packageName" }
            require(appUid >= 0) { "Invalid appUid: $appUid" }
            val dbDir = "/data/data/$packageName/databases"
            val dbPath = "$dbDir/spay.db"
            val qDb = shellSingleQuote(dbPath)
            val qCache = shellSingleQuote(cachePath)
            val qWalSrc = shellSingleQuote("$dbPath-wal")
            val qShmSrc = shellSingleQuote("$dbPath-shm")
            val qWalDst = shellSingleQuote("$cachePath-wal")
            val qShmDst = shellSingleQuote("$cachePath-shm")
            return buildString {
                append("set -e; ")
                append("am force-stop ").append(shellSingleQuote(packageName)).append("; ")
                append("test -s ").append(qDb).append("; ")
                append("cp ").append(qDb).append(' ').append(qCache).append("; ")
                append("if [ -f ").append(qWalSrc).append(" ]; then cp ").append(qWalSrc).append(' ').append(qWalDst).append("; fi; ")
                append("if [ -f ").append(qShmSrc).append(" ]; then cp ").append(qShmSrc).append(' ').append(qShmDst).append("; fi; ")
                append("chown ").append(appUid).append(':').append(appUid).append(' ').append(qCache).append("; ")
                append("chmod 600 ").append(qCache).append("; ")
                append("if [ -f ").append(qWalDst).append(" ]; then chown ").append(appUid).append(':').append(appUid).append(' ').append(qWalDst).append(" && chmod 600 ").append(qWalDst).append("; fi; ")
                append("if [ -f ").append(qShmDst).append(" ]; then chown ").append(appUid).append(':').append(appUid).append(' ').append(qShmDst).append(" && chmod 600 ").append(qShmDst).append("; fi")
            }
        }

        /**
         * Builds a fail-fast (`set -e`) Root command that backs up `spay.db` to `spay.db.bak`,
         * removes stale WAL/SHM/journal sidecars (after checkpointing), restores the modified DB,
         * and fixes owner/permissions/SELinux context.
         */
        internal fun buildGearDbCopyBackCommand(
            packageName: String,
            cachePath: String,
            gearUid: Int,
        ): String {
            require(PACKAGE_NAME_REGEX.matches(packageName)) { "Invalid package name: $packageName" }
            require(gearUid >= 0) { "Invalid gearUid: $gearUid" }
            val dbDir = "/data/data/$packageName/databases"
            val dbPath = "$dbDir/spay.db"
            val bakPath = "$dbDir/spay.db.bak"
            val qDb = shellSingleQuote(dbPath)
            val qBak = shellSingleQuote(bakPath)
            val qCache = shellSingleQuote(cachePath)
            return buildString {
                append("set -e; ")
                append("test -s ").append(qCache).append("; ")
                append("if [ -s ").append(qDb).append(" ]; then cp ").append(qDb).append(' ').append(qBak).append("; fi; ")
                append("rm -f ")
                    .append(shellSingleQuote("$dbDir/spay.db-journal")).append(' ')
                    .append(shellSingleQuote("$dbDir/spay.db-wal")).append(' ')
                    .append(shellSingleQuote("$dbDir/spay.db-shm")).append("; ")
                append("cp ").append(qCache).append(' ').append(qDb).append("; ")
                append("chown ").append(gearUid).append(':').append(gearUid).append(' ').append(qDb).append("; ")
                append("chmod 660 ").append(qDb).append("; ")
                append("restorecon ").append(qDb).append(" 2>/dev/null || true")
            }
        }

        private fun shellSingleQuote(value: String): String =
            "'" + value.replace("'", "'\"'\"'") + "'"

        /** Pure JVM-testable parser for the sectioned output of [collectBatchedRootChecks]. */
        fun parseBatchedRootChecks(output: String, pluginPackage: String): BatchedRootChecks =
            parseBatchedRootChecks(output, listOf(pluginPackage))

        /** Multi-plugin overload verifying every installed watch plugin package has DND & Doze access. */
        fun parseBatchedRootChecks(
            output: String,
            pluginPackages: List<String>,
        ): BatchedRootChecks {
            val sections = mutableMapOf<String, MutableList<String>>()
            var current: MutableList<String>? = null
            for (rawLine in output.lines()) {
                val trimmed = rawLine.trim()
                when (trimmed) {
                    MARKER_UID, MARKER_DND, MARKER_DOZE -> {
                        current = sections.getOrPut(trimmed) { mutableListOf() }
                    }
                    else -> if (trimmed.isNotEmpty()) current?.add(trimmed)
                }
            }

            val rootGranted = sections[MARKER_UID]?.lastOrNull() == "0"
            if (!rootGranted) return BatchedRootChecks()

            val targets = pluginPackages.filter { it.isNotBlank() }.distinct()
            if (targets.isEmpty()) {
                return BatchedRootChecks(rootGranted = true)
            }

            val dndLines = sections[MARKER_DND].orEmpty()
            val dozeLines = sections[MARKER_DOZE].orEmpty()

            val pluginDnd = targets.all { pkg ->
                dndLines.any { line ->
                    if ("(user:" in line && "(user: 0" !in line) return@any false
                    line.substringBefore(" (")
                        .split(':')
                        .any { it.trim() == pkg }
                }
            }

            val pluginDoze = targets.all { pkg ->
                dozeLines.any { line ->
                    line.split(',').getOrNull(1)?.trim() == pkg
                }
            }

            return BatchedRootChecks(
                rootGranted = true,
                pluginHasDndAccess = pluginDnd,
                pluginInDozeWhitelist = pluginDoze,
            )
        }
    }
}
