package com.alfred.wearbridge.data.live

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.live.LiveBridgeCapability
import com.alfred.wearbridge.core.live.LiveBridgeContract
import com.alfred.wearbridge.core.live.LiveUpdateBridgeGate
import com.alfred.wearbridge.core.live.LiveUpdateClassifier
import com.alfred.wearbridge.core.live.LiveUpdatePayload
import com.alfred.wearbridge.core.live.RawNotificationInput
import com.alfred.wearbridge.core.sreminder.HyperOsAssistantParser

/**
 * Captures active Xiaomi HyperOS Focus Notifications (`miui.focus.*`) and Android 16/17 Promoted
 * Ongoing Live Updates, deduplicates & rate-limits updates via [LiveUpdateBridgeGate], updates
 * [LiveUpdatesStore], and dispatches throttled explicit broadcasts to installed Galaxy Watch
 * plugins so `WatchNowBarHook` bridges them to the watch Now Bar / live notification channel.
 *
 * Infinite-loop safety invariant: explicitly ignores WearBridge itself, all Samsung watch plugin
 * packages, and any notification carrying [LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE].
 */
class LiveUpdatesListenerService : NotificationListenerService() {

    private val bridgeGate = LiveUpdateBridgeGate()

    override fun onListenerConnected() {
        super.onListenerConnected()
        val container = runCatching { WearBridgeApp.from(this) }.getOrNull() ?: return
        container.liveUpdatesStore.updateListenerConnected(connected = true)
        Log.i(TAG, "LiveUpdatesListenerService connected")

        val config = container.configRepository.currentSyncConfig()
        if (!config.liveUpdatesBridgeEnabled) {
            container.liveUpdatesStore.updateCapability(
                capability = LiveBridgeCapability.DISABLED,
                detail = "实况通知桥接开关已关闭",
            )
            if (!config.sreminderBridgeEnabled) return
        }

        // Seed currently active HyperOS Focus / Live Updates / Express / Trip cards when listener binds.
        val active = runCatching { activeNotifications }.getOrNull().orEmpty()
        for (sbn in active) {
            processPosted(sbn)
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        bridgeGate.clear()
        try {
            WearBridgeApp.from(this).liveUpdatesStore.updateListenerConnected(false)
        } catch (_: Throwable) {
        }
        Log.i(TAG, "LiveUpdatesListenerService disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        processPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (isSelfOrPluginPackage(sbn.packageName)) return
        val key = sbn.key ?: return
        if (!bridgeGate.onRemoved(key)) return

        val container = runCatching { WearBridgeApp.from(this) }.getOrNull() ?: return
        container.liveUpdatesStore.recordBridgedRemoval(bridgeGate.activeKeys())
        dispatchRemovalToPlugins(key)
    }

    private fun processPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (isSelfOrPluginPackage(pkg)) return

        val container = runCatching { WearBridgeApp.from(this) }.getOrNull() ?: return
        val config = container.configRepository.currentSyncConfig()
        val input = toRawInput(sbn)
        val nowMs = System.currentTimeMillis()

        // 1. Feed structured HyperOS express/train/flight/taxi cards into Samsung Assistant CN.
        if (config.sreminderBridgeEnabled) {
            try {
                HyperOsAssistantParser.parse(input, nowMs)?.let { entry ->
                    container.sreminderBridgeStore.upsertAndDispatch(entry)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "parse/dispatch SReminder card failed", t)
            }
        }

        // 2. Feed HyperOS Focus / Live Updates into Watch Now Bar.
        if (!config.liveUpdatesBridgeEnabled) {
            if (bridgeGate.activeCount() > 0) {
                val keys = bridgeGate.activeKeys()
                bridgeGate.clear()
                container.liveUpdatesStore.recordBridgedRemoval(emptyList())
                for (key in keys) {
                    dispatchRemovalToPlugins(key)
                }
            }
            return
        }

        // When native timer sync is enabled, never bridge DeskClock's full-screen ringing alert
        // notification as a plain notification; let `/c_timer/started` drive the watch UI instead.
        if (pkg == PackageNames.DESKCLOCK &&
            config.timerSyncEnabled &&
            sbn.notification.fullScreenIntent != null
        ) {
            val key = sbn.key
            if (key != null && bridgeGate.onRemoved(key)) {
                container.liveUpdatesStore.recordBridgedRemoval(bridgeGate.activeKeys())
                dispatchRemovalToPlugins(key)
            }
            return
        }

        val payload = LiveUpdateClassifier.classify(
            input = input,
            nowMs = nowMs,
            timerSyncEnabled = config.timerSyncEnabled,
        )
        if (payload == null) {
            // If a previously live notification downgraded into a non-live card, clean it up.
            val key = sbn.key
            if (key != null && bridgeGate.onRemoved(key)) {
                container.liveUpdatesStore.recordBridgedRemoval(bridgeGate.activeKeys())
                dispatchRemovalToPlugins(key)
            }
            return
        }

        if (!bridgeGate.shouldDispatch(payload, nowMs)) return

        container.liveUpdatesStore.recordBridgedPush(payload, bridgeGate.activeKeys())
        dispatchPushToPlugins(payload)
    }

    private fun isSelfOrPluginPackage(packageName: String): Boolean =
        packageName == applicationContext.packageName ||
            packageName == PackageNames.MODULE ||
            PackageNames.isWatchPlugin(packageName) ||
            packageName == PackageNames.WEARABLE ||
            packageName == PackageNames.SAMSUNG_ACCESSORY

    private fun toRawInput(sbn: StatusBarNotification): RawNotificationInput {
        val notification = sbn.notification
        val extras = notification.extras
        var hasMiuiFocusPrefix = false
        if (extras != null) {
            for (k in extras.keySet()) {
                if (k.startsWith(LiveBridgeContract.EXTRA_MIUI_FOCUS_PREFIX)) {
                    hasMiuiFocusPrefix = true
                    break
                }
            }
        }

        val shortCriticalText = extractShortCriticalText(notification)
        val miuiFocusParam = extras?.getString(LiveBridgeContract.EXTRA_MIUI_FOCUS_PARAM)
        val miuiFocusTicker = extras?.getCharSequence(LiveBridgeContract.EXTRA_MIUI_FOCUS_TICKER)?.toString()
        val miuiFocusEnable = extras?.getBoolean(LiveBridgeContract.EXTRA_MIUI_FOCUS_ENABLE, false) ?: false
        val requestPromotedOngoing =
            extras?.getBoolean(LiveBridgeContract.EXTRA_REQUEST_PROMOTED_ONGOING, false) ?: false
        val isWearBridgeMarker =
            extras?.getBoolean(LiveBridgeContract.EXTRA_WEARBRIDGE_LIVE_BRIDGE, false) ?: false

        return RawNotificationInput(
            key = sbn.key ?: "${sbn.packageName}:${sbn.id}:${sbn.tag.orEmpty()}",
            packageName = sbn.packageName.orEmpty(),
            tag = sbn.tag,
            id = sbn.id,
            postTimeMs = sbn.postTime,
            whenMs = notification.`when`,
            isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0,
            flags = notification.flags,
            notificationCategory = notification.category,
            title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
            bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            shortCriticalText = shortCriticalText,
            progress = extras?.getInt(Notification.EXTRA_PROGRESS, -1) ?: -1,
            progressMax = extras?.getInt(Notification.EXTRA_PROGRESS_MAX, 0) ?: 0,
            progressIndeterminate = extras?.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false) ?: false,
            showChronometer = extras?.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) ?: false,
            chronometerCountDown = extras?.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false) ?: false,
            miuiFocusEnable = miuiFocusEnable,
            miuiFocusTicker = miuiFocusTicker,
            miuiFocusParamJson = miuiFocusParam,
            hasMiuiFocusExtra = hasMiuiFocusPrefix,
            requestPromotedOngoing = requestPromotedOngoing,
            isWearBridgeMarker = isWearBridgeMarker,
        )
    }

    private fun extractShortCriticalText(notification: Notification): String? {
        if (Build.VERSION.SDK_INT >= 36) {
            val fromApi = runCatching {
                val method = Notification::class.java.getMethod("getShortCriticalText")
                method.invoke(notification) as? String
            }.getOrNull()
            if (!fromApi.isNullOrBlank()) return fromApi
        }
        return notification.extras
            ?.getCharSequence(LiveBridgeContract.EXTRA_SHORT_CRITICAL_TEXT_ANDROID)
            ?.toString()
    }

    private fun dispatchPushToPlugins(payload: LiveUpdatePayload) {
        val targets = installedPluginPackages()
        if (targets.isEmpty()) return
        for (pluginPkg in targets) {
            try {
                val intent = Intent(LiveBridgeContract.ACTION_LIVE_UPDATE_PUSH).apply {
                    `package` = pluginPkg
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(LiveBridgeContract.EXTRA_LIVE_KEY, payload.key)
                    putExtra(LiveBridgeContract.EXTRA_SOURCE_PACKAGE, payload.sourcePackage)
                    putExtra(LiveBridgeContract.EXTRA_CATEGORY, payload.category.name)
                    putExtra(LiveBridgeContract.EXTRA_SOURCE_KIND, payload.sourceKind.name)
                    putExtra(LiveBridgeContract.EXTRA_TITLE, payload.title)
                    putExtra(LiveBridgeContract.EXTRA_TEXT, payload.text)
                    putExtra(LiveBridgeContract.EXTRA_SUB_TEXT, payload.subText)
                    putExtra(LiveBridgeContract.EXTRA_SHORT_CRITICAL_TEXT, payload.shortCriticalText)
                    putExtra(LiveBridgeContract.EXTRA_PROGRESS, payload.progress)
                    putExtra(LiveBridgeContract.EXTRA_PROGRESS_MAX, payload.progressMax)
                    putExtra(LiveBridgeContract.EXTRA_PROGRESS_INDETERMINATE, payload.progressIndeterminate)
                    putExtra(LiveBridgeContract.EXTRA_SHOW_CHRONOMETER, payload.showChronometer)
                    putExtra(LiveBridgeContract.EXTRA_CHRONOMETER_COUNT_DOWN, payload.chronometerCountDown)
                    putExtra(LiveBridgeContract.EXTRA_WHEN_MS, payload.whenMs)
                    putExtra(LiveBridgeContract.EXTRA_TIMESTAMP_MS, payload.updatedAtMs)
                }
                sendBroadcast(intent)
            } catch (t: Throwable) {
                Log.w(TAG, "dispatch live push to $pluginPkg failed", t)
            }
        }
    }

    private fun dispatchRemovalToPlugins(key: String) {
        val targets = installedPluginPackages()
        if (targets.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        for (pluginPkg in targets) {
            try {
                val intent = Intent(LiveBridgeContract.ACTION_LIVE_UPDATE_REMOVED).apply {
                    `package` = pluginPkg
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(LiveBridgeContract.EXTRA_LIVE_KEY, key)
                    putExtra(LiveBridgeContract.EXTRA_TIMESTAMP_MS, nowMs)
                }
                sendBroadcast(intent)
            } catch (t: Throwable) {
                Log.w(TAG, "dispatch live removal to $pluginPkg failed", t)
            }
        }
    }

    private fun installedPluginPackages(): List<String> =
        PackageNames.PLUGIN_PACKAGES.filter { pkg ->
            try {
                packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }

    companion object {
        private const val TAG = "LiveUpdatesListener"

        /** Checks whether Android NotificationListenerService access is granted for WearBridge. */
        fun isPermissionGranted(context: Context): Boolean =
            LiveUpdatesStore.isNotificationListenerEnabled(context)

        /** Opens system Notification Access settings so the user can grant listener permission. */
        fun buildSettingsIntent(): Intent =
            LiveUpdatesStore.buildNotificationListenerSettingsIntent()
    }
}
