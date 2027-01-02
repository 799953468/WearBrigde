package com.alfred.wearbridge.data.telemetry

import android.Manifest
import android.annotation.SuppressLint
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
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.telemetry.ChargingCapsuleMode
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.telemetry.WatchTelemetryTransition

/**
 * Posts ongoing charging/battery notifications using the best live capsule engine for the host:
 * - HyperOS Focus Notification / Super Island (`miui.focus.*`)
 * - Android 16+ (API 36+) native Live Updates (`Notification.ProgressStyle` + promoted ongoing),
 *   covering Pixel / AOSP, Nothing OS, and ColorOS 16+ Fluid Cloud
 * - OriginOS Atomic Island (`notification.superx.*`, with 10s cadence throttling and clean end)
 * - Standard Android progress notifications on older non-OEM builds
 *
 * Also posts full-charge and Bluetooth disconnection alerts.
 */
class WatchTelemetryNotifier(
    context: Context,
    private val profileProvider: (() -> DeviceProfile)? = null,
) {

    private val appContext = context.applicationContext

    @Volatile
    private var originOsIslandActive = false

    @Volatile
    private var lastOriginOsUpdateAtMs = 0L

    @Volatile
    private var lastOriginOsLevel = -1

    @Volatile
    private var lastOriginOsFull = false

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
        if (!canPostNotifications()) {
            return
        }
        val nm = notificationManager() ?: return
        ensureChannels(nm)

        val profile = currentProfile()
        val mode = WatchTelemetryPolicy.resolveChargingCapsuleMode(profile)
        val (title, content) = WatchTelemetryPolicy.buildChargingNotificationCopy(state)
        val level = state.batteryLevel.coerceIn(0, 100)
        val contentIntent = launchMainPendingIntent()

        val builder = Notification.Builder(appContext, CHANNEL_CHARGING)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(contentIntent)

        when (mode) {
            ChargingCapsuleMode.HYPEROS_FOCUS -> {
                applyAndroidLiveUpdateOrProgress(builder, state, level)
                val extras = Bundle().apply {
                    putBoolean(EXTRA_MIUI_FOCUS_ENABLE, true)
                    putString(EXTRA_MIUI_FOCUS_TICKER, title)
                    putString(EXTRA_MIUI_FOCUS_PARAM, WatchTelemetryPolicy.buildHyperOsFocusPayload(state))
                }
                builder.addExtras(extras)
            }

            ChargingCapsuleMode.COLOROS_FLUID_CLOUD,
            ChargingCapsuleMode.ANDROID_LIVE_UPDATE,
            -> {
                applyAndroidLiveUpdateOrProgress(builder, state, level)
            }

            ChargingCapsuleMode.ORIGINOS_ATOMIC_ISLAND -> {
                val nowMs = System.currentTimeMillis()
                val isFull = state.isEffectivelyFull
                if (WatchTelemetryPolicy.shouldThrottleOriginOsAtomicUpdate(
                        lastSentAtMs = lastOriginOsUpdateAtMs,
                        nowMs = nowMs,
                        previousLevel = lastOriginOsLevel,
                        currentLevel = level,
                        previousFull = lastOriginOsFull,
                        currentFull = isFull,
                    )
                ) {
                    return
                }
                applyAndroidLiveUpdateOrProgress(builder, state, level)
                val operation = if (originOsIslandActive) {
                    ORIGINOS_SUPERX_OP_UPDATE
                } else {
                    ORIGINOS_SUPERX_OP_CREATE
                }
                val extras = Bundle().apply {
                    putInt(EXTRA_ORIGINOS_SUPERX_OPERATION, operation)
                    putBoolean(EXTRA_ORIGINOS_SUPERX_SHOW_NOTIFY, true)
                    putInt(EXTRA_ORIGINOS_SUPERX_TEMPLATE, ORIGINOS_SUPERX_TEMPLATE_DEFAULT)
                    putParcelable(EXTRA_ORIGINOS_SUPERX_CLICK_RESP, contentIntent)
                    putString(EXTRA_ORIGINOS_SUPERX_SCENE, ORIGINOS_SUPERX_SCENE_CHARGING)
                }
                builder.addExtras(extras)
                originOsIslandActive = true
                lastOriginOsUpdateAtMs = nowMs
                lastOriginOsLevel = level
                lastOriginOsFull = isFull
            }

            ChargingCapsuleMode.STANDARD_PROGRESS -> {
                builder.setProgress(100, level, false)
            }
        }

        safelyNotify(nm, NOTIF_ID_CHARGING_ONGOING, builder.build())
    }

    fun cancelChargingOngoing() {
        val nm = notificationManager() ?: return
        if (originOsIslandActive) {
            originOsIslandActive = false
            lastOriginOsUpdateAtMs = 0L
            lastOriginOsLevel = -1
            lastOriginOsFull = false
            if (canPostNotifications()) {
                val endExtras = Bundle().apply {
                    putInt(EXTRA_ORIGINOS_SUPERX_OPERATION, ORIGINOS_SUPERX_OP_END)
                    putBoolean(EXTRA_ORIGINOS_SUPERX_SHOW_NOTIFY, false)
                    putString(EXTRA_ORIGINOS_SUPERX_SCENE, ORIGINOS_SUPERX_SCENE_CHARGING)
                }
                val dismissNotification = Notification.Builder(appContext, CHANNEL_CHARGING)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("Galaxy Watch 充电已结束")
                    .setAutoCancel(true)
                    .addExtras(endExtras)
                    .build()
                safelyNotify(nm, NOTIF_ID_CHARGING_ONGOING, dismissNotification)
            }
        }
        nm.cancel(NOTIF_ID_CHARGING_ONGOING)
    }

    @SuppressLint("NewApi")
    private fun applyAndroidLiveUpdateOrProgress(
        builder: Notification.Builder,
        state: WatchTelemetryState,
        level: Int,
    ) {
        if (Build.VERSION.SDK_INT >= 36) {
            val shortText = WatchTelemetryPolicy.buildLiveUpdateShortCriticalText(state)
            val progressStyle = Notification.ProgressStyle()
                .setStyledByProgress(true)
                .setProgress(level)
                .addProgressSegment(Notification.ProgressStyle.Segment(100))
            builder.setStyle(progressStyle)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(shortText)
        } else {
            builder.setProgress(100, level, false)
        }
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
                    "手表充电进度",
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

    private fun currentProfile(): DeviceProfile {
        return profileProvider?.invoke() ?: DeviceProfile.unknown(sdkInt = Build.VERSION.SDK_INT)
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

        private const val EXTRA_ORIGINOS_SUPERX_OPERATION = "notification.superx.operation"
        private const val EXTRA_ORIGINOS_SUPERX_SHOW_NOTIFY = "notification.superx.showNotify"
        private const val EXTRA_ORIGINOS_SUPERX_TEMPLATE = "notification.superx.template"
        private const val EXTRA_ORIGINOS_SUPERX_CLICK_RESP = "notification.superx.clickResp"
        private const val EXTRA_ORIGINOS_SUPERX_SCENE = "notification.superx.scene"
        private const val ORIGINOS_SUPERX_OP_CREATE = 0
        private const val ORIGINOS_SUPERX_OP_UPDATE = 1
        private const val ORIGINOS_SUPERX_OP_END = 2
        private const val ORIGINOS_SUPERX_TEMPLATE_DEFAULT = 1
        private const val ORIGINOS_SUPERX_SCENE_CHARGING = "WEARBRIDGE_WATCH_CHARGING"
    }
}
