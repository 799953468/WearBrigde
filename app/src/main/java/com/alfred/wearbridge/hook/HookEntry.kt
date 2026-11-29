package com.alfred.wearbridge.hook

import android.app.Application
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.extra.MiHealthSinkHook
import com.alfred.wearbridge.extra.SHealthDumpHook
import com.alfred.wearbridge.extra.ShmRegionHook
import com.alfred.wearbridge.extra.WatchStatusVendorHook
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.atomic.AtomicBoolean

/** LSPosed entry point (assets/xposed_init). */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            Pkg.MODULE -> hookSelf(lpparam)
            Pkg.PLUGIN, Pkg.SHM ->
                if (lpparam.isFirstApplication) afterAppCreate(lpparam) { installSamsung(lpparam, it) }
            // The next two must cover every host process, so do not restrict to isFirstApplication
            Pkg.SHEALTH ->
                if (HookConfig.current().miHealthSync) {
                    afterAppCreate(lpparam) { SHealthDumpHook.install(lpparam, it) }
                }
            Pkg.MI_HEALTH ->
                if (HookConfig.current().miHealthSync) {
                    afterAppCreate(lpparam) { MiHealthSinkHook.install(lpparam, it) }
                }
        }
    }

    /** Lets the module app know it has been loaded by LSPosed. */
    private fun hookSelf(lpparam: XC_LoadPackage.LoadPackageParam) = safely("hook self") {
        val cls = XposedHelpers.findClass(ModuleStatus::class.java.name, lpparam.classLoader)
        XposedHelpers.findAndHookMethod(cls, "isActive", XC_MethodReplacement.returnConstant(true))
        XposedHelpers.findAndHookMethod(
            cls, "apiVersion", XC_MethodReplacement.returnConstant(XposedBridge.getXposedVersion())
        )
    }

    /** Waits until the host Application is created and Context is available, then installs hooks (once). */
    private fun afterAppCreate(
        lpparam: XC_LoadPackage.LoadPackageParam,
        install: (Application) -> Unit,
    ) {
        val done = AtomicBoolean(false)
        XposedHelpers.findAndHookMethod(
            Application::class.java, "onCreate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!done.compareAndSet(false, true)) return
                    val app = param.thisObject as Application
                    HookLog.i("loaded in ${lpparam.processName}")
                    safely("install ${lpparam.packageName}") { install(app) }
                }
            }
        )
    }

    private fun installSamsung(lpparam: XC_LoadPackage.LoadPackageParam, app: Application) {
        if (lpparam.packageName == Pkg.SHM) {
            if (HookConfig.current().shmRegionUnlock) {
                safely("SHM") { ShmRegionHook.install(lpparam) }
            }
            return
        }
        safely("sleep signal") { SleepSignalHook.install(lpparam, app) }
        // Reverse sync only relies on SettingsCompanion in the plugin's main process
        if (lpparam.processName == lpparam.packageName) {
            safely("reverse DND") { ReverseDndHook.install(lpparam, app) }
            if (HookConfig.current().watchVendorSpoof) {
                safely("vendor") { WatchStatusVendorHook.install(lpparam) }
            }
        }
    }
}
