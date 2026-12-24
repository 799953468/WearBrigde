package com.alfred.wearbridge.data.platform

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily

/**
 * ROM-specific power, battery-saver, autostart settings, and extra keep-alive AppOps strategy.
 *
 * Isolates Xiaomi MIUI/HyperOS private AppOps (`10008` / `10021`) and vendor power settings pages
 * so non-Xiaomi ROMs never receive mismatched private AppOp codes or dead Xiaomi settings intents.
 */
sealed class RomPowerAdapter {
    /** Extra vendor AppOps appended to Root keep-alive scripts (empty outside MIUI/HyperOS). */
    abstract val extraKeepAliveAppOps: List<String>

    /** Whether this ROM exposes a dedicated vendor autostart management UI. */
    abstract val hasAutostartPage: Boolean

    /** Candidate per-app battery/background Activity components tried before App Details. */
    internal open val perAppBatteryComponents: List<Pair<String, String>> = emptyList()

    /** Candidate ROM-wide battery overview Activity components used as last-resort fallback. */
    internal open val globalBatteryComponents: List<Pair<String, String>> = emptyList()

    /** Candidate vendor autostart Activity components tried before Doze optimization settings. */
    internal open val autostartComponents: List<Pair<String, String>> = emptyList()

    abstract fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean

    abstract fun openAutostart(context: Context): Boolean

    protected fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Throwable) {
        false
    }

    protected fun openAppDetails(context: Context, packageName: String): Boolean = launch(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
    )

    protected fun openBatteryOptimizationList(context: Context): Boolean = launch(
        context,
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    )

    private object XiaomiPowerAdapter : RomPowerAdapter() {
        override val extraKeepAliveAppOps: List<String> = MIUI_EXTRA_APPOPS
        override val hasAutostartPage: Boolean = true

        override val perAppBatteryComponents: List<Pair<String, String>> = listOf(
            "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
        )

        override val autostartComponents: List<Pair<String, String>> = listOf(
            "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
        )

        override fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean =
            perAppBatteryComponents.any { (pkg, cls) ->
                launch(
                    context,
                    Intent().setComponent(ComponentName(pkg, cls))
                        .putExtra("package_name", packageName)
                        .putExtra("package_label", label),
                )
            } || openAppDetails(context, packageName)

        override fun openAutostart(context: Context): Boolean =
            autostartComponents.any { (pkg, cls) ->
                launch(context, Intent().setComponent(ComponentName(pkg, cls)))
            } || openBatteryOptimizationList(context)
    }

    private object ColorOsPowerAdapter : RomPowerAdapter() {
        override val extraKeepAliveAppOps: List<String> = emptyList()
        override val hasAutostartPage: Boolean = true

        override val perAppBatteryComponents: List<Pair<String, String>> = listOf(
            "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerControlActivity",
            "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerControlActivity",
        )

        override val globalBatteryComponents: List<Pair<String, String>> = listOf(
            "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity",
            "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
        )

        override val autostartComponents: List<Pair<String, String>> = listOf(
            "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
            "com.oplus.safe" to "com.oplus.safe.permission.startup.StartupAppListActivity",
            "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        )

        override fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean =
            perAppBatteryComponents.any { (pkg, cls) ->
                launch(
                    context,
                    Intent().setComponent(ComponentName(pkg, cls))
                        .putExtra("packageName", packageName)
                        .putExtra("package_name", packageName)
                        .putExtra("title", label),
                )
            } || openAppDetails(context, packageName) || globalBatteryComponents.any { (pkg, cls) ->
                launch(context, Intent().setComponent(ComponentName(pkg, cls)))
            }

        override fun openAutostart(context: Context): Boolean =
            autostartComponents.any { (pkg, cls) ->
                launch(context, Intent().setComponent(ComponentName(pkg, cls)))
            } || openBatteryOptimizationList(context)
    }

    private object OriginOsPowerAdapter : RomPowerAdapter() {
        override val extraKeepAliveAppOps: List<String> = emptyList()
        override val hasAutostartPage: Boolean = true

        override val autostartComponents: List<Pair<String, String>> = listOf(
            "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
        )

        override fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean =
            openAppDetails(context, packageName)

        override fun openAutostart(context: Context): Boolean =
            autostartComponents.any { (pkg, cls) ->
                launch(context, Intent().setComponent(ComponentName(pkg, cls)))
            } || openBatteryOptimizationList(context)
    }

    private object FlymePowerAdapter : RomPowerAdapter() {
        override val extraKeepAliveAppOps: List<String> = emptyList()
        override val hasAutostartPage: Boolean = true

        override val autostartComponents: List<Pair<String, String>> = listOf(
            "com.meizu.safe" to "com.meizu.safe.permission.SmartBGActivity",
        )

        override fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean =
            openAppDetails(context, packageName)

        override fun openAutostart(context: Context): Boolean =
            autostartComponents.any { (pkg, cls) ->
                launch(context, Intent().setComponent(ComponentName(pkg, cls)))
            } || openBatteryOptimizationList(context)
    }

    private object StandardAospPowerAdapter : RomPowerAdapter() {
        override val extraKeepAliveAppOps: List<String> = emptyList()
        override val hasAutostartPage: Boolean = false

        override fun openBatteryConfig(context: Context, packageName: String, label: String): Boolean =
            openAppDetails(context, packageName)

        override fun openAutostart(context: Context): Boolean =
            openBatteryOptimizationList(context)
    }

    companion object {
        /** MIUI / HyperOS private AppOps: 10008 = OP_AUTO_START, 10021 = OP_BACKGROUND_START_ACTIVITY. */
        val MIUI_EXTRA_APPOPS: List<String> = listOf("10008", "10021")

        fun forProfile(profile: DeviceProfile): RomPowerAdapter = forFamily(profile.romFamily)

        fun forFamily(family: RomFamily): RomPowerAdapter = when (family) {
            RomFamily.HYPER_OS, RomFamily.MIUI -> XiaomiPowerAdapter
            RomFamily.COLOR_OS -> ColorOsPowerAdapter
            RomFamily.ORIGIN_OS -> OriginOsPowerAdapter
            RomFamily.FLYME -> FlymePowerAdapter
            RomFamily.PIXEL_AOSP, RomFamily.OTHER_AOSP -> StandardAospPowerAdapter
        }
    }
}
