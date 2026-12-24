package com.alfred.wearbridge.hook.clock

import android.app.Application
import android.content.ContentProvider
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.alfred.wearbridge.core.clock.BridgeTimerAlert
import com.alfred.wearbridge.core.clock.BridgeTimerState
import com.alfred.wearbridge.core.clock.BridgeWorldClockCity
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.clock.TimerProtocolCodec
import com.alfred.wearbridge.core.clock.WorldClockCodec
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Xiaomi DeskClock (`com.android.deskclock`) bridge hook for Timer Bidirectional Sync
 * and World Clock City Sync.
 *
 * Verified against `tmp/deskclock/deskclock.apk` DEX:
 * - `AdditionProvider.call(String, String, Bundle)`: exposes headless Binder IPC under
 *   [ClockBridgeContract.METHOD_PREFIX] (`timer_dismiss`, `timer_restart`, `timer_state`,
 *   `worldclock_list`) without overlapping `DeskClockAlarmHook`'s `__wearbridge_alarm_` prefix.
 * - `AlarmService.handleTimer(Alarm)` / `stop()` / `onDestroy()`:
 *   pushes timer alert started/stopped broadcasts to the watch plugin. (Note: `AlarmKlaxon.start`
 *   unconditionally invokes `AlarmKlaxon.stop` before playback starts, and Xiaomi DeskClock has no
 *   separate mute-without-dismiss path for ringing timers, so we intentionally do not hook
 *   `AlarmKlaxon.stop` or `TimerService.setSilent`.)
 * - `TimerService.startTimer(Timer)` / `startTimerLight(Timer)`:
 *   caches duration and custom label (which `TimerDao` does not persist) for alert/restart sync.
 * - `AlarmProvider.insert/update/delete` on `/worldclock`: pushes debounced world clock city
 *   snapshots resolved via `CityZoneHelper` to the watch plugin.
 */
internal object DeskClockTimerHook {
    private const val ADDITION_PROVIDER_CLASS = "com.android.deskclock.addition.AdditionProvider"
    private const val ALARM_PROVIDER_CLASS = "com.android.deskclock.AlarmProvider"
    private const val ALARM_SERVICE_CLASS = "com.android.deskclock.alarm.alert.AlarmService"
    private const val ALARM_HELPER_CLASS = "com.android.deskclock.util.AlarmHelper"
    private const val TIMER_SERVICE_CLASS = "com.android.deskclock.timer.TimerService"
    private const val TIMER_DAO_CLASS = "com.android.deskclock.timer.TimerDao"
    private const val CITY_ZONE_HELPER_CLASS = "com.android.deskclock.util.CityZoneHelper"

    private const val WORLDCLOCK_URI = "content://com.android.deskclock/worldclock"
    private const val ACTION_PROVIDER_TIMER_CANCEL = "provider.timer_cancel"
    private const val ACTION_PROVIDER_TIMER_PAUSE = "provider.timer_pause"
    private const val ACTION_PROVIDER_TIMER_RESUME = "provider.timer_resume"
    private const val EXTRA_TIMER_INTENT = "timer.intent.extra"
    private const val EXTRA_TIMER_INTENT_DURATION = "timer.intent.extra.duration"
    private const val EXTRA_TIMER_NAME = "action.timer_name"
    private const val WORLDCLOCK_DEBOUNCE_MS = 350L

    private val earlyInstalled = AtomicBoolean(false)
    private val activeRingingTimer = AtomicBoolean(false)

    private val lastTimerDurationMs = AtomicLong(0L)
    private val lastTimerLabel = AtomicReference("")
    private val lastBroadcastedStateKey = AtomicReference("")

