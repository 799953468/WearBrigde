package com.alfred.wearbridge.hook.live

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.live.LiveBridgeCapability
import com.alfred.wearbridge.core.live.LiveBridgeContract
import com.alfred.wearbridge.core.live.LiveUpdateCategory
import com.alfred.wearbridge.core.live.LiveUpdatePayload
import com.alfred.wearbridge.core.live.LiveUpdateSourceKind
import com.alfred.wearbridge.hook.runtime.HookConfig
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Watch plugin hook bridging Xiaomi HyperOS Focus Notifications / Live Updates to Galaxy
 * Watch Now Bar and the Wear OS live-notification bridge.
 *
 * Verified against `_re/jadx_all` (`watchuniteplugin` / `waterplugin`):
 * 1. **Main process (`NowbarCompanion` / `NowbarManager` / `NowbarMessageSender`)**:
 *    - `NowbarCompanion.onConnectionStateChanged(Watch, ConnectionState)` propagates the connected
 *      watch `nodeId` to `NowbarManager.setWatchNodeId(String)`, which constructs
 *      `NowbarMessageSender(Context, String)` holding GMS `MessageClient` (sending Now Bar
 *      settings to `/wcs_extension/sysui/nowbar/settings`).
 *    - We capture `NowbarManager`, `NowbarMessageSender`, and `nodeId`, register a receiver for
 *      [LiveBridgeContract.ACTION_LIVE_UPDATE_PUSH] and [LiveBridgeContract.ACTION_LIVE_UPDATE_REMOVED],
 *      and bridge each active live card via BOTH:
 *      (a) a plugin-owned ongoing/promoted-ongoing notification tagged `wearable_sync` + marker
 *          extra [LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE] (which the `:persist` Wear OS
 *          Companion SDK routes to `/live_update/stream_item` on Wear OS 6 / Android 16+ or
 *          `/bridger/stream_item` on Wear OS 4-5), and
 *      (b) a best-effort structured DataLayer message on [LiveBridgeContract.WEAR_DATALAYER_LIVE_UPDATE_PATH]
 *          via `NowbarMessageSender.messageClient` (discovered by `(String, String, ByteArray)`
 *          signature without relying on obfuscated GMS method names).
 * 2. **`:persist` process (`NotificationBridgeApplication` / `NotificationChecker` / `NotificationUtil`)**:
 *    - `NotificationBridgeApplication.initCompanionSDK(Context)` initializes Wear Companion SDK
 *      with `LiveUpdatesBridgingConfiguration` (defaulting to power-optimized 5s / 5% spacing).
 *    - `NotificationChecker.checkIgnoreCase(Watch, StatusBarNotification)` drops ALL ongoing
 *      notifications via `NotificationUtil.isOnGoingNotification(StatusBarNotification)` except VoIP.
 *    - We allow notifications tagged with [LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE] through
 *      `NotificationUtil.isOnGoingNotification`, `NotificationChecker.checkIgnoreCase`,
 *      `NotificationChecker.isPluginNotification`, and `NotificationChecker.shouldSendToWatch`
 *      when `live_updates_bridge_enabled` is `true`.
 */
internal object WatchNowBarHook {
    private const val NOWBAR_COMPANION_CLASS =
        "com.samsung.android.companionservice.service.NowbarCompanion"
    private const val NOWBAR_MANAGER_CLASS =
        "com.samsung.android.companionservice.nowbar.NowbarManager"
    private const val NOWBAR_SENDER_CLASS =
        "com.samsung.android.companionservice.nowbar.message.NowbarMessageSender"
    private const val NOWBAR_RECEIVER_CLASS =
        "com.samsung.android.companionservice.nowbar.message.NowbarMessageReceiver"
    private const val NOTIFICATION_UTIL_CLASS =
        "com.samsung.android.companionservice.notificationbridge.utils.NotificationUtil"
    private const val NOTIFICATION_CHECKER_CLASS =
        "com.samsung.android.companionservice.notificationbridge.extender.NotificationChecker"
    private const val ACTION_CONTROL_FEATURE_CLASS =
        "com.samsung.android.companionservice.notificationbridge.extender.feature.ActionControlFeature"
    private const val PUT_DATA_REQUEST_CLASS =
        "com.google.android.gms.wearable.PutDataRequest"
    private const val NOTIFICATION_BRIDGE_APP_CLASS =
        "com.samsung.android.companionservice.notificationbridge.application.NotificationBridgeApplication"
    private const val LIVE_UPDATES_CONFIG_CLASS =
        "com.google.android.libraries.wear.companion.init.configuration.LiveUpdatesBridgingConfiguration"

