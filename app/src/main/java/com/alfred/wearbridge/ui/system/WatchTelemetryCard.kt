package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WatchBatteryGauge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val telemetryTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * Full 4-option full-charge threshold list matching [SyncConfig.WATCH_FULL_CHARGE_THRESHOLD_CHOICES]
 * (85%, 90%, 95%, 100%).
 */
private val FullChargeThresholdOptions = SyncConfig.WATCH_FULL_CHARGE_THRESHOLD_CHOICES.map { pct ->
    ChoiceOption(pct, "$pct%")
}

/**
 * Watch Telemetry & HyperOS System Integration console ("手表遥测与系统集成"):
 * - Live [WatchBatteryGauge] hero card with charging/connection pills and wearing/PSM/theater/protection badges
 * - Focus notification, full-charge alert + full 4-option threshold (85/90/95/100%), and disconnect alert
 * - HyperOS system-level Bluetooth battery broadcast & Converged Device Control Center integration
 */
@Composable
fun WatchTelemetryCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val telemetry = state.watchTelemetry

    val hasTelemetry = telemetry.hasBatteryLevel || telemetry.updatedAtMs > 0L
    val batteryLevel: Int? = if (telemetry.hasBatteryLevel) {
        telemetry.batteryLevel.coerceIn(0, 100)
    } else {
        null
    }
    val progressAccent = when {
        telemetry.isDisconnected -> colors.danger
        telemetry.isCharging || telemetry.isEffectivelyFull -> colors.success
        batteryLevel != null && batteryLevel <= 15 -> colors.danger
        telemetry.isPsm || (batteryLevel != null && batteryLevel <= 25) -> colors.warning
        batteryLevel != null -> colors.success
        else -> colors.inkTertiary
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        // Hero live telemetry card with circular WatchBatteryGauge
        SurfaceCard(
            cornerRadius = WearBridgeTokens.HeroRadius,
            contentPadding = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                WatchBatteryGauge(
                    level = batteryLevel,
                    isCharging = telemetry.isCharging,
                    isFull = telemetry.isEffectivelyFull,
                    isPowerSave = telemetry.isPsm,
                    isDisconnected = telemetry.isDisconnected,
                    size = 92.dp,
                    strokeWidth = 8.dp,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val deviceTitle = telemetry.deviceName?.takeIf { it.isNotBlank() }
                        ?: if (telemetry.isDisconnected) "手表已断开连接" else "Galaxy Watch"
                    Text(
                        text = deviceTitle,
                        style = type.heroTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (hasTelemetry) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (telemetry.chargingState != WatchChargingState.UNKNOWN || telemetry.isEffectivelyFull) {
                                val chargeFg = when {
                                    telemetry.isDisconnected -> colors.onDangerContainer
                                    telemetry.isCharging || telemetry.isEffectivelyFull -> colors.onSuccessContainer
                                    else -> colors.inkSecondary
                                }
                                val chargeBg = when {
                                    telemetry.isDisconnected -> colors.dangerContainer
                                    telemetry.isCharging || telemetry.isEffectivelyFull -> colors.successContainer
                                    else -> colors.well
                                }
                                val chargeDot = when {
                                    telemetry.isDisconnected -> colors.danger
                                    telemetry.isCharging || telemetry.isEffectivelyFull -> colors.success
                                    else -> null
                                }
                                StatusPill(
                                    text = if (telemetry.isProtectedFully) {
                                        "充电保护已满"
                                    } else {
                                        telemetry.chargingState.label
                                    },
                                    contentColor = chargeFg,
                                    containerColor = chargeBg,
                                    dotColor = chargeDot,
                                )
                            }

                            if (telemetry.connectionType != WatchConnectionType.UNKNOWN) {
                                val connFg = when (telemetry.connectionType) {
                                    WatchConnectionType.BLUETOOTH -> colors.onPrimaryContainer
                                    WatchConnectionType.CLOUD -> colors.onTealContainer
                                    WatchConnectionType.DISCONNECTED -> colors.onDangerContainer
                                    WatchConnectionType.UNKNOWN -> colors.inkTertiary
                                }
                                val connBg = when (telemetry.connectionType) {
                                    WatchConnectionType.BLUETOOTH -> colors.primaryContainer
                                    WatchConnectionType.CLOUD -> colors.tealContainer
                                    WatchConnectionType.DISCONNECTED -> colors.dangerContainer
                                    WatchConnectionType.UNKNOWN -> colors.well
                                }
                                val connDot = when (telemetry.connectionType) {
                                    WatchConnectionType.BLUETOOTH -> colors.primary
                                    WatchConnectionType.CLOUD -> colors.teal
                                    WatchConnectionType.DISCONNECTED -> colors.danger
                                    WatchConnectionType.UNKNOWN -> null
                                }
                                StatusPill(
                                    text = telemetry.connectionType.label,
                                    contentColor = connFg,
                                    containerColor = connBg,
                                    dotColor = connDot,
                                )
                            }
                        }

                        val metaLine = buildList {
                            WatchTelemetryPolicy.formatRemainingDuration(telemetry.effectiveRemainingTimeMs)
                                ?.let { remaining -> add("预计剩余 $remaining") }
                            if (telemetry.updatedAtMs > 0L) {
                                add("更新于 ${formatTelemetryTime(telemetry.updatedAtMs)}")
                            }
                        }.joinToString(" · ")
                        if (metaLine.isNotEmpty()) {
                            Text(
                                text = metaLine,
                                style = type.caption,
                                color = colors.inkSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = "等待手表连接或充电遥测",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (batteryLevel != null) {
                Spacer(Modifier.height(14.dp))
                val levelFraction = (batteryLevel / 100f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(WearBridgeTokens.PillShape)
                        .background(colors.gaugeTrack),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(levelFraction)
                            .fillMaxHeight()
                            .clip(WearBridgeTokens.PillShape)
                            .background(progressAccent),
                    )
                }
            }

            if (hasTelemetry) {
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    telemetry.isWearing?.let { wearing ->
                        MicroBadge(
                            text = if (wearing) "已佩戴" else "未佩戴",
                            contentColor = if (wearing) colors.onSuccessContainer else colors.inkSecondary,
                            containerColor = if (wearing) colors.successContainer else colors.well,
                        )
                    }
                    MicroBadge(
                        text = if (telemetry.isPsm) "省电开" else "省电关",
                        contentColor = if (telemetry.isPsm) colors.onWarningContainer else colors.inkSecondary,
                        containerColor = if (telemetry.isPsm) colors.warningContainer else colors.well,
                    )
                    telemetry.theaterModeEnabled?.let { theater ->
                        MicroBadge(
                            text = if (theater) "影院开" else "影院关",
                            contentColor = if (theater) colors.onPrimaryContainer else colors.inkSecondary,
                            containerColor = if (theater) colors.primaryContainer else colors.well,
                        )
                    }
                    if (telemetry.isProtectedFully) {
                        MicroBadge(
                            text = "充电保护已满",
                            contentColor = colors.onSuccessContainer,
                            containerColor = colors.successContainer,
                        )
                    }
                }
            }
        }

        // Group 1: Focus notifications & charging alerts
        Column {
            SectionHeader(title = "焦点通知与充电提醒")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeSwitchRow(
                    title = "手表电量与焦点通知",
                    summary = "充电时推送 HyperOS 焦点通知",
                    summaryMaxLines = 1,
                    checked = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchBatteryTelemetry(enabled))
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "手表满电提醒",
                    summary = null,
                    checked = config.watchFullChargeAlert,
                    enabled = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchFullChargeAlert(enabled))
                    },
                )
                CardDivider()
                ChoiceChipsRow(
                    title = "满电提醒阈值",
                    summary = null,
                    options = FullChargeThresholdOptions,
                    selected = config.watchFullChargeThreshold,
                    enabled = config.watchBatteryTelemetry && config.watchFullChargeAlert,
                    accentColor = colors.primary,
                    onSelect = { threshold ->
                        onAction(AppUiAction.SetWatchFullChargeThreshold(threshold))
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "蓝牙断连提醒",
                    summary = null,
                    checked = config.watchDisconnectAlert,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchDisconnectAlert(enabled))
                    },
                )
            }
        }

        // Group 2: HyperOS system-level integration
        Column {
            SectionHeader(title = "HyperOS 系统级集成")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeSwitchRow(
                    title = "系统蓝牙电量公告",
                    summary = "需勾选 com.android.bluetooth",
                    summaryMaxLines = 1,
                    checked = config.watchBluetoothBatteryBroadcast,
                    enabled = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchBluetoothBatteryBroadcast(enabled))
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "接入 HyperOS 融合设备控制中心",
                    summary = "需勾选 com.mi.health",
                    summaryMaxLines = 1,
                    checked = config.watchDeviceCenterBridge,
                    enabled = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchDeviceCenterBridge(enabled))
                    },
                )
            }
        }
    }
}

private fun formatTelemetryTime(epochMs: Long): String {
    return telemetryTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
