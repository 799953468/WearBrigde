package com.alfred.wearbridge.hook

import android.app.Application
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.extra.MiHealthSinkHook
import com.alfred.wearbridge.extra.SHealthDumpHook
import com.alfred.wearbridge.extra.SHealthRegionHook
import com.alfred.wearbridge.extra.ShmRegionHook
import com.alfred.wearbridge.extra.WatchStatusVendorHook
import com.alfred.wearbridge.extra.WearableUnlockHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean

/** libxposed entry point (META-INF/xposed/java_init.list). */
class HookEntry : XposedModule() {

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        HookRuntime.attach(this, param.processName)
        HookLog.i("module loaded in ${param.processName}")
    }

    override fun onPackageReady(param: PackageReadyParam) {
        val target = HookTarget(param.packageName, HookRuntime.processName, param.classLoader)
        when (param.packageName) {
            Pkg.MODULE -> hookSelf(target)
            Pkg.PLUGIN, Pkg.SHM ->
                if (param.isFirstPackage) afterAppCreate(target) { installSamsung(target, it) }
            // The next two must cover every host process, so do not restrict to isFirstPackage
            Pkg.SPAY_GEAR ->
                afterAppCreate(target) {
                    val config = HookConfig.current()
                    if (config.wearableDeviceUnlock) {
                        safely("pay gear device") { WearableUnlockHook.installPayGear(target) }
                    }
                    if (config.spayUpdateCheckDisabled) {
                        safely("pay gear update") {
                            WearableUnlockHook.installPayGearUpdateCheck(target)
                        }
                    }
                    if (config.spaySkipAccountCheck) {
                        safely("pay gear account") {
                            WearableUnlockHook.installPayGearAccountSkip(target)
                        }
                    }
                }
            Pkg.SHEALTH ->
                afterAppCreate(target) { app ->
                    val config = HookConfig.current()
                    if (config.miHealthSync) {
                        safely("SHealth dump") { SHealthDumpHook.install(target, app) }
                    }
                    if (config.shealthRegionUnlock) {
                        safely("SHealth region") { SHealthRegionHook.install(target) }
                    }
                }
            Pkg.MI_HEALTH ->
                if (HookConfig.current().miHealthSync) {
                    afterAppCreate(target) { MiHealthSinkHook.install(target, it) }
                }
        }
    }

    /** Lets the module app know it has been loaded by the framework. */
    private fun hookSelf(target: HookTarget) = safely("hook self") {
        val cls = Reflect.loadClass(ModuleStatus::class.java.name, target.classLoader)
        HookRuntime.hook(Reflect.findMethodExact(cls, "isActive")).intercept { true }
        HookRuntime.hook(Reflect.findMethodExact(cls, "apiVersion")).intercept { getApiVersion() }
    }

    /** Waits until the host Application is created and Context is available, then installs hooks (once). */
    private fun afterAppCreate(target: HookTarget, install: (Application) -> Unit) {
        val done = AtomicBoolean(false)
        val onCreate = Application::class.java.getDeclaredMethod("onCreate")
        HookRuntime.hook(onCreate).intercept { chain ->
            val result = chain.proceed()
            if (done.compareAndSet(false, true)) {
                (chain.thisObject as? Application)?.let { app ->
                    HookLog.i("loaded in ${target.processName}")
                    safely("install ${target.packageName}") { install(app) }
                }
            }
            result
        }
    }

    private fun installSamsung(target: HookTarget, app: Application) {
        val config = HookConfig.current()
        HookLog.i("config: $config")
        if (target.packageName == Pkg.SHM) {
            if (config.shmRegionUnlock) {
                safely("SHM") { ShmRegionHook.install(target) }
            }
            return
        }
        safely("sleep signal") { SleepSignalHook.install(target, app) }
        if (config.wearableDeviceUnlock) {
            safely("wearable device") { WearableUnlockHook.installDevice(target) }
        }
        if (config.wearableRegionUnlock) {
            safely("wearable region") { WearableUnlockHook.installRegion(target) }
        }
        // Reverse sync only relies on SettingsCompanion in the plugin's main process
        if (target.processName == target.packageName) {
            safely("reverse DND") { ReverseDndHook.install(target, app) }
            if (config.watchVendorSpoof) {
                safely("vendor") { WatchStatusVendorHook.install(target) }
            }
        }
    }
}
