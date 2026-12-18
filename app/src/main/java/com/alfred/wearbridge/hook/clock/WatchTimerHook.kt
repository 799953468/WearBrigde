package com.alfred.wearbridge.hook.clock

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.clock.TimerProtocolCodec
import com.alfred.wearbridge.core.clock.WatchTimerCommand
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) timer sync bridge.
 *
 * Verified against `_re/apk/dex/classes7.dex`:
 * 1. Forces `TimerNotificationSettings.getTimerAppEnable(String, boolean)` to `true` when
 *    `"timer_sync_enabled"` is enabled so `/c_timer/started` is never suppressed for missing
 *    `com.sec.android.app.clockpackage`.
 * 2. Receives timer alert started/stopped/muted broadcasts from `DeskClockTimerHook` using
 *    `goAsync()` and pushes them via `TimerDataLayerUtil`'s Kotlin `Companion` (resolved by type
 *    via `Reflect.getStaticFieldByType`, avoiding JADX `INSTANCE` renames).
 * 3. Intercepts watch commands in `TimerSyncService.onMessageReceived` (`/w_timer/dismiss` and
 *    `/w_timer/restart`) and dispatches them over `AdditionProvider` Binder IPC to
 *    `DeskClockTimerHook`.
 */
internal object WatchTimerHook {
    private const val TIMER_NOTI_SETTINGS_CLASS =
        "com.samsung.android.companionapps.timer.model.TimerNotificationSettings"
    private const val TIMER_NOTI_SETTINGS_COMPANION_CLASS = "$TIMER_NOTI_SETTINGS_CLASS\$Companion"
    private const val TIMER_SYNC_SERVICE_CLASS =
        "com.samsung.android.companionapps.timer.sync.TimerSyncService"
    private const val TIMER_DATA_LAYER_UTIL_CLASS =
        "com.samsung.android.companionapps.timer.sync.TimerDataLayerUtil"
    private const val TIMER_DATA_LAYER_UTIL_COMPANION_CLASS =
        "$TIMER_DATA_LAYER_UTIL_CLASS\$Companion"

    private const val ACTION_DESKCLOCK_TIMER_DISMISS = "action.timer_dismiss"

