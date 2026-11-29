package com.alfred.wearbridge.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.RootShell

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

    fun openStore(context: Context, packageName: String) =
        context.launch(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))) ||
            context.launch(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))
            )
}
