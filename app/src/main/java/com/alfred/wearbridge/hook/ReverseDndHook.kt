package com.alfred.wearbridge.hook

import android.content.Context
import android.provider.Settings
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.StatusKind
import java.lang.reflect.Method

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

    /** Return true when the switch is on; keep Samsung's original logic when off. */
    private fun forceTrueWhenEnabled(method: Method) {
        HookRuntime.hook(method).intercept { chain ->
            val result = chain.proceed()
            if (enabled) true else result
        }
    }

    fun install(target: HookTarget, context: Context) {
        if (target.packageName != Pkg.PLUGIN) return
        val cl = target.classLoader

        val utils = Reflect.loadClass(UTILS_CLASS, cl)
        Reflect.findMethods(utils, "isSupportSyncDoNotDisturb").forEach(::forceTrueWhenEnabled)
        val parser = Reflect.loadClass(PARSER_CLASS, cl)
        Reflect.findMethods(parser, "getSyncDoNotDisturbOn").forEach(::forceTrueWhenEnabled)

        val companion = Reflect.loadClass(COMPANION_CLASS, cl)

        for (method in Reflect.findMethods(companion, "registerDNDObserver")) {
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (enabled && self != null) {
                    registerZenObservers(self)
                    enableWatchSyncDnd(self, null)
                }
                result
            }
        }
        // Ensure the watch's "sync DND" is on after each watch connection
        for (method in Reflect.findMethods(companion, "onWatchConnected")) {
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (enabled && self != null) {
                    enableWatchSyncDnd(self, chain.args.getOrNull(0) as? String)
                }
                result
            }
        }
        for (method in Reflect.findMethods(companion, "_syncDoNotDisturb")) {
            HookRuntime.hook(method).intercept { chain ->
                val from = chain.args.getOrNull(1)?.toString()
                if (from != "GW") return@intercept chain.proceed()
                val now = System.currentTimeMillis()
                val suppressed =
                    DndController.isReverseSuppressed(context) || HookConfig.suppressUntil() > now
                if (suppressed) {
                    HookLog.i("_syncDoNotDisturb skipped: DND change came from WearBridge")
                    return@intercept null
                }
                val result = chain.proceed()
                HookLog.i("_syncDoNotDisturb nodeId=${chain.args.getOrNull(0)} from=$from")
                if (now - lastReportAt > REPORT_INTERVAL_MS) {
                    lastReportAt = now
                    Bridge.status(context, StatusKind.PHONE_TO_WATCH, "手机勿扰变化，已推送到手表")
                }
                result
            }
        }
        HookLog.i("reverse DND hooks installed")
    }

    private fun registerZenObservers(self: Any) = safely("register zen observers") {
        for (key in arrayOf("zen_mode_config_etag", "zen_mode")) {
            Reflect.callMethod(
                self, "registerPhoneSettingsContentObserver", Settings.Global.getUriFor(key), false
            )
        }
        HookLog.i("phone zen_mode observers registered")
    }

    /** Calls the plugin's putSyncDNDMode(deviceId, true) to turn on the watch-side sync switch. */
    private fun enableWatchSyncDnd(self: Any, deviceId: String?) = safely("enable watch sync DND") {
        val id = deviceId?.takeIf { it.isNotEmpty() } ?: run {
            val loader = self.javaClass.classLoader ?: return@safely
            val conn = Reflect.getStaticObjectField(
                Reflect.loadClass(CONNECTION_CLASS, loader), "INSTANCE"
            )
            Reflect.callMethod(conn!!, "getActivatedDeviceId") as? String
        }
        if (id.isNullOrEmpty()) {
            HookLog.i("no activated device, skip sync DND enable")
            return@safely
        }
        Reflect.callMethod(self, "putSyncDNDMode", id, true)
        HookLog.i("watch sync DND enabled for $id")
    }
}
