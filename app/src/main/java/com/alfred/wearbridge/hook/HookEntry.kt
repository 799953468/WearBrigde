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
import com.alfred.wearbridge.hook.clock.DeskClockTimerHook
import com.alfred.wearbridge.hook.clock.WatchCalendarHook
import com.alfred.wearbridge.hook.clock.WatchTimerHook
import com.alfred.wearbridge.hook.clock.WatchWorldClockHook
import com.alfred.wearbridge.hook.dnd.ReverseDndHook
import com.alfred.wearbridge.hook.dnd.SleepSignalHook
import com.alfred.wearbridge.hook.health.MiHealthSinkHook
import com.alfred.wearbridge.hook.health.SHealthDumpHook
import com.alfred.wearbridge.hook.recorder.WatchVoiceRecorderHook
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import com.alfred.wearbridge.hook.telemetry.WatchTelemetryHook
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

        val pkg = param.packageName
        // Collision pre-guard (#9 P1-1): AOSP / LineageOS / Honor ship `com.android.deskclock`
        // without Xiaomi's AdditionProvider. Bail out before HookOrchestrator.onPackageReady and
        // afterAppCreate to guarantee zero hook installation and zero CACHE_MISS loops.
        if (pkg == PackageNames.DESKCLOCK &&
            !HookCapabilities.isAdaptedXiaomiDeskClock(param.classLoader)
        ) {
            HookLog.i(
                "non-Xiaomi DeskClock detected in ${HookRuntime.processName} " +
                    "(AdditionProvider absent), skipping all hooks",
            )
            return
        }

        val fastKey = computeFastKey(param)
        val target = HookTarget(
            packageName = pkg,
            processName = HookRuntime.processName,
            classLoader = param.classLoader,
            applicationInfo = param.applicationInfo,
            fastKey = fastKey,
            isFirstPackage = param.isFirstPackage,
        )
        // Dispatch migrated declarative hook units (SupportApiGuard, WatchCameraController,
        // SHealthRegion, ShmRegion, SamsungPayGear).
        safely("hook orchestrator $pkg") {
            HookOrchestrator.shared.onPackageReady(target)
        }

        // Legacy non-migrated hook modules (to be migrated in Phases 3-4).
        when {
            PackageNames.isWatchPlugin(pkg) -> {
                if (param.isFirstPackage) {
                    safely("watch alarm early") { WatchAlarmHook.installEarly(target) }
                    safely("watch wifi sync early") { WatchWifiSyncHook.installEarly(target) }
                    safely("watch timer early") { WatchTimerHook.installEarly(target) }
                    safely("watch world clock") { WatchWorldClockHook.install(target) }
                    safely("watch calendar") { WatchCalendarHook.install(target) }
                    safely("watch voice recorder") { WatchVoiceRecorderHook.install(target) }
                    afterAppCreate(target) { app -> installPluginLegacy(target, app) }
                }
            }
            pkg == PackageNames.DESKCLOCK -> {
                safely("DeskClock alarm early") { DeskClockAlarmHook.installEarly(target) }
                safely("DeskClock timer early") { DeskClockTimerHook.installEarly(target) }
                afterAppCreate(target) { app ->
                    DeskClockAlarmHook.install(target, app)
                    DeskClockTimerHook.install(target, app)
                }
            }
            pkg == PackageNames.SHEALTH -> {
                safely("SHealth dump early") { SHealthDumpHook.installEarly(target) }
                afterAppCreate(target) { app -> installSHealthLegacy(target, app) }
            }
            pkg == PackageNames.MI_HEALTH -> {
                safely("Mi Health sink early") { MiHealthSinkHook.installEarly(target) }
                afterAppCreate(target) { app -> MiHealthSinkHook.install(target, app) }
            }
            PackageNames.isBluetoothPackage(pkg) -> {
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

    private fun installPluginLegacy(target: HookTarget, app: Application) {
        val config = HookConfig.current()
        HookLog.i("config: $config")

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

    private fun installSHealthLegacy(target: HookTarget, app: Application) {
        // SHealthRegionHook runs via HookOrchestrator; always install SHealthDumpHook (:remote)
        // so toggling miHealthSync or healthAutoSync takes effect live without force-stopping.
        safely("SHealth dump") { SHealthDumpHook.install(target, app) }
    }
}
