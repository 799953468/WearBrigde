package com.alfred.wearbridge.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.alfred.wearbridge.MainActivity
import com.alfred.wearbridge.R
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState

/**
 * Pure-Android Bento-styled home screen widget rendering live Galaxy Watch battery, charging,
 * wearing, and connection status across every Android launcher (HyperOS, ColorOS, OriginOS,
 * Flyme, Pixel Launcher, Nothing OS, etc.) with zero background polling drain.
 */
class WatchTelemetryWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val state = readCurrentState(context)
        val views = buildRemoteViews(context, state)
        for (widgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    companion object {
        /** Pushes the latest cached telemetry snapshot to all active home screen widget instances. */
        fun requestUpdate(context: Context) {
            try {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext) ?: return
                val component = ComponentName(appContext, WatchTelemetryWidgetProvider::class.java)
                val ids = manager.getAppWidgetIds(component)
                if (ids.isEmpty()) {
                    return
                }
                val state = readCurrentState(appContext)
                val views = buildRemoteViews(appContext, state)
                for (widgetId in ids) {
                    manager.updateAppWidget(widgetId, views)
                }
            } catch (_: Throwable) {
            }
        }

        /** Requests launcher pinning of the watch telemetry widget when supported by the host launcher. */
        fun requestPin(context: Context): Boolean {
            return try {
                val appContext = context.applicationContext
                val manager = AppWidgetManager.getInstance(appContext) ?: return false
                if (!manager.isRequestPinAppWidgetSupported) {
                    return false
                }
                val component = ComponentName(appContext, WatchTelemetryWidgetProvider::class.java)
                manager.requestPinAppWidget(component, null, null)
            } catch (_: Throwable) {
                false
            }
        }

        /** Pure-JVM formatting helper for widget title, primary battery label, and subtitle status. */
        internal fun formatWidgetSnapshot(state: WatchTelemetryState): WidgetSnapshot {
            val title = state.deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: "Galaxy Watch"
            val hasData = state.hasBatteryLevel || state.updatedAtMs > 0L
            val level = if (state.hasBatteryLevel) state.batteryLevel.coerceIn(0, 100) else 0
            val batteryText = if (state.hasBatteryLevel) "$level%" else "--"

            val badgeText = when {
                !hasData -> "等待遥测"
                state.isDisconnected -> "已断开"
                state.isEffectivelyFull -> "已充满"
                state.isCharging -> "充电中"
                state.isPsm -> "省电模式"
                state.connectionType == WatchConnectionType.CLOUD -> "云端在线"
                else -> "已连接"
            }

            val detailParts = buildList {
                if (!hasData) {
                    add("轻触打开 WearBridge 查看手表状态")
                } else {
                    if (state.isDisconnected) {
                        add("蓝牙连接已断开")
                    } else if (state.isCharging) {
                        val remaining = WatchTelemetryPolicy.formatRemainingDuration(state.effectiveRemainingTimeMs)
                        if (remaining != null) {
                            add("约 $remaining 充满")
                        } else {
                            add(state.chargingState.label)
                        }
                    } else {
                        when (state.isWearing) {
                            true -> add("已佩戴")
                            false -> add("未佩戴")
                            null -> Unit
                        }
                        if (state.theaterModeEnabled == true) {
                            add("影院模式")
                        }
                        if (state.chargingState == WatchChargingState.DISCHARGING) {
                            WatchTelemetryPolicy.formatRemainingDuration(state.effectiveRemainingTimeMs)
                                ?.let { remaining -> add("约剩 $remaining") }
                        }
                    }
                }
            }

            val subtitle = detailParts.joinToString(" · ").ifBlank {
                if (state.connectionType != WatchConnectionType.UNKNOWN) {
                    state.connectionType.label
                } else {
                    "遥测正常"
                }
            }

            return WidgetSnapshot(
                title = title,
                batteryText = batteryText,
                progress = level,
                badgeText = badgeText,
                subtitle = subtitle,
            )
        }

        private fun readCurrentState(context: Context): WatchTelemetryState {
            return try {
                WearBridgeApp.from(context).watchTelemetryStore.current()
            } catch (_: Throwable) {
                WatchTelemetryState()
            }
        }

        private fun buildRemoteViews(context: Context, state: WatchTelemetryState): RemoteViews {
            val snapshot = formatWidgetSnapshot(state)
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                WIDGET_REQUEST_CODE,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            return RemoteViews(context.packageName, R.layout.widget_watch_telemetry).apply {
                setOnClickPendingIntent(R.id.widget_root, pendingIntent)
                setTextViewText(R.id.widget_title, snapshot.title)
                setTextViewText(R.id.widget_badge, snapshot.badgeText)
                setTextViewText(R.id.widget_battery, snapshot.batteryText)
                setTextViewText(R.id.widget_subtitle, snapshot.subtitle)
                setProgressBar(R.id.widget_progress, 100, snapshot.progress, false)
            }
        }

        private const val WIDGET_REQUEST_CODE = 4201
    }

    internal data class WidgetSnapshot(
        val title: String,
        val batteryText: String,
        val progress: Int,
        val badgeText: String,
        val subtitle: String,
    )
}
