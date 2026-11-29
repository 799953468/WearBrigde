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
 * 系统设置页跳转与 Root 操作。
 * Root 相关方法都是阻塞调用，必须在后台线程执行。
 */
object SystemActions {
    private val targets = listOf(Pkg.MODULE, Pkg.PLUGIN)

    // ---------------------------------------------------------------- 检查

    fun pluginVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(Pkg.PLUGIN, 0).versionName ?: "?"
    }.getOrElse { if (it is PackageManager.NameNotFoundException) null else "?" }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** 插件是否有勿扰权限（Root 读取系统设置）。 */
    fun pluginHasDndAccess(): Boolean =
        RootShell.exec("settings get secure enabled_notification_policy_access_packages")
            .let { it.ok && it.text.split(':').any { p -> p.trim() == Pkg.PLUGIN } }

    /** 插件是否在 Doze 白名单（Root）。 */
    fun pluginInDozeWhitelist(): Boolean =
        RootShell.exec("dumpsys deviceidle whitelist")
            .let { it.ok && it.text.lines().any { line -> line.split(',').getOrNull(1) == Pkg.PLUGIN } }

    // ---------------------------------------------------------------- Root 操作

    /** 给本应用和插件授予勿扰权限。 */
    fun grantDndAccess(): RootShell.Output =
        RootShell.exec(*targets.map { "cmd notification allow_dnd $it" }.toTypedArray())

    /** Doze 白名单 + 活跃待机分组 + 允许后台运行，防止 HyperOS/MIUI 墓碑冻结。 */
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
     * 结束手表插件进程，让 Hook 在下次启动时重新安装（「手机勿扰 → 手表」开关变化后需要）。
     * 之后再打开一次 Galaxy Wearable（[openWearable]）即可把插件拉起来。
     */
    fun stopPlugin(): RootShell.Output = RootShell.exec("am force-stop ${Pkg.PLUGIN}")

    /**
     * 打开手表固件更新页。该 Activity 在插件里 exported=false，普通 App 无法启动，
     * 用 Root 的 am 命令打开，并补发插件内部的更新检查广播。
     */
    fun openWatchSoftwareUpdate(): RootShell.Output {
        val base = "com.samsung.android.companionapps.softwareupdate"
        return RootShell.exec(
            "am broadcast -a $base.internal.SOFTWARE_UPDATE -n ${Pkg.PLUGIN}/$base.internalintent.InternalEventReceiver",
            "am start -n ${Pkg.PLUGIN}/$base.ui.activity.checkingforupdate.CheckingForUpdateActivity",
        )
    }

    /** 打开 LSPosed 管理器（Zygisk 版没有桌面图标，官方提供的入口）。 */
    fun openLsposedManager(): RootShell.Output = RootShell.exec(
        "am start -c org.lsposed.manager.LAUNCH_MANAGER -a android.intent.action.MAIN " +
            "com.android.shell/.BugreportWarningActivity"
    )

    // ---------------------------------------------------------------- 设置页跳转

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

    /** MIUI/HyperOS「省电策略」页，可直接选「无限制」；非小米系统退回应用详情。 */
    fun openBatteryConfig(context: Context, packageName: String, label: String) = context.launch(
        Intent().setComponent(
            ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity")
        ).putExtra("package_name", packageName).putExtra("package_label", label)
    ) || openAppDetails(context, packageName)

    /** MIUI/HyperOS「自启动管理」。 */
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
