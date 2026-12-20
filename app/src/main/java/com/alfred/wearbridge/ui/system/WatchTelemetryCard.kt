package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val telemetryTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private val DefaultFullChargeThresholdOptions = listOf(
    ChoiceOption(85, "85%"),
    ChoiceOption(95, "95%"),
    ChoiceOption(100, "100%"),
)

private val ExtendedFullChargeThresholdOptions = listOf(
    ChoiceOption(85, "85%"),
    ChoiceOption(90, "90%"),
    ChoiceOption(95, "95%"),
    ChoiceOption(100, "100%"),
)

/**
 * Watch battery, charging, wearing, and Bluetooth disconnection telemetry studio card
 * rendered in System Segment 0 ("系统环境").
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
    val batteryAccent = when {
        telemetry.isDisconnected -> colors.warning
        telemetry.isCharging -> colors.primary
        telemetry.hasBatteryLevel && telemetry.batteryLevel <= 15 -> colors.danger
        telemetry.hasBatteryLevel -> colors.primary
        else -> colors.inkTertiary
    }
    val batteryContainer = when {
        telemetry.isDisconnected -> colors.warningContainer
        telemetry.isCharging -> colors.primaryContainer
        telemetry.hasBatteryLevel && telemetry.batteryLevel <= 15 -> colors.dangerContainer
        telemetry.hasBatteryLevel -> colors.primaryContainer
        else -> colors.well
    }
    val headerBadge = when {
        telemetry.hasBatteryLevel && telemetry.isEffectivelyFull -> "满电 ${telemetry.batteryLevel}%"
        telemetry.hasBatteryLevel && telemetry.isCharging -> "充电 ${telemetry.batteryLevel}%"
        telemetry.hasBatteryLevel -> "电量 ${telemetry.batteryLevel}%"
        telemetry.connectionType != WatchConnectionType.UNKNOWN -> telemetry.connectionType.label
        else -> null
    }
    val thresholdOptions = remember(config.watchFullChargeThreshold) {
        if (config.watchFullChargeThreshold == 90) {
            ExtendedFullChargeThresholdOptions
        } else {
            DefaultFullChargeThresholdOptions
        }
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "手表电量与状态遥测",
            subtitle = "实时电量、系统蓝牙公告、融合设备中心、焦点通知与断连防丢",
            badgeText = headerBadge,
            badgeContentColor = batteryAccent,
            badgeContainerColor = batteryContainer,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (hasTelemetry) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(WearBridgeTokens.ChipShape)
                                .background(batteryContainer)
                                .border(
                                    WearBridgeTokens.HairlineBorder,
                                    batteryAccent.copy(alpha = 0.30f),
                                    WearBridgeTokens.ChipShape,
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (telemetry.hasBatteryLevel) "${telemetry.batteryLevel}%" else "--",
                                style = type.metricValue,
                                color = batteryAccent,
                                maxLines = 1,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = when {
                                        telemetry.isDisconnected -> "手表已断开连接"
                                        telemetry.isEffectivelyFull -> telemetry.chargingState.label
                                        telemetry.chargingState != WatchChargingState.UNKNOWN -> telemetry.chargingState.label
                                        else -> "Galaxy Watch 遥测在线"
                                    },
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.cardTitle,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (telemetry.connectionType != WatchConnectionType.UNKNOWN) {
                                    val connFg = when (telemetry.connectionType) {
                                        WatchConnectionType.BLUETOOTH -> colors.primary
                                        WatchConnectionType.CLOUD -> colors.primary
                                        WatchConnectionType.DISCONNECTED -> colors.warning
                                        WatchConnectionType.UNKNOWN -> colors.inkTertiary
                                    }
                                    val connBg = when (telemetry.connectionType) {
                                        WatchConnectionType.BLUETOOTH -> colors.primaryContainer
                                        WatchConnectionType.CLOUD -> colors.primaryContainer
                                        WatchConnectionType.DISCONNECTED -> colors.warningContainer
                                        WatchConnectionType.UNKNOWN -> colors.well
                                    }
                                    StatusPill(
                                        text = telemetry.connectionType.label,
                                        contentColor = connFg,
                                        containerColor = connBg,
                                        dotColor = connFg,
                                    )
                                }
                            }
                            val metaLine = buildList {
                                WatchTelemetryPolicy.formatRemainingDuration(telemetry.effectiveRemainingTimeMs)
                                    ?.let { remaining -> add("预计剩余 $remaining") }
                                if (telemetry.updatedAtMs > 0L) {
                                    add("更新于 ${formatTelemetryTime(telemetry.updatedAtMs)}")
                                }
                            }.joinToString(" / ")
                            if (metaLine.isNotEmpty()) {
                                Text(
                                    text = metaLine,
                                    style = type.caption,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (telemetry.hasBatteryLevel) {
                        val levelFraction = (telemetry.batteryLevel / 100f).coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(WearBridgeTokens.MicroBadgeShape)
                                .background(colors.well),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(levelFraction)
                                    .fillMaxHeight()
                                    .clip(WearBridgeTokens.MicroBadgeShape)
                                    .background(batteryAccent),
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        telemetry.isWearing?.let { wearing ->
                            MicroBadge(
                                text = if (wearing) "已佩戴" else "未佩戴",
                                contentColor = if (wearing) colors.primary else colors.inkSecondary,
                                containerColor = if (wearing) colors.primaryContainer else colors.well,
                            )
                        }
                        if (telemetry.isPsm) {
                            MicroBadge(
                                text = "省电模式",
                                contentColor = colors.warning,
                                containerColor = colors.warningContainer,
                            )
                        }
                        if (telemetry.theaterModeEnabled == true) {
                            MicroBadge(
                                text = "影院模式",
                                contentColor = colors.primary,
                                containerColor = colors.primaryContainer,
                            )
                        }
                        if (telemetry.isProtectedFully) {
                            MicroBadge(
                                text = "充电保护已满",
                                contentColor = colors.primary,
                                containerColor = colors.primaryContainer,
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(colors.inkTertiary, CircleShape),
                        )
                        Text(
                            text = "尚未收到手表电量遥测；手表连接或开始充电后将自动展示实时电量、充电与佩戴状态。",
                            modifier = Modifier.weight(1f),
                            style = type.caption,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }

            CardDivider()

            BridgeSwitchRow(
                title = "手表电量与 HyperOS 焦点通知",
                summary = "采集手表电量、充电与佩戴状态，充电时推送澎湃 OS 实时焦点通知与超级岛",
                checked = config.watchBatteryTelemetry,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWatchBatteryTelemetry(enabled))
                },
            )

            CardDivider()

            BridgeSwitchRow(
                title = "满电提醒",
                summary = "手表电量达到下方阈值或充电保护上限时推送高优提醒",
                checked = config.watchFullChargeAlert,
                enabled = config.watchBatteryTelemetry,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWatchFullChargeAlert(enabled))
                },
            )

            CardDivider()

            ChoiceChipsRow(
                title = "满电阈值",
                summary = "手表充电达到该百分比即触发满电提醒（单次充电周期仅提醒一次）",
                options = thresholdOptions,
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
                summary = "手表与手机蓝牙连接断开时立即发出防丢通知提醒",
                checked = config.watchDisconnectAlert,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWatchDisconnectAlert(enabled))
                },
            )

            CardDivider()

            BridgeSwitchRow(
                title = "系统蓝牙电量公告",
                summary = "向系统蓝牙上报手表电量与充电状态，供蓝牙设置、状态栏与电量小部件显示（需勾选 com.android.bluetooth）",
                checked = config.watchBluetoothBatteryBroadcast,
                enabled = config.watchBatteryTelemetry,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWatchBluetoothBatteryBroadcast(enabled))
                },
            )

            CardDivider()

            BridgeSwitchRow(
                title = "接入 HyperOS 融合设备控制中心",
                summary = "将手表卡片与实时电量写入澎湃 OS 融合设备中心，点击卡片查看电量并跳转穿戴设置（需勾选 com.mi.health）",
                checked = config.watchDeviceCenterBridge,
                enabled = config.watchBatteryTelemetry,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWatchDeviceCenterBridge(enabled))
                },
            )
        }
    }
}

private fun formatTelemetryTime(epochMs: Long): String =
    telemetryTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
