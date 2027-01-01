package com.alfred.wearbridge.hook.alarm

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import com.alfred.wearbridge.core.alarm.AlarmJsonCodec
import com.alfred.wearbridge.core.alarm.AlarmProtocolMapper
import com.alfred.wearbridge.core.alarm.BridgeAlarm
import com.alfred.wearbridge.core.alarm.SamsungAlarmPayload
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.hook.runtime.ClockBridgeTarget
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin`) alarm sync bridge.
 *
 * Restores Samsung's native `AlarmCompanion` pipeline on non-Samsung phones by:
 * 1. Spoofing `ClockPackageInfo` as installed (version 1210000000) so `AlarmCompanion.initInternal`
 *    runs and advertises `/c_alarm/clockpackage_info` to the watch.
 * 2. Forcing `AlarmNotificationSettings.getAlarmAppEnable()` to `true` so alert pushes and
 *    `/c_alarm/noti_map` are never suppressed for missing Samsung Clock.
 * 3. Backing `AlarmDataUtil.getAllAlarmsData()` / `getAlarmData()` with Xiaomi DeskClock alarms
 *    fetched synchronously over `DeskClockAlarmHook`'s `AdditionProvider` Binder bridge.
 * 4. Intercepting watch commands in `AlarmSyncService.onMessageReceived` (`/w_alarm/dismiss`,
 *    `/w_alarm/snooze`, `/w_alarm/update`, `/w_alarm/delete`, `/w_alarm/edit`, `/w_alarm/set`).
 * 5. Receiving live list-change and ringing broadcasts from DeskClock and pushing them through
 *    Samsung's native `DataLayerUtil` to the Galaxy Watch.
 */
internal object WatchAlarmHook {
    private const val CLOCK_INFO_CLASS =
        "com.samsung.android.companionapps.alarm.model.ClockPackageInfo"
    private const val CLOCK_INFO_COMPANION_CLASS = "$CLOCK_INFO_CLASS\$Companion"
    private const val NOTI_SETTINGS_CLASS =
        "com.samsung.android.companionapps.alarm.model.AlarmNotificationSettings"
    private const val ALARM_DATA_UTIL_CLASS =
        "com.samsung.android.companionapps.alarm.util.AlarmDataUtil"
    private const val ALARM_DATA_UTIL_COMPANION_CLASS = "$ALARM_DATA_UTIL_CLASS\$Companion"
    private const val ALARM_ITEM_MODEL_CLASS =
        "com.samsung.android.companionapps.alarm.model.AlarmItemModel"
    private const val ALARM_SYNC_SERVICE_CLASS =
        "com.samsung.android.companionapps.alarm.sync.AlarmSyncService"
    private const val DATA_LAYER_UTIL_CLASS =
        "com.samsung.android.companionapps.alarm.sync.DataLayerUtil"
    private const val DATA_LAYER_UTIL_COMPANION_CLASS = "$DATA_LAYER_UTIL_CLASS\$Companion"

    private const val PATH_WATCH_ALARM_DISMISS = "/w_alarm/dismiss"
    private const val PATH_WATCH_ALARM_SNOOZE = "/w_alarm/snooze"
    private const val PATH_WATCH_ALARM_UPDATE = "/w_alarm/update"
    private const val PATH_WATCH_ALARM_DELETE = "/w_alarm/delete"
    private const val PATH_WATCH_ALARM_EDIT = "/w_alarm/edit"
    private const val PATH_WATCH_ALARM_SET = "/w_alarm/set"

    private const val ACTION_DESKCLOCK_NEW_ALARM = "com.android.deskclock.shortcut.NEW_ALARM"
    private const val ALARM_STOP_MSG_ID = "alarm-alert-ind"
    private const val LIST_REPORT_THROTTLE_MS = 3_000L

    private val earlyInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val latestSnapshot = AtomicReference<List<BridgeAlarm>?>(null)

    @Volatile
    private var lastListReportAt = 0L

    private val worker
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.worker

    private fun activeClockTarget(context: Context? = null): ClockBridgeTarget? {
        if (!HookConfig.current().alarmSync) return null
        return HookCapabilities.resolveClockBridge(context)
    }

    private fun isBridgeActive(context: Context? = null): Boolean =
        activeClockTarget(context) != null

    /**
     * Installs AlarmCompanion hooks during `onPackageReady` (before `Application.onCreate()`
     * launches `CompanionAppsApplication.createInSubThread()` -> `AlarmCompanion.init()`).
     */
    fun installEarly(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!earlyInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        installClockPackageInfoHook(cl)
        installNotificationSettingsHook(cl)
        installAlarmDataUtilHooks(cl)
        installAlarmSyncServiceHook(cl)
        HookLog.i("watch alarm early hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        HookCapabilities.primeClockFallback(app)
        installEarly(target)
        registerBridgeReceiver(app, target.classLoader)
    }

    private fun installClockPackageInfoHook(cl: ClassLoader) {
        val companionCls = Reflect.loadClassOrNull(CLOCK_INFO_COMPANION_CLASS, cl) ?: run {
            HookLog.i("ClockPackageInfo.Companion not found, alarm hook skipped")
            return
        }
        val initInfo = runOrNull {
            Reflect.findMethodExact(companionCls, "initInfo", Context::class.java)
        } ?: return

        safely("hook ClockPackageInfo.initInfo") {
            HookRuntime.hook(initInfo).intercept { chain ->
                val result = chain.proceed()
                val ctx = chain.args.firstOrNull() as? Context
                if (isBridgeActive(ctx)) {
                    safely("spoof ClockPackageInfo") {
                        val companion = chain.thisObject ?: return@safely
                        val info = Reflect.callMethod(companion, "getINSTANCE") ?: return@safely
                        spoofClockInfoIfNeeded(info)
                    }
                }
                result
            }
        }
    }

    private fun spoofClockInfoIfNeeded(info: Any) {
        val installed = runOrNull { Reflect.callMethod(info, "isInstalled") as? Boolean }
            ?: runOrNull { Reflect.getObjectField(info, "isInstalled") as? Boolean }
            ?: false
        if (installed) return
        Reflect.setObjectField(info, "isInstalled", true)
        Reflect.setObjectField(info, "versionCode", AlarmBridgeContract.SPOOFED_CLOCK_VERSION_CODE)
        Reflect.setObjectField(info, "longVersionCode", AlarmBridgeContract.SPOOFED_CLOCK_LONG_VERSION_CODE)
        Reflect.setObjectField(info, "lastSyncTime", System.currentTimeMillis())
        HookLog.i("spoofed ClockPackageInfo installed=true v=${AlarmBridgeContract.SPOOFED_CLOCK_VERSION_CODE}")
    }

    private fun installNotificationSettingsHook(cl: ClassLoader) {
        val cls = Reflect.loadClassOrNull(NOTI_SETTINGS_CLASS, cl) ?: return
        for (method in Reflect.findMethods(cls, "getAlarmAppEnable")) {
            safely("hook AlarmNotificationSettings.getAlarmAppEnable") {
                HookDsl.hookForceTrueWhen(method) { isBridgeActive() }
            }
        }
    }

    private fun installAlarmDataUtilHooks(cl: ClassLoader) {
        val utilCls = Reflect.loadClassOrNull(ALARM_DATA_UTIL_CLASS, cl) ?: return
        val companionCls = Reflect.loadClassOrNull(ALARM_DATA_UTIL_COMPANION_CLASS, cl) ?: return

        // Avoid registering a ContentObserver on nonexistent Samsung Clock URI.
        for (method in Reflect.findMethods(companionCls, "registerObserver")) {
            safely("hook AlarmDataUtil.registerObserver") {
                HookRuntime.hook(method).intercept { chain ->
                    val ctx = chain.args.firstOrNull() as? Context
                    if (isBridgeActive(ctx)) {
                        HookLog.i("AlarmDataUtil.registerObserver bypassed (using DeskClock bridge)")
                        Unit
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        // Supply DeskClock alarms whenever AlarmCompanion initializes or refreshes DataLayer.
        for (method in Reflect.findMethods(companionCls, "getAllAlarmsData")) {
            safely("hook AlarmDataUtil.getAllAlarmsData") {
                HookRuntime.hook(method).intercept { chain ->
                    val context = chain.args.firstOrNull() as? Context
                    if (!isBridgeActive(context)) return@intercept chain.proceed()
                    if (context == null) return@intercept ArrayList<Any>()
                    val alarms = queryDeskClockAlarms(context) ?: latestSnapshot.get().orEmpty()
                    val nowMs = System.currentTimeMillis()
                    val models = ArrayList<Any>(alarms.size)
                    for (alarm in alarms) {
                        buildSamsungAlarmItem(cl, AlarmProtocolMapper.toSamsung(alarm, nowMs))
                            ?.let(models::add)
                    }
                    runOrNull { Reflect.setStaticObjectField(utilCls, "mCacheAlarmList", models) }
                    HookLog.i("AlarmDataUtil.getAllAlarmsData bridged ${models.size} alarms")
                    models
                }
            }
        }

        for (method in Reflect.findMethods(companionCls, "getAlarmData")) {
            safely("hook AlarmDataUtil.getAlarmData") {
                HookRuntime.hook(method).intercept { chain ->
                    val context = chain.args.getOrNull(0) as? Context
                    if (!isBridgeActive(context)) return@intercept chain.proceed()
                    if (context == null) return@intercept null
                    val alarmId = chain.args.getOrNull(1) as? Int ?: return@intercept null
                    val alarm = queryDeskClockAlarm(context, alarmId) ?: return@intercept null
                    buildSamsungAlarmItem(
                        cl,
                        AlarmProtocolMapper.toSamsung(alarm, System.currentTimeMillis()),
                    )
                }
            }
        }
    }

    private fun installAlarmSyncServiceHook(cl: ClassLoader) {
        val serviceCls = Reflect.loadClassOrNull(ALARM_SYNC_SERVICE_CLASS, cl) ?: return
        for (method in Reflect.findMethods(serviceCls, "onMessageReceived")) {
            safely("hook AlarmSyncService.onMessageReceived") {
                HookRuntime.hook(method).intercept { chain ->
                    val service = chain.thisObject as? Context ?: return@intercept chain.proceed()
                    if (!isBridgeActive(service)) return@intercept chain.proceed()
                    val event = chain.args.firstOrNull() ?: return@intercept chain.proceed()
                    val path = runOrNull { Reflect.callMethod(event, "getPath") as? String }
                        ?: return@intercept chain.proceed()

                    if (handleWatchAlarmMessage(service, cl, path, event)) {
                        Unit
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    /** Returns `true` when the message path was handled by WearBridge. */
    private fun handleWatchAlarmMessage(
        service: Context,
        cl: ClassLoader,
        path: String,
        event: Any,
    ): Boolean {
        val appContext = service.applicationContext ?: service
        val payload = runOrNull {
            val bytes = Reflect.callMethod(event, "getData") as? ByteArray ?: ByteArray(0)
            String(bytes, Charsets.UTF_8)
        }.orEmpty()
        val config = HookConfig.current()

        return when (path) {
            PATH_WATCH_ALARM_DISMISS -> {
                if (config.alarmAlertSync) {
                    worker.execute {
                        safely("watch dismiss alarm") {
                            val ok = callDeskClock(appContext, AlarmBridgeContract.METHOD_DISMISS)
                                ?.getBoolean(AlarmBridgeContract.EXTRA_OK, false) == true
                            HookLog.i("watch dismissed phone alarm ok=$ok")
                            if (ok) {
                                BridgeEmitter.sendStatus(
                                    appContext,
                                    StatusKind.ALARM_WATCH_TO_PHONE,
                                    "手表已关闭手机响铃闹钟",
                                )
                            }
                        }
                    }
                }
                true
            }

            PATH_WATCH_ALARM_SNOOZE -> {
                if (config.alarmAlertSync) {
                    worker.execute {
                        safely("watch snooze alarm") {
                            val ok = callDeskClock(appContext, AlarmBridgeContract.METHOD_SNOOZE)
                                ?.getBoolean(AlarmBridgeContract.EXTRA_OK, false) == true
                            HookLog.i("watch snoozed phone alarm ok=$ok")
                            if (ok) {
                                BridgeEmitter.sendStatus(
                                    appContext,
                                    StatusKind.ALARM_WATCH_TO_PHONE,
                                    "手表已将手机闹钟贪睡",
                                )
                            }
                        }
                    }
                }
                true
            }

            PATH_WATCH_ALARM_UPDATE -> {
                val update = AlarmJsonCodec.decodeWatchUpdate(payload)
                if (update == null) {
                    HookLog.i("invalid /w_alarm/update payload: $payload")
                    return true
                }
                worker.execute {
                    safely("watch update alarm") {
                        if (!config.alarmWatchControl) {
                            HookLog.i("watch update rejected: alarmWatchControl disabled")
                            invokeRefreshAlarmData(appContext, cl)
                            return@safely
                        }
                        val extras = Bundle().apply {
                            putInt(AlarmBridgeContract.EXTRA_ALARM_ID, update.alarmId)
                            putInt(AlarmBridgeContract.EXTRA_HOUR, update.hour)
                            putInt(AlarmBridgeContract.EXTRA_MINUTES, update.minutes)
                            putBoolean(AlarmBridgeContract.EXTRA_ENABLED, update.enabled)
                        }
                        val ok = callDeskClock(appContext, AlarmBridgeContract.METHOD_UPDATE, extras = extras)
                            ?.getBoolean(AlarmBridgeContract.EXTRA_OK, false) == true
                        val timeText = AlarmProtocolMapper.formatTime(update.hour, update.minutes)
                        val stateText = if (update.enabled) "开启" else "关闭"
                        HookLog.i("watch updated alarm id=${update.alarmId} $timeText enabled=${update.enabled} ok=$ok")
                        if (ok) {
                            BridgeEmitter.sendStatus(
                                appContext,
                                StatusKind.ALARM_WATCH_TO_PHONE,
                                "手表已更新手机闹钟 $timeText（$stateText）",
                            )
                        }
                    }
                }
                true
            }

            PATH_WATCH_ALARM_DELETE -> {
                val alarmId = payload.trim().toIntOrNull() ?: return true
                worker.execute {
                    safely("watch delete alarm") {
                        if (!config.alarmWatchControl) {
                            HookLog.i("watch delete rejected: alarmWatchControl disabled")
                            invokeRefreshAlarmData(appContext, cl)
                            return@safely
                        }
                        val extras = Bundle().apply {
                            putInt(AlarmBridgeContract.EXTRA_ALARM_ID, alarmId)
                        }
                        val ok = callDeskClock(appContext, AlarmBridgeContract.METHOD_DELETE, extras = extras)
                            ?.getBoolean(AlarmBridgeContract.EXTRA_OK, false) == true
                        HookLog.i("watch deleted alarm id=$alarmId ok=$ok")
                        invokeRefreshAlarmData(appContext, cl)
                        if (ok) {
                            BridgeEmitter.sendStatus(
                                appContext,
                                StatusKind.ALARM_WATCH_TO_PHONE,
                                "手表已删除手机闹钟 #$alarmId",
                            )
                        }
                    }
                }
                true
            }

            PATH_WATCH_ALARM_EDIT -> {
                openDeskClock(appContext, createNew = false)
                true
            }

            PATH_WATCH_ALARM_SET -> {
                openDeskClock(appContext, createNew = true)
                true
            }

            else -> false
        }
    }

    private fun registerBridgeReceiver(app: Application, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(AlarmBridgeContract.ACTION_ALARM_LIST_CHANGED)
            addAction(AlarmBridgeContract.ACTION_ALARM_ALERT_STARTED)
            addAction(AlarmBridgeContract.ACTION_ALARM_ALERT_STOPPED)
            addAction(AlarmBridgeContract.ACTION_ALARM_SYNC_NOW)
        }
        val registered = HookDsl.registerExportedReceiverHandle(
            context = app,
            filter = filter,
            logLabel = "watch alarm bridge",
            allowedPackages = setOf(PackageNames.DESKCLOCK, PackageNames.MODULE),
            allowPrivilegedShell = true,
        ) { receiver, context, intent ->
            val action = intent?.action ?: return@registerExportedReceiverHandle
            val ctx = context?.applicationContext ?: app
            if (!isBridgeActive(ctx)) return@registerExportedReceiverHandle
            when (action) {
                AlarmBridgeContract.ACTION_ALARM_LIST_CHANGED ->
                    onDeskClockListChanged(ctx, cl, intent, receiver.goAsync())

                AlarmBridgeContract.ACTION_ALARM_ALERT_STARTED ->
                    onDeskClockAlertStarted(ctx, cl, intent, receiver.goAsync())

                AlarmBridgeContract.ACTION_ALARM_ALERT_STOPPED ->
                    onDeskClockAlertStopped(ctx, cl, intent, receiver.goAsync())

                AlarmBridgeContract.ACTION_ALARM_SYNC_NOW ->
                    onManualSyncRequested(ctx, cl, receiver.goAsync())
            }
        }
        if (registered == null) {
            receiverRegistered.set(false)
        } else {
            HookLog.i("watch alarm bridge receiver registered")
        }
    }

    private fun dispatchAsync(
        pendingResult: BroadcastReceiver.PendingResult,
        label: String,
        block: () -> Unit,
    ) {
        try {
            worker.execute {
                try {
                    safely(label, block)
                } finally {
                    ignoreErrors { pendingResult.finish() }
                }
            }
        } catch (t: Throwable) {
            HookLog.e("$label dispatch failed", t)
            ignoreErrors { pendingResult.finish() }
        }
    }

    private fun onDeskClockListChanged(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        val json = intent.getStringExtra(AlarmBridgeContract.EXTRA_ALARMS_JSON)
        val pushed = if (!json.isNullOrBlank()) AlarmJsonCodec.decodeList(json) else null
        if (pushed != null) {
            latestSnapshot.set(pushed)
        }
        dispatchAsync(pendingResult, "refresh alarm list to watch") {
            ensureClockInfoSpoofed(context, cl)
            if (!invokeRefreshAlarmData(context, cl)) return@dispatchAsync
            val now = System.currentTimeMillis()
            if (now - lastListReportAt > LIST_REPORT_THROTTLE_MS) {
                lastListReportAt = now
                val count = pushed?.size ?: latestSnapshot.get()?.size
                val countText = if (count != null) "（共 $count 个）" else ""
                BridgeEmitter.sendStatus(
                    context,
                    StatusKind.ALARM_PHONE_TO_WATCH,
                    "手机闹钟变化，已同步到手表$countText",
                )
            }
        }
    }

    private fun onDeskClockAlertStarted(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        if (!HookConfig.current().alarmAlertSync) {
            ignoreErrors { pendingResult.finish() }
            return
        }
        val alarm = AlarmJsonCodec.decode(intent.getStringExtra(AlarmBridgeContract.EXTRA_ALARM_JSON))
            ?: run {
                HookLog.e("onDeskClockAlertStarted ignored: missing or invalid alarm_json")
                ignoreErrors { pendingResult.finish() }
                return
            }
        dispatchAsync(pendingResult, "push alarm alert started to watch") {
            ensureClockInfoSpoofed(context, cl)
            val model = buildSamsungAlarmItem(
                cl,
                AlarmProtocolMapper.toSamsung(alarm, System.currentTimeMillis()),
            ) ?: return@dispatchAsync
            val dataLayer = getDataLayerCompanion(cl) ?: return@dispatchAsync
            val method = Reflect.findMatchingMethod(dataLayer.javaClass) {
                it.name == "sendMessageAlarmStartedAndInsertRecord" && it.parameterCount == 3
            } ?: error("sendMessageAlarmStartedAndInsertRecord not found")
            val timeText = AlarmProtocolMapper.formatTime(alarm.hour, alarm.minutes)
            val listener = createTaskSuccessListener(
                cl,
                method.parameterTypes[2],
                "alarm alert started id=${alarm.id} ($timeText)",
            )
            method.invoke(dataLayer, context, model, listener)
            HookLog.i("pushed ringing alarm id=${alarm.id} $timeText to watch")
            BridgeEmitter.sendStatus(
                context,
                StatusKind.ALARM_PHONE_TO_WATCH,
                "手机闹钟响铃（$timeText），已推送到手表",
            )
        }
    }

    private fun onDeskClockAlertStopped(
        context: Context,
        cl: ClassLoader,
        intent: Intent,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        if (!HookConfig.current().alarmAlertSync) {
            ignoreErrors { pendingResult.finish() }
            return
        }
        val alarmId = intent.getIntExtra(AlarmBridgeContract.EXTRA_ALARM_ID, -1)
        dispatchAsync(pendingResult, "push alarm alert stopped to watch") {
            val dataLayer = getDataLayerCompanion(cl) ?: return@dispatchAsync
            val method = Reflect.findMatchingMethod(dataLayer.javaClass) {
                it.name == "sendMessageToOnlyNotificationEnabledAlarmStopped" && it.parameterCount == 3
            } ?: error("sendMessageToOnlyNotificationEnabledAlarmStopped not found")
            val listener = createTaskSuccessListener(
                cl,
                method.parameterTypes[2],
                "alarm alert stopped id=$alarmId",
            )
            val stopPayload = JSONObject()
                .put("msgId", ALARM_STOP_MSG_ID)
                .put("id", -1)
                .toString()
            method.invoke(dataLayer, context, stopPayload, listener)
            HookLog.i("pushed alarm stopped (id=$alarmId) to watch")
            BridgeEmitter.sendStatus(
                context,
                StatusKind.ALARM_PHONE_TO_WATCH,
                "手机闹钟已停止，已通知手表结束提醒",
            )
        }
    }

    private fun onManualSyncRequested(
        context: Context,
        cl: ClassLoader,
        pendingResult: BroadcastReceiver.PendingResult,
    ) {
        dispatchAsync(pendingResult, "manual full alarm sync") {
            ensureClockInfoSpoofed(context, cl)
            val dataLayer = getDataLayerCompanion(cl) ?: return@dispatchAsync
            Reflect.callMethod(dataLayer, "addClockPackageInfo", context)
            Reflect.callMethod(dataLayer, "initAlarmData", context)
            val count = latestSnapshot.get()?.size
            val suffix = if (count != null) "（共 $count 个）" else ""
            HookLog.i("manual full alarm sync completed$suffix")
            BridgeEmitter.sendStatus(
                context,
                StatusKind.ALARM_PHONE_TO_WATCH,
                "已手动全量同步手机闹钟到手表$suffix",
            )
        }
    }

    private fun ensureClockInfoSpoofed(context: Context, cl: ClassLoader) = safely("ensure ClockPackageInfo") {
        val clockInfoCls = Reflect.loadClassOrNull(CLOCK_INFO_CLASS, cl) ?: return@safely
        val companion = Reflect.getStaticFieldByType(
            clockInfoCls,
            setOf(CLOCK_INFO_COMPANION_CLASS),
        ) ?: run {
            HookLog.e("ClockPackageInfo companion not found on ${clockInfoCls.name}")
            return@safely
        }
        val info = runOrNull { Reflect.callMethod(companion, "getINSTANCE") }
        if (info == null) {
            Reflect.callMethod(companion, "initInfo", context)
        } else {
            spoofClockInfoIfNeeded(info)
        }
    }

    private fun invokeRefreshAlarmData(context: Context, cl: ClassLoader): Boolean {
        val dataLayer = getDataLayerCompanion(cl) ?: return false
        Reflect.callMethod(dataLayer, "refreshAlarmData", context)
        return true
    }

    private fun getDataLayerCompanion(cl: ClassLoader): Any? {
        val cls = Reflect.loadClassOrNull(DATA_LAYER_UTIL_CLASS, cl) ?: run {
            HookLog.e("$DATA_LAYER_UTIL_CLASS not found")
            return null
        }
        return Reflect.getStaticFieldByType(
            cls,
            setOf(DATA_LAYER_UTIL_COMPANION_CLASS, DATA_LAYER_UTIL_CLASS),
        ) ?: run {
            HookLog.e("DataLayerUtil companion not found on ${cls.name}")
            null
        }
    }

    private fun createTaskSuccessListener(
        cl: ClassLoader,
        listenerInterface: Class<*>,
        label: String,
    ): Any = Proxy.newProxyInstance(cl, arrayOf(listenerInterface)) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "WearBridgeTaskListener($label)"
            "onSuccess" -> {
                HookLog.i("$label delivered result=${args?.firstOrNull()}")
                null
            }
            else -> null
        }
    }

    private fun buildSamsungAlarmItem(cl: ClassLoader, payload: SamsungAlarmPayload): Any? = try {
        val cls = Reflect.loadClass(ALARM_ITEM_MODEL_CLASS, cl)
        val ctor = Reflect.findConstructorExact(
            cls,
            Int::class.javaPrimitiveType!!,
            String::class.java,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Long::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Long::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )
        ctor.newInstance(
            payload.alarmId,
            payload.alarmName,
            payload.alarmTime,
            payload.bedtimeAlarmTime,
            payload.enable,
            payload.snoozeActive,
            payload.alertTime,
            payload.snoozeDuration,
            payload.snoozeRepeat,
            payload.snoozeDoneCount,
            payload.alarmSoundType,
            payload.dailyBriefing,
            payload.repeatType,
            payload.sortOrder,
            payload.currentTime,
            payload.groupId,
        )
    } catch (t: Throwable) {
        HookLog.e("buildSamsungAlarmItem failed for id=${payload.alarmId}", t)
        null
    }

    private fun queryDeskClockAlarms(context: Context): List<BridgeAlarm>? {
        val bundle = callDeskClock(context, AlarmBridgeContract.METHOD_LIST) ?: return null
        if (!bundle.getBoolean(AlarmBridgeContract.EXTRA_OK, false)) {
            HookLog.i("DeskClock list query failed: ${bundle.getString(AlarmBridgeContract.EXTRA_ERROR)}")
            return null
        }
        val list = AlarmJsonCodec.decodeList(bundle.getString(AlarmBridgeContract.EXTRA_ALARMS_JSON))
        latestSnapshot.set(list)
        return list
    }

    private fun queryDeskClockAlarm(context: Context, alarmId: Int): BridgeAlarm? {
        val bundle = callDeskClock(context, AlarmBridgeContract.METHOD_GET, arg = alarmId.toString())
            ?: return null
        if (!bundle.getBoolean(AlarmBridgeContract.EXTRA_OK, false)) return null
        return AlarmJsonCodec.decode(bundle.getString(AlarmBridgeContract.EXTRA_ALARM_JSON))
    }

    private fun callDeskClock(
        context: Context,
        method: String,
        arg: String? = null,
        extras: Bundle? = null,
    ): Bundle? {
        val target = activeClockTarget(context) ?: return null
        return try {
            context.contentResolver.call(
                Uri.parse(target.bridgeUri),
                method,
                arg,
                extras,
            )
        } catch (t: Throwable) {
            HookLog.e(
                "DeskClock IPC call failed ($method, authority=${target.authority}): " +
                    "ensure ${target.packageName} is in LSPosed scope",
                t,
            )
            null
        }
    }

    private fun openDeskClock(context: Context, createNew: Boolean) = safely("open DeskClock") {
        val clockPkg = activeClockTarget(context)?.packageName ?: return@safely
        val intent = if (createNew) {
            Intent(ACTION_DESKCLOCK_NEW_ALARM).apply {
                setPackage(clockPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }.takeIf { it.resolveActivity(context.packageManager) != null }
        } else {
            null
        } ?: context.packageManager.getLaunchIntentForPackage(clockPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return@safely
        context.startActivity(intent)
    }
}
