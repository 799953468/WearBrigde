package com.alfred.wearbridge.ui.dashboard

import android.app.NotificationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WatchBatteryGauge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Info

/**
 * Clean, spacious Watch Overview Hero Card:
 * - Upper zone (taps -> Watch Telemetry): watch device title, single-line connection/wearing/charging
 *   subtitle with a semantic status dot, and a crisp right-aligned [WatchBatteryGauge].
 * - Optional inline crimson alert strip ONLY when a Hook circuit breaker trips.
 * - Lower zone: flat 3-column typographic status strip (`手表模式`, `手机勿扰`, `环境就绪`)
 *   separated by hairline dividers, zero nested boxes-inside-boxes.
 */
@Composable
fun BridgeHeroCard(
    state: AppUiState,
    onOpenSetup: () -> Unit,
    onOpenWatchTelemetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCompat: () -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val status = state.syncStatus
    val config = state.config
    val effective = state.effectiveConfig
    val ka = state.keepAlive
    val telemetry = state.watchTelemetry

    val dndPillarActive = (config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch || config.theaterModeSync)) ||
        config.wearingAutoMutePhone
    val alarmPillarActive = effective.alarmSync ||
        effective.timerSyncEnabled ||
        effective.worldClockSyncEnabled ||
        config.calendarEnhanceEnabled
    val healthPillarActive = effective.miHealthSync
    val unlockPillarActive = state.enabledUnlockCount > 0 ||
        config.voiceRecorderEnhanceEnabled ||
        config.cameraControllerEnabled
    val keepAlivePillarActive = (ka.config.enabled && state.isRootGranted) ||
        config.wifiConfigSyncEnabled ||
        config.watchBatteryTelemetry
    val activePillars = listOf(
        dndPillarActive,
        alarmPillarActive,
        healthPillarActive,
        unlockPillarActive,
        keepAlivePillarActive,
    ).count { it }

    val visualState = when {
        !state.isChecked -> BridgeVisualState.CHECKING
        !state.isModuleActive || !report.requiredOk -> BridgeVisualState.INACTIVE
        activePillars == 0 -> BridgeVisualState.PAUSED
        else -> BridgeVisualState.ACTIVE
    }

    val watchTitle = when {
        !telemetry.deviceName.isNullOrBlank() && state.isModuleActive -> telemetry.deviceName
        visualState == BridgeVisualState.CHECKING -> "正在检查运行环境"
        !state.isModuleActive -> "模块尚未激活"
        else -> "Galaxy Watch"
    }

    val remainingDuration = WatchTelemetryPolicy.formatRemainingDuration(telemetry.effectiveRemainingTimeMs)
    val wearingHint = when (telemetry.isWearing) {
        true -> "已佩戴"
        false -> "未佩戴"
        null -> null
    }
    val chargingHint = when {
        telemetry.isEffectivelyFull -> "已充满"
        telemetry.isCharging && remainingDuration != null -> "充电中 · 约 $remainingDuration 充满"
        telemetry.isCharging -> "充电中"
        telemetry.hasBatteryLevel && remainingDuration != null -> "预计续航 $remainingDuration"
        else -> null
    }

    val statusDotColor = when {
        !state.isChecked -> colors.inkTertiary
        !state.isModuleActive || telemetry.connectionType == WatchConnectionType.DISCONNECTED -> colors.danger
        !report.requiredOk || activePillars == 0 -> colors.warning
        telemetry.connectionType == WatchConnectionType.CLOUD -> colors.teal
        else -> colors.success
    }

    val statusLine = when {
        !state.isChecked -> "正在读取模块与权限状态…"
        !state.isModuleActive -> "请在 LSPosed 启用模块并重启手机"
        telemetry.connectionType == WatchConnectionType.DISCONNECTED -> "蓝牙连接已断开"
        !report.requiredOk -> "部分必要权限待配置，点按下方环境项修复"
        else -> {
            val connLabel = when (telemetry.connectionType) {
                WatchConnectionType.BLUETOOTH -> "蓝牙已连接"
                WatchConnectionType.CLOUD -> "远程云端连接"
                WatchConnectionType.DISCONNECTED -> "蓝牙已断开"
                WatchConnectionType.UNKNOWN -> if (activePillars > 0) "桥接运行中" else "功能已暂停"
            }
            buildList {
                add(connLabel)
                if (chargingHint != null) {
                    add(chargingHint)
                } else if (wearingHint != null) {
                    add(wearingHint)
                }
            }.joinToString(" · ")
        }
    }

    val watchSleeping = status.watchBedtimeState == true
    val watchDndOn = status.watchDndState == true
    val phoneDndOn = report.dndFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        report.dndFilter != 0

    val watchModeValue = when {
        telemetry.theaterModeEnabled == true -> "影院模式"
        watchSleeping -> "睡眠中"
        watchDndOn -> "勿扰开启"
        telemetry.isPsm -> "省电模式"
        else -> "正常"
    }
    val watchModeColor = when {
        watchSleeping || watchDndOn || telemetry.theaterModeEnabled == true -> colors.primary
        telemetry.isPsm -> colors.warning
        else -> colors.inkPrimary
    }

    val phoneDndValue = dndFilterShortLabel(report.dndFilter)
    val batteryLevel: Int? = if (telemetry.hasBatteryLevel) {
        telemetry.batteryLevel.coerceIn(0, 100)
    } else {
        null
    }

    val adaptation = state.adaptationState
    val compatAlertLabel = if (adaptation != null) {
        val visible = adaptation.visibleEvaluations
        val circuitCount = visible.count { it.state == AppAdaptationState.RUNTIME_CIRCUIT_OPEN }
        val incompCount = visible.count {
            it.state == AppAdaptationState.INCOMPATIBLE_BYTECODE ||
                it.state == AppAdaptationState.INCOMPATIBLE_VERSION
        }
        val missingReqCount = visible.count { it.state == AppAdaptationState.NOT_INSTALLED_REQUIRED }
        when {
            circuitCount > 0 -> "$circuitCount 项 Hook 异常熔断，点按排查"
            incompCount > 0 -> "$incompCount 项软件版本或字节码不兼容，点按查看"
            missingReqCount > 0 -> "缺少 $missingReqCount 项必需软件，点按查看适配范围"
            else -> null
        }
    } else {
        val enabledAutoDisabledCount = state.hookCompat.features.values.count { feat ->
            val enabled = WearBridgeHookCatalog.isSwitchEnabled(feat.configSwitchKey, config)
            enabled && (
                feat.summary.state == HookAvailabilityState.INCOMPATIBLE_STATIC ||
                    feat.summary.state == HookAvailabilityState.RUNTIME_FAILED
                )
        }
        val enabledRuntimeFailedCount = state.hookCompat.features.values.count { feat ->
            val enabled = WearBridgeHookCatalog.isSwitchEnabled(feat.configSwitchKey, config)
            enabled && feat.summary.state == HookAvailabilityState.RUNTIME_FAILED
        }
        when {
            enabledRuntimeFailedCount > 0 -> "$enabledRuntimeFailedCount 项 Hook 异常熔断，点按排查"
            enabledAutoDisabledCount > 0 -> "$enabledAutoDisabledCount 项已启用功能因版本变更自动禁用"
            state.hookCompat.totalRuntimeFailedUnits > 0 -> "${state.hookCompat.totalRuntimeFailedUnits} 项 Hook 异常熔断，点按排查"
            state.hookCompat.totalAutoDisabledUnits > 0 -> "${state.hookCompat.totalAutoDisabledUnits} 项 Hook 已自动禁用，点按查看"
            else -> null
        }
    }

    val needsFix = state.isChecked && !report.requiredOk
    val hasCriticalState = (state.isChecked && !state.isModuleActive) ||
        compatAlertLabel != null ||
        telemetry.isDisconnected

    val cardBorderColor = when {
        hasCriticalState -> colors.danger.copy(alpha = if (colors.isDark) 0.34f else 0.24f)
        needsFix -> colors.warning.copy(alpha = if (colors.isDark) 0.32f else 0.22f)
        else -> Color.Transparent
    }

    val readinessValue = when {
        !state.isChecked -> "检查中"
        report.allOk -> "${report.readyCount}/${report.totalCount} 就绪"
        !report.requiredOk -> "${report.readyCount}/${report.totalCount} 待修复"
        else -> "${report.readyCount}/${report.totalCount} 可优化"
    }
    val readinessColor = when {
        !state.isChecked -> colors.inkSecondary
        !report.requiredOk -> colors.danger
        !report.allOk -> colors.warning
        else -> colors.inkPrimary
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        containerColor = colors.card,
        borderColor = cardBorderColor,
    ) {
        // Upper Watch Overview Zone (taps into Watch Telemetry)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = "查看手表电量与状态遥测",
                    onClick = onOpenWatchTelemetry,
                )
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = watchTitle,
                    style = type.heroTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(statusDotColor, CircleShape),
                    )
                    Text(
                        text = statusLine,
                        style = type.cardSummary,
                        color = if (!state.isModuleActive && state.isChecked) {
                            colors.danger
                        } else {
                            colors.inkSecondary
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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
                size = 72.dp,
                strokeWidth = 6.5.dp,
            )
        }

        // Optional inline alert strip ONLY when a Hook circuit breaker trips
        if (compatAlertLabel != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .heightIn(min = 42.dp)
                    .clip(WearBridgeTokens.WellShape)
                    .background(colors.dangerContainer)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "排查 Hook 兼容性异常",
                        onClick = onOpenCompat,
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MiuixIcons.Info,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.danger,
                )
                Text(
                    text = compatAlertLabel,
                    modifier = Modifier.weight(1f),
                    style = type.label.copy(fontWeight = FontWeight.Medium),
                    color = colors.onDangerContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = colors.danger,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 18.dp),
            thickness = WearBridgeTokens.DividerThickness,
            color = colors.divider,
        )

        // Lower 3-Column Typographic Metric Strip (no nested boxes)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeroMetricCell(
                label = "手表模式",
                value = watchModeValue,
                valueColor = watchModeColor,
                onClick = onOpenWatchTelemetry,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(WearBridgeTokens.DividerThickness)
                    .fillMaxHeight()
                    .padding(vertical = 12.dp)
                    .background(colors.divider),
            )
            HeroMetricCell(
                label = "手机勿扰",
                value = phoneDndValue,
                valueColor = if (phoneDndOn) colors.primary else colors.inkPrimary,
                onClick = onOpenWatchTelemetry,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(WearBridgeTokens.DividerThickness)
                    .fillMaxHeight()
                    .padding(vertical = 12.dp)
                    .background(colors.divider),
            )
            HeroMetricCell(
                label = "运行环境",
                value = readinessValue,
                valueColor = readinessColor,
                onClick = onOpenSetup,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun HeroMetricCell(
    label: String,
    value: String,
    valueColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = valueColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private enum class BridgeVisualState {
    ACTIVE,
    PAUSED,
    INACTIVE,
    CHECKING,
}

fun dndFilterShortLabel(filter: Int): String {
    return when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "已关闭"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
        else -> "未知"
    }
}