    private val debounceLock = Any()
    private var pendingWorldClockPush: ScheduledFuture<*>? = null
    private val debounceExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "WearBridge-DeskClockWorldClock").apply { isDaemon = true }
    }

    @Volatile
    private var hostApp: Application? = null

    private val isTimerSyncEnabled: Boolean
        get() = ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_TIMER_SYNC_ENABLED, true)

    private val isWorldClockSyncEnabled: Boolean
        get() = ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_WORLD_CLOCK_SYNC_ENABLED, true)

    fun installEarly(target: HookTarget) {
        if (target.packageName != PackageNames.DESKCLOCK) return
        if (target.processName != PackageNames.DESKCLOCK) return
        if (!HookCapabilities.isAdaptedXiaomiDeskClock(target.classLoader)) {
            HookLog.i("DeskClock AdditionProvider not found in ${target.processName}, timer/worldclock hook skipped")
            return
        }
        if (!earlyInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        installAdditionProviderBridgeHook(cl)
        installTimerServiceHooks(cl)
        installTimerAlertHooks(cl)
        installWorldClockMutationHooks(cl)
        HookLog.i("DeskClock timer & world clock hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, app: Application) {
        if (target.packageName != PackageNames.DESKCLOCK) return
        if (target.processName != PackageNames.DESKCLOCK) return
        if (!HookCapabilities.isAdaptedXiaomiDeskClock(target.classLoader)) return
        hostApp = app
        installEarly(target)
    }

    private fun installAdditionProviderBridgeHook(cl: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(ADDITION_PROVIDER_CLASS, cl) ?: run {
            HookLog.i("DeskClock AdditionProvider not found, timer/worldclock IPC skipped")
            return
        }
        val callMethod = runOrNull {
            Reflect.findMethodExact(
                providerCls,
                "call",
                String::class.java,
                String::class.java,
                Bundle::class.java,
            )
        } ?: run {
            HookLog.i("DeskClock AdditionProvider.call not found")
            return
        }

        safely("hook DeskClock AdditionProvider.call for clock bridge") {
            HookRuntime.hook(callMethod).intercept { chain ->
                val provider = chain.thisObject as? ContentProvider
                val method = chain.args.getOrNull(0) as? String
                if (provider == null ||
                    provider.javaClass.name != ADDITION_PROVIDER_CLASS ||
                    method == null ||
                    !method.startsWith(ClockBridgeContract.METHOD_PREFIX)
                ) {
                    return@intercept chain.proceed()
                }
                val caller = runOrNull { provider.callingPackage }
                if (caller !in ClockHookSupport.ALLOWED_BRIDGE_CALLERS) {
                    HookLog.i("DeskClock clock bridge rejected caller=$caller method=$method")
                    return@intercept Bundle().apply {
                        putBoolean(ClockBridgeContract.EXTRA_OK, false)
                        putString(ClockBridgeContract.EXTRA_ERROR, "unauthorized_caller:$caller")
                    }
                }
                val ctx = provider.context?.applicationContext ?: provider.context ?: hostApp
                if (ctx == null) {
                    return@intercept Bundle().apply {
                        putBoolean(ClockBridgeContract.EXTRA_OK, false)
                        putString(ClockBridgeContract.EXTRA_ERROR, "context_unavailable")
                    }
                }
                handleBridgeCall(ctx, cl, method, chain.args.getOrNull(2) as? Bundle)
            }
        }
    }

    private fun handleBridgeCall(
        context: Context,
        cl: ClassLoader,
        method: String,
        extras: Bundle?,
    ): Bundle {
        val token = Binder.clearCallingIdentity()
        return try {
            when (method) {
                ClockBridgeContract.METHOD_TIMER_DISMISS -> {
                    if (!isTimerSyncEnabled) {
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, false)
                            putString(ClockBridgeContract.EXTRA_ERROR, "timer_sync_disabled")
                        }
                    } else {
                        val ok = dismissRingingTimer(context, cl)
                        Bundle().apply { putBoolean(ClockBridgeContract.EXTRA_OK, ok) }
                    }
                }

                ClockBridgeContract.METHOD_TIMER_RESTART -> {
                    if (!isTimerSyncEnabled) {
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, false)
                            putString(ClockBridgeContract.EXTRA_ERROR, "timer_sync_disabled")
                        }
                    } else {
                        val requestedDuration = extras?.getLong(ClockBridgeContract.EXTRA_DURATION_MS, 0L) ?: 0L
                        val requestedLabel = extras?.getString(ClockBridgeContract.EXTRA_LABEL)
                        val restartedDuration = restartTimer(context, cl, requestedDuration, requestedLabel)
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, restartedDuration != null)
                            if (restartedDuration != null) {
                                putLong(ClockBridgeContract.EXTRA_DURATION_MS, restartedDuration)
                            } else {
                                putString(ClockBridgeContract.EXTRA_ERROR, "invalid_duration")
                            }
                        }
                    }
                }

                ClockBridgeContract.METHOD_TIMER_PAUSE -> {
                    if (!isTimerSyncEnabled) {
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, false)
                            putString(ClockBridgeContract.EXTRA_ERROR, "timer_sync_disabled")
                        }
                    } else {
                        val ok = sendTimerControlBroadcast(context, ACTION_PROVIDER_TIMER_PAUSE, "pause")
                        Bundle().apply { putBoolean(ClockBridgeContract.EXTRA_OK, ok) }
                    }
                }

                ClockBridgeContract.METHOD_TIMER_RESUME -> {
                    if (!isTimerSyncEnabled) {
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, false)
                            putString(ClockBridgeContract.EXTRA_ERROR, "timer_sync_disabled")
                        }
                    } else {
                        val ok = sendTimerControlBroadcast(context, ACTION_PROVIDER_TIMER_RESUME, "resume")
                        Bundle().apply { putBoolean(ClockBridgeContract.EXTRA_OK, ok) }
                    }
                }

                ClockBridgeContract.METHOD_TIMER_CANCEL -> {
                    if (!isTimerSyncEnabled) {
                        Bundle().apply {
                            putBoolean(ClockBridgeContract.EXTRA_OK, false)
                            putString(ClockBridgeContract.EXTRA_ERROR, "timer_sync_disabled")
                        }
                    } else {
                        val ok = sendTimerControlBroadcast(context, ACTION_PROVIDER_TIMER_CANCEL, "cancel")
                        Bundle().apply { putBoolean(ClockBridgeContract.EXTRA_OK, ok) }
                    }
                }

                ClockBridgeContract.METHOD_TIMER_STATE -> {
                    val state = readTimerState(context, cl)
                    Bundle().apply {
                        putBoolean(ClockBridgeContract.EXTRA_OK, state != null)
                        if (state != null) {
                            putString(
                                ClockBridgeContract.EXTRA_TIMER_JSON,
                                TimerProtocolCodec.encodeTimerState(state),
                            )
                        }
                    }
                }

                ClockBridgeContract.METHOD_WORLDCLOCK_LIST -> {
                    val cities = readWorldClockCities(context, cl)
                    Bundle().apply {
                        putBoolean(ClockBridgeContract.EXTRA_OK, true)
                        putString(
                            ClockBridgeContract.EXTRA_WORLDCLOCKS_JSON,
                            WorldClockCodec.encodeBridgeList(cities),
                        )
                    }
                }

                else -> Bundle().apply {
                    putBoolean(ClockBridgeContract.EXTRA_OK, false)
                    putString(ClockBridgeContract.EXTRA_ERROR, "unknown_method:$method")
                }
            }
        } catch (t: Throwable) {
            HookLog.e("DeskClock clock bridge call failed ($method)", t)
            Bundle().apply {
                putBoolean(ClockBridgeContract.EXTRA_OK, false)
                putString(ClockBridgeContract.EXTRA_ERROR, t.message ?: t.javaClass.simpleName)
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun installTimerServiceHooks(cl: ClassLoader) {
        val serviceCls = Reflect.loadClassOrNull(TIMER_SERVICE_CLASS, cl) ?: run {
            HookLog.i("DeskClock $TIMER_SERVICE_CLASS not found, timer metadata hooks skipped")
            return
        }

        for (methodName in listOf("startTimer", "startTimerLight")) {
            for (method in Reflect.findMethods(serviceCls, methodName)) {
                safely("hook DeskClock TimerService.$methodName") {
                    HookRuntime.hook(method).intercept { chain ->
                        var argDuration = 0L
                        var argLabel = ""
                        safely("capture DeskClock Timer metadata") {
                            val timerObj = chain.args.firstOrNull() ?: return@safely
                            argDuration = runOrNull { Reflect.callMethod(timerObj, "getDuration") as? Long }
                                ?: runOrNull { Reflect.callMethod(timerObj, "getRemain") as? Long }
                                ?: 0L
                            argLabel = runOrNull { Reflect.callMethod(timerObj, "getLabel") as? String }
                                .orEmpty()
                            if (argDuration > 0L) {
                                lastTimerDurationMs.set(argDuration)
                            }
                            lastTimerLabel.set(argLabel)
                        }
                        val result = chain.proceed()
                        safely("broadcast DeskClock TimerService.$methodName state") {
                            val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                            val state = extractTimerStateFromService(
                                serviceObj = chain.thisObject,
                                fallbackDurationMs = argDuration,
                                fallbackLabel = argLabel,
                            ) ?: return@safely
                            if (state.state == BridgeTimerState.STATE_RUNNING && state.endTimeMs > 0L) {
                                broadcastTimerState(service, state, reason = methodName)
                            }
                        }
                        result
                    }
                }
            }
        }

        for (method in Reflect.findMethods(serviceCls, "pauseTimer")) {
            safely("hook DeskClock TimerService.pauseTimer") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    safely("broadcast DeskClock TimerService.pauseTimer state") {
                        val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                        val state = extractTimerStateFromService(serviceObj = chain.thisObject) ?: return@safely
                        if (state.state == BridgeTimerState.STATE_PAUSE) {
                            broadcastTimerState(service, state, reason = "pauseTimer")
                        }
                    }
                    result
                }
            }
        }

        for (method in Reflect.findMethods(serviceCls, "cancelTimer")) {
            safely("hook DeskClock TimerService.cancelTimer") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    safely("broadcast DeskClock TimerService.cancelTimer state") {
                        val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                        val stopped = BridgeTimerState(
                            state = BridgeTimerState.STATE_STOP,
                            durationMs = lastTimerDurationMs.get().coerceAtLeast(0L),
                            remainMs = 0L,
                            endTimeMs = 0L,
                            label = lastTimerLabel.get().orEmpty(),
                        )
                        broadcastTimerState(service, stopped, reason = "cancelTimer")
                    }
                    result
                }
            }
        }

        for (method in Reflect.findMethods(serviceCls, "timerOff")) {
            safely("hook DeskClock TimerService.timerOff") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    safely("broadcast DeskClock TimerService.timerOff state") {
                        val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                        val finished = BridgeTimerState(
                            state = BridgeTimerState.STATE_TIME_OFF,
                            durationMs = lastTimerDurationMs.get().coerceAtLeast(0L),
                            remainMs = 0L,
                            endTimeMs = 0L,
                            label = lastTimerLabel.get().orEmpty(),
                        )
                        broadcastTimerState(service, finished, reason = "timerOff")
                    }
                    result
                }
            }
        }
    }

    private fun extractTimerStateFromService(
        serviceObj: Any?,
        fallbackDurationMs: Long = 0L,
        fallbackLabel: String = "",
    ): BridgeTimerState? {
        if (serviceObj == null) return null
        val timerObj = runOrNull { Reflect.getObjectField(serviceObj, "mTimer") } ?: return null
        val state = (runOrNull { Reflect.callMethod(timerObj, "getState") as? Int }) ?: return null
        val duration = ((runOrNull { Reflect.callMethod(timerObj, "getDuration") as? Long }) ?: 0L)
            .takeIf { it > 0L }
            ?: fallbackDurationMs.takeIf { it > 0L }
            ?: lastTimerDurationMs.get().coerceAtLeast(0L)
        val remain = ((runOrNull { Reflect.callMethod(timerObj, "getRemain") as? Long }) ?: 0L)
            .coerceAtLeast(0L)
        val endTime = ((runOrNull { Reflect.callMethod(timerObj, "getTime") as? Long }) ?: 0L)
            .coerceAtLeast(0L)
        val label = (runOrNull { Reflect.callMethod(timerObj, "getLabel") as? String })
            .orEmpty()
            .ifBlank { fallbackLabel }
            .ifBlank { lastTimerLabel.get().orEmpty() }
        if (duration > 0L) {
            lastTimerDurationMs.set(duration)
        }
        if (label.isNotBlank()) {
            lastTimerLabel.set(label)
        }
        return BridgeTimerState(
            state = state,
            durationMs = duration,
            remainMs = remain,
            endTimeMs = endTime,
            label = label,
        )
    }

    private fun broadcastTimerState(context: Context, state: BridgeTimerState, reason: String) {
        if (!isTimerSyncEnabled) {
            HookLog.i("DeskClock timer state ($reason) skipped: timer_sync_enabled=false")
            return
        }
        val stateKey = when (state.state) {
            BridgeTimerState.STATE_RUNNING ->
                "1:${state.durationMs}:${state.endTimeMs / 1000L}:${state.label}"
            BridgeTimerState.STATE_PAUSE ->
                "2:${state.durationMs}:${state.remainMs / 1000L}:${state.label}"
            else -> "${state.state}:clear"
        }
        if (stateKey == lastBroadcastedStateKey.getAndSet(stateKey)) {
            return
        }
        HookLog.i(
            "DeskClock timer state changed reason=$reason state=${state.state} " +
                "duration=${TimerProtocolCodec.formatDurationLabel(state.durationMs)} " +
                "remain=${TimerProtocolCodec.formatDurationLabel(state.remainMs)} " +
                "endTimeMs=${state.endTimeMs} label='${state.label}'",
        )
        ClockHookSupport.sendToPlugins(
            context = context,
            action = ClockBridgeContract.ACTION_TIMER_STATE_CHANGED,
            highPriority = true,
        ) {
            putExtra(ClockBridgeContract.EXTRA_TIMER_JSON, TimerProtocolCodec.encodeTimerState(state))
            putExtra(ClockBridgeContract.EXTRA_REASON, reason)
        }
    }

    private fun sendTimerControlBroadcast(context: Context, action: String, label: String): Boolean {
        val appContext = context.applicationContext ?: context
        return try {
            appContext.sendBroadcast(
                Intent(action).setPackage(PackageNames.DESKCLOCK),
            )
            HookLog.i("DeskClock timer remote control dispatched: $label ($action)")
            true
        } catch (t: Throwable) {
            HookLog.e("DeskClock timer remote control failed: $label ($action)", t)
            false
        }
    }

    private fun installTimerAlertHooks(cl: ClassLoader) {
        val serviceCls = Reflect.loadClassOrNull(ALARM_SERVICE_CLASS, cl) ?: run {
            HookLog.e("DeskClock $ALARM_SERVICE_CLASS not found, timer alert hooks skipped")
            return
        }

        val handleTimerMethods = Reflect.findMethods(serviceCls, "handleTimer")
        if (handleTimerMethods.isEmpty()) {
            HookLog.e("DeskClock $ALARM_SERVICE_CLASS.handleTimer not found")
        }
        for (method in handleTimerMethods) {
            safely("hook DeskClock AlarmService.handleTimer") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    safely("DeskClock AlarmService.handleTimer notify") {
                        val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                        val alarmObj = chain.args.firstOrNull()
                        val alarmLabel = alarmObj?.let {
                            runOrNull { Reflect.getObjectField(it, "label") as? String }
                        }.orEmpty()
                        val label = alarmLabel.ifBlank { lastTimerLabel.get().orEmpty() }
                        val daoDurationMs = readTimerDaoDurationMs(cl)
                        val durationMs = if (daoDurationMs > 0L) {
                            daoDurationMs
                        } else {
                            resolveTimerDurationMs(service, cl)
                        }
                        if (durationMs > 0L) {
                            lastTimerDurationMs.set(durationMs)
                        }
                        if (label.isNotBlank()) {
                            lastTimerLabel.set(label)
                        }
                        activeRingingTimer.set(true)
                        if (!isTimerSyncEnabled) {
                            HookLog.i("DeskClock AlarmService.handleTimer skipped: timer_sync_enabled=false")
                            return@safely
                        }

                        val alert = BridgeTimerAlert(
                            inputTimerMillis = durationMs,
                            label = label,
                            alertStartedAtMs = System.currentTimeMillis(),
                            completedTimers = 1,
                        )
                        HookLog.i(
                            "DeskClock timer ringing duration=${TimerProtocolCodec.formatDurationLabel(durationMs)} " +
                                "(durationMs=$durationMs daoDurationMs=$daoDurationMs cachedMs=${lastTimerDurationMs.get()}) " +
                                "label='${alert.label}' -> broadcasting ${ClockBridgeContract.ACTION_TIMER_ALERT_STARTED}",
                        )
                        ClockHookSupport.sendToPlugins(
                            context = service,
                            action = ClockBridgeContract.ACTION_TIMER_ALERT_STARTED,
                            highPriority = true,
                        ) {
                            putExtra(
                                ClockBridgeContract.EXTRA_TIMER_JSON,
                                TimerProtocolCodec.encodeBridgeAlert(alert),
                            )
                        }
                    }
                    result
                }
            }
        }

        for (methodName in listOf("stop", "onDestroy")) {
            for (method in Reflect.findMethods(serviceCls, methodName)) {
                safely("hook DeskClock AlarmService.$methodName for timer") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        safely("DeskClock AlarmService.$methodName timer stop notify") {
                            if (!activeRingingTimer.compareAndSet(true, false)) return@safely
                            if (!isTimerSyncEnabled) return@safely
                            val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                            HookLog.i("DeskClock timer stopped via $methodName")
                            ClockHookSupport.sendToPlugins(
                                context = service,
                                action = ClockBridgeContract.ACTION_TIMER_ALERT_STOPPED,
                                highPriority = true,
                            ) {
                                putExtra(ClockBridgeContract.EXTRA_REASON, methodName)
                            }
                        }
                        result
                    }
                }
            }
        }
    }

    private fun installWorldClockMutationHooks(cl: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(ALARM_PROVIDER_CLASS, cl) ?: return
        for (methodName in listOf("insert", "update", "delete")) {
            for (method in Reflect.findMethods(providerCls, methodName)) {
                safely("hook DeskClock AlarmProvider.$methodName for worldclock") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        safely("DeskClock AlarmProvider.$methodName worldclock notify") {
                            val uri = chain.args.firstOrNull() as? Uri ?: return@safely
                            if (uri.pathSegments.firstOrNull() != "worldclock") return@safely
                            val provider = chain.thisObject as? ContentProvider
                            val ctx = provider?.context?.applicationContext ?: provider?.context ?: hostApp
                                ?: return@safely
                            scheduleWorldClockPush(ctx, cl)
                        }
                        result
                    }
                }
            }
        }
    }

    private fun scheduleWorldClockPush(context: Context, cl: ClassLoader) {
        if (!isWorldClockSyncEnabled) return
        val appContext = context.applicationContext ?: context
        synchronized(debounceLock) {
            pendingWorldClockPush?.cancel(false)
            pendingWorldClockPush = debounceExecutor.schedule(
                {
                    safely("DeskClock push worldclock list") {
                        if (!isWorldClockSyncEnabled) return@safely
                        val cities = readWorldClockCities(appContext, cl)
                        HookLog.i("DeskClock world clock changed, pushing ${cities.size} cities")
                        ClockHookSupport.sendToPlugins(
                            context = appContext,
                            action = ClockBridgeContract.ACTION_WORLDCLOCK_LIST_CHANGED,
                        ) {
                            putExtra(
                                ClockBridgeContract.EXTRA_WORLDCLOCKS_JSON,
                                WorldClockCodec.encodeBridgeList(cities),
                            )
                        }
                    }
                },
                WORLDCLOCK_DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun readTimerDaoDurationMs(cl: ClassLoader): Long {
        val daoCls = Reflect.loadClassOrNull(TIMER_DAO_CLASS, cl) ?: return 0L
        return runOrNull { Reflect.callStaticMethod(daoCls, "getTimerDuration") as? Long } ?: 0L
    }

    private fun resolveTimerDurationMs(context: Context, cl: ClassLoader): Long {
        val fromPref = readTimerDaoDurationMs(cl)
        if (fromPref > 0L) return fromPref

        val daoCls = Reflect.loadClassOrNull(TIMER_DAO_CLASS, cl)
        val fromTimer = daoCls?.let { cls ->
            runOrNull {
                val timerObj = Reflect.callStaticMethod(cls, "getTimer", context)
                timerObj?.let { Reflect.callMethod(it, "getDuration") as? Long }
            }
        } ?: 0L
        if (fromTimer > 0L) return fromTimer

        return lastTimerDurationMs.get().coerceAtLeast(0L)
    }

    private fun readTimerState(context: Context, cl: ClassLoader): BridgeTimerState? {
        val daoCls = Reflect.loadClassOrNull(TIMER_DAO_CLASS, cl) ?: return null
        val timerObj = runOrNull { Reflect.callStaticMethod(daoCls, "getTimer", context) } ?: return null
        val state = (runOrNull { Reflect.callMethod(timerObj, "getState") as? Int }) ?: 0
        val duration = (runOrNull { Reflect.callMethod(timerObj, "getDuration") as? Long }) ?: 0L
        val remain = (runOrNull { Reflect.callMethod(timerObj, "getRemain") as? Long }) ?: 0L
        val time = (runOrNull { Reflect.callMethod(timerObj, "getTime") as? Long }) ?: 0L
        val label = (runOrNull { Reflect.callMethod(timerObj, "getLabel") as? String })
            .orEmpty()
            .ifBlank { lastTimerLabel.get().orEmpty() }
        return BridgeTimerState(
            state = state,
            durationMs = duration,
            remainMs = remain,
            endTimeMs = time,
            label = label,
        )
    }

    private fun dismissRingingTimer(
        context: Context,
        cl: ClassLoader,
        cancelRunningService: Boolean = true,
    ): Boolean {
        val helperCls = Reflect.loadClassOrNull(ALARM_HELPER_CLASS, cl) ?: return false
        val appContext = context.applicationContext ?: context
        // Reset ringing flag before dismiss so watch-initiated dismiss doesn't echo back as phone-stop.
        activeRingingTimer.set(false)
        val dismissMethod = runOrNull {
            Reflect.findMethodExact(helperCls, "dismissTimer", Context::class.java)
        } ?: return false
        dismissMethod.invoke(null, appContext)
        runOrNull {
            val finishUi = Reflect.findMethodExact(helperCls, "notifyToFinishAlertUI", Context::class.java)
            finishUi.invoke(null, appContext)
        }
        // Only broadcast unconditional provider.timer_cancel on standalone dismiss.
        // During restartTimer(), AlarmHelper.dismissTimer's state-guarded ACTION_STOP_TIMER (state == 3)
        // cleans up STATE_TIME_OFF safely without racing against the freshly started TimerService.
        if (cancelRunningService) {
            safely("cancel TimerService on watch dismiss") {
                appContext.sendBroadcast(
                    Intent(ACTION_PROVIDER_TIMER_CANCEL).setPackage(PackageNames.DESKCLOCK),
                )
            }
        }
        HookLog.i("DeskClock dismissed ringing timer via watch command (cancelRunningService=$cancelRunningService)")
        return true
    }

    private fun restartTimer(
        context: Context,
        cl: ClassLoader,
        requestedDurationMs: Long,
        requestedLabel: String?,
    ): Long? {
        val appContext = context.applicationContext ?: context
        val fallbackDuration = resolveTimerDurationMs(appContext, cl)
        val durationMs = TimerProtocolCodec.sanitizeRestartDurationMs(
            preferredMs = requestedDurationMs,
            fallbackMs = fallbackDuration,
        ) ?: run {
            HookLog.i(
                "DeskClock restartTimer skipped: invalid duration requested=$requestedDurationMs fallback=$fallbackDuration",
            )
            return null
        }
        val label = requestedLabel?.takeIf { it.isNotBlank() } ?: lastTimerLabel.get().orEmpty()
        dismissRingingTimer(appContext, cl, cancelRunningService = false)

        val timerServiceCls = Reflect.loadClassOrNull(TIMER_SERVICE_CLASS, cl) ?: return null
        val intent = Intent(appContext, timerServiceCls).apply {
            putExtra(EXTRA_TIMER_INTENT, durationMs)
            putExtra(EXTRA_TIMER_INTENT_DURATION, durationMs)
            if (label.isNotBlank()) {
                putExtra(EXTRA_TIMER_NAME, label)
            }
        }
        appContext.startForegroundService(intent)
        lastTimerDurationMs.set(durationMs)
        if (label.isNotBlank()) {
            lastTimerLabel.set(label)
        }
        HookLog.i(
            "DeskClock restarted timer duration=${TimerProtocolCodec.formatDurationLabel(durationMs)} label='$label'",
        )
        return durationMs
    }

    private fun readWorldClockCities(context: Context, cl: ClassLoader): List<BridgeWorldClockCity> {
        val cityZoneCls = Reflect.loadClassOrNull(CITY_ZONE_HELPER_CLASS, cl) ?: return emptyList()
        runOrNull { Reflect.callStaticMethod(cityZoneCls, "init") }

        val cursor: Cursor = context.contentResolver.query(
            Uri.parse(WORLDCLOCK_URI),
            arrayOf("_id", "cityid_new"),
            "cityid_new is not null",
            null,
            null,
        ) ?: return emptyList()

        val out = ArrayList<BridgeWorldClockCity>()
        cursor.use { c ->
            while (c.moveToNext()) {
                val rowId = c.getInt(0)
                val cityCode = c.getString(1)?.trim().orEmpty()
                if (cityCode.isEmpty()) continue
                val cityObj = runOrNull {
                    Reflect.callStaticMethod(cityZoneCls, "getCityTimezoneItemById", cityCode)
                } ?: continue
                val cityName = runOrNull { Reflect.getObjectField(cityObj, "mCityName") as? String }
                    ?.trim().orEmpty()
                val countryName = runOrNull { Reflect.getObjectField(cityObj, "mCountryName") as? String }
                    ?.trim().orEmpty()
                val timeZoneId = runOrNull { Reflect.getObjectField(cityObj, "mTimeZone") as? String }
                    ?.trim().orEmpty()
                if (timeZoneId.isEmpty()) continue
                out.add(
                    BridgeWorldClockCity(
                        rowId = rowId,
                        cityCode = cityCode,
                        cityName = cityName,
                        countryName = countryName,
                        timeZoneId = timeZoneId,
                    ),
                )
            }
        }
        return out
    }
}