    private const val DESKCLOCK_TIMER_ALERT_ID = -2
    private const val DESKCLOCK_TIMER_RUNNING_ID = -4
    private const val LIVE_UPDATE_STREAM_PREFIX = "/live_update/stream_item:"
    private const val BRIDGER_STREAM_PREFIX = "/bridger/stream_item:"

    private const val CHANNEL_LIVE_UPDATES = "wearbridge_live_updates"
    private const val NOTIF_ID_BASE = 52_000
    private const val NOTIF_ID_SPAN = 4_000

    private val hooksInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)

    private val hostContextRef = AtomicReference<Context?>(null)
    private val nowbarManagerRef = AtomicReference<Any?>(null)
    private val nowbarSenderRef = AtomicReference<Any?>(null)
    private val connectedNodeIdRef = AtomicReference<String?>(null)
    private val liveUpdatesSdkDetected = AtomicBoolean(false)
    private val watchPluginIconTextEnsured = AtomicBoolean(false)
    private val lastListRequestAtMs = AtomicLong(0L)
    private const val LIST_REQUEST_COOLDOWN_MS = 15_000L

    private val activeNotifIds = ConcurrentHashMap<String, Int>()

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchNowBar").apply { isDaemon = true }
    }

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private val isEnabled: Boolean
        get() = HookConfig.current().liveUpdatesBridgeEnabled

    private val isTimerSyncEnabled: Boolean
        get() = HookConfig.current().timerSyncEnabled

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (!hooksInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        val isMainProcess = target.processName == target.packageName
        val isPersistProcess = target.processName.endsWith(":persist")

        resolveCurrentApplication()?.let { app ->
            hostContextRef.compareAndSet(null, app.applicationContext)
        }

        // Check whether Wear OS LiveUpdatesBridgingConfiguration exists in this plugin APK.
        val hasLiveUpdatesSdk = Reflect.loadClassOrNull(LIVE_UPDATES_CONFIG_CLASS, cl) != null
        liveUpdatesSdkDetected.set(hasLiveUpdatesSdk)

        if (isPersistProcess || !isMainProcess) {
            installPersistNotificationBridgeHooks(cl, target.processName)
        }

        if (isMainProcess) {
            installMainProcessNowbarHooks(cl)
            val existingCtx = hostContextRef.get()
            if (existingCtx != null) {
                registerLiveUpdateReceiver(existingCtx)
            } else {
                runOrNull { Application::class.java.getDeclaredMethod("onCreate") }?.let { onCreate ->
                    safely("hook Application.onCreate for WatchNowBarHook") {
                        HookRuntime.hook(onCreate).intercept { chain ->
                            val result = chain.proceed()
                            (chain.thisObject as? Application)?.let { app ->
                                hostContextRef.compareAndSet(null, app.applicationContext)
                                registerLiveUpdateReceiver(app.applicationContext)
                            }
                            result
                        }
                    }
                }
            }
        }

        HookLog.i(
            "WatchNowBarHook installed in ${target.processName} " +
                "(main=$isMainProcess, persist=$isPersistProcess, liveUpdatesSdk=$hasLiveUpdatesSdk)",
        )
    }

    private fun installPersistNotificationBridgeHooks(cl: ClassLoader, processName: String) {
        // 1. Allow WearBridge live-update / live-timer notifications past NotificationUtil.isOnGoingNotification.
        val utilCls = Reflect.loadClassOrNull(NOTIFICATION_UTIL_CLASS, cl)
        if (utilCls != null) {
            for (method in Reflect.findMethods(utilCls, "isOnGoingNotification")) {
                safely("hook NotificationUtil.isOnGoingNotification") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isBridgedNotificationAllowed(sbn)) {
                            promoteBridgedLiveNotificationIfRequested(sbn)
                            return@intercept false
                        }
                        chain.proceed()
                    }
                }
            }
        }

        // 2. Allow WearBridge live-update / live-timer notifications past NotificationChecker filters,
        // and suppress duplicate raw Xiaomi DeskClock timer notifications when timer sync is on.
        val checkerCls = Reflect.loadClassOrNull(NOTIFICATION_CHECKER_CLASS, cl)
        if (checkerCls != null) {
            for (method in Reflect.findMethods(checkerCls, "checkIgnoreCase")) {
                safely("hook NotificationChecker.checkIgnoreCase") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull { it is StatusBarNotification } as? StatusBarNotification
                        if (isBridgedNotificationAllowed(sbn)) {
                            promoteBridgedLiveNotificationIfRequested(sbn)
                            return@intercept false
                        }
                        if (isTimerSyncEnabled && isRawDeskClockTimerNotification(sbn)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
            for (method in Reflect.findMethods(checkerCls, "isPluginNotification")) {
                safely("hook NotificationChecker.isPluginNotification") {
                    HookRuntime.hook(method).intercept { chain ->
                        val pkg = chain.args.firstOrNull() as? String
                        if ((isEnabled || isTimerSyncEnabled) && pkg != null && PackageNames.isWatchPlugin(pkg)) {
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
            for (method in Reflect.findMethods(checkerCls, "shouldSendToWatch")) {
                safely("hook NotificationChecker.shouldSendToWatch") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isBridgedNotificationAllowed(sbn)) {
                            promoteBridgedLiveNotificationIfRequested(sbn)
                            return@intercept true
                        }
                        chain.proceed()
                    }
                }
            }
            HookLog.i("WatchNowBarHook notification-bridge bypass active in $processName")
        }

        // 3. Unblock watch action buttons (e.g. Pause/Resume/Cancel on live timer cards) for
        // plugin-owned WearBridge notifications. Samsung's ActionControlFeature otherwise sets
        // `action_disable = "block"` whenever `isPluginNotification(pkg)` is true.
        val actionControlCls = Reflect.loadClassOrNull(ACTION_CONTROL_FEATURE_CLASS, cl)
        if (actionControlCls != null) {
            for (method in Reflect.findMethods(actionControlCls, "getExtraBlockAction")) {
                safely("hook ActionControlFeature.getExtraBlockAction") {
                    HookRuntime.hook(method).intercept { chain ->
                        val sbn = chain.args.firstOrNull() as? StatusBarNotification
                        if (isBridgedNotificationAllowed(sbn)) {
                            return@intercept null
                        }
                        chain.proceed()
                    }
                }
            }
            HookLog.i("WatchNowBarHook action-control unblock active in $processName")
        }

        // 4. Rewrite `/live_update/stream_item:...` -> `/bridger/stream_item:...` (urgent) for our
        // promoted `wearable_sync` notifications. Watch `WearServices` preserves `notification_flags`
        // (`FLAG_PROMOTED_ONGOING = 0x40000`) identically on `/bridger/stream_item`, so `SecClockworkSysUi`
        // still promotes it into Watch Now Bar (`ADD_STREAM_ITEM_BRIDGING_NOWBAR`), while phone
        // `DismissalHandler` (which deletes `/bridger/stream_item:...`) cleanly removes it with zero ghost cards.
        installPutDataRequestRewriteHook(cl, processName)

        // 5. Observe NotificationBridgeApplication.initCompanionSDK for diagnostic logging.
        val bridgeAppCls = Reflect.loadClassOrNull(NOTIFICATION_BRIDGE_APP_CLASS, cl)
        if (bridgeAppCls != null) {
            for (method in Reflect.findMethods(bridgeAppCls, "initCompanionSDK")) {
                safely("hook NotificationBridgeApplication.initCompanionSDK") {
                    HookRuntime.hook(method).intercept { chain ->
                        HookLog.i(
                            "NotificationBridgeApplication.initCompanionSDK called " +
                                "(liveUpdatesSdk=${liveUpdatesSdkDetected.get()})",
                        )
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun installMainProcessNowbarHooks(cl: ClassLoader) {
        val managerCls = Reflect.loadClassOrNull(NOWBAR_MANAGER_CLASS, cl)
        if (managerCls != null) {
            runOrNull { Reflect.findConstructorExact(managerCls, Context::class.java) }?.let { ctor ->
                safely("hook NowbarManager.<init>") {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val result = chain.proceed()
                        val self = chain.thisObject
                        val ctx = chain.args.firstOrNull() as? Context
                        if (ctx != null) {
                            hostContextRef.compareAndSet(null, ctx.applicationContext)
                            registerLiveUpdateReceiver(ctx.applicationContext)
                        }
                        if (self != null) {
                            nowbarManagerRef.set(self)
                            HookLog.i("NowbarManager captured")
                        }
                        result
                    }
                }
            }

            for (method in Reflect.findMethods(managerCls, "setWatchNodeId")) {
                safely("hook NowbarManager.setWatchNodeId") {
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
                            HookLog.i("NowbarManager connected to watch node=$nodeId")
                            hostContextRef.get()?.let { ctx ->
                                reportBridgeStatus(
                                    context = ctx,
                                    capability = currentCapability(),
                                    nodeId = nodeId,
                                    delivered = false,
                                    detail = "NowbarManager 已绑定手表节点",
                                )
                            }
                        }
                        result
                    }
                }
            }
        } else {
            HookLog.i("NowbarManager not found in plugin; using live-notification fallback bridge")
        }

        val senderCls = Reflect.loadClassOrNull(NOWBAR_SENDER_CLASS, cl)
        if (senderCls != null) {
            runOrNull {
                Reflect.findConstructorExact(senderCls, Context::class.java, String::class.java)
            }?.let { ctor ->
                safely("hook NowbarMessageSender.<init>") {
                    HookRuntime.hook(ctor).intercept { chain ->
                        val result = chain.proceed()
                        val self = chain.thisObject
                        val ctx = chain.args.getOrNull(0) as? Context
                        val nodeId = chain.args.getOrNull(1) as? String
                        if (ctx != null) {
                            hostContextRef.compareAndSet(null, ctx.applicationContext)
                            registerLiveUpdateReceiver(ctx.applicationContext)
                        }
                        if (self != null) {
                            nowbarSenderRef.set(self)
                        }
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
                safely("hook NowbarCompanion.onConnectionStateChanged") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        val self = chain.thisObject
                        if (self != null) {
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
                safely("hook NowbarMessageReceiver.onMessageReceived for iconText auto-enable") {
                    HookRuntime.hook(method).intercept { chain ->
                        val event = chain.args.firstOrNull()
                        val result = chain.proceed()
                        if ((isEnabled || isTimerSyncEnabled) && event != null) {
                            safely("inspect watch NowBar package list") {
                                onWatchNowBarListReceived(event)
                            }
                        }
                        result
                    }
                }
            }
        }
    }

    /**
     * Ensures the watch Now Bar app-list style for our watch plugin is set to `iconText = true`
     * (icon + live countdown/text) rather than Samsung's icon-only default for bridged live updates.
     */
    fun ensureWatchPluginIconTextEnabled() {
        if (watchPluginIconTextEnsured.get()) return
        val now = System.currentTimeMillis()
        val prev = lastListRequestAtMs.get()
        if (now - prev < LIST_REQUEST_COOLDOWN_MS) return
        if (!lastListRequestAtMs.compareAndSet(prev, now)) return
        val manager = nowbarManagerRef.get() ?: return
        worker.execute {
            safely("request watch NowBar package list to enable iconText") {
                Reflect.callMethod(manager, "requestListUpdate")
                HookLog.i("WatchNowBarHook requested watch NowBar list to verify iconText=true")
            }
        }
    }

    private fun onWatchNowBarListReceived(messageEvent: Any) {
        val rawBytes = runOrNull { Reflect.callMethod(messageEvent, "getData") as? ByteArray } ?: return
        val rawJson = String(rawBytes, Charsets.UTF_8)
        val root = runOrNull { JSONObject(rawJson) } ?: return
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
            safely("push iconText=true NowBar settings to watch") {
                val sent = sendNowBarSettingsToWatch(updateMsg, sourceNodeId)
                HookLog.i("WatchNowBarHook auto-enabled watch NowBar iconText=true sent=$sent")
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
            // Fallback directly to sender.messageClient with explicit nodeId if sender.nodeId was unset.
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
                        LiveBridgeContract.WEAR_DATALAYER_NOWBAR_SETTINGS_PATH,
                        updateMsg.toString().toByteArray(Charsets.UTF_8),
                    )
                    return true
                }
            }
        }
        return false
    }

    private fun registerLiveUpdateReceiver(context: Context) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(LiveBridgeContract.ACTION_LIVE_UPDATE_PUSH)
            addAction(LiveBridgeContract.ACTION_LIVE_UPDATE_REMOVED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val action = intent.action ?: return
                if (action == LiveBridgeContract.ACTION_LIVE_UPDATE_PUSH && !isEnabled) return
                val pending = goAsync()
                try {
                    worker.execute {
                        try {
                            when (action) {
                                LiveBridgeContract.ACTION_LIVE_UPDATE_PUSH -> handlePush(appContext, intent)
                                LiveBridgeContract.ACTION_LIVE_UPDATE_REMOVED -> handleRemoved(appContext, intent)
                            }
                        } catch (t: Throwable) {
                            HookLog.e("WatchNowBarHook handle $action failed", t)
                        } finally {
                            ignoreErrors { pending.finish() }
                        }
                    }
                } catch (t: Throwable) {
                    HookLog.e("WatchNowBarHook worker rejected $action", t)
                    ignoreErrors { pending.finish() }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appContext.registerReceiver(receiver, filter)
        }
        HookLog.i("WatchNowBarHook live-update receiver registered")
    }

    private fun handlePush(context: Context, intent: Intent) {
        val payload = parsePayload(intent) ?: return
        val notifPosted = postBridgeNotification(context, payload)
        val dataLayerSent = trySendDataLayerMessage(payload.toDataLayerJson("upsert"))
        val capability = currentCapability()
        val detail = buildString {
            append(payload.category.label).append("：").append(payload.title)
            if (dataLayerSent) {
                append("（Now Bar + 通知桥接）")
            } else if (notifPosted) {
                append("（实时通知桥接）")
            } else {
                append("（桥接失败）")
            }
        }
        HookLog.i(
            "live update bridged pkg=${payload.sourcePackage} cat=${payload.category} " +
                "notif=$notifPosted dataLayer=$dataLayerSent node=${connectedNodeIdRef.get()}",
        )
        reportBridgeStatus(
            context = context,
            capability = capability,
            nodeId = connectedNodeIdRef.get(),
            delivered = notifPosted || dataLayerSent,
            detail = detail,
        )
    }

    private fun handleRemoved(context: Context, intent: Intent) {
        val key = intent.getStringExtra(LiveBridgeContract.EXTRA_LIVE_KEY)?.takeIf { it.isNotBlank() }
            ?: return
        val timestampMs = intent.getLongExtra(LiveBridgeContract.EXTRA_TIMESTAMP_MS, System.currentTimeMillis())
        val notifId = activeNotifIds.remove(key) ?: stableNotifId(key)
        runOrNull {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.cancel(LiveBridgeContract.LIVE_NOTIFICATION_TAG, notifId)
        }
        trySendDataLayerMessage(LiveUpdatePayload.buildRemovalJson(key, timestampMs))
        HookLog.i("live update removed key=$key")
    }

    private fun postBridgeNotification(context: Context, payload: LiveUpdatePayload): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureLiveChannel(nm)

        val notifId = activeNotifIds.computeIfAbsent(payload.key) { stableNotifId(it) }
        val iconRes = context.applicationInfo.icon.takeIf { it != 0 }
            ?: android.R.drawable.ic_dialog_info

        val contentText = buildString {
            if (payload.text.isNotBlank()) {
                append(payload.text)
            } else if (!payload.subText.isNullOrBlank()) {
                append(payload.subText)
            } else {
                append(payload.category.label)
            }
            if (payload.progressPercent in 0..100 && !payload.text.contains("${payload.progressPercent}%")) {
                append(" · ").append(payload.progressPercent).append('%')
            }
        }

        val extras = Bundle().apply {
            putBoolean(LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE, true)
            putString(LiveBridgeContract.EXTRA_LIVE_KEY, payload.key)
            putString(LiveBridgeContract.EXTRA_SOURCE_PACKAGE, payload.sourcePackage)
            putString(LiveBridgeContract.EXTRA_CATEGORY, payload.category.name)
            putBoolean(LiveBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }

        val builder = Notification.Builder(context, CHANNEL_LIVE_UPDATES)
            .setSmallIcon(iconRes)
            .setContentTitle(payload.title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(mapAndroidCategory(payload.category))
            .addExtras(extras)

        if (!payload.subText.isNullOrBlank()) {
            builder.setSubText(payload.subText)
        }
        if (payload.whenMs > 0L) {
            builder.setWhen(payload.whenMs)
            builder.setShowWhen(true)
        }
        if (payload.showChronometer) {
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(payload.chronometerCountDown)
        }
        if (payload.progressIndeterminate) {
            builder.setProgress(0, 0, true)
        } else if (payload.progressMax > 0 && payload.progress >= 0) {
            builder.setProgress(payload.progressMax, payload.progress.coerceIn(0, payload.progressMax), false)
        }

        // On Android 16+ (SDK >= 36), set shortCriticalText reflectively so Wear OS 6 promotes
        // this notification into the Watch Now Bar chip pill via `/live_update/stream_item`.
        if (Build.VERSION.SDK_INT >= 36 && !payload.shortCriticalText.isNullOrBlank()) {
            runOrNull {
                val method = Notification.Builder::class.java
                    .getMethod("setShortCriticalText", String::class.java)
                method.invoke(builder, payload.shortCriticalText)
            }
        }

        return try {
            nm.notify(LiveBridgeContract.LIVE_NOTIFICATION_TAG, notifId, builder.build())
            ensureWatchPluginIconTextEnabled()
            true
        } catch (t: Throwable) {
            HookLog.e("post live-update bridge notification failed", t)
            false
        }
    }

    /**
     * Best-effort Wear DataLayer push using `NowbarMessageSender.messageClient` without hardcoding
     * obfuscated GMS method names (locates the `(String, String, ByteArray)` method reflectively).
     */
    private fun trySendDataLayerMessage(jsonPayload: String): Boolean {
        val nodeId = connectedNodeIdRef.get()?.takeIf { it.isNotBlank() } ?: return false
        val sender = nowbarSenderRef.get() ?: run {
            val manager = nowbarManagerRef.get() ?: return false
            runOrNull { Reflect.getObjectField(manager, "nowbarSender") }
                ?.also { nowbarSenderRef.set(it) }
                ?: return false
        }
        val messageClient = runOrNull { Reflect.getObjectField(sender, "messageClient") }
            ?: return false

        val sendMethod = Reflect.findMatchingMethod(messageClient.javaClass) { m ->
            m.parameterCount == 3 &&
                m.parameterTypes[0] == String::class.java &&
                m.parameterTypes[1] == String::class.java &&
                m.parameterTypes[2] == ByteArray::class.java
        } ?: return false

        return try {
            sendMethod.invoke(
                messageClient,
                nodeId,
                LiveBridgeContract.WEAR_DATALAYER_LIVE_UPDATE_PATH,
                jsonPayload.toByteArray(Charsets.UTF_8),
            )
            true
        } catch (t: Throwable) {
            HookLog.e("NowBar DataLayer live-update send failed", t)
            false
        }
    }

    private fun currentCapability(): LiveBridgeCapability {
        val nodeConnected = !connectedNodeIdRef.get().isNullOrBlank()
        val hasNowbar = nowbarManagerRef.get() != null || nowbarSenderRef.get() != null
        return when {
            hasNowbar && nodeConnected -> LiveBridgeCapability.NOWBAR_AND_NOTIFICATION_BRIDGE
            hasNowbar && !nodeConnected -> LiveBridgeCapability.PLUGIN_DISCONNECTED
            else -> LiveBridgeCapability.NOTIFICATION_BRIDGE_ONLY
        }
    }

    private fun ensureLiveChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_LIVE_UPDATES) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_LIVE_UPDATES,
                "WearBridge 实况通知桥接",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "将 HyperOS 超级岛 / 实况通知桥接到 Galaxy Watch Now Bar"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun parsePayload(intent: Intent): LiveUpdatePayload? {
        val key = intent.getStringExtra(LiveBridgeContract.EXTRA_LIVE_KEY)?.takeIf { it.isNotBlank() }
            ?: return null
        val sourcePkg = intent.getStringExtra(LiveBridgeContract.EXTRA_SOURCE_PACKAGE).orEmpty()
        val title = intent.getStringExtra(LiveBridgeContract.EXTRA_TITLE)?.takeIf { it.isNotBlank() }
            ?: return null
        val category = LiveUpdateCategory.fromName(intent.getStringExtra(LiveBridgeContract.EXTRA_CATEGORY))
            ?: LiveUpdateCategory.ONGOING_FOCUS
        val sourceKind = LiveUpdateSourceKind.fromName(intent.getStringExtra(LiveBridgeContract.EXTRA_SOURCE_KIND))
            ?: LiveUpdateSourceKind.HYPEROS_FOCUS
        return LiveUpdatePayload(
            key = key,
            sourcePackage = sourcePkg,
            category = category,
            sourceKind = sourceKind,
            title = title,
            text = intent.getStringExtra(LiveBridgeContract.EXTRA_TEXT).orEmpty(),
            subText = intent.getStringExtra(LiveBridgeContract.EXTRA_SUB_TEXT),
            shortCriticalText = intent.getStringExtra(LiveBridgeContract.EXTRA_SHORT_CRITICAL_TEXT),
            progress = intent.getIntExtra(LiveBridgeContract.EXTRA_PROGRESS, -1),
            progressMax = intent.getIntExtra(LiveBridgeContract.EXTRA_PROGRESS_MAX, 0),
            progressIndeterminate = intent.getBooleanExtra(LiveBridgeContract.EXTRA_PROGRESS_INDETERMINATE, false),
            showChronometer = intent.getBooleanExtra(LiveBridgeContract.EXTRA_SHOW_CHRONOMETER, false),
            chronometerCountDown = intent.getBooleanExtra(LiveBridgeContract.EXTRA_CHRONOMETER_COUNT_DOWN, false),
            whenMs = intent.getLongExtra(LiveBridgeContract.EXTRA_WHEN_MS, 0L),
            updatedAtMs = intent.getLongExtra(LiveBridgeContract.EXTRA_TIMESTAMP_MS, System.currentTimeMillis()),
        )
    }

    private fun installPutDataRequestRewriteHook(cl: ClassLoader, processName: String) {
        val putReqCls = Reflect.loadClassOrNull(PUT_DATA_REQUEST_CLASS, cl) ?: return
        val ctor = runOrNull {
            Reflect.findConstructorExact(
                putReqCls,
                Uri::class.java,
                Bundle::class.java,
                ByteArray::class.java,
                Long::class.javaPrimitiveType!!,
            )
        } ?: return
        safely("hook PutDataRequest.<init> for promoted live-update path normalization") {
            HookRuntime.hook(ctor).intercept { chain ->
                val uri = chain.args.getOrNull(0) as? Uri
                val path = uri?.path
                if (path != null &&
                    path.startsWith(LIVE_UPDATE_STREAM_PREFIX) &&
                    path.contains(":${LiveBridgeContract.LIVE_NOTIFICATION_TAG}:")
                ) {
                    val rewrittenPath = BRIDGER_STREAM_PREFIX + path.removePrefix(LIVE_UPDATE_STREAM_PREFIX)
                    val rewrittenUri = uri.buildUpon().path(rewrittenPath).build()
                    val modifiedArgs = arrayOf(
                        rewrittenUri,
                        chain.args[1],
                        chain.args[2],
                        0L, // Urgent delivery so live timer/card updates appear immediately on watch.
                    )
                    HookLog.i("WatchNowBarHook routed promoted live card to $rewrittenPath (urgent)")
                    return@intercept chain.proceed(modifiedArgs)
                }
                chain.proceed()
            }
            HookLog.i("WatchNowBarHook PutDataRequest live-update rewrite active in $processName")
        }
    }

    private fun promoteBridgedLiveNotificationIfRequested(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val notif = sbn.notification ?: return
        val extras = notif.extras ?: return
        if (!extras.getBoolean(LiveBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, false)) return
        if ((notif.flags and LiveBridgeContract.FLAG_PROMOTED_ONGOING) == 0) {
            notif.flags = notif.flags or LiveBridgeContract.FLAG_PROMOTED_ONGOING
            HookLog.i(
                "WatchNowBarHook promoted bridged notification pkg=${sbn.packageName} " +
                    "id=${sbn.id} tag=${sbn.tag} flags=0x${notif.flags.toString(16)}",
            )
        }
    }

    private fun isRawDeskClockTimerNotification(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return false
        if (sbn.packageName != PackageNames.DESKCLOCK) return false
        return sbn.id == DESKCLOCK_TIMER_RUNNING_ID || sbn.id == DESKCLOCK_TIMER_ALERT_ID
    }

    private fun isWearBridgeLiveNotification(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return false
        val extras = sbn.notification?.extras ?: return false
        return extras.getBoolean(LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE, false)
    }

    private fun isWearBridgeTimerLiveNotification(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return false
        val extras = sbn.notification?.extras ?: return false
        return extras.getBoolean(ClockBridgeContract.EXTRA_WEARBRIDGE_TIMER_LIVE, false)
    }

    private fun isBridgedNotificationAllowed(sbn: StatusBarNotification?): Boolean {
        if (sbn == null) return false
        if (isWearBridgeTimerLiveNotification(sbn)) return isTimerSyncEnabled
        return isEnabled && isWearBridgeLiveNotification(sbn)
    }

    private fun mapAndroidCategory(category: LiveUpdateCategory): String = when (category) {
        LiveUpdateCategory.NAVIGATION -> Notification.CATEGORY_NAVIGATION
        LiveUpdateCategory.RIDE, LiveUpdateCategory.DELIVERY, LiveUpdateCategory.FLIGHT_TRAIN ->
            Notification.CATEGORY_PROGRESS
        LiveUpdateCategory.TIMER -> Notification.CATEGORY_ALARM
        LiveUpdateCategory.ONGOING_FOCUS -> Notification.CATEGORY_STATUS
    }

    private fun stableNotifId(key: String): Int =
        NOTIF_ID_BASE + ((key.hashCode() and 0x7FFF_FFFF) % NOTIF_ID_SPAN)

    private fun resolveCurrentApplication(): Application? = runOrNull {
        val atCls = Class.forName("android.app.ActivityThread")
        Reflect.callStaticMethod(atCls, "currentApplication") as? Application
    }

    private fun reportBridgeStatus(
        context: Context,
        capability: LiveBridgeCapability,
        nodeId: String?,
        delivered: Boolean,
        detail: String,
    ) {
        try {
            context.sendBroadcast(
                Intent(LiveBridgeContract.ACTION_LIVE_BRIDGE_STATUS).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(LiveBridgeContract.EXTRA_CAPABILITY, capability.name)
                    putExtra(LiveBridgeContract.EXTRA_NODE_ID, nodeId)
                    putExtra(LiveBridgeContract.EXTRA_DELIVERED, delivered)
                    putExtra(LiveBridgeContract.EXTRA_DETAIL, detail)
                    putExtra(LiveBridgeContract.EXTRA_TIMESTAMP_MS, System.currentTimeMillis())
                },
            )
        } catch (_: Throwable) {
            // Never propagate IPC errors back into host plugin processes.
        }
    }
}
