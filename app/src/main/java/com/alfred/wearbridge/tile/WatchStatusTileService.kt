package com.alfred.wearbridge.tile

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.alfred.wearbridge.MainActivity
import com.alfred.wearbridge.R
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState

/**
 * Android Quick Settings Tile displaying live Galaxy Watch battery, charging, wearing, and
 * connection status directly in the system notification shade across all Android 14+ ROMs.
 */
class WatchStatusTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        renderTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            TILE_LAUNCH_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            startActivityAndCollapse(pendingIntent)
        } catch (_: Throwable) {
        }
    }

    private fun renderTile() {
        val tile = qsTile ?: return
        val state = try {
            WearBridgeApp.from(this).watchTelemetryStore.current()
        } catch (_: Throwable) {
            WatchTelemetryState()
        }
        val presentation = formatTilePresentation(state)
        tile.label = presentation.label
        tile.subtitle = presentation.subtitle
        tile.state = if (presentation.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    companion object {
        /** Requests Android SystemUI to re-bind and refresh the tile when watch telemetry updates. */
        fun requestListeningUpdate(context: Context) {
            try {
                val appContext = context.applicationContext
                requestListeningState(
                    appContext,
                    ComponentName(appContext, WatchStatusTileService::class.java),
                )
            } catch (_: Throwable) {
            }
        }

        /** Prompts the user via Android 13+ [StatusBarManager] to pin the Watch status Quick Tile. */
        fun requestAddTile(context: Context, onResult: ((Int) -> Unit)? = null): Boolean {
            return try {
                val appContext = context.applicationContext
                val sbm = appContext.getSystemService(StatusBarManager::class.java) ?: return false
                val component = ComponentName(appContext, WatchStatusTileService::class.java)
                val icon = Icon.createWithResource(appContext, R.drawable.ic_tile_watch)
                sbm.requestAddTileService(
                    component,
                    appContext.getString(R.string.qs_tile_watch_status_label),
                    icon,
                    appContext.mainExecutor,
                ) { resultCode ->
                    onResult?.invoke(resultCode)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }

        /** Pure-JVM formatting helper for Quick Settings Tile label, subtitle, and active state. */
        internal fun formatTilePresentation(state: WatchTelemetryState): TilePresentation {
            val label = state.deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: "Galaxy Watch"
            val hasData = state.hasBatteryLevel || state.updatedAtMs > 0L
            if (!hasData) {
                return TilePresentation(
                    label = label,
                    subtitle = "等待遥测",
                    active = false,
                )
            }
            if (state.isDisconnected) {
                val levelPart = if (state.hasBatteryLevel) "${state.batteryLevel.coerceIn(0, 100)}% · " else ""
                return TilePresentation(
                    label = label,
                    subtitle = "${levelPart}已断开",
                    active = false,
                )
            }
            val levelText = if (state.hasBatteryLevel) "${state.batteryLevel.coerceIn(0, 100)}%" else "在线"
            val suffix = when {
                state.isEffectivelyFull -> "已充满"
                state.isCharging -> "充电中"
                state.theaterModeEnabled == true -> "影院"
                state.isPsm -> "省电"
                state.isWearing == true -> "已佩戴"
                state.isWearing == false -> "未佩戴"
                state.connectionType == WatchConnectionType.CLOUD -> "云端"
                else -> "已连接"
            }
            return TilePresentation(
                label = label,
                subtitle = "$levelText · $suffix",
                active = true,
            )
        }

        private const val TILE_LAUNCH_REQUEST_CODE = 4202
    }

    internal data class TilePresentation(
        val label: String,
        val subtitle: String,
        val active: Boolean,
    )
}