    private val earlyInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchTimer").apply { isDaemon = true }
    }

    private val isEnabled: Boolean
        get() = ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_TIMER_SYNC_ENABLED, true)

    /**
     * Installs `TimerNotificationSettings` and `TimerSyncService` hooks during `onPackageReady`
     * before `CompanionAppsApplication.createInSubThread()` initializes `TimerCompanion`.
     */
    fun installEarly(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!earlyInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        installNotificationSettingsHook(cl)
        installTimerSyncServiceHook(cl)
        HookLog.i("watch timer early hooks installed in ${target.processName}")
    }

    /** Registers the DeskClock -> Watch bridge receiver once the plugin `Application` is created. */
    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        installEarly(target)
        registerBridgeReceiver(app, target.classLoader)
    }

    private fun installNotificationSettingsHook(cl: ClassLoader) {
        val cls = Reflect.loadClassOrNull(TIMER_NOTI_SETTINGS_CLASS, cl) ?: run {
            HookLog.i("TimerNotificationSettings not found, timer notification hook skipped")
            return
        }
        for (method in Reflect.findMethods(cls, "getTimerAppEnable")) {
            safely("hook TimerNotificationSettings.getTimerAppEnable") {
                HookRuntime.hook(method).intercept { chain ->
                    val orig = chain.proceed()
                    val nodeId = chain.args.firstOrNull() as? String
                    val effective = if (isEnabled) true else orig
                    HookLog.i(
                        "TimerNotificationSettings.getTimerAppEnable node=$nodeId orig=$orig -> $effective",
                    )
                    effective
                }
            }
        }
        // Observe real wearing state without overriding it so diagnostics show why a watch alert
        // might be muted/deferred off-wrist.
        for (method in Reflect.findMethods(cls, "getWatchWearingState")) {
            safely("observe TimerNotificationSettings.getWatchWearingState") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val nodeId = chain.args.firstOrNull() as? String
                    HookLog.i("TimerNotificationSettings.getWatchWearingState node=$nodeId wearing=$result")
                    result
                }
            }
        }
    }

    private fun installTimerSyncServiceHook(cl: ClassLoader) {
        val serviceCls = Reflect.loadClassOrNull(TIMER_SYNC_SERVICE_CLASS, cl) ?: run {
            HookLog.i("TimerSyncService not found, watch->phone timer hook skipped")
            return
        }
        for (method in Reflect.findMethods(serviceCls, "onMessageReceived")) {
            safely("hook TimerSyncService.onMessageReceived") {
                HookRuntime.hook(method).intercept { chain ->
                    if (!isEnabled) return@intercept chain.proceed()
                    val service = chain.thisObject as? Context ?: return@intercept chain.proceed()
                    val event = chain.args.firstOrNull() ?: return@intercept chain.proceed()
                    val path = runOrNull { Reflect.callMethod(event, "getPath") as? String }
                        ?: return@intercept chain.proceed()

                    if (handleWatchTimerMessage(service, path)) {
                        Unit
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    /** Returns `true` when the DataLayer path was handled by WearBridge. */
    private fun handleWatchTimerMessage(service: Context, path: String): Boolean {
        val command = TimerProtocolCodec.parseWatchPath(path) ?: return false
        val appContext = service.applicationContext ?: service

        return when (command) {
            WatchTimerCommand.DISMISS -> {
                worker.execute {
                    safely("watch dismiss phone timer") {
                        val response = ClockHookSupport.callDeskClockBridge(
                            context = appContext,
                            method = ClockBridgeContract.METHOD_TIMER_DISMISS,
                        )
                        var ok = response?.getBoolean(ClockBridgeContract.EXTRA_OK, false) == true
                        if (!ok) {
                            // Best-effort broadcast fallback if DeskClock hook was not reached via IPC.
                            safely("fallback broadcast DeskClock timer dismiss") {
                                appContext.sendBroadcast(
                                    Intent(ACTION_DESKCLOCK_TIMER_DISMISS).setPackage(PackageNames.DESKCLOCK),
                                )
                                ok = true
                            }
                        }
                        HookLog.i("watch dismissed phone timer ok=$ok")
                        if (ok) {
                            BridgeEmitter.sendStatus(
                                appContext,
                                StatusKind.ALARM_WATCH_TO_PHONE,
                                "手表已关闭手机倒计时",
                            )
                        }
                    }
                }
                true
            }

            WatchTimerCommand.RESTART -> {
                worker.execute {
                    safely("watch restart phone timer") {
                        val response = ClockHookSupport.callDeskClockBridge(
                            context = appContext,
                            method = ClockBridgeContract.METHOD_TIMER_RESTART,
                        )
                        val ok = response?.getBoolean(ClockBridgeContract.EXTRA_OK, false) == true
                        val durationMs = response?.getLong(ClockBridgeContract.EXTRA_DURATION_MS, 0L) ?: 0L
                        val durationText = if (durationMs > 0L) {
                            "（${TimerProtocolCodec.formatDurationLabel(durationMs)}）"
                        } else {
                            ""
                        }
                        HookLog.i("watch restarted phone timer ok=$ok durationMs=$durationMs")
                        if (ok) {
                            BridgeEmitter.sendStatus(
                                appContext,
                                StatusKind.ALARM_WATCH_TO_PHONE,
                                "手表已重新开始手机倒计时$durationText",
                            )
                        }
                    }
                }
                true
            }

            WatchTimerCommand.FORWARD_TO_PHONE -> false
        }
    }

    private fun registerBridgeReceiver(app: Application, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_STARTED)
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED)
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_MUTED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val ctx = context?.applicationContext ?: app
                if (!isEnabled) return
                when (action) {
                    ClockBridgeContract.ACTION_TIMER_ALERT_STARTED ->
                        onDeskClockTimerStarted(ctx, cl, intent, goAsync())

                    ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED ->
                        onDeskClockTimerStopped(ctx, cl, intent, goAsync())

                    ClockBridgeContract.ACTION_TIMER_ALERT_MUTED ->
                        onDeskClockTimerMuted(ctx, cl, intent, goAsync())
                }
            }
        }
        safely("register watch timer receiver") {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            HookLog.i("watch timer bridge receiver registered")
        }
    }

    private fun onDeskClockTimerStarted(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val alert = TimerProtocolCodec.decodeBridgeAlert(
            intent.getStringExtra(ClockBridgeContract.EXTRA_TIMER_JSON),
        ) ?: run {
            HookLog.e("onDeskClockTimerStarted ignored: missing or invalid timer_json")
            ignoreErrors { pendingResult.finish() }
            return
        }
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, "push timer started to watch") {
            val payload = TimerProtocolCodec.toSamsungTimerStartedJson(alert)
            val durationText = TimerProtocolCodec.formatDurationLabel(alert.inputTimerMillis)
            val statusReported = AtomicBoolean(false)
            val invoked = invokeTimerDataLayer(
                context = context,
                cl = cl,
                methodName = "sendMessageAllTimerStarted",
                data = payload,
                label = "timer alert started ($durationText)",
                onDelivered = { result ->
                    HookLog.i("timer alert started ($durationText) confirmed by watch DataLayer result=$result")
                    if (statusReported.compareAndSet(false, true)) {
                        BridgeEmitter.sendStatus(
                            context,
                            StatusKind.ALARM_PHONE_TO_WATCH,
                            "手机倒计时响铃（$durationText），已推送到手表",
                        )
                    }
                },
            )
            if (!invoked) {
                HookLog.e("failed to dispatch ringing timer ($durationText) to watch DataLayer")
            }
        }
    }

    private fun onDeskClockTimerStopped(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val reason = intent.getStringExtra(ClockBridgeContract.EXTRA_REASON).orEmpty()
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, "push timer stopped to watch") {
            val statusReported = AtomicBoolean(false)
            val invoked = invokeTimerDataLayer(
                context = context,
                cl = cl,
                methodName = "sendMessageAllTimerStopped",
                data = TimerProtocolCodec.SAMSUNG_TIMER_STOPPED_PAYLOAD,
                label = "timer alert stopped ($reason)",
                onDelivered = { result ->
                    HookLog.i("timer alert stopped ($reason) confirmed by watch DataLayer result=$result")
                    if (statusReported.compareAndSet(false, true)) {
                        BridgeEmitter.sendStatus(
                            context,
                            StatusKind.ALARM_PHONE_TO_WATCH,
                            "手机倒计时已停止，已通知手表结束提醒",
                        )
                    }
                },
            )
            if (!invoked) {
                HookLog.e("failed to dispatch timer stopped ($reason) to watch DataLayer")
            }
        }
    }

    private fun onDeskClockTimerMuted(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val reason = intent.getStringExtra(ClockBridgeContract.EXTRA_REASON).orEmpty()
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, "push timer muted to watch") {
            val invoked = invokeTimerDataLayer(
                context = context,
                cl = cl,
                methodName = "sendMessageAllTimerMuted",
                data = TimerProtocolCodec.SAMSUNG_TIMER_MUTED_PAYLOAD,
                label = "timer alert muted ($reason)",
                onDelivered = { result ->
                    HookLog.i("timer alert muted ($reason) confirmed by watch DataLayer result=$result")
                },
            )
            if (!invoked) {
                HookLog.e("failed to dispatch timer muted ($reason) to watch DataLayer")
            }
        }
    }

    private fun invokeTimerDataLayer(
        context: Context,
        cl: ClassLoader,
        methodName: String,
        data: String,
        label: String,
        onDelivered: ((Any?) -> Unit)? = null,
    ): Boolean {
        logConnectedWatchNodes(context, cl, label)
        val dataLayer = getTimerDataLayerCompanion(cl) ?: return false
        val method = Reflect.findMatchingMethod(dataLayer.javaClass) {
            it.name == methodName && it.parameterCount == 3
        } ?: run {
            HookLog.e("TimerDataLayerUtil.$methodName not found")
            return false
        }
        val listener = createTaskSuccessListener(
            cl = cl,
            listenerInterface = method.parameterTypes[2],
            label = label,
            onDelivered = onDelivered,
        )
        return try {
            HookLog.i("invoking TimerDataLayerUtil.$methodName ($label) payload=$data")
            method.invoke(dataLayer, context, data, listener)
            true
        } catch (t: Throwable) {
            HookLog.e("TimerDataLayerUtil.$methodName failed ($label)", t)
            false
        }
    }

    private fun logConnectedWatchNodes(context: Context, cl: ClassLoader, label: String) =
        safely("log connected watch nodes for $label") {
            val settingsCls = Reflect.loadClassOrNull(TIMER_NOTI_SETTINGS_CLASS, cl) ?: return@safely
            val companion = Reflect.getStaticFieldByType(
                settingsCls,
                setOf(TIMER_NOTI_SETTINGS_COMPANION_CLASS),
            ) ?: return@safely
            val settings = Reflect.callMethod(companion, "getInstance") ?: return@safely
            val nodesMap = Reflect.callMethod(settings, "getAppEnableNodesMap", context) as? Map<*, *>
            if (nodesMap == null) {
                HookLog.e("watch timer node resolution returned null for $label")
            } else if (nodesMap.isEmpty()) {
                HookLog.e("watch timer node resolution found 0 connected nodes for $label")
            } else {
                HookLog.i("watch timer resolved ${nodesMap.size} connected node(s) for $label: $nodesMap")
            }
        }

    private fun createTaskSuccessListener(
        cl: ClassLoader,
        listenerInterface: Class<*>,
        label: String,
        onDelivered: ((Any?) -> Unit)?,
    ): Any = Proxy.newProxyInstance(cl, arrayOf(listenerInterface)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "WearBridgeTimerTaskListener($label)"
            "onSuccess" -> {
                val result = args?.firstOrNull()
                HookLog.i("$label delivered result=$result")
                safely("$label onDelivered callback") {
                    onDelivered?.invoke(result)
                }
                null
            }
            else -> null
        }
    }

    private fun getTimerDataLayerCompanion(cl: ClassLoader): Any? {
        val cls = Reflect.loadClassOrNull(TIMER_DATA_LAYER_UTIL_CLASS, cl) ?: run {
            HookLog.e("$TIMER_DATA_LAYER_UTIL_CLASS not found")
            return null
        }
        return Reflect.getStaticFieldByType(
            cls,
            setOf(TIMER_DATA_LAYER_UTIL_COMPANION_CLASS, TIMER_DATA_LAYER_UTIL_CLASS),
        ) ?: run {
            HookLog.e("TimerDataLayerUtil companion not found on ${cls.name}")
            null
        }
    }
}
