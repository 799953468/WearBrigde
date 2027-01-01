package com.alfred.wearbridge.hook.alarm

import android.app.Application
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.alfred.wearbridge.core.alarm.AlarmJsonCodec
import com.alfred.wearbridge.core.alarm.BridgeAlarm
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookConfig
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Xiaomi DeskClock (`com.android.deskclock`) bridge hook.
 *
 * - Exposes synchronous headless alarm operations (`list`, `get`, `update`, `delete`, `dismiss`,
 *   `snooze`) via `AdditionProvider.call()` so the watch plugin can read/control alarms without
 *   needing `miui.permission.ACCESS_ALARM_PROVIDER` or runtime Root shell calls.
 * - Observes `AlarmProvider` mutations (`insert`/`update`/`delete` on `/alarm*`) and pushes
 *   debounced alarm snapshots to `com.samsung.wearable.watchuniteplugin`.
 * - Observes `AlarmService` alert start/stop and pushes ringing notifications to the watch plugin.
 */
internal object DeskClockAlarmHook {
    private const val ADDITION_PROVIDER_CLASS = "com.android.deskclock.addition.AdditionProvider"
    private const val ALARM_PROVIDER_CLASS = "com.android.deskclock.AlarmProvider"
    private const val ALARM_SERVICE_CLASS = "com.android.deskclock.alarm.alert.AlarmService"
    private const val ALARM_HELPER_CLASS = "com.android.deskclock.util.AlarmHelper"
    private const val ALARM_CLASS = "com.android.deskclock.Alarm"
    private const val UTIL_CLASS = "com.android.deskclock.util.Util"

    private const val ACTION_ALARM_DISMISS_FROM_ADDITIONS = "action.alarm_dismiss_additions"
    private const val ACTION_ALARM_SNOOZE_FROM_ADDITIONS = "action.alarm_snooze_additions"
    private const val EXTRA_CONSOLE_ALARM_ID = "intent.extra.console.alarm.id"
    private const val TIMER_ALARM_ID = -2
    private const val NO_ACTIVE_ALARM = Int.MIN_VALUE + 1
    private const val LIST_CHANGE_DEBOUNCE_MS = 350L

    private val ALLOWED_CALLERS = PackageNames.PLUGIN_PACKAGES.toSet() + setOf(
        PackageNames.MODULE,
        PackageNames.DESKCLOCK,
    )

    private val earlyInstalled = AtomicBoolean(false)
    private val activeRingingAlarmId = AtomicInteger(NO_ACTIVE_ALARM)
    private val debounceLock = Any()
    private var pendingListPush: ScheduledFuture<*>? = null

