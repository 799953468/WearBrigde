package com.alfred.wearbridge.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.RootShell
import java.io.File

/**
 * System settings navigation and Root operations.
 * Root-related methods block and must run on a background thread.
 */
object SystemActions {
    private val targets = listOf(Pkg.MODULE, Pkg.PLUGIN)

    // ---------------------------------------------------------------- Checks

    fun pluginVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(Pkg.PLUGIN, 0).versionName ?: "?"
    }.getOrElse { if (it is PackageManager.NameNotFoundException) null else "?" }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Whether the plugin has DND access (reads system settings as Root). */
    fun pluginHasDndAccess(): Boolean =
        RootShell.exec("settings get secure enabled_notification_policy_access_packages")
            .let { it.ok && it.text.split(':').any { p -> p.trim() == Pkg.PLUGIN } }

    /** Whether the plugin is on the Doze allowlist (Root). */
    fun pluginInDozeWhitelist(): Boolean =
        RootShell.exec("dumpsys deviceidle whitelist")
            .let { it.ok && it.text.lines().any { line -> line.split(',').getOrNull(1) == Pkg.PLUGIN } }

    // ---------------------------------------------------------------- Root operations

    /** Grants DND access to this app and the plugin. */
    fun grantDndAccess(): RootShell.Output =
        RootShell.exec(*targets.map { "cmd notification allow_dnd $it" }.toTypedArray())

    /** Doze allowlist + active standby bucket + background run permission to prevent HyperOS/MIUI freezing. */
    fun applyBatteryWhitelist(): RootShell.Output = RootShell.exec(
        *targets.flatMap {
            listOf(
                "dumpsys deviceidle whitelist +$it",
                "cmd activity set-standby-bucket $it active",
                "cmd appops set $it RUN_ANY_IN_BACKGROUND allow",
            )
        }.toTypedArray()
    )

    /**
     * Kills the watch plugin process so hooks reinstall on next launch (needed after changing the "phone DND → watch" switch).
     * Opening Galaxy Wearable once afterwards ([openWearable]) brings the plugin back up.
     */
    fun stopPlugin(): RootShell.Output = RootShell.exec("am force-stop ${Pkg.PLUGIN}")

    /**
     * Opens the watch firmware update page. That Activity is exported=false inside the plugin, so a normal app cannot start it;
     * it is started with Root's am command, plus a re-broadcast of the plugin's internal update check.
     */
    fun openWatchSoftwareUpdate(): RootShell.Output {
        val base = "com.samsung.android.companionapps.softwareupdate"
        return RootShell.exec(
            "am broadcast -a $base.internal.SOFTWARE_UPDATE -n ${Pkg.PLUGIN}/$base.internalintent.InternalEventReceiver",
            "am start -n ${Pkg.PLUGIN}/$base.ui.activity.checkingforupdate.CheckingForUpdateActivity",
        )
    }

    /** Opens the LSPosed manager (the Zygisk build has no launcher icon; this is the official entry point). */
    fun openLsposedManager(): RootShell.Output = RootShell.exec(
        "am start -c org.lsposed.manager.LAUNCH_MANAGER -a android.intent.action.MAIN " +
            "com.android.shell/.BugreportWarningActivity"
    )

    /**
     * Creates the `inbox_message` table in the Samsung Smart Card (Pay gear) database.
     *
     * Upgrading to 8.x and then downgrading to the 5.x smart-card build leaves a spay.db created
     * by the newer schema, which lacks this table; the old build then crashes on startup with
     * `SQLiteException: no such table: inbox_message`. The database is copied into this app's
     * cache, opened with SQLiteDatabase, repaired, and written back with the gear UID and SELinux
     * label restored. Existing cards and preferences are preserved.
     */
    fun initGearDatabase(context: Context): RootShell.Output {
        val packageName = Pkg.SPAY_GEAR
        val gearInfo = runCatching { context.packageManager.getApplicationInfo(packageName, 0) }
            .getOrElse { return RootShell.Output(1, "未安装三星智能卡（$packageName）") }
        val appUid = context.applicationInfo.uid
        val dbDir = "/data/data/$packageName/databases"
        val dbPath = "$dbDir/spay.db"
        val cacheFile = File(context.cacheDir, "spay_init.db")
        runCatching {
            cacheFile.delete()
            cacheFile.createNewFile()
        }.onFailure { return RootShell.Output(1, "无法创建临时文件：${it.message}") }

        val copyIn = RootShell.exec(
            "am force-stop $packageName",
            "cp $dbPath ${cacheFile.absolutePath}",
            "chown $appUid:$appUid ${cacheFile.absolutePath}",
            "chmod 600 ${cacheFile.absolutePath}",
        )
        if (!copyIn.ok) {
            cacheFile.delete()
            return RootShell.Output(copyIn.code, "复制数据库失败：${copyIn.text}")
        }

        try {
            SQLiteDatabase.openDatabase(
                cacheFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS inbox_message (" +
                        "_id INTEGER PRIMARY KEY, rcv_via_push INTEGER, rcv_via_inbox INTEGER, " +
                        "st_delete INTEGER, utms INTEGER)"
                )
            }
        } catch (t: Throwable) {
            cacheFile.delete()
            return RootShell.Output(1, "初始化数据库失败：${t.message}")
        }

        val copyBack = RootShell.exec(
            "rm -f $dbDir/spay.db-journal $dbDir/spay.db-wal $dbDir/spay.db-shm",
            "cp ${cacheFile.absolutePath} $dbPath",
            "chown ${gearInfo.uid}:${gearInfo.uid} $dbPath",
            "chmod 660 $dbPath",
            "restorecon $dbPath",
        )
        cacheFile.delete()
        return if (copyBack.ok) {
            RootShell.Output(0, "已初始化三星智能卡数据库（inbox_message）")
        } else {
            RootShell.Output(copyBack.code, "写回数据库失败：${copyBack.text}")
        }
    }

    // ---------------------------------------------------------------- Settings navigation

    private fun Context.launch(intent: Intent): Boolean = runCatching {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    }.getOrDefault(false)

    fun openDndAccessSettings(context: Context) =
        context.launch(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))

    fun requestIgnoreBatteryOptimizations(context: Context) = context.launch(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
    ) || context.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

    fun openAppDetails(context: Context, packageName: String) = context.launch(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    )

    /** MIUI/HyperOS battery saver page, where "No restrictions" can be selected; falls back to app details elsewhere. */
    fun openBatteryConfig(context: Context, packageName: String, label: String) = context.launch(
        Intent().setComponent(
            ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
        ).putExtra("package_name", packageName).putExtra("package_label", label)
    ) || openAppDetails(context, packageName)

    /** MIUI/HyperOS autostart management. */
    fun openAutostart(context: Context) = context.launch(
        Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
    ) || context.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

    fun openWearable(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(Pkg.WEARABLE)?.let { context.launch(it) } ?: false

    fun openUrl(context: Context, url: String): Boolean =
        context.launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    fun openStore(context: Context, packageName: String) =
        context.launch(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) ||
            context.launch(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))
            )
}
