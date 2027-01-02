package com.alfred.wearbridge.hook.telemetry

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Message
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Watch plugin telemetry hook (`watchuniteplugin` / `watch7plugin` / `waterplugin`):
 *
 * 1. Hooks `MainBatteryCompanion.updateBatteryInfo` and `onConnectionStateChanged` to stream live
 *    watch battery level, charging state, PSM, protected-full status, remaining time, and BT/Cloud/
 *    Disconnected transitions to the WearBridge companion app.
 * 2. Protects `BatteryProviderFactory.getBatteryProvider(Context)` on non-Samsung phones so
 *    OneUI >= 5.1.1 spoofing never instantiates `BatteryProviderOneUi5` (`SemCompanionDeviceBatteryInfo`),
 *    falling back cleanly to AOSP `BatteryProvider(context)`.
 * 3. Hooks `WatchStatusManager.nofityWearStateData` (and `WatchStatusEventHandler.handleMessage`
 *    backup) to stream live on-wrist / off-wrist wearing state changes.
 * 4. Hooks `SettingsWearableListenerService.onMessageReceived` for explicit watch disconnection
 *    alerts (`/w_module_sec_watch_setting/advanced/disconnection_alert/message_to_gw`).
 */
internal object WatchTelemetryHook {
    private const val MAIN_BATTERY_COMPANION_CLASS =
        "com.samsung.android.companionservice.service.MainBatteryCompanion"
    private const val BATTERY_PROVIDER_FACTORY_CLASS =
        "com.samsung.android.companionservice.batteryprovider.providers.BatteryProviderFactory"
    private const val AOSP_BATTERY_PROVIDER_CLASS =
        "com.samsung.android.companionservice.batteryprovider.providers.BatteryProvider"
    private const val WATCH_STATUS_MANAGER_CLASS =
        "com.samsung.android.companionservice.watchstatus.messenger.WatchStatusManager"
    private const val WATCH_STATUS_EVENT_HANDLER_CLASS =
        "com.samsung.android.companionservice.watchstatus.messenger.WatchStatusEventHandler"
    private const val SETTINGS_LISTENER_CLASS =
        "com.samsung.android.companionservice.settings.SettingsWearableListenerService"

    private const val PATH_DISCONNECTION_ALERT =
        "/w_module_sec_watch_setting/advanced/disconnection_alert/message_to_gw"
    private const val EVENT_WEARING_STATE_CHANGED = 1

    private val installed = AtomicBoolean(false)

    @Volatile
    private var lastWearingState: Boolean? = null

    @Volatile
    private var lastWatchName: String? = null

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    fun install(target: HookTarget, context: Context) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (!installed.compareAndSet(false, true)) return

