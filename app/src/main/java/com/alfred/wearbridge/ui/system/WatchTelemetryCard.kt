package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WatchBatteryGauge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val telemetryTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private val FullChargeThresholdOptions = SyncConfig.WATCH_FULL_CHARGE_THRESHOLD_CHOICES.map { pct ->
    ChoiceOption(pct, "$pct%")
}

/**
 * Watch Telemetry & HyperOS System Integration console ("手表遥测与系统集成"):
 * - Clean live Watch Hero Card with circular [WatchBatteryGauge] + flat 3-column status strip
 *   (no duplicate horizontal battery progress bar or scattered micro-badges)
 * - Focus notification, full-charge alert + single-row threshold picker, and disconnect alert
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

    val btPkg = state.effectiveConfig.bluetoothHostPackage
        .takeIf { it.isNotBlank() }
        ?: PackageNames.BLUETOOTH_PACKAGES.firstOrNull { pkg ->
            state.hookCompat.packageSummary(pkg)?.installed == true
        }
        ?: PackageNames.BLUETOOTH
    val btMissingScope = state.hookCompat.packageSummary(btPkg)
        ?.let { it.installed && it.inLspScope == false } == true
    val miHealthMissingScope = state.showDeviceCenterBridge &&
        state.hookCompat.packageSummary(PackageNames.MI_HEALTH)
            ?.let { it.installed && it.inLspScope == false } == true
    val supportsFocus = state.deviceCapabilities.profile.supportsHyperOsFocus

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        // Live Watch Telemetry Hero Card
        SurfaceCard(cornerRadius = WearBridgeTokens.HeroRadius) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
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
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (hasTelemetry) {
                        val dotColor = when {
                            telemetry.isDisconnected -> colors.danger
                            telemetry.isCharging || telemetry.isEffectivelyFull -> colors.success
                            telemetry.connectionType == WatchConnectionType.CLOUD -> colors.teal
                            else -> colors.success
                        }
                        val statusParts = buildList {
                            if (telemetry.connectionType != WatchConnectionType.UNKNOWN) {
                                add(telemetry.connectionType.label)
                            }
                            if (telemetry.isProtectedFully) {
                                add("充电保护已满")
                            } else if (telemetry.chargingState != WatchChargingState.UNKNOWN) {
                                add(telemetry.chargingState.label)
                            }
                            WatchTelemetryPolicy.formatRemainingDuration(telemetry.effectiveRemainingTimeMs)
                                ?.let { remaining ->
                                    if (telemetry.isCharging) {
                                        add("约 $remaining 充满")
                                    } else {
                                        add("约剩 $remaining")
                                    }
                                }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(dotColor, CircleShape),
                            )
                            Text(
                                text = statusParts.joinToString(" · ").ifBlank { "遥测正常" },
                                style = type.cardSummary,
                                color = colors.inkSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (telemetry.updatedAtMs > 0L) {
                            Text(
                                text = "最近上报 ${formatTelemetryTime(telemetry.updatedAtMs)}",
                                style = type.caption,
                                color = colors.inkTertiary,
                                maxLines = 1,
                            )
                        }
                    } else {
                        Text(
                            text = "等待手表连接或电量遥测上报",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                            maxLines = 1,
                        )
                    }
                }

                WatchBatteryGauge(
                    level = batteryLevel,
                    isCharging = telemetry.isCharging,
                    isFull = telemetry.isEffectivelyFull,
                    isPowerSave = telemetry.isPsm,
                    isDisconnected = telemetry.isDisconnected,
                    subLabel = "",
                    size = 76.dp,
                    strokeWidth = 6.5.dp,
                )
            }

            if (hasTelemetry) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    thickness = WearBridgeTokens.DividerThickness,
                    color = colors.divider,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelemetryStatCell(
                        label = "佩戴状态",
                        value = when (telemetry.isWearing) {
                            true -> "已佩戴"
                            false -> "未佩戴"
                            null -> "未上报"
                        },
                        valueColor = if (telemetry.isWearing == true) colors.inkPrimary else colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .width(WearBridgeTokens.DividerThickness)
                            .fillMaxHeight()
                            .padding(vertical = 10.dp)
                            .background(colors.divider),
                    )
                    TelemetryStatCell(
                        label = "省电模式",
                        value = if (telemetry.isPsm) "已开启" else "已关闭",
                        valueColor = if (telemetry.isPsm) colors.warning else colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .width(WearBridgeTokens.DividerThickness)
                            .fillMaxHeight()
                            .padding(vertical = 10.dp)
                            .background(colors.divider),
                    )
                    TelemetryStatCell(
                        label = "影院模式",
                        value = when (telemetry.theaterModeEnabled) {
                            true -> "已开启"
                            false -> "已关闭"
                            null -> "未上报"
                        },
                        valueColor = if (telemetry.theaterModeEnabled == true) colors.primary else colors.inkSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Group 1: Charging notifications & alerts
        Column {
            SectionHeader(title = if (supportsFocus) "焦点通知与充电提醒" else "充电与状态通知")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeSwitchRow(
                    title = if (supportsFocus) "手表电量与焦点通知" else "手表电量与充电通知",
                    summary = if (supportsFocus) {
                        "充电时自动推送 HyperOS 实时焦点通知"
                    } else {
                        "充电时推送常驻实时电量进度通知"
                    },
                    summaryMaxLines = 1,
                    checked = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchBatteryTelemetry(enabled))
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "手表满电提醒",
                    summary = "达到设定电量阈值时发送取下佩戴提醒",
                    summaryMaxLines = 1,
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
                    summary = "手表与手机蓝牙意外断开时立即发出通知",
                    summaryMaxLines = 1,
                    checked = config.watchDisconnectAlert,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchDisconnectAlert(enabled))
                    },
                )
            }
        }

        // Group 2: System-level integration (HyperOS Device Center strictly hidden on non-Xiaomi)
        Column {
            SectionHeader(title = "系统级集成")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeSwitchRow(
                    title = "系统蓝牙电量显示",
                    summary = if (btMissingScope) {
                        "需在 LSPosed 勾选「系统蓝牙」作用域"
                    } else {
                        "在蓝牙设置、状态栏与系统电量小部件显示手表电量"
                    },
                    summaryMaxLines = 2,
                    checked = config.watchBluetoothBatteryBroadcast,
                    enabled = config.watchBatteryTelemetry,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleWatchBluetoothBatteryBroadcast(enabled))
                    },
                )
                if (state.showDeviceCenterBridge) {
                    CardDivider()
                    BridgeSwitchRow(
                        title = "接入融合设备中心",
                        summary = if (miHealthMissingScope) {
                            "需在 LSPosed 勾选「小米运动健康」作用域"
                        } else {
                            "在 HyperOS 控制中心融合设备面板展示手表状态"
                        },
                        summaryMaxLines = 2,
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
}

@Composable
private fun TelemetryStatCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
        )
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 1,
        )
    }
}

private fun formatTelemetryTime(epochMs: Long): String {
    return telemetryTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
