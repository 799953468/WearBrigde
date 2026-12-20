package com.alfred.wearbridge.hook

import android.app.Application
import android.os.Build
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.compat.ApkFingerprintCalculator
import com.alfred.wearbridge.core.compat.CompatIndexKeys
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.compat.HookOrchestrator
import com.alfred.wearbridge.hook.alarm.DeskClockAlarmHook
import com.alfred.wearbridge.hook.alarm.WatchAlarmHook
import com.alfred.wearbridge.hook.apk.WatchApkInstallHook
import com.alfred.wearbridge.hook.bluetooth.BluetoothBatteryHook
import com.alfred.wearbridge.hook.camera.WatchCameraControllerHook
import com.alfred.wearbridge.hook.clock.DeskClockTimerHook
import com.alfred.wearbridge.hook.clock.WatchCalendarHook
import com.alfred.wearbridge.hook.clock.WatchTimerHook
import com.alfred.wearbridge.hook.clock.WatchWorldClockHook
import com.alfred.wearbridge.hook.dnd.ReverseDndHook
import com.alfred.wearbridge.hook.dnd.SleepSignalHook
import com.alfred.wearbridge.hook.health.MiHealthSinkHook
import com.alfred.wearbridge.hook.health.SHealthDumpHook
import com.alfred.wearbridge.hook.recorder.WatchVoiceRecorderHook
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import com.alfred.wearbridge.hook.telemetry.WatchTelemetryHook
import com.alfred.wearbridge.hook.unlock.SHealthRegionHook
import com.alfred.wearbridge.hook.unlock.SamsungPayGearHook
import com.alfred.wearbridge.hook.unlock.ShmRegionHook
import com.alfred.wearbridge.hook.unlock.WatchVendorSpoofHook
import com.alfred.wearbridge.hook.unlock.WearableDeviceHook
import com.alfred.wearbridge.hook.unlock.WearableRegionHook
import com.alfred.wearbridge.hook.wifi.WatchWifiSyncHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean

/**
 * libxposed API 102 entry point declared in `META-INF/xposed/java_init.list`.
 * Must keep the exact class name `com.alfred.wearbridge.hook.HookEntry`.
 */
