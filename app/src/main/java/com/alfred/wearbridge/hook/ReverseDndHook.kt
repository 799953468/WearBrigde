package com.alfred.wearbridge.hook

import android.content.Context
import android.provider.Settings
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.StatusKind
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/**
 * Phone → watch: reverse DND sync.
 *
 * Samsung's native `SettingsCompanion.registerDNDObserver()` only registers the zen_mode observer on Samsung devices.
 * When the "phone DND → watch" switch is on, this hook:
 *  1. relaxes the device check in isSupportSyncDoNotDisturb;
 *  2. registers the zen_mode observer on non-Samsung devices too, and turns on the watch's "sync DND";
 *  3. makes the push logic treat the "sync DND" switch as on.
 * The observer is registered at plugin startup, so turning the switch on requires a plugin restart; turning it off is immediate (step 3 no longer allows it).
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

    private val enabled get() = HookConfig.current().let { it.syncEnabled && it.phoneDndToWatch }

    /** One DND change may trigger several pushes; throttle event reporting. */
    private const val REPORT_INTERVAL_MS = 5_000L
    @Volatile private var lastReportAt = 0L

    private val suppressedCall = ThreadLocal<Boolean>()

    /** Return true when the switch is on; keep Samsung's original logic when off. */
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
        // Ensure the watch's "sync DND" is on after each watch connection
        XposedBridge.hookAllMethods(companion, "onWatchConnected", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val self = param.thisObject ?: return
                if (!enabled) return
                enableWatchSyncDnd(self, param.args.getOrNull(0) as? String)
            }
        })
        XposedBridge.hookAllMethods(companion, "_syncDoNotDisturb", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (param.args.getOrNull(1)?.toString() != "GW") {
                    suppressedCall.set(false)
                    return
                }
                val now = System.currentTimeMillis()
                val suppressed = DndController.isReverseSuppressed(context) || HookConfig.suppressUntil() > now
                suppressedCall.set(suppressed)
                if (suppressed) {
                    HookLog.i("_syncDoNotDisturb skipped: DND change came from WearBridge")
                    param.result = null
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (suppressedCall.get() == true) {
                    suppressedCall.remove()
                    return
                }
                suppressedCall.remove()
                val from = param.args.getOrNull(1)?.toString()
                HookLog.i("_syncDoNotDisturb nodeId=${param.args.getOrNull(0)} from=$from")
                if (from != "GW") return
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

    /** Calls the plugin's putSyncDNDMode(deviceId, true) to turn on the watch-side sync switch. */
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
