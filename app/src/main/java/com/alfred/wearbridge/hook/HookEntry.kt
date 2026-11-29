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

/** LSPosed 入口（assets/xposed_init）。 */
class HookEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            Pkg.MODULE -> hookSelf(lpparam)
            Pkg.PLUGIN, Pkg.SHM ->
                if (lpparam.isFirstApplication) afterAppCreate(lpparam) { installSamsung(lpparam, it) }
            // 下面两个需要覆盖宿主的所有进程，所以不限制 isFirstApplication
            Pkg.SHEALTH -> afterAppCreate(lpparam) { SHealthDumpHook.install(lpparam, it) }
            Pkg.MI_HEALTH -> afterAppCreate(lpparam) { MiHealthSinkHook.install(lpparam, it) }
        }
    }

    /** 让模块 App 知道自己已被 LSPosed 加载。 */
    private fun hookSelf(lpparam: XC_LoadPackage.LoadPackageParam) = safely("hook self") {
        val cls = XposedHelpers.findClass(ModuleStatus::class.java.name, lpparam.classLoader)
        XposedHelpers.findAndHookMethod(cls, "isActive", XC_MethodReplacement.returnConstant(true))
        XposedHelpers.findAndHookMethod(
            cls, "apiVersion", XC_MethodReplacement.returnConstant(XposedBridge.getXposedVersion())
        )
    }

    /** 等宿主 Application 创建完成、拿到 Context 再安装 Hook（只执行一次）。 */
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
            safely("SHM") { ShmRegionHook.install(lpparam) }
            return
        }
        safely("sleep signal") { SleepSignalHook.install(lpparam, app) }
        // 反向同步只依赖插件主进程里的 SettingsCompanion
        if (lpparam.processName == lpparam.packageName) {
            safely("reverse DND") { ReverseDndHook.install(lpparam, app) }
            safely("vendor") { WatchStatusVendorHook.install(lpparam) }
        }
    }
}