class HookEntry : XposedModule() {

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        HookRuntime.attach(this, param.processName)
        HookLog.i("module loaded in ${param.processName}")
    }

    override fun onPackageReady(param: PackageReadyParam) {
        // Explicit self-hook bypass: ModuleStatus must NEVER depend on compat scan state.
        if (param.packageName == PackageNames.MODULE) {
            hookSelf(
                HookTarget(
                    packageName = param.packageName,
                    processName = HookRuntime.processName,
                    classLoader = param.classLoader,
                    applicationInfo = param.applicationInfo,
                    isFirstPackage = param.isFirstPackage,
                ),
            )
            return
        }

        val fastKey = computeFastKey(param)
        val target = HookTarget(
            packageName = param.packageName,
            processName = HookRuntime.processName,
            classLoader = param.classLoader,
            applicationInfo = param.applicationInfo,
            fastKey = fastKey,
            isFirstPackage = param.isFirstPackage,
        )

        // Dispatch migrated declarative hook units (no-op in Phase 1 while catalog is empty).
        safely("hook orchestrator ${param.packageName}") {
            HookOrchestrator.shared.onPackageReady(target)
        }

        when (param.packageName) {
            PackageNames.PLUGIN,
            PackageNames.PLUGIN_WATCH7,
            PackageNames.WATER_PLUGIN,
            PackageNames.SHM,
            -> {
                if (param.isFirstPackage) {
                    if (PackageNames.isWatchPlugin(param.packageName)) {
                        safely("watch alarm early") { WatchAlarmHook.installEarly(target) }
                        safely("watch wifi sync early") { WatchWifiSyncHook.installEarly(target) }
                        safely("watch timer early") { WatchTimerHook.installEarly(target) }
                        safely("watch world clock") { WatchWorldClockHook.install(target) }
                        safely("watch calendar") { WatchCalendarHook.install(target) }
                        safely("watch voice recorder") { WatchVoiceRecorderHook.install(target) }
                        safely("watch camera controller") { WatchCameraControllerHook.install(target) }
                    }
                    afterAppCreate(target) { app -> installPluginOrShm(target, app) }
                }
            }
            PackageNames.DESKCLOCK -> {
                safely("DeskClock alarm early") { DeskClockAlarmHook.installEarly(target) }
                safely("DeskClock timer early") { DeskClockTimerHook.installEarly(target) }
                afterAppCreate(target) { app ->
                    DeskClockAlarmHook.install(target, app)
                    DeskClockTimerHook.install(target, app)
                }
            }
            // Must cover every host process, so do not gate on isFirstPackage.
            PackageNames.SPAY_GEAR -> afterAppCreate(target) { installPayGear(target) }
            PackageNames.SHEALTH -> {
                safely("SHealth dump early") { SHealthDumpHook.installEarly(target) }
                afterAppCreate(target) { app -> installSHealth(target, app) }
            }
            PackageNames.MI_HEALTH -> {
                safely("Mi Health sink early") { MiHealthSinkHook.installEarly(target) }
                afterAppCreate(target) { app -> MiHealthSinkHook.install(target, app) }
            }
            PackageNames.BLUETOOTH -> {
                safely("Bluetooth battery early") { BluetoothBatteryHook.installEarly(target) }
                afterAppCreate(target) { app -> BluetoothBatteryHook.install(target, app) }
            }
        }
    }

    private fun computeFastKey(param: PackageReadyParam): String = runOrNull {
        val appInfo = param.applicationInfo
        val sourceDir = appInfo.sourceDir ?: return@runOrNull ""
        ApkFingerprintCalculator.computeFastKeyFromPaths(
            packageName = param.packageName,
            sourceDir = sourceDir,
            splitSourceDirs = appInfo.splitSourceDirs?.toList(),
            moduleVersionCode = BuildConfig.VERSION_CODE,
            scanSchemaVersion = CompatIndexKeys.SCHEMA_VERSION,
            specRevision = WearBridgeHookCatalog.specRevision,
            androidSdkInt = Build.VERSION.SDK_INT,
        )
    }.orEmpty()

    /** Self-hooks ModuleStatus when the companion app itself is ticked in LSPosed scope. */
    private fun hookSelf(target: HookTarget) = safely("hook self") {
        val cls = Reflect.loadClass(ModuleStatus::class.java.name, target.classLoader)
        HookRuntime.hook(Reflect.findMethodExact(cls, "isActive")).intercept { true }
        HookRuntime.hook(Reflect.findMethodExact(cls, "apiVersion")).intercept { getApiVersion() }
    }

    /** Waits until the host Application is created and Context is valid, then installs hooks once. */
    private fun afterAppCreate(target: HookTarget, install: (Application) -> Unit) {
        val done = AtomicBoolean(false)
        val onCreate = Application::class.java.getDeclaredMethod("onCreate")
        HookRuntime.hook(onCreate).intercept { chain ->
            val result = chain.proceed()
            if (done.compareAndSet(false, true)) {
                (chain.thisObject as? Application)?.let { app ->
                    HookLog.i("loaded in ${target.processName}")
                    HookOrchestrator.shared.attachContext(app)
                    safely("install ${target.packageName}") { install(app) }
                }
            }
            result
        }
    }

    private fun installPluginOrShm(target: HookTarget, app: Application) {
        val config = HookConfig.current()
        HookLog.i("config: $config")

        if (target.packageName == PackageNames.SHM) {
            if (config.shmRegionUnlock) {
                safely("SHM") { ShmRegionHook.install(target) }
            }
            return
        }

        safely("sleep signal") { SleepSignalHook.install(target, app) }
        safely("watch telemetry") { WatchTelemetryHook.install(target, app) }
        if (config.wearableDeviceUnlock) {
            safely("wearable device") { WearableDeviceHook.install(target) }
        }
        if (config.wearableRegionUnlock) {
            safely("wearable region") { WearableRegionHook.install(target) }
        }
        // Reverse sync, watch alarm/wifi bridges, and vendor spoof only run inside the plugin's main process.
        if (target.processName == target.packageName) {
            safely("reverse DND") { ReverseDndHook.install(target, app) }
            safely("watch alarm") { WatchAlarmHook.install(target, app) }
            safely("watch timer") { WatchTimerHook.install(target, app) }
            safely("watch wifi sync") { WatchWifiSyncHook.install(target, app) }
            safely("watch apk install") { WatchApkInstallHook.install(target, app) }
            if (config.watchVendorSpoof) {
                safely("vendor") { WatchVendorSpoofHook.install(target) }
            }
        }
    }

    private fun installPayGear(target: HookTarget) {
        val config = HookConfig.current()
        if (config.wearableDeviceUnlock) {
            safely("pay gear device") { SamsungPayGearHook.installDeviceUnlock(target) }
        }
        if (config.spayUpdateCheckDisabled) {
            safely("pay gear update") { SamsungPayGearHook.installUpdateCheckBypass(target) }
        }
        if (config.spaySkipAccountCheck) {
            safely("pay gear account") { SamsungPayGearHook.installAccountSkip(target) }
        }
    }

    private fun installSHealth(target: HookTarget, app: Application) {
        val config = HookConfig.current()
        if (config.shealthRegionUnlock) {
            safely("SHealth region") { SHealthRegionHook.install(target) }
        }
        // Always install SHealthDumpHook (scopes itself to :remote) so toggling miHealthSync or
        // healthAutoSync takes effect live without force-stopping Samsung Health.
        safely("SHealth dump") { SHealthDumpHook.install(target, app) }
    }
}
