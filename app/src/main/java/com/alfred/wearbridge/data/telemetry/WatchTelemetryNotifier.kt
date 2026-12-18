package com.alfred.wearbridge.data.telemetry

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.alfred.wearbridge.MainActivity
import com.alfred.wearbridge.R
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.telemetry.WatchTelemetryTransition

/**
 * Posts ongoing charging/battery notifications (with Xiaomi HyperOS Focus / Super Island metadata
 * extras and automatic standard Android notification fallback) as well as full-charge and Bluetooth
 * disconnection alerts.
 */
class WatchTelemetryNotifier(context: Context) {

    private val appContext = context.applicationContext

    fun applyTransition(transition: WatchTelemetryTransition) {
        val state = transition.nextState
        if (transition.showChargingOngoing) {
            showChargingOngoing(state)
        } else if (transition.cancelChargingOngoing) {
            cancelChargingOngoing()
        }

        if (transition.triggerFullChargeAlert) {
            showFullChargeAlert(state)
        } else if (transition.cancelFullChargeAlert) {
            cancelFullChargeAlert()
        }

        if (transition.triggerDisconnectAlert) {
            showDisconnectAlert(state)
        } else if (transition.cancelDisconnectAlert) {
            cancelDisconnectAlert()
        }
    }

    fun showChargingOngoing(state: WatchTelemetryState) {
        if (!canPostNotifications()) return
        val nm = notificationManager() ?: return
        ensureChannels(nm)

        val (title, content) = WatchTelemetryPolicy.buildChargingNotificationCopy(state)
        val level = state.batteryLevel.coerceIn(0, 100)
        val builder = Notification.Builder(appContext, CHANNEL_CHARGING)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setProgress(100, level, false)
            .setContentIntent(launchMainPendingIntent())

        if (isHyperOsOrMiuiDevice()) {
            val extras = Bundle().apply {
                putBoolean(EXTRA_MIUI_FOCUS_ENABLE, true)
                putString(EXTRA_MIUI_FOCUS_TICKER, title)
                putString(EXTRA_MIUI_FOCUS_PARAM, WatchTelemetryPolicy.buildHyperOsFocusPayload(state))
            }
            builder.addExtras(extras)
        }

        safelyNotify(nm, NOTIF_ID_CHARGING_ONGOING, builder.build())
    }

    fun cancelChargingOngoing() {
        notificationManager()?.cancel(NOTIF_ID_CHARGING_ONGOING)
    }

    fun showFullChargeAlert(state: WatchTelemetryState) {
        if (!canPostNotifications()) return
        val nm = notificationManager() ?: return
        ensureChannels(nm)

        val (title, content) = WatchTelemetryPolicy.buildFullChargeCopy(state)
        val notification = Notification.Builder(appContext, CHANNEL_ALERTS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(launchMainPendingIntent())
            .build()

        safelyNotify(nm, NOTIF_ID_FULL_CHARGE, notification)
    }

    fun cancelFullChargeAlert() {
        notificationManager()?.cancel(NOTIF_ID_FULL_CHARGE)
    }

    fun showDisconnectAlert(state: WatchTelemetryState) {
        if (!canPostNotifications()) return
        val nm = notificationManager() ?: return
        ensureChannels(nm)

        val (title, content) = WatchTelemetryPolicy.buildDisconnectCopy(state)
        val notification = Notification.Builder(appContext, CHANNEL_ALERTS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(launchMainPendingIntent())
            .build()

        safelyNotify(nm, NOTIF_ID_DISCONNECT, notification)
    }

    fun cancelDisconnectAlert() {
        notificationManager()?.cancel(NOTIF_ID_DISCONNECT)
    }

    fun canPostNotifications(): Boolean =
        appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun notificationManager(): NotificationManager? =
        appContext.getSystemService(NotificationManager::class.java)

    private fun ensureChannels(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_CHARGING) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_CHARGING,
                    "手表充电进度（焦点通知）",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "显示 Galaxy Watch 实时充电电量与预计剩余时间"
                    setShowBadge(false)
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_ALERTS) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ALERTS,
                    "手表满电与断连提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "手表充满电、达到充电保护上限或蓝牙断开时提醒"
                },
            )
        }
    }

    private fun launchMainPendingIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun safelyNotify(nm: NotificationManager, id: Int, notification: Notification) {
        try {
            nm.notify(id, notification)
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "post telemetry notification #$id failed", t)
        }
    }

    private fun isHyperOsOrMiuiDevice(): Boolean {
        val brand = Build.BRAND.orEmpty()
        val manufacturer = Build.MANUFACTURER.orEmpty()
        return brand.equals("Xiaomi", ignoreCase = true) ||
            brand.equals("Redmi", ignoreCase = true) ||
            brand.equals("POCO", ignoreCase = true) ||
            manufacturer.equals("Xiaomi", ignoreCase = true)
    }

    companion object {
        const val CHANNEL_CHARGING = "watch_charging_status"
        const val CHANNEL_ALERTS = "watch_alerts"

        const val NOTIF_ID_CHARGING_ONGOING = 4101
        const val NOTIF_ID_FULL_CHARGE = 4102
        const val NOTIF_ID_DISCONNECT = 4103

        private const val EXTRA_MIUI_FOCUS_ENABLE = "miui.focus.enable"
        private const val EXTRA_MIUI_FOCUS_TICKER = "miui.focus.ticker"
        private const val EXTRA_MIUI_FOCUS_PARAM = "miui.focus.param"
    }
}
