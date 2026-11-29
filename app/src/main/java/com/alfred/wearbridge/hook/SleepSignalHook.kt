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
 * 手表 → 手机：在手表插件进程内感知「睡眠模式 / 手表勿扰」状态并切换手机勿扰。
 *
 * 手表通过 Wearable Data Layer 把状态写入插件，
 * `SettingsWearableListenerService.processDataItem()` 是这些数据项的入口。
 * 直接在这里取原始值，不经过三星的设备判断。
 */
internal object SleepSignalHook {
    private const val LISTENER_CLASS =
        "com.samsung.android.companionservice.settings.SettingsWearableListenerService"
    private const val DATA_ITEM_EXT_CLASS =
        "com.samsung.android.companionservice.settings.util.DataItemExtKt"
    private const val VALUE_TYPE_CLASS =
        "com.samsung.android.companionservice.settings.dataitem.data.ValueType"

    /** 手表睡眠模式 / 睡前模式。 */
    private const val PATH_BEDTIME = "/w_module_sec_watch_setting/bedtime/turn_on_now"

    /** 手表勿扰（部分机型睡眠模式也走这个通道）。 */
    private const val PATH_WATCH_DND = "/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now"

    /** 每个路径最近一次的原始值；开关是否参与计算在 [effectiveSleeping] 里决定。 */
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
        // 这两项缺失说明插件版本变了，直接放弃，不要在每次回调里反复抛异常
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
        dispatch(context, effectiveSleeping(config), config)
    }

    /** 两个通道按各自的开关参与，任一为开即视为「睡眠中」。 */
    private fun effectiveSleeping(config: SyncConfig): Boolean =
        (config.sleepToDnd && rawValues[PATH_BEDTIME] == true) ||
            (config.watchDndToDnd && rawValues[PATH_WATCH_DND] == true)

    /** 开启立即生效；关闭延迟 [SyncConfig.offDelayMs]，过滤手表状态抖动。 */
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
                // 不判断 lastSent：插件进程可能在睡眠期间被重建，
                // 是否真的关闭由 DndController 里持久化的标记决定
                wasSleeping = lastSent == true
                lastSent = false
            }
            apply(context, false, wasSleeping)
        }
        pendingOff = runnable
        mainHandler.postDelayed(runnable, config.offDelayMs)
    }

    /** @param wasSleeping 本进程是否见过睡眠状态；插件刚启动时收到的「清醒」不算事件。 */
    private fun apply(context: Context, sleeping: Boolean, wasSleeping: Boolean) {
        val config = HookConfig.current()
        val result = DndController.apply(context, sleeping, config)
        HookLog.i("sleeping=$sleeping -> $result")
        if (!sleeping && !wasSleeping && result == DndController.Result.UNCHANGED) return
        val message = when (result) {
            DndController.Result.TURNED_ON -> "手表进入睡眠，已开启手机勿扰（${config.dndLevel.label}）"
            DndController.Result.TURNED_OFF -> "手表退出睡眠，已关闭手机勿扰"
            DndController.Result.UNCHANGED ->
                if (sleeping) "手表进入睡眠，手机勿扰已处于开启状态" else "手表退出睡眠，勿扰非本模块开启，保持不变"
            DndController.Result.NO_ACCESS -> {
                // 插件进程没有勿扰权限，退回模块 App 的广播链路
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
