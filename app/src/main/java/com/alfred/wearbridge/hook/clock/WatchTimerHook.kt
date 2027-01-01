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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.alfred.wearbridge.core.clock.BridgeTimerState
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.clock.TimerLiveCardSpec
import com.alfred.wearbridge.core.clock.TimerProtocolCodec
import com.alfred.wearbridge.core.clock.WatchTimerCommand
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.ClockBridgeTarget
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONArray
import org.json.JSONObject
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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
    private const val NOTIFICATION_UTIL_CLASS =
        "com.samsung.android.companionservice.notificationbridge.utils.NotificationUtil"
    private const val NOTIFICATION_CHECKER_CLASS =
        "com.samsung.android.companionservice.notificationbridge.extender.NotificationChecker"
    private const val ACTION_CONTROL_FEATURE_CLASS =
        "com.samsung.android.companionservice.notificationbridge.extender.feature.ActionControlFeature"
    private const val PUT_DATA_REQUEST_CLASS =
        "com.google.android.gms.wearable.PutDataRequest"
    private const val NOWBAR_COMPANION_CLASS =
        "com.samsung.android.companionservice.service.NowbarCompanion"
    private const val NOWBAR_MANAGER_CLASS =
        "com.samsung.android.companionservice.nowbar.NowbarManager"
    private const val NOWBAR_SENDER_CLASS =
        "com.samsung.android.companionservice.nowbar.message.NowbarMessageSender"
    private const val NOWBAR_RECEIVER_CLASS =
        "com.samsung.android.companionservice.nowbar.message.NowbarMessageReceiver"

    private const val DESKCLOCK_TIMER_ALERT_ID = -2
    private const val DESKCLOCK_TIMER_RUNNING_ID = -4
    private const val LIVE_UPDATE_STREAM_PREFIX = "/live_update/stream_item:"
    private const val BRIDGER_STREAM_PREFIX = "/bridger/stream_item:"
    private const val LIST_REQUEST_COOLDOWN_MS = 15_000L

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
    private val persistInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val liveCardActive = AtomicBoolean(false)
    private val shortTickerFuture = AtomicReference<ScheduledFuture<*>?>(null)
    private val nowbarManagerRef = AtomicReference<Any?>(null)
    private val nowbarSenderRef = AtomicReference<Any?>(null)
    private val connectedNodeIdRef = AtomicReference<String?>(null)
    private val watchPluginIconTextEnsured = AtomicBoolean(false)
    private val lastListRequestAtMs = AtomicLong(0L)

    private val worker
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.worker

    private val shortTickerExecutor
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.scheduler

    private fun activeClockTarget(context: Context? = null): ClockBridgeTarget? {
        if (!ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_TIMER_SYNC_ENABLED, true)) {
            return null
        }
        return HookCapabilities.resolveClockBridge(context)
    }

    private fun isBridgeActive(context: Context? = null): Boolean =
        activeClockTarget(context) != null

    /**
     * Installs `TimerNotificationSettings` and `TimerSyncService` hooks in the main plugin process
     * and live countdown notification pass-through hooks in `:persist` during `onPackageReady`.
     */
    fun installEarly(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cl = target.classLoader
        val isMainProcess = target.processName == target.packageName

        if (!isMainProcess) {
            if (!persistInstalled.compareAndSet(false, true)) return
            installPersistTimerCardHooks(cl, target.processName)
            HookLog.i("watch timer persist hooks installed in ${target.processName}")
            return
        }

        if (!earlyInstalled.compareAndSet(false, true)) return
        installNotificationSettingsHook(cl)
        installTimerSyncServiceHook(cl)
        installNowBarIconTextHooks(cl)
        HookLog.i("watch timer early hooks installed in ${target.processName}")
    }

    /** Registers the DeskClock -> Watch bridge receiver once the plugin `Application` is created. */
    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        HookCapabilities.primeClockFallback(app)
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
                    val effective = if (isBridgeActive()) true else orig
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
                    val service = chain.thisObject as? Context ?: return@intercept chain.proceed()
                    if (!isBridgeActive(service)) return@intercept chain.proceed()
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
        val clockTarget = activeClockTarget(appContext) ?: return false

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
                                    Intent(ACTION_DESKCLOCK_TIMER_DISMISS).setPackage(clockTarget.packageName),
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
        }
        val registered = HookDsl.registerExportedReceiverHandle(
            context = app,
            filter = filter,
            logLabel = "watch timer bridge",
            allowedPackages = setOf(PackageNames.DESKCLOCK, PackageNames.MODULE),
            allowSelf = true,
            allowPrivilegedShell = true,
        ) { receiver, context, intent ->
            val action = intent?.action ?: return@registerExportedReceiverHandle
            val ctx = context?.applicationContext ?: app
            if (!isBridgeActive(ctx)) {
                if (action == ClockBridgeContract.ACTION_TIMER_STATE_CHANGED ||
                    action == ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED
                ) {
                    cancelLiveTimerNotification(ctx)
                }
                return@registerExportedReceiverHandle
            }
            when (action) {
                ClockBridgeContract.ACTION_TIMER_STATE_CHANGED ->
                    onDeskClockTimerStateChanged(ctx, intent, receiver.goAsync())

                ClockBridgeContract.ACTION_TIMER_ALERT_STARTED ->
                    onDeskClockTimerStarted(ctx, cl, intent, receiver.goAsync())

                ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED ->
                    onDeskClockTimerStopped(ctx, cl, intent, receiver.goAsync())

                ClockBridgeContract.ACTION_TIMER_ALERT_MUTED ->
                    onDeskClockTimerMuted(ctx, cl, intent, receiver.goAsync())
            }
        }
        val controlReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ClockBridgeContract.ACTION_WATCH_TIMER_CONTROL) {
                    return
                }
                val ctx = context?.applicationContext ?: app
                if (!isBridgeActive(ctx)) {
                    return
                }
                onWatchTimerControl(ctx, intent, goAsync())
            }
        }
        safely("register watch timer notification control receiver") {
            app.registerReceiver(
                controlReceiver,
                IntentFilter(ClockBridgeContract.ACTION_WATCH_TIMER_CONTROL),
                Context.RECEIVER_NOT_EXPORTED,
            )
        }
        if (registered == null) {
            receiverRegistered.set(false)
        } else {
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

            val clockTarget = activeClockTarget(context) ?: return@dispatchBroadcastAsync
            val response = ClockHookSupport.callDeskClockBridge(
                context = context,
                method = ipcMethod,
            )
            var ok = response?.getBoolean(ClockBridgeContract.EXTRA_OK, false) == true
            if (!ok) {
                safely("fallback broadcast DeskClock timer control $cmd") {
                    context.sendBroadcast(
                        Intent(fallbackAction).setPackage(clockTarget.packageName),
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
            putBoolean(ClockBridgeContract.EXTRA_WEARBRIDGE_TIMER_LIVE, true)
            putBoolean(ClockBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, true)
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
            nm.notify(ClockBridgeContract.TIMER_NOTIFICATION_TAG, TIMER_LIVE_NOTIF_ID, builder.build())
            liveCardActive.set(true)
            ensureWatchPluginIconTextEnabled()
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
                    if (!isBridgeActive(appContext) || !liveCardActive.get()) {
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
            nm?.cancel(ClockBridgeContract.TIMER_NOTIFICATION_TAG, TIMER_LIVE_NOTIF_ID)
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
                description = "手机时钟启动倒计时后同步到手表显示实时倒计时卡片与快捷控制"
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

    private fun installPersistTimerCardHooks(cl: ClassLoader, processName: String) {
        val utilCls = Reflect.loadClassOrNull(NOTIFICATION_UTIL_CLASS, cl)
        if (utilCls != null) {
            for (method in Reflect.findMethods(utilCls, "isOnGoingNotification")) {
                safely("hook NotificationUtil.isOnGoingNotification for timer card") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isAllowedTimerLiveNotification(sbn)) {
                            promoteTimerLiveNotification(sbn)
                            return@intercept false
                        }
                        chain.proceed()
                    }
                }
            }
        }

        val checkerCls = Reflect.loadClassOrNull(NOTIFICATION_CHECKER_CLASS, cl)
        if (checkerCls != null) {
            for (method in Reflect.findMethods(checkerCls, "checkIgnoreCase")) {
                safely("hook NotificationChecker.checkIgnoreCase for timer card") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull { it is StatusBarNotification } as? StatusBarNotification
                        if (isAllowedTimerLiveNotification(sbn)) {
                            promoteTimerLiveNotification(sbn)
                            return@intercept false
                        }
                        if (isBridgeActive() && isRawDeskClockTimerNotification(sbn)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
            for (method in Reflect.findMethods(checkerCls, "isPluginNotification")) {
                safely("hook NotificationChecker.isPluginNotification for timer card") {
                    HookRuntime.hook(method).intercept { chain ->
                        val pkg = chain.args.firstOrNull() as? String
                        if (isBridgeActive() && pkg != null && PackageNames.isWatchPlugin(pkg)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
            for (method in Reflect.findMethods(checkerCls, "shouldSendToWatch")) {
                safely("hook NotificationChecker.shouldSendToWatch for timer card") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isAllowedTimerLiveNotification(sbn)) {
                            promoteTimerLiveNotification(sbn)
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
        }

        val actionControlCls = Reflect.loadClassOrNull(ACTION_CONTROL_FEATURE_CLASS, cl)
        if (actionControlCls != null) {
            for (method in Reflect.findMethods(actionControlCls, "getExtraBlockAction")) {
                safely("hook ActionControlFeature.getExtraBlockAction for timer card") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isAllowedTimerLiveNotification(sbn)) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
                }
            }
        }

        val putReqCls = Reflect.loadClassOrNull(PUT_DATA_REQUEST_CLASS, cl)
        if (putReqCls != null) {
            val ctor = runOrNull {
                Reflect.findConstructorExact(
                    putReqCls,
                    Uri::class.java,
                    Bundle::class.java,
                    ByteArray::class.java,
                    Long::class.javaPrimitiveType!!,
                )
            }
            if (ctor != null) {
                safely("hook PutDataRequest.<init> for timer live card path normalization") {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val uri = chain.args.getOrNull(0) as? Uri
                        val path = uri?.path
                        if (isBridgeActive() &&
                            path != null &&
                            path.startsWith(LIVE_UPDATE_STREAM_PREFIX) &&
                            path.contains(":${ClockBridgeContract.TIMER_NOTIFICATION_TAG}:")
                        ) {
                            val rewrittenPath = BRIDGER_STREAM_PREFIX + path.removePrefix(LIVE_UPDATE_STREAM_PREFIX)
                            val rewrittenUri = uri.buildUpon().path(rewrittenPath).build()
                            val modifiedArgs = arrayOf(
                                rewrittenUri,
                                chain.args[1],
                                chain.args[2],
                                0L,
                            )
                            HookLog.i("WatchTimerHook routed timer live card to $rewrittenPath (urgent)")
                            return@intercept chain.proceed(modifiedArgs)
                        }
                        chain.proceed()
                    }
                    HookLog.i("WatchTimerHook PutDataRequest timer rewrite active in $processName")
                }
            }
        }
    }

    private fun installNowBarIconTextHooks(cl: ClassLoader) {
        val managerCls = Reflect.loadClassOrNull(NOWBAR_MANAGER_CLASS, cl)
        if (managerCls != null) {
            runOrNull { Reflect.findConstructorExact(managerCls, Context::class.java) }?.let { ctor ->
                safely("hook NowbarManager.<init> for timer iconText") {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val result = chain.proceed()
                        chain.thisObject?.let { nowbarManagerRef.set(it) }
                        result
                    }
                }
            }
            for (method in Reflect.findMethods(managerCls, "setWatchNodeId")) {
                safely("hook NowbarManager.setWatchNodeId for timer iconText") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        val self = chain.thisObject
                        val nodeId = chain.args.firstOrNull() as? String
                        if (self != null) {
                            nowbarManagerRef.set(self)
                            runOrNull { Reflect.getObjectField(self, "nowbarSender") }?.let { sender ->
                                nowbarSenderRef.set(sender)
                            }
                        }
                        if (!nodeId.isNullOrBlank()) {
                            connectedNodeIdRef.set(nodeId)
                        }
                        result
                    }
                }
            }
        }

        val senderCls = Reflect.loadClassOrNull(NOWBAR_SENDER_CLASS, cl)
        if (senderCls != null) {
            runOrNull {
                Reflect.findConstructorExact(senderCls, Context::class.java, String::class.java)
            }?.let { ctor ->
                safely("hook NowbarMessageSender.<init> for timer iconText") {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val result = chain.proceed()
                        chain.thisObject?.let { nowbarSenderRef.set(it) }
                        val nodeId = chain.args.getOrNull(1) as? String
                        if (!nodeId.isNullOrBlank()) {
                            connectedNodeIdRef.set(nodeId)
                        }
                        result
                    }
                }
            }
        }

        val companionCls = Reflect.loadClassOrNull(NOWBAR_COMPANION_CLASS, cl)
        if (companionCls != null) {
            for (method in Reflect.findMethods(companionCls, "onConnectionStateChanged")) {
                safely("hook NowbarCompanion.onConnectionStateChanged for timer iconText") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        chain.thisObject?.let { self ->
                            runOrNull { Reflect.getObjectField(self, "manager") }?.let { manager ->
                                nowbarManagerRef.set(manager)
                            }
                        }
                        result
                    }
                }
            }
        }

        val receiverCls = Reflect.loadClassOrNull(NOWBAR_RECEIVER_CLASS, cl)
        if (receiverCls != null) {
            for (method in Reflect.findMethods(receiverCls, "onMessageReceived")) {
                safely("hook NowbarMessageReceiver.onMessageReceived for timer iconText") {
                    HookRuntime.hook(method).intercept { chain ->
                        val event = chain.args.firstOrNull()
                        val result = chain.proceed()
                        if (isBridgeActive() && event != null) {
                            safely("inspect watch NowBar package list for timer iconText") {
                                onWatchNowBarListReceived(event)
                            }
                        }
                        result
                    }
                }
            }
        }
    }

    private fun ensureWatchPluginIconTextEnabled() {
        if (watchPluginIconTextEnsured.get()) return
        val now = System.currentTimeMillis()
        val prev = lastListRequestAtMs.get()
        if (now - prev < LIST_REQUEST_COOLDOWN_MS) return
        if (!lastListRequestAtMs.compareAndSet(prev, now)) return
        val manager = nowbarManagerRef.get() ?: return
        worker.execute {
            safely("request watch NowBar package list to enable timer iconText") {
                Reflect.callMethod(manager, "requestListUpdate")
            }
        }
    }

    private fun onWatchNowBarListReceived(messageEvent: Any) {
        val rawBytes = runOrNull { Reflect.callMethod(messageEvent, "getData") as? ByteArray } ?: return
        val root = runOrNull { JSONObject(String(rawBytes, Charsets.UTF_8)) } ?: return
        if (root.optString("msgId") != "update_package_list_to_phone") return
        val data = root.optJSONObject("data") ?: return

        var foundPlugin = false
        var needsUpdate = false
        for (listKey in listOf("NonSamsungAppList", "SamsungAppList")) {
            val arr: JSONArray = data.optJSONArray(listKey) ?: continue
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val pkg = item.optString("packageName")
                if (PackageNames.isWatchPlugin(pkg)) {
                    foundPlugin = true
                    val iconText = item.optBoolean("iconText", false)
                    val onOffState = if (item.has("onOffState") && !item.isNull("onOffState")) {
                        item.optBoolean("onOffState", true)
                    } else {
                        true
                    }
                    if (!iconText || !onOffState) {
                        item.put("iconText", true)
                        item.put("onOffState", true)
                        needsUpdate = true
                    }
                }
            }
        }

        if (foundPlugin && !needsUpdate) {
            watchPluginIconTextEnsured.set(true)
            return
        }
        if (!needsUpdate) return

        val updateMsg = JSONObject().apply {
            put("msgId", "update_package_list_to_watch")
            put("sender", "mobile")
            put("msgType", 1)
            put("data", data)
        }
        val sourceNodeId = runOrNull { Reflect.callMethod(messageEvent, "getSourceNodeId") as? String }
            ?.takeIf { it.isNotBlank() }
        if (sourceNodeId != null) {
            connectedNodeIdRef.compareAndSet(null, sourceNodeId)
        }
        worker.execute {
            safely("push timer iconText=true settings to watch") {
                val sent = sendNowBarSettingsToWatch(updateMsg, sourceNodeId)
                HookLog.i("WatchTimerHook auto-enabled watch timer iconText=true sent=$sent")
                if (sent) {
                    watchPluginIconTextEnsured.set(true)
                }
            }
        }
    }

    private fun sendNowBarSettingsToWatch(updateMsg: JSONObject, explicitNodeId: String?): Boolean {
        val sender = nowbarSenderRef.get() ?: nowbarManagerRef.get()?.let { manager ->
            runOrNull { Reflect.getObjectField(manager, "nowbarSender") }
                ?.also { nowbarSenderRef.set(it) }
        }
        if (sender != null) {
            val res = runOrNull { Reflect.callMethod(sender, "sendMessage", updateMsg) as? String }
            if (res == "success") return true
            val nodeId = explicitNodeId ?: connectedNodeIdRef.get()?.takeIf { it.isNotBlank() }
            val messageClient = runOrNull { Reflect.getObjectField(sender, "messageClient") }
            if (nodeId != null && messageClient != null) {
                val sendMethod = Reflect.findMatchingMethod(messageClient.javaClass) { m ->
                    m.parameterCount == 3 &&
                        m.parameterTypes[0] == String::class.java &&
                        m.parameterTypes[1] == String::class.java &&
                        m.parameterTypes[2] == ByteArray::class.java
                }
                if (sendMethod != null) {
                    sendMethod.invoke(
                        messageClient,
                        nodeId,
                        ClockBridgeContract.WEAR_DATALAYER_NOWBAR_SETTINGS_PATH,
                        updateMsg.toString().toByteArray(Charsets.UTF_8),
                    )
                    return true
                }
            }
        }
        return false
    }

    private fun isAllowedTimerLiveNotification(sbn: StatusBarNotification?): Boolean {
        if (!isBridgeActive() || sbn == null) return false
        val extras = sbn.notification?.extras ?: return false
        return extras.getBoolean(ClockBridgeContract.EXTRA_WEARBRIDGE_TIMER_LIVE, false)
    }

    private fun promoteTimerLiveNotification(sbn: StatusBarNotification?) {
        val notif = sbn?.notification ?: return
        val extras = notif.extras ?: return
        if (!extras.getBoolean(ClockBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, false)) return
        if ((notif.flags and ClockBridgeContract.FLAG_PROMOTED_ONGOING) == 0) {
            notif.flags = notif.flags or ClockBridgeContract.FLAG_PROMOTED_ONGOING
        }
    }

    private fun isRawDeskClockTimerNotification(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return false
        val clockPkg = activeClockTarget()?.packageName ?: return false
        if (sbn.packageName != clockPkg) return false
        return sbn.id == DESKCLOCK_TIMER_RUNNING_ID || sbn.id == DESKCLOCK_TIMER_ALERT_ID
    }
}
