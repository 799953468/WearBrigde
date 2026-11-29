package com.alfred.wearbridge.hook

import android.content.Context
import android.provider.Settings
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.StatusKind
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * 手机 → 手表：反向同步勿扰。
 *
 * 三星原生 `SettingsCompanion.registerDNDObserver()` 只在三星设备上注册 zen_mode 观察者。
 * 这里在「手机勿扰 → 手表」开关打开时：
 *  1. 放开 isSupportSyncDoNotDisturb 的设备判断；
 *  2. 非三星设备也注册 zen_mode 观察者，并把手表端「同步勿扰」写开；
 *  3. 让推送逻辑认为「同步勿扰」开关是开的。
 * 观察者注册发生在插件启动时，所以开关从关到开需要重启插件；从开到关立即生效（第 3 步不再放行）。
 */
internal object ReverseDndHook {
    private const val COMPANION_CLASS =
        "com.samsung.android.companionservice.service.SettingsCompanion"
    private const val UTILS_CLASS =
        "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val PARSER_CLASS =
        "com.samsung.android.companionservice.settings.SettingsDataItemParser"
    private const val CONNECTION_CLASS =
        "com.samsung.android.companionservice.linker.ConnectionCompanionLinker"

    private val enabled get() = HookConfig.current().phoneDndToWatch

    /** 一次勿扰变化可能触发多次推送，事件上报做节流。 */
    private const val REPORT_INTERVAL_MS = 5_000L
    @Volatile private var lastReportAt = 0L

    /** 开关打开时把返回值改成 true，关闭时保持三星原逻辑。 */
    private val forceTrueWhenEnabled = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            if (enabled) param.result = true
        }
    }

    fun install(lpparam: XC_LoadPackage.LoadPackageParam, context: Context) {
        if (lpparam.packageName != Pkg.PLUGIN) return
        val cl = lpparam.classLoader

        XposedBridge.hookAllMethods(
            XposedHelpers.findClass(UTILS_CLASS, cl), "isSupportSyncDoNotDisturb", forceTrueWhenEnabled
        )
        XposedBridge.hookAllMethods(
            XposedHelpers.findClass(PARSER_CLASS, cl), "getSyncDoNotDisturbOn", forceTrueWhenEnabled
        )

        val companion = XposedHelpers.findClass(COMPANION_CLASS, cl)
        XposedBridge.hookAllMethods(companion, "registerDNDObserver", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val self = param.thisObject ?: return
                if (!enabled) return
                registerZenObservers(self)
                enableWatchSyncDnd(self, null)
            }
        })
        // 每次手表连接后确保手表端「同步勿扰」是开的
        XposedBridge.hookAllMethods(companion, "onWatchConnected", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val self = param.thisObject ?: return
                if (!enabled) return
                enableWatchSyncDnd(self, param.args.getOrNull(0) as? String)
            }
        })
        XposedBridge.hookAllMethods(companion, "_syncDoNotDisturb", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                HookLog.i("_syncDoNotDisturb nodeId=${param.args.getOrNull(0)} from=${param.args.getOrNull(1)}")
                val now = System.currentTimeMillis()
                if (now - lastReportAt > REPORT_INTERVAL_MS) {
                    lastReportAt = now
                    Bridge.status(context, StatusKind.PHONE_TO_WATCH, "手机勿扰变化，已推送到手表")
                }
            }
        })
        HookLog.i("reverse DND hooks installed")
    }

    private fun registerZenObservers(self: Any) = safely("register zen observers") {
        for (key in arrayOf("zen_mode_config_etag", "zen_mode")) {
            XposedHelpers.callMethod(
                self, "registerPhoneSettingsContentObserver", Settings.Global.getUriFor(key), false
            )
        }
        HookLog.i("phone zen_mode observers registered")
    }

    /** 调用插件自己的 putSyncDNDMode(deviceId, true)，把手表端同步开关写开。 */
    private fun enableWatchSyncDnd(self: Any, deviceId: String?) = safely("enable watch sync DND") {
        val id = deviceId?.takeIf { it.isNotEmpty() } ?: run {
            val conn = XposedHelpers.getStaticObjectField(
                XposedHelpers.findClass(CONNECTION_CLASS, self.javaClass.classLoader), "INSTANCE"
            )
            XposedHelpers.callMethod(conn, "getActivatedDeviceId") as? String
        }
        if (id.isNullOrEmpty()) {
            HookLog.i("no activated device, skip sync DND enable")
            return@safely
        }
        XposedHelpers.callMethod(self, "putSyncDNDMode", id, true)
        HookLog.i("watch sync DND enabled for $id")
    }
}
