package com.alfred.wearbridge.hook.dnd

import android.content.Context
import android.provider.Settings
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.dnd.DndController
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.safely

/**
 * Phone -> watch reverse DND sync.
 *
 * Samsung's native `SettingsCompanion.registerDNDObserver()` only registers the `zen_mode`
 * observer on Samsung phones. When enabled, this hook relaxes the device check, registers the
 * `zen_mode` observers, turns on the watch-side "sync DND" toggle, and suppresses echo pushes
 * triggered by WearBridge's own DND changes.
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

    private const val REPORT_INTERVAL_MS = 5_000L

    @Volatile
    private var lastReportAt = 0L

    private val isEnabled: Boolean
        get() = HookConfig.current().let { it.syncEnabled && it.phoneDndToWatch }

    fun install(target: HookTarget, context: Context) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cl = target.classLoader

        val utils = Reflect.loadClass(UTILS_CLASS, cl)
        Reflect.findMethods(utils, "isSupportSyncDoNotDisturb")
            .forEach { HookDsl.hookForceTrueWhen(it) { isEnabled } }

        val parser = Reflect.loadClass(PARSER_CLASS, cl)
        Reflect.findMethods(parser, "getSyncDoNotDisturbOn")
            .forEach { HookDsl.hookForceTrueWhen(it) { isEnabled } }

        val companion = Reflect.loadClass(COMPANION_CLASS, cl)

        for (method in Reflect.findMethods(companion, "registerDNDObserver")) {
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (isEnabled && self != null) {
                    registerZenObservers(self)
                    enableWatchSyncDnd(self, deviceId = null)
                }
                result
            }
        }

        for (method in Reflect.findMethods(companion, "onWatchConnected")) {
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (isEnabled && self != null) {
                    enableWatchSyncDnd(self, chain.args.getOrNull(0) as? String)
                }
                result
            }
        }

        for (method in Reflect.findMethods(companion, "_syncDoNotDisturb")) {
            HookRuntime.hook(method).intercept { chain ->
                val from = chain.args.getOrNull(1)?.toString()
                if (from != "GW") return@intercept chain.proceed()

                if (DndController.isReverseSuppressed(context, HookConfig.suppressUntil())) {
                    HookLog.i("_syncDoNotDisturb skipped: DND change came from WearBridge")
                    return@intercept null
                }

                val result = chain.proceed()
                HookLog.i("_syncDoNotDisturb nodeId=${chain.args.getOrNull(0)} from=$from")
                val now = System.currentTimeMillis()
                if (now - lastReportAt > REPORT_INTERVAL_MS) {
                    lastReportAt = now
                    BridgeEmitter.sendStatus(
                        context,
                        StatusKind.PHONE_TO_WATCH,
                        "手机勿扰变化，已推送到手表",
                    )
                }
                result
            }
        }

        HookLog.i("reverse DND hooks installed")
    }

    private fun registerZenObservers(self: Any) = safely("register zen observers") {
        for (key in arrayOf("zen_mode_config_etag", "zen_mode")) {
            Reflect.callMethod(
                self,
                "registerPhoneSettingsContentObserver",
                Settings.Global.getUriFor(key),
                false,
            )
        }
        HookLog.i("phone zen_mode observers registered")
    }

    /** Calls `putSyncDNDMode(deviceId, true)` to turn on the watch-side sync switch. */
    private fun enableWatchSyncDnd(self: Any, deviceId: String?) = safely("enable watch sync DND") {
        val id = deviceId?.takeIf { it.isNotEmpty() } ?: run {
            val loader = self.javaClass.classLoader ?: return@safely
            val conn = Reflect.getStaticObjectField(
                Reflect.loadClass(CONNECTION_CLASS, loader),
                "INSTANCE",
            ) ?: return@safely
            Reflect.callMethod(conn, "getActivatedDeviceId") as? String
        }
        if (id.isNullOrEmpty()) {
            HookLog.i("no activated device, skip sync DND enable")
            return@safely
        }
        Reflect.callMethod(self, "putSyncDNDMode", id, true)
        HookLog.i("watch sync DND enabled for $id")
    }
}