        val cl = target.classLoader
        installBatteryCompanionHooks(cl, context)
        installBatteryProviderFactoryGuard(cl)
        installWearingStateHooks(cl, context)
        installDisconnectAlertMessageHook(cl, context)
        HookLog.i("watch telemetry hooks installed in ${target.processName}")
    }

    private fun installBatteryCompanionHooks(cl: ClassLoader, appContext: Context) {
        val cls = Reflect.loadClassOrNull(MAIN_BATTERY_COMPANION_CLASS, cl) ?: run {
            HookLog.i("MainBatteryCompanion not found, battery telemetry hook skipped")
            return
        }

        // Hook all overloads of updateBatteryInfo (actual signature: (String, a0, boolean)).
        for (method in Reflect.findMethods(cls, "updateBatteryInfo")) {
            safely("hook MainBatteryCompanion.updateBatteryInfo") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    if (HookConfig.current().watchBatteryTelemetry) {
                        safely("emit battery info update") {
                            val self = chain.thisObject ?: return@safely
                            emitBatterySnapshot(appContext, self, source = "battery_info")
                        }
                    }
                    result
                }
            }
        }

        // Also capture initial capability-reported battery level after setup wizard.
        for (method in Reflect.findMethods(cls, "updateBatteryInfoFromCapability")) {
            safely("hook MainBatteryCompanion.updateBatteryInfoFromCapability") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    if (HookConfig.current().watchBatteryTelemetry) {
                        safely("emit capability battery update") {
                            val self = chain.thisObject ?: return@safely
                            emitBatterySnapshot(appContext, self, source = "capability")
                        }
                    }
                    result
                }
            }
        }

        for (method in Reflect.findMethods(cls, "onConnectionStateChanged")) {
            safely("hook MainBatteryCompanion.onConnectionStateChanged") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val config = HookConfig.current()
                    if (config.watchBatteryTelemetry || config.watchDisconnectAlert) {
                        safely("emit connection state change") {
                            val self = chain.thisObject ?: return@safely
                            val watch = chain.args.getOrNull(0)
                            extractWatchName(watch)?.let { lastWatchName = it }
                            val statusName = chain.args.getOrNull(1)?.toString() ?: "connection"
                            emitBatterySnapshot(appContext, self, source = "conn:$statusName")
                        }
                    }
                    result
                }
            }
        }
    }

    private fun emitBatterySnapshot(appContext: Context, companion: Any, source: String) {
        val info = runOrNull { Reflect.getObjectField(companion, "mBatteryInfo") } ?: return
        val level = readIntProperty(info, "getBatteryLevel", "batteryLevel", -1)
        val charging = readIntProperty(info, "getChargingState", "chargingState", -1)
        val remainingMs = readIntProperty(info, "getRemainingTime", "remainingTime", -1)
        val remainingPsmMs = readIntProperty(info, "getRemainingTimeInPSM", "remainingTimeInPSM", -1)
        val connFromInfo = readIntProperty(info, "getConnectionType", "connectionType", -1)
        val connFromField = runOrNull { Reflect.getObjectField(companion, "mConnectionState") as? Int } ?: -1
        val connectionType = if (connFromInfo > 0) connFromInfo else connFromField
        val isPsm = readBoolProperty(info, "isPSM", "isPSM", false)
        val isProtectedFull = readBoolProperty(info, "isProtectedFully", "isProtectedFully", false)
        val deviceId = runOrNull { Reflect.getObjectField(companion, "mDeviceId") as? String }
        val nodeId = runOrNull { Reflect.getObjectField(companion, "mNodeId") as? String }

        HookLog.i(
            "telemetry[$source]: level=$level charging=$charging conn=$connectionType psm=$isPsm protectedFull=$isProtectedFull",
        )
        sendToBridge(appContext, BridgeActions.WATCH_TELEMETRY) {
            putExtra(BridgeActions.EXTRA_BATTERY_LEVEL, level)
            putExtra(BridgeActions.EXTRA_CHARGING_STATE, charging)
            putExtra(BridgeActions.EXTRA_REMAINING_TIME_MS, remainingMs)
            putExtra(BridgeActions.EXTRA_REMAINING_TIME_PSM_MS, remainingPsmMs)
            putExtra(BridgeActions.EXTRA_IS_PSM, isPsm)
            putExtra(BridgeActions.EXTRA_IS_PROTECTED_FULL, isProtectedFull)
            putExtra(BridgeActions.EXTRA_CONNECTION_TYPE, connectionType)
            if (!deviceId.isNullOrBlank()) putExtra(BridgeActions.EXTRA_DEVICE_ID, deviceId)
            val watchName = lastWatchName
            if (!watchName.isNullOrBlank()) putExtra(BridgeActions.EXTRA_DEVICE_NAME, watchName)
            if (!nodeId.isNullOrBlank()) putExtra(BridgeActions.EXTRA_NODE_ID, nodeId)
            putExtra(BridgeActions.EXTRA_SOURCE, source)
        }

        // Fast-path: also publish directly to `com.android.bluetooth` so system Bluetooth battery
        // stays live even if the companion app is temporarily frozen in background.
        val config = HookConfig.current()
        if (config.watchBatteryTelemetry && config.watchBluetoothBatteryBroadcast) {
            val connected = connectionType != 3 && level in 0..100
            val isCharging = connected && (charging == 2 || charging == 4 || charging == 5 || isProtectedFull)
            safely("direct publish watch battery to Bluetooth") {
                for (btPkg in PackageNames.BLUETOOTH_PACKAGES) {
                    BridgeBroadcasts.send(
                        appContext,
                        Intent(BridgeActions.BLUETOOTH_BATTERY_PUBLISH).apply {
                            setPackage(btPkg)
                            addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                            if (!deviceId.isNullOrBlank()) {
                                putExtra(BridgeActions.EXTRA_DEVICE_ID, deviceId)
                            }
                            putExtra(BridgeActions.EXTRA_BATTERY_LEVEL, if (connected) level else -1)
                            putExtra(BridgeActions.EXTRA_CHARGING, isCharging)
                            putExtra(BridgeActions.EXTRA_CONNECTED, connected)
                        },
                    )
                }
            }
        }
    }

    private fun extractWatchName(watch: Any?): String? {
        if (watch == null) return null
        for (getter in listOf("getName", "getDisplayName", "getDeviceName", "getModelName")) {
            val value = runOrNull { Reflect.callMethod(watch, getter) }
            val text = unwrapOptionalString(value)
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private fun unwrapOptionalString(value: Any?): String? = when (value) {
        null -> null
        is String -> value.trim().takeIf { it.isNotEmpty() }
        else -> {
            // Handle Guava Optional<String> or java.util.Optional<String>.
            val present = runOrNull { Reflect.callMethod(value, "isPresent") as? Boolean }
            if (present == true) {
                (runOrNull { Reflect.callMethod(value, "get") } as? String)?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }
    }

    /**
     * Ensures `BatteryProviderFactory.getBatteryProvider(context)` falls back to AOSP
     * `BatteryProvider(context)` on non-Samsung devices instead of `BatteryProviderOneUi5`
     * which relies on Samsung-only `BatteryManager.semGetDeviceBatteryInfos()`.
     */
    private fun installBatteryProviderFactoryGuard(cl: ClassLoader) {
        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) return
        val factoryCls = Reflect.loadClassOrNull(BATTERY_PROVIDER_FACTORY_CLASS, cl) ?: return
        val aospProviderCls = Reflect.loadClassOrNull(AOSP_BATTERY_PROVIDER_CLASS, cl) ?: return
        val aospCtor = runOrNull { Reflect.findConstructorExact(aospProviderCls, Context::class.java) }
            ?: return

        for (method in Reflect.findMethods(factoryCls, "getBatteryProvider")) {
            safely("hook BatteryProviderFactory.getBatteryProvider") {
                HookRuntime.hook(method).intercept { chain ->
                    val ctx = chain.args.firstOrNull() as? Context
                        ?: return@intercept chain.proceed()
                    try {
                        val provider = aospCtor.newInstance(ctx)
                        HookLog.i("BatteryProviderFactory -> AOSP BatteryProvider (non-Samsung safety)")
                        provider
                    } catch (t: Throwable) {
                        HookLog.e("BatteryProvider fallback instantiation failed", t)
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun installWearingStateHooks(cl: ClassLoader, appContext: Context) {
        // Primary: WatchStatusManager.nofityWearStateData(nodeId, JSONObject) (exact Samsung spelling).
        val managerCls = Reflect.loadClassOrNull(WATCH_STATUS_MANAGER_CLASS, cl)
        var hookedPrimary = false
        if (managerCls != null) {
            for (methodName in listOf("nofityWearStateData", "notifyWearStateData")) {
                for (method in Reflect.findMethods(managerCls, methodName)) {
                    safely("hook WatchStatusManager.$methodName") {
                        HookRuntime.hook(method).intercept { chain ->
                            val result = chain.proceed()
                            safely("emit wearing state from WatchStatusManager") {
                                val nodeId = chain.args.getOrNull(0) as? String
                                val data = chain.args.getOrNull(1) as? JSONObject ?: return@safely
                                if (!data.has("wearingState")) return@safely
                                val wearing = data.optBoolean("wearingState", false)
                                emitWearingStateIfChanged(appContext, wearing, nodeId)
                            }
                            result
                        }
                        hookedPrimary = true
                    }
                }
            }
        }

        // Backup: WatchStatusEventHandler.handleMessage(Message) for EVENT_WEARING_STATE_CHANGED (1).
        if (!hookedPrimary) {
            val handlerCls = Reflect.loadClassOrNull(WATCH_STATUS_EVENT_HANDLER_CLASS, cl) ?: return
            for (method in Reflect.findMethods(handlerCls, "handleMessage")) {
                safely("hook WatchStatusEventHandler.handleMessage") {
                    HookRuntime.hook(method).intercept { chain ->
                        val result = chain.proceed()
                        safely("emit wearing state from WatchStatusEventHandler") {
                            val msg = chain.args.firstOrNull() as? Message ?: return@safely
                            if (msg.what != EVENT_WEARING_STATE_CHANGED) return@safely
                            val payload = msg.obj ?: return@safely
                            val wearing = readBoolProperty(payload, "getIsWeared", "isWeared", false)
                            val nodeId = runOrNull { Reflect.callMethod(payload, "getNodeId") as? String }
                            emitWearingStateIfChanged(appContext, wearing, nodeId)
                        }
                        result
                    }
                }
            }
        }
    }

    private fun emitWearingStateIfChanged(appContext: Context, wearing: Boolean, nodeId: String?) {
        if (lastWearingState == wearing) return
        lastWearingState = wearing
        HookLog.i("watch wearing state changed: wearing=$wearing")
        sendToBridge(appContext, BridgeActions.WATCH_WEARING_CHANGED) {
            putExtra(BridgeActions.EXTRA_WEARING, wearing)
            if (!nodeId.isNullOrBlank()) putExtra(BridgeActions.EXTRA_NODE_ID, nodeId)
        }
    }

    private fun installDisconnectAlertMessageHook(cl: ClassLoader, appContext: Context) {
        val listenerCls = Reflect.loadClassOrNull(SETTINGS_LISTENER_CLASS, cl) ?: return
        for (method in Reflect.findMethods(listenerCls, "onMessageReceived")) {
            safely("hook SettingsWearableListenerService.onMessageReceived") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    if (HookConfig.current().watchDisconnectAlert) {
                        safely("check disconnection alert message") {
                            val event = chain.args.firstOrNull() ?: return@safely
                            val path = runOrNull { Reflect.callMethod(event, "getPath") as? String }
                                ?: return@safely
                            if (path.startsWith(PATH_DISCONNECTION_ALERT)) {
                                val nodeId = runOrNull {
                                    Reflect.callMethod(event, "getSourceNodeId") as? String
                                }
                                HookLog.i("watch disconnection alert message received from $nodeId")
                                sendToBridge(appContext, BridgeActions.WATCH_DISCONNECT_ALERT) {
                                    if (!nodeId.isNullOrBlank()) {
                                        putExtra(BridgeActions.EXTRA_NODE_ID, nodeId)
                                    }
                                }
                            }
                        }
                    }
                    result
                }
            }
        }
    }

    private fun readIntProperty(obj: Any, getter: String, field: String, fallback: Int): Int =
        runOrNull { Reflect.callMethod(obj, getter) as? Int }
            ?: runOrNull { Reflect.getObjectField(obj, field) as? Int }
            ?: fallback

    private fun readBoolProperty(obj: Any, getter: String, field: String, fallback: Boolean): Boolean =
        runOrNull { Reflect.callMethod(obj, getter) as? Boolean }
            ?: runOrNull { Reflect.getObjectField(obj, field) as? Boolean }
            ?: fallback

    private fun sendToBridge(context: Context, action: String, fill: Intent.() -> Unit) {
        try {
            BridgeBroadcasts.send(
                context,
                Intent(action).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
                    fill()
                },
            )
        } catch (_: Throwable) {
            // Never propagate IPC failures back into host plugin processes.
        }
    }
}
