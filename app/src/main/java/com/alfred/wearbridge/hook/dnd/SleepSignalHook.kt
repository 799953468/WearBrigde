package com.alfred.wearbridge.hook.dnd

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.contract.TriState
import com.alfred.wearbridge.core.dnd.ApplyDirective
import com.alfred.wearbridge.core.dnd.DndApplyResult
import com.alfred.wearbridge.core.dnd.DndController
import com.alfred.wearbridge.core.dnd.SleepSignalReducer
import com.alfred.wearbridge.core.dnd.WatchChannel
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely

/**
 * Watch -> phone: intercepts Samsung Wearable Data Layer items for watch bedtime and watch DND
 * inside the watch plugin process, delegates state/debounce decisions to [SleepSignalReducer],
 * applies DND via [DndController], and reports status via [BridgeEmitter].
 */
internal object SleepSignalHook {
    private const val LISTENER_CLASS =
        "com.samsung.android.companionservice.settings.SettingsWearableListenerService"
    private const val DATA_ITEM_EXT_CLASS =
        "com.samsung.android.companionservice.settings.util.DataItemExtKt"
    private const val VALUE_TYPE_CLASS =
        "com.samsung.android.companionservice.settings.dataitem.data.ValueType"

    private val reducer = SleepSignalReducer()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val timerLock = Any()
    private var pendingOffRunnable: Runnable? = null

    fun install(target: HookTarget, context: Context) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cl = target.classLoader
        val serviceClass = Reflect.loadClassOrNull(LISTENER_CLASS, cl) ?: run {
            HookLog.i("listener class not found in ${target.processName}")
            return
        }
        // Fail once at install time if the plugin's internal classes changed.
        val extClass = Reflect.loadClass(DATA_ITEM_EXT_CLASS, cl)
        val booleanType = Reflect.getStaticObjectField(
            Reflect.loadClass(VALUE_TYPE_CLASS, cl),
            "Boolean",
        ) ?: error("ValueType.Boolean not found")

        for (method in Reflect.findMethods(serviceClass, "processDataItem")) {
            HookRuntime.hook(method).intercept { chain ->
                val result = chain.proceed()
                safely("handle data item") {
                    val item = chain.args.firstOrNull() ?: return@safely
                    onDataItem(context, item, extClass, booleanType)
                }
                result
            }
        }
        HookLog.i("sleep signal hook installed in ${target.processName}")
        if (target.processName == target.packageName) {
            val version = runOrNull {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }
            BridgeEmitter.sendStatus(context, StatusKind.HOOK_LOADED) {
                putExtra(BridgeActions.EXTRA_VERSION, version)
            }
        }
    }

    private fun onDataItem(
        context: Context,
        item: Any,
        extClass: Class<*>,
        booleanType: Any,
    ) {
        val path = (Reflect.callMethod(item, "getUri") as? Uri)?.path ?: return
        val channel = WatchChannel.fromPath(path) ?: return

        val value = Reflect.callStaticMethod(
            extClass,
            "getValueBy",
            item,
            "booleanIsChecked",
            booleanType,
        ) as? Boolean ?: return

        val config = HookConfig.current()
        val outcome = reducer.onChannelUpdate(channel, value, config)
        if (!outcome.rawStateChanged) return

        HookLog.i("${channel.dataPath} = $value")
        BridgeEmitter.sendStatus(context, StatusKind.WATCH_STATE) {
            putExtra(BridgeActions.EXTRA_BEDTIME, TriState.encode(outcome.snapshot.bedtime))
            putExtra(BridgeActions.EXTRA_WATCH_DND, TriState.encode(outcome.snapshot.watchDnd))
        }

        if (outcome.cancelPendingOff) {
            cancelPendingOff()
        }

        outcome.applyNow?.let { directive ->
            applyDirective(context, directive)
        }

        val delayMs = outcome.scheduleOffDelayMs
        if (delayMs != null) {
            scheduleOff(context, outcome.offToken, delayMs)
        }
    }

    private fun cancelPendingOff() = synchronized(timerLock) {
        pendingOffRunnable?.let(mainHandler::removeCallbacks)
        pendingOffRunnable = null
    }

    private fun scheduleOff(context: Context, token: Long, delayMs: Long) = synchronized(timerLock) {
        pendingOffRunnable?.let(mainHandler::removeCallbacks)
        val runnable = Runnable {
            synchronized(timerLock) {
                pendingOffRunnable = null
            }
            val directive = reducer.onOffTimerFired(token, HookConfig.current()) ?: return@Runnable
            applyDirective(context, directive)
        }
        pendingOffRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun applyDirective(context: Context, directive: ApplyDirective) {
        val config = HookConfig.current()
        if (!config.syncEnabled) return

        val result = DndController.apply(context, directive.sleeping, config)
        HookLog.i("sleeping=${directive.sleeping} -> $result")
        if (!SleepSignalReducer.shouldReportWatchToPhone(directive.sleeping, directive.wasSleeping, result)) {
            return
        }

        val message = when (result) {
            DndApplyResult.TURNED_ON ->
                "手表进入睡眠，已开启手机勿扰（${config.dndLevel.label}）"
            DndApplyResult.TURNED_OFF ->
                "手表退出睡眠，已关闭手机勿扰"
            DndApplyResult.UNCHANGED ->
                if (directive.sleeping) {
                    "手表进入睡眠，手机勿扰已处于开启状态"
                } else {
                    "手表退出睡眠，勿扰非本模块开启，保持不变"
                }
            DndApplyResult.NO_ACCESS -> {
                BridgeEmitter.sendSleepState(context, directive.sleeping)
                "手表${if (directive.sleeping) "进入" else "退出"}睡眠，插件无勿扰权限，已转交模块 App"
            }
        }

        BridgeEmitter.sendStatus(context, StatusKind.WATCH_TO_PHONE, message) {
            putExtra(BridgeActions.EXTRA_SLEEPING, directive.sleeping)
            putExtra(BridgeActions.EXTRA_RESULT, result.name)
            putExtra(BridgeActions.EXTRA_VIA_APP, result == DndApplyResult.NO_ACCESS)
        }
    }
}
