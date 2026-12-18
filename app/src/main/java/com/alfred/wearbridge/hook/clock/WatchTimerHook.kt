package com.alfred.wearbridge.hook.clock

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import com.alfred.wearbridge.core.clock.BridgeTimerState
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.clock.TimerLiveCardSpec
import com.alfred.wearbridge.core.clock.TimerProtocolCodec
import com.alfred.wearbridge.core.clock.WatchTimerCommand
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.core.live.LiveBridgeContract
import com.alfred.wearbridge.hook.live.WatchNowBarHook
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
    private const val ACTION_DESKCLOCK_PROVIDER_PAUSE = "provider.timer_pause"
    private const val ACTION_DESKCLOCK_PROVIDER_RESUME = "provider.timer_resume"
    private const val ACTION_DESKCLOCK_PROVIDER_CANCEL = "provider.timer_cancel"

    private const val CHANNEL_TIMER_LIVE = "wearbridge_timer_live"
    private const val TIMER_LIVE_NOTIF_ID = 51_990
    private const val REQ_CODE_PAUSE = 51_991
    private const val REQ_CODE_RESUME = 51_992
    private const val REQ_CODE_CANCEL = 51_993

    /** Standard WearableExtender action flags: availableOffline (1) | hintDisplayActionInline (4). */
    private const val WEARABLE_EXTENDER_KEY = "android.wearable.EXTENSIONS"
    private const val WEARABLE_ACTION_FLAGS_INLINE = 1 or 4

    private val earlyInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val liveCardActive = AtomicBoolean(false)
    private val shortTickerFuture = AtomicReference<ScheduledFuture<*>?>(null)

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchTimer").apply { isDaemon = true }
    }

    private val shortTickerExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchTimerTick").apply { isDaemon = true }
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
            addAction(ClockBridgeContract.ACTION_TIMER_STATE_CHANGED)
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_STARTED)
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED)
            addAction(ClockBridgeContract.ACTION_TIMER_ALERT_MUTED)
            addAction(ClockBridgeContract.ACTION_WATCH_TIMER_CONTROL)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                val ctx = context?.applicationContext ?: app
                if (!isEnabled) {
                    if (action == ClockBridgeContract.ACTION_TIMER_STATE_CHANGED ||
                        action == ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED
                    ) {
                        cancelLiveTimerNotification(ctx)
                    }
                    return
                }
                when (action) {
                    ClockBridgeContract.ACTION_TIMER_STATE_CHANGED ->
                        onDeskClockTimerStateChanged(ctx, intent, goAsync())

                    ClockBridgeContract.ACTION_TIMER_ALERT_STARTED ->
                        onDeskClockTimerStarted(ctx, cl, intent, goAsync())

                    ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED ->
                        onDeskClockTimerStopped(ctx, cl, intent, goAsync())

                    ClockBridgeContract.ACTION_TIMER_ALERT_MUTED ->
                        onDeskClockTimerMuted(ctx, cl, intent, goAsync())

                    ClockBridgeContract.ACTION_WATCH_TIMER_CONTROL ->
                        onWatchTimerControl(ctx, intent, goAsync())
                }
            }
        }
        safely("register watch timer receiver") {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            HookLog.i("watch timer bridge receiver registered")
        }
    }

    private fun onDeskClockTimerStateChanged(
        context: Context,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val state = TimerProtocolCodec.decodeTimerState(
            intent.getStringExtra(ClockBridgeContract.EXTRA_TIMER_JSON),
        ) ?: run {
            HookLog.e("onDeskClockTimerStateChanged ignored: missing or invalid timer_json")
            ignoreErrors { pendingResult.finish() }
            return
        }
        val reason = intent.getStringExtra(ClockBridgeContract.EXTRA_REASON).orEmpty()
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, "sync live timer card to watch") {
            val spec = TimerProtocolCodec.buildLiveCardSpec(state)
            if (spec == null) {
                val wasActive = cancelLiveTimerNotification(context)
                HookLog.i("watch live timer card cleared reason=$reason state=${state.state} wasActive=$wasActive")
                if (wasActive && state.state == BridgeTimerState.STATE_STOP) {
                    BridgeEmitter.sendStatus(
                        context,
                        StatusKind.ALARM_PHONE_TO_WATCH,
                        "手机倒计时已取消，已清除手表实时卡片",
                    )
                }
                return@dispatchBroadcastAsync
            }

            val posted = postLiveTimerNotification(context, spec)
            if (posted && spec.needsShortCountdownTicker) {
                startShortCountdownTicker(context, state)
            } else {
                stopShortCountdownTicker()
            }
            HookLog.i(
                "watch live timer card posted=$posted reason=$reason state=${state.state} " +
                    "title='${spec.title}' text='${spec.text}' short='${spec.shortCriticalText}' " +
                    "ticker=${spec.needsShortCountdownTicker} whenMs=${spec.whenMs}",
            )
            if (posted) {
                val statusMsg = when (state.state) {
                    BridgeTimerState.STATE_RUNNING -> {
                        val dur = TimerProtocolCodec.formatDurationLabel(
                            state.durationMs.takeIf { it > 0L } ?: state.remainMs,
                        )
                        "手机倒计时启动（$dur），已同步实时卡片到手表"
                    }
                    BridgeTimerState.STATE_PAUSE -> {
                        val rem = TimerProtocolCodec.formatDurationLabel(state.remainMs)
                        "手机倒计时已暂停（剩余 $rem），已更新手表卡片"
                    }
                    else -> null
                }
                if (statusMsg != null) {
                    BridgeEmitter.sendStatus(context, StatusKind.ALARM_PHONE_TO_WATCH, statusMsg)
                }
            }
        }
    }

    private fun onWatchTimerControl(
        context: Context,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val cmd = intent.getStringExtra(ClockBridgeContract.EXTRA_TIMER_CONTROL_CMD).orEmpty()
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, "watch remote timer control ($cmd)") {
            val (ipcMethod, fallbackAction, statusLabel) = when (cmd) {
                ClockBridgeContract.CMD_TIMER_PAUSE -> Triple(
                    ClockBridgeContract.METHOD_TIMER_PAUSE,
                    ACTION_DESKCLOCK_PROVIDER_PAUSE,
                    "手表已暂停手机倒计时",
                )
                ClockBridgeContract.CMD_TIMER_RESUME -> Triple(
                    ClockBridgeContract.METHOD_TIMER_RESUME,
                    ACTION_DESKCLOCK_PROVIDER_RESUME,
                    "手表已继续手机倒计时",
                )
                ClockBridgeContract.CMD_TIMER_CANCEL -> Triple(
                    ClockBridgeContract.METHOD_TIMER_CANCEL,
                    ACTION_DESKCLOCK_PROVIDER_CANCEL,
                    "手表已取消手机倒计时",
                )
                else -> {
                    HookLog.e("unknown watch timer control command: '$cmd'")
                    return@dispatchBroadcastAsync
                }
            }

            val response = ClockHookSupport.callDeskClockBridge(
                context = context,
                method = ipcMethod,
            )
            var ok = response?.getBoolean(ClockBridgeContract.EXTRA_OK, false) == true
            if (!ok) {
                safely("fallback broadcast DeskClock timer control $cmd") {
                    context.sendBroadcast(
                        Intent(fallbackAction).setPackage(PackageNames.DESKCLOCK),
                    )
                    ok = true
                }
            }
            if (cmd == ClockBridgeContract.CMD_TIMER_CANCEL) {
                cancelLiveTimerNotification(context)
            }
            HookLog.i("watch timer control cmd=$cmd ok=$ok")
            if (ok) {
                BridgeEmitter.sendStatus(
                    context,
                    StatusKind.ALARM_WATCH_TO_PHONE,
                    statusLabel,
                )
            }
        }
    }

    private fun postLiveTimerNotification(context: Context, spec: TimerLiveCardSpec): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureTimerLiveChannel(nm)

        val iconRes = context.applicationInfo.icon.takeIf { it != 0 }
            ?: android.R.drawable.ic_lock_idle_alarm

        val extras = Bundle().apply {
            putBoolean(LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE, true)
            putBoolean(ClockBridgeContract.EXTRA_WEARBRIDGE_TIMER_LIVE, true)
            putString(LiveBridgeContract.EXTRA_LIVE_KEY, "wearbridge_timer_live")
            putString(LiveBridgeContract.EXTRA_SOURCE_PACKAGE, PackageNames.DESKCLOCK)
            putString(LiveBridgeContract.EXTRA_CATEGORY, "TIMER")
            putBoolean(LiveBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }

        val builder = Notification.Builder(context, CHANNEL_TIMER_LIVE)
            .setSmallIcon(iconRes)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .addExtras(extras)
            .addAction(
                buildControlAction(
                    context = context,
                    cmd = spec.primaryActionCmd,
                    title = spec.primaryActionTitle,
                    requestCode = if (spec.isPaused) REQ_CODE_RESUME else REQ_CODE_PAUSE,
                    iconRes = if (spec.isPaused) {
                        android.R.drawable.ic_media_play
                    } else {
                        android.R.drawable.ic_media_pause
                    },
                ),
            )
            .addAction(
                buildControlAction(
                    context = context,
                    cmd = spec.secondaryActionCmd,
                    title = spec.secondaryActionTitle,
                    requestCode = REQ_CODE_CANCEL,
                    iconRes = android.R.drawable.ic_menu_close_clear_cancel,
                ),
            )

        if (spec.showChronometer && spec.whenMs > 0L) {
            builder.setWhen(spec.whenMs)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(spec.chronometerCountDown)
        } else {
            builder.setShowWhen(false)
            builder.setUsesChronometer(false)
            builder.setChronometerCountDown(false)
        }

        if (Build.VERSION.SDK_INT >= 36 && spec.shortCriticalText.isNotBlank()) {
            runOrNull {
                val method = Notification.Builder::class.java
                    .getMethod("setShortCriticalText", String::class.java)
                method.invoke(builder, spec.shortCriticalText)
            }
        }

        return try {
            nm.notify(LiveBridgeContract.LIVE_NOTIFICATION_TAG, TIMER_LIVE_NOTIF_ID, builder.build())
            liveCardActive.set(true)
            WatchNowBarHook.ensureWatchPluginIconTextEnabled()
            true
        } catch (t: Throwable) {
            HookLog.e("post live timer notification failed", t)
            false
        }
    }

    private fun startShortCountdownTicker(context: Context, state: BridgeTimerState) {
        stopShortCountdownTicker()
        val appContext = context.applicationContext ?: context
        val endTimeMs = state.endTimeMs.takeIf { it > System.currentTimeMillis() }
            ?: (System.currentTimeMillis() + state.remainMs.coerceAtLeast(0L))
        if (endTimeMs <= System.currentTimeMillis()) return

        val future = shortTickerExecutor.scheduleAtFixedRate(
            {
                safely("short timer countdown tick") {
                    if (!isEnabled || !liveCardActive.get()) {
                        stopShortCountdownTicker()
                        return@safely
                    }
                    val now = System.currentTimeMillis()
                    val remaining = endTimeMs - now
                    if (remaining < 1_000L) {
                        stopShortCountdownTicker()
                        return@safely
                    }
                    val tickState = state.copy(
                        remainMs = remaining,
                        endTimeMs = endTimeMs,
                    )
                    val tickSpec = TimerProtocolCodec.buildLiveCardSpec(tickState, nowMs = now)
                    if (tickSpec != null) {
                        postLiveTimerNotification(appContext, tickSpec)
                    } else {
                        stopShortCountdownTicker()
                    }
                }
            },
            1_000L,
            1_000L,
            TimeUnit.MILLISECONDS,
        )
        shortTickerFuture.getAndSet(future)?.cancel(false)
    }

    private fun stopShortCountdownTicker() {
        shortTickerFuture.getAndSet(null)?.cancel(false)
    }

    private fun buildControlAction(
        context: Context,
        cmd: String,
        title: String,
        requestCode: Int,
        iconRes: Int,
    ): Notification.Action {
        val intent = Intent(ClockBridgeContract.ACTION_WATCH_TIMER_CONTROL).apply {
            setPackage(context.packageName)
            putExtra(ClockBridgeContract.EXTRA_TIMER_CONTROL_CMD, cmd)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val wearableExtras = Bundle().apply {
            putBundle(
                WEARABLE_EXTENDER_KEY,
                Bundle().apply {
                    putInt("flags", WEARABLE_ACTION_FLAGS_INLINE)
                },
            )
        }
        return Notification.Action.Builder(
            Icon.createWithResource(context, iconRes),
            title,
            pi,
        ).addExtras(wearableExtras).build()
    }

    private fun cancelLiveTimerNotification(context: Context): Boolean {
        stopShortCountdownTicker()
        val wasActive = liveCardActive.getAndSet(false)
        runOrNull {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.cancel(LiveBridgeContract.LIVE_NOTIFICATION_TAG, TIMER_LIVE_NOTIF_ID)
        }
        return wasActive
    }

    private fun ensureTimerLiveChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_TIMER_LIVE) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_TIMER_LIVE,
                "WearBridge 实时倒计时同步",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "小米时钟启动倒计时后同步到手表显示实时倒计时卡片与快捷控制"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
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
            // Clear the running countdown card so it never competes with the native ringing screen.
            cancelLiveTimerNotification(context)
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
            cancelLiveTimerNotification(context)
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
