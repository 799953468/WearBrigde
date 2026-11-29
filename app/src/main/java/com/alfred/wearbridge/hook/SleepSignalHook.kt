package com.alfred.wearbridge.hook

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.Actions
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.StatusKind
import com.alfred.wearbridge.core.SyncConfig
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.ConcurrentHashMap

/**
 * Watch → phone: detects "sleep mode / watch DND" in the watch plugin process and toggles phone DND.
 *
 * The watch writes state to the plugin through the Wearable Data Layer;
 * `SettingsWearableListenerService.processDataItem()` is the entry point for these data items.
 * Raw values are read here directly, bypassing Samsung's device checks.
 */
internal object SleepSignalHook {
    private const val LISTENER_CLASS =
        "com.samsung.android.companionservice.settings.SettingsWearableListenerService"
    private const val DATA_ITEM_EXT_CLASS =
        "com.samsung.android.companionservice.settings.util.DataItemExtKt"
    private const val VALUE_TYPE_CLASS =
        "com.samsung.android.companionservice.settings.dataitem.data.ValueType"

    /** Watch sleep mode / bedtime mode. */
    private const val PATH_BEDTIME = "/w_module_sec_watch_setting/bedtime/turn_on_now"

    /** Watch DND (some models also send sleep mode through this channel). */
    private const val PATH_WATCH_DND = "/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now"

    /** Latest raw value per path; whether a switch participates is decided in [effectiveSleeping]. */
    private val rawValues = ConcurrentHashMap<String, Boolean>()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val lock = Any()

    private var pendingOff: Runnable? = null
    private var lastSent: Boolean? = null

    fun install(lpparam: XC_LoadPackage.LoadPackageParam, context: Context) {
        if (lpparam.packageName != Pkg.PLUGIN) return
        val cl = lpparam.classLoader
        val serviceClass = XposedHelpers.findClassIfExists(LISTENER_CLASS, cl) ?: run {
            HookLog.i("listener class not found in ${lpparam.processName}")
            return
        }
        // Missing fields mean the plugin version changed; give up instead of throwing on every callback
        val extClass = XposedHelpers.findClass(DATA_ITEM_EXT_CLASS, cl)
        val booleanType = XposedHelpers.getStaticObjectField(
            XposedHelpers.findClass(VALUE_TYPE_CLASS, cl), "Boolean"
        )

        XposedBridge.hookAllMethods(serviceClass, "processDataItem", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                safely("handle data item") {
                    val item = param.args?.firstOrNull() ?: return@safely
                    onDataItem(context, item, extClass, booleanType)
                }
            }
        })
        HookLog.i("sleep signal hook installed in ${lpparam.processName}")
        if (lpparam.processName == lpparam.packageName) {
            val version = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull()
            Bridge.status(context, StatusKind.HOOK_LOADED) { putExtra(Actions.EXTRA_VERSION, version) }
        }
    }

    private fun onDataItem(context: Context, item: Any, extClass: Class<*>, booleanType: Any) {
        val path = (XposedHelpers.callMethod(item, "getUri") as? Uri)?.path ?: return
        if (path != PATH_BEDTIME && path != PATH_WATCH_DND) return

        val value = XposedHelpers.callStaticMethod(
            extClass, "getValueBy", item, "booleanIsChecked", booleanType
        ) as? Boolean ?: return
        if (rawValues.put(path, value) == value) return
        HookLog.i("$path = $value")
        Bridge.status(context, StatusKind.WATCH_STATE) {
            putExtra(Actions.EXTRA_BEDTIME, Bridge.tri(rawValues[PATH_BEDTIME]))
            putExtra(Actions.EXTRA_WATCH_DND, Bridge.tri(rawValues[PATH_WATCH_DND]))
        }

        val config = HookConfig.current()
        if (!config.syncEnabled) return
        dispatch(context, effectiveSleeping(config), config)
    }

    /** Each channel participates according to its switch; either being on counts as "sleeping". */
    private fun effectiveSleeping(config: SyncConfig): Boolean =
        (config.sleepToDnd && rawValues[PATH_BEDTIME] == true) ||
            (config.watchDndToDnd && rawValues[PATH_WATCH_DND] == true)

    /** Turning on is immediate; turning off is delayed by [SyncConfig.offDelayMs] to filter watch state flapping. */
    private fun dispatch(context: Context, sleeping: Boolean, config: SyncConfig) = synchronized(lock) {
        if (sleeping) {
            pendingOff?.let(mainHandler::removeCallbacks)
            pendingOff = null
            if (lastSent != true) {
                lastSent = true
                apply(context, true, wasSleeping = false)
            }
            return@synchronized
        }
        if (pendingOff != null) return@synchronized
        val runnable = Runnable {
            val wasSleeping: Boolean
            synchronized(lock) {
                pendingOff = null
                if (effectiveSleeping(HookConfig.current())) return@Runnable
                // Do not check lastSent: the plugin process may be recreated during sleep,
                // and whether to actually turn off is decided by the persisted flag in DndController
                wasSleeping = lastSent == true
                lastSent = false
            }
            apply(context, false, wasSleeping)
        }
        pendingOff = runnable
        mainHandler.postDelayed(runnable, config.offDelayMs)
    }

    /** @param wasSleeping whether this process has seen a sleeping state; an "awake" event right after plugin startup does not count. */
    private fun apply(context: Context, sleeping: Boolean, wasSleeping: Boolean) {
        val config = HookConfig.current()
        if (!config.syncEnabled) return
        val result = DndController.apply(context, sleeping, config)
        HookLog.i("sleeping=$sleeping -> $result")
        if (!sleeping && !wasSleeping && result == DndController.Result.UNCHANGED) return
        val message = when (result) {
            DndController.Result.TURNED_ON -> "手表进入睡眠，已开启手机勿扰（${config.dndLevel.label}）"
            DndController.Result.TURNED_OFF -> "手表退出睡眠，已关闭手机勿扰"
            DndController.Result.UNCHANGED ->
                if (sleeping) "手表进入睡眠，手机勿扰已处于开启状态" else "手表退出睡眠，勿扰非本模块开启，保持不变"
            DndController.Result.NO_ACCESS -> {
                // The plugin process lacks DND access; fall back to the module app's broadcast path
                Bridge.sendSleepState(context, sleeping)
                "手表${if (sleeping) "进入" else "退出"}睡眠，插件无勿扰权限，已转交模块 App"
            }
        }
        Bridge.status(context, StatusKind.WATCH_TO_PHONE, message) {
            putExtra(Actions.EXTRA_SLEEPING, sleeping)
            putExtra(Actions.EXTRA_RESULT, result.name)
            putExtra(Actions.EXTRA_VIA_APP, result == DndController.Result.NO_ACCESS)
        }
    }
}