    private val debounceExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "WearBridge-DeskClockSync").apply { isDaemon = true }
    }

    @Volatile
    private var hostApp: Application? = null

    @Volatile
    private var hostClassLoader: ClassLoader? = null

    /**
     * Installs ContentProvider and Service hooks during `onPackageReady` before
     * `installContentProviders()` and `Application.onCreate()` run.
     */
    fun installEarly(target: HookTarget) {
        if (target.packageName != PackageNames.DESKCLOCK) return
        if (target.processName != PackageNames.DESKCLOCK) return
        if (!HookCapabilities.isAdaptedXiaomiDeskClock(target.classLoader)) {
            HookLog.i("DeskClock AdditionProvider not found in ${target.processName}, alarm hook skipped")
            return
        }
        if (!earlyInstalled.compareAndSet(false, true)) return

        hostClassLoader = target.classLoader
        installAdditionProviderCallHook(target.classLoader)
        installAlarmProviderMutationHooks(target.classLoader)
        installAlarmServiceAlertHooks(target.classLoader)
        HookLog.i("DeskClock alarm hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, app: Application) {
        if (target.packageName != PackageNames.DESKCLOCK) return
        if (target.processName != PackageNames.DESKCLOCK) return
        if (!HookCapabilities.isAdaptedXiaomiDeskClock(target.classLoader)) return
        hostApp = app
        hostClassLoader = target.classLoader
        installEarly(target)
    }

    private fun installAdditionProviderCallHook(cl: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(ADDITION_PROVIDER_CLASS, cl) ?: run {
            HookLog.i("DeskClock AdditionProvider not found, bridge IPC skipped")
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
        safely("hook DeskClock AdditionProvider.call") {
            HookRuntime.hook(callMethod).intercept { chain ->
                val provider = chain.thisObject as? ContentProvider
                val method = chain.args.getOrNull(0) as? String
                if (provider == null ||
                    provider.javaClass.name != ADDITION_PROVIDER_CLASS ||
                    method == null ||
                    !method.startsWith(AlarmBridgeContract.METHOD_PREFIX)
                ) {
                    return@intercept chain.proceed()
                }
                val caller = runOrNull { provider.callingPackage }
                if (caller !in ALLOWED_CALLERS) {
                    HookLog.i("DeskClock bridge rejected caller=$caller method=$method")
                    return@intercept Bundle().apply {
                        putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                        putString(AlarmBridgeContract.EXTRA_ERROR, "unauthorized_caller:$caller")
                    }
                }
                val ctx = provider.context?.applicationContext ?: provider.context ?: hostApp
                if (ctx == null) {
                    return@intercept Bundle().apply {
                        putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                        putString(AlarmBridgeContract.EXTRA_ERROR, "context_unavailable")
                    }
                }
                val arg = chain.args.getOrNull(1) as? String
                val extras = chain.args.getOrNull(2) as? Bundle
                handleBridgeCall(ctx, cl, method, arg, extras)
            }
        }
    }

    private fun handleBridgeCall(
        context: Context,
        cl: ClassLoader,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle {
        val token = Binder.clearCallingIdentity()
        return try {
            when (method) {
                AlarmBridgeContract.METHOD_LIST -> {
                    val alarms = readAllAlarms(context, cl)
                    Bundle().apply {
                        putBoolean(AlarmBridgeContract.EXTRA_OK, true)
                        putString(AlarmBridgeContract.EXTRA_ALARMS_JSON, AlarmJsonCodec.encodeList(alarms))
                    }
                }

                AlarmBridgeContract.METHOD_GET -> {
                    val id = arg?.toIntOrNull()
                        ?: extras?.getInt(AlarmBridgeContract.EXTRA_ALARM_ID, -1)
                        ?: -1
                    val alarm = if (id >= 0) readAlarmById(context, cl, id) else null
                    Bundle().apply {
                        putBoolean(AlarmBridgeContract.EXTRA_OK, alarm != null)
                        if (alarm != null) {
                            putString(AlarmBridgeContract.EXTRA_ALARM_JSON, AlarmJsonCodec.encodeToString(alarm))
                        }
                    }
                }

                AlarmBridgeContract.METHOD_UPDATE -> {
                    val config = HookConfig.current()
                    if (!config.alarmSync || !config.alarmWatchControl) {
                        Bundle().apply {
                            putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                            putString(AlarmBridgeContract.EXTRA_ERROR, "watch_control_disabled")
                        }
                    } else {
                        val id = extras?.getInt(AlarmBridgeContract.EXTRA_ALARM_ID, -1) ?: -1
                        val hour = extras?.getInt(AlarmBridgeContract.EXTRA_HOUR, -1) ?: -1
                        val minutes = extras?.getInt(AlarmBridgeContract.EXTRA_MINUTES, -1) ?: -1
                        val enabled = extras?.getBoolean(AlarmBridgeContract.EXTRA_ENABLED, false) ?: false
                        val ok = updateAlarm(context, cl, id, hour, minutes, enabled)
                        Bundle().apply { putBoolean(AlarmBridgeContract.EXTRA_OK, ok) }
                    }
                }

                AlarmBridgeContract.METHOD_DELETE -> {
                    val config = HookConfig.current()
                    if (!config.alarmSync || !config.alarmWatchControl) {
                        Bundle().apply {
                            putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                            putString(AlarmBridgeContract.EXTRA_ERROR, "watch_control_disabled")
                        }
                    } else {
                        val id = extras?.getInt(AlarmBridgeContract.EXTRA_ALARM_ID, -1) ?: -1
                        val ok = deleteAlarm(context, cl, id)
                        Bundle().apply { putBoolean(AlarmBridgeContract.EXTRA_OK, ok) }
                    }
                }

                AlarmBridgeContract.METHOD_DISMISS -> {
                    val config = HookConfig.current()
                    if (!config.alarmSync || !config.alarmAlertSync) {
                        Bundle().apply {
                            putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                            putString(AlarmBridgeContract.EXTRA_ERROR, "alert_sync_disabled")
                        }
                    } else {
                        val ok = controlRingingAlarm(context, cl, dismiss = true)
                        Bundle().apply { putBoolean(AlarmBridgeContract.EXTRA_OK, ok) }
                    }
                }

                AlarmBridgeContract.METHOD_SNOOZE -> {
                    val config = HookConfig.current()
                    if (!config.alarmSync || !config.alarmAlertSync) {
                        Bundle().apply {
                            putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                            putString(AlarmBridgeContract.EXTRA_ERROR, "alert_sync_disabled")
                        }
                    } else {
                        val ok = controlRingingAlarm(context, cl, dismiss = false)
                        Bundle().apply { putBoolean(AlarmBridgeContract.EXTRA_OK, ok) }
                    }
                }

                else -> Bundle().apply {
                    putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                    putString(AlarmBridgeContract.EXTRA_ERROR, "unknown_method:$method")
                }
            }
        } catch (t: Throwable) {
            HookLog.e("DeskClock bridge call failed ($method)", t)
            Bundle().apply {
                putBoolean(AlarmBridgeContract.EXTRA_OK, false)
                putString(AlarmBridgeContract.EXTRA_ERROR, t.message ?: t.javaClass.simpleName)
            }
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun installAlarmProviderMutationHooks(cl: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(ALARM_PROVIDER_CLASS, cl) ?: return
        for (methodName in listOf("insert", "update", "delete")) {
            for (method in Reflect.findMethods(providerCls, methodName)) {
                safely("hook DeskClock AlarmProvider.$methodName") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        safely("DeskClock AlarmProvider.$methodName notify") {
                            val uri = chain.args.firstOrNull() as? Uri ?: return@safely
                            if (uri.pathSegments.firstOrNull() != "alarm") return@safely
                            val provider = chain.thisObject as? ContentProvider
                            val ctx = provider?.context?.applicationContext ?: provider?.context ?: hostApp
                                ?: return@safely
                            scheduleListChangedPush(ctx, cl)
                        }
                        result
                    }
                }
            }
        }
    }

    private fun installAlarmServiceAlertHooks(cl: ClassLoader) {
        val serviceCls = Reflect.loadClassOrNull(ALARM_SERVICE_CLASS, cl) ?: run {
            HookLog.e("DeskClock $ALARM_SERVICE_CLASS not found, alert hooks skipped")
            return
        }

        val handleAlarmMethods = Reflect.findMethods(serviceCls, "handleAlarm")
        if (handleAlarmMethods.isEmpty()) {
            HookLog.e("DeskClock $ALARM_SERVICE_CLASS.handleAlarm not found")
        }
        val getCurrentAlarmMethod = runOrNull { Reflect.findMethodExact(serviceCls, "getCurrentAlarm") }
        for (method in handleAlarmMethods) {
            safely("hook DeskClock AlarmService.handleAlarm") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    safely("DeskClock AlarmService.handleAlarm notify") {
                        val service = chain.thisObject as? Context ?: return@safely
                        val alarmObj = chain.args.firstOrNull() ?: return@safely
                        if (getCurrentAlarmMethod != null &&
                            runOrNull { getCurrentAlarmMethod.invoke(null) } == null
                        ) {
                            HookLog.i("DeskClock AlarmService.handleAlarm ignored (no active currentAlarm)")
                            return@safely
                        }
                        val bridgeAlarm = extractBridgeAlarm(
                            context = service,
                            cl = cl,
                            alarmObj = alarmObj,
                            sortOrder = 0,
                            forceActive = true,
                        ) ?: run {
                            HookLog.e("DeskClock AlarmService.handleAlarm failed to extract alarm")
                            return@safely
                        }
                        if (bridgeAlarm.id == TIMER_ALARM_ID) return@safely
                        activeRingingAlarmId.set(bridgeAlarm.id)
                        val config = HookConfig.current()
                        if (!config.alarmSync || !config.alarmAlertSync) return@safely
                        HookLog.i(
                            "DeskClock alarm ringing id=${bridgeAlarm.id} " +
                                "${bridgeAlarm.hour}:${bridgeAlarm.minutes} alertTime=${bridgeAlarm.alertTime}",
                        )
                        sendToPlugin(
                            context = service,
                            action = AlarmBridgeContract.ACTION_ALARM_ALERT_STARTED,
                            highPriority = true,
                        ) {
                            putExtra(AlarmBridgeContract.EXTRA_ALARM_JSON, AlarmJsonCodec.encodeToString(bridgeAlarm))
                        }
                    }
                    result
                }
            }
        }

        for (methodName in listOf("stop", "onDestroy")) {
            for (method in Reflect.findMethods(serviceCls, methodName)) {
                safely("hook DeskClock AlarmService.$methodName") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        safely("DeskClock AlarmService.$methodName notify") {
                            val stoppedId = activeRingingAlarmId.getAndSet(NO_ACTIVE_ALARM)
                            if (stoppedId == NO_ACTIVE_ALARM) return@safely
                            val service = chain.thisObject as? Context ?: hostApp ?: return@safely
                            val config = HookConfig.current()
                            if (!config.alarmSync || !config.alarmAlertSync) return@safely
                            HookLog.i("DeskClock alarm stopped id=$stoppedId via $methodName")
                            sendToPlugin(
                                context = service,
                                action = AlarmBridgeContract.ACTION_ALARM_ALERT_STOPPED,
                                highPriority = true,
                            ) {
                                putExtra(AlarmBridgeContract.EXTRA_ALARM_ID, stoppedId)
                                putExtra(AlarmBridgeContract.EXTRA_REASON, methodName)
                            }
                        }
                        result
                    }
                }
            }
        }
    }

    private fun scheduleListChangedPush(context: Context, cl: ClassLoader) {
        if (!HookConfig.current().alarmSync) return
        val appContext = context.applicationContext ?: context
        synchronized(debounceLock) {
            pendingListPush?.cancel(false)
            pendingListPush = debounceExecutor.schedule(
                {
                    safely("DeskClock push alarm list") {
                        if (!HookConfig.current().alarmSync) return@safely
                        val alarms = readAllAlarms(appContext, cl)
                        HookLog.i("DeskClock alarm list changed, pushing ${alarms.size} alarms")
                        sendToPlugin(appContext, AlarmBridgeContract.ACTION_ALARM_LIST_CHANGED) {
                            putExtra(
                                AlarmBridgeContract.EXTRA_ALARMS_JSON,
                                AlarmJsonCodec.encodeList(alarms),
                            )
                        }
                    }
                },
                LIST_CHANGE_DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private fun readAllAlarms(context: Context, cl: ClassLoader): List<BridgeAlarm> {
        val helperCls = Reflect.loadClass(ALARM_HELPER_CLASS, cl)
        val alarmCls = Reflect.loadClass(ALARM_CLASS, cl)
        val alarmCtor = Reflect.findConstructorExact(alarmCls, Cursor::class.java)
        val getCursor = Reflect.findMethodExact(helperCls, "getAlarmsCursor", ContentResolver::class.java)
        val cursor = getCursor.invoke(null, context.contentResolver) as? Cursor ?: return emptyList()
        val snoozeMin = readSnoozeMinutes(context, cl)
        val out = ArrayList<BridgeAlarm>()
        cursor.use { c ->
            var idx = 0
            while (c.moveToNext()) {
                val alarmObj = alarmCtor.newInstance(c)
                val item = extractBridgeAlarm(context, cl, alarmObj, sortOrder = idx, snoozeMin = snoozeMin)
                if (item != null && item.id != TIMER_ALARM_ID) {
                    out.add(item)
                    idx++
                }
            }
        }
        return out
    }

    private fun readAlarmById(context: Context, cl: ClassLoader, id: Int): BridgeAlarm? {
        val helperCls = Reflect.loadClass(ALARM_HELPER_CLASS, cl)
        val getAlarm = Reflect.findMethodExact(
            helperCls,
            "getAlarm",
            ContentResolver::class.java,
            Int::class.javaPrimitiveType!!,
        )
        val alarmObj = getAlarm.invoke(null, context.contentResolver, id) ?: return null
        return extractBridgeAlarm(context, cl, alarmObj, sortOrder = 0)
    }

    private fun extractBridgeAlarm(
        context: Context,
        cl: ClassLoader,
        alarmObj: Any,
        sortOrder: Int,
        snoozeMin: Int = readSnoozeMinutes(context, cl),
        forceActive: Boolean = false,
    ): BridgeAlarm? {
        val id = (Reflect.getObjectField(alarmObj, "id") as? Int) ?: return null
        val hour = (Reflect.getObjectField(alarmObj, "hour") as? Int) ?: 0
        val minutes = (Reflect.getObjectField(alarmObj, "minutes") as? Int) ?: 0
        val enabled = (Reflect.getObjectField(alarmObj, "enabled") as? Boolean) ?: false
        val rawTime = (Reflect.getObjectField(alarmObj, "time") as? Long) ?: 0L
        val vibrate = (Reflect.getObjectField(alarmObj, "vibrate") as? Boolean) ?: true
        val silent = (Reflect.getObjectField(alarmObj, "silent") as? Boolean) ?: false
        val label = (Reflect.getObjectField(alarmObj, "label") as? String).orEmpty()
        val daysObj = Reflect.getObjectField(alarmObj, "daysOfWeek")
        val daysOfWeek = runOrNull { daysObj?.let { Reflect.callMethod(it, "getCoded") as? Int } } ?: 0

        // Snoozed one-time alarms have enabled=false in DeskClock DB after their first ring;
        // forceActive preserves active ringing state and trigger timestamp when pushing alerts.
        val effectiveEnabled = forceActive || enabled
        val alertTime = when {
            !effectiveEnabled -> -1L
            rawTime > 0L -> rawTime
            else -> calculateNextAlertTime(context, cl, alarmObj)
                .takeIf { it > 0L }
                ?: if (forceActive) System.currentTimeMillis() else -1L
        }

        return BridgeAlarm(
            id = id,
            hour = hour,
            minutes = minutes,
            daysOfWeek = daysOfWeek,
            alertTime = alertTime,
            enabled = effectiveEnabled,
            label = label,
            vibrate = vibrate,
            silent = silent,
            snoozeMinutes = snoozeMin,
            sortOrder = sortOrder,
        )
    }

    private fun calculateNextAlertTime(context: Context, cl: ClassLoader, alarmObj: Any): Long =
        runOrNull {
            val helperCls = Reflect.loadClass(ALARM_HELPER_CLASS, cl)
            val alarmCls = Reflect.loadClass(ALARM_CLASS, cl)
            val calc = Reflect.findMethodExact(
                helperCls,
                "calculateAlarmTime",
                Context::class.java,
                alarmCls,
            )
            (calc.invoke(null, context, alarmObj) as? Long) ?: -1L
        } ?: -1L

    private fun readSnoozeMinutes(context: Context, cl: ClassLoader): Int =
        runOrNull {
            val utilCls = Reflect.loadClass(UTIL_CLASS, cl)
            val method = Reflect.findMethodExact(utilCls, "getSnoozeMinutes", Context::class.java)
            (method.invoke(null, context) as? Int)?.takeIf { it > 0 }
        } ?: 10

    private fun updateAlarm(
        context: Context,
        cl: ClassLoader,
        id: Int,
        hour: Int,
        minutes: Int,
        enabled: Boolean,
    ): Boolean {
        if (id < 0) return false
        val helperCls = Reflect.loadClass(ALARM_HELPER_CLASS, cl)
        val alarmCls = Reflect.loadClass(ALARM_CLASS, cl)
        val getAlarm = Reflect.findMethodExact(
            helperCls,
            "getAlarm",
            ContentResolver::class.java,
            Int::class.javaPrimitiveType!!,
        )
        val alarmObj = getAlarm.invoke(null, context.contentResolver, id) ?: return false
        val oldHour = (Reflect.getObjectField(alarmObj, "hour") as? Int) ?: -1
        val oldMinutes = (Reflect.getObjectField(alarmObj, "minutes") as? Int) ?: -1
        val timeChanged = hour in 0..23 && minutes in 0..59 && (hour != oldHour || minutes != oldMinutes)

        if (timeChanged) {
            Reflect.setObjectField(alarmObj, "hour", hour)
            Reflect.setObjectField(alarmObj, "minutes", minutes)
            Reflect.setObjectField(alarmObj, "enabled", enabled)
            val setAlarm = Reflect.findMethodExact(helperCls, "setAlarm", Context::class.java, alarmCls)
            setAlarm.invoke(null, context, alarmObj)
            HookLog.i("DeskClock updated alarm id=$id time=$hour:$minutes enabled=$enabled")
        } else {
            val enableAlarm = Reflect.findMethodExact(
                helperCls,
                "enableAlarm",
                Context::class.java,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
            )
            enableAlarm.invoke(null, context, id, enabled)
            HookLog.i("DeskClock toggled alarm id=$id enabled=$enabled")
        }
        return true
    }

    private fun deleteAlarm(context: Context, cl: ClassLoader, id: Int): Boolean {
        if (id < 0) return false
        val helperCls = Reflect.loadClass(ALARM_HELPER_CLASS, cl)
        val deleteMethod = Reflect.findMethodExact(
            helperCls,
            "deleteAlarm",
            Context::class.java,
            Array<Int>::class.java,
        )
        deleteMethod.invoke(null, context, arrayOf(id))
        HookLog.i("DeskClock deleted alarm id=$id")
        return true
    }

    private fun controlRingingAlarm(context: Context, cl: ClassLoader, dismiss: Boolean): Boolean {
        val serviceCls = Reflect.loadClass(ALARM_SERVICE_CLASS, cl)
        val getCurrent = Reflect.findMethodExact(serviceCls, "getCurrentAlarm")
        val current = getCurrent.invoke(null) ?: run {
            HookLog.i("DeskClock controlRingingAlarm(dismiss=$dismiss): no active alarm")
            return false
        }
        val id = (Reflect.getObjectField(current, "id") as? Int) ?: return false
        if (id == TIMER_ALARM_ID) return false

        val action = if (dismiss) {
            ACTION_ALARM_DISMISS_FROM_ADDITIONS
        } else {
            ACTION_ALARM_SNOOZE_FROM_ADDITIONS
        }
        val intent = Intent(action).apply {
            setPackage(PackageNames.DESKCLOCK)
            putExtra(EXTRA_CONSOLE_ALARM_ID, id)
        }
        context.sendBroadcast(intent)
        HookLog.i("DeskClock sent $action for ringing alarm id=$id")
        return true
    }

    private fun sendToPlugin(
        context: Context,
        action: String,
        highPriority: Boolean = false,
        extras: Intent.() -> Unit = {},
    ) {
        for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
            safely("send DeskClock broadcast $action -> $pluginPkg") {
                val intent = Intent(action).apply {
                    setPackage(pluginPkg)
                    if (highPriority) {
                        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    }
                    extras()
                }
                BridgeBroadcasts.send(context, intent)
            }
        }
    }
}
