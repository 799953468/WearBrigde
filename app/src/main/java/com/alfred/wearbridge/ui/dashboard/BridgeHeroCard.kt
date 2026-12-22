package com.alfred.wearbridge.ui.dashboard

import android.app.NotificationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.StatusPill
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
 * WearBridge 2.0 Decoupled Dual-Zone Watch Bezel Cockpit:
 * - Upper zone (taps -> Watch Telemetry): circular 270-degree [WatchBatteryGauge],
 *   watch model/status pill/API metadata, and borderless 2x2 tonal telemetry wells.
 * - Optional inline high-contrast crimson alert banner when a Hook circuit breaker trips
 *   (taps -> Hook Compatibility diagnostics).
 * - Lower zone (taps -> Setup / Environment diagnostics): divider + today's sync count,
 *   process guard ratio, and readiness pill (`X/Y 就绪` / `待修`).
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
    val ka = state.keepAlive
    val telemetry = state.watchTelemetry

    val dndPillarActive = (config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch || config.theaterModeSync)) ||
        config.wearingAutoMutePhone
    val alarmPillarActive = config.alarmSync ||
        config.timerSyncEnabled ||
        config.worldClockSyncEnabled ||
        config.calendarEnhanceEnabled
    val healthPillarActive = config.miHealthSync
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
        visualState == BridgeVisualState.CHECKING -> "正在检测手表套件"
        visualState == BridgeVisualState.INACTIVE -> {
            if (!state.isModuleActive) {
                "模块未激活"
            } else {
                "环境待完善"
            }
        }
        visualState == BridgeVisualState.PAUSED -> "功能均已暂停"
        else -> "Galaxy Watch"
    }

    val metaText = when (visualState) {
        BridgeVisualState.CHECKING -> "读取框架与权限…"
        BridgeVisualState.INACTIVE -> {
            if (!state.isModuleActive) {
                "请在 LSPosed 启用并重启"
            } else {
                "必需权限或插件未就绪"
            }
        }
        BridgeVisualState.PAUSED -> {
            val ver = report.pluginVersion ?: status.pluginVersion
            if (ver != null) {
                "API ${report.moduleApi} · 插件 $ver"
            } else {
                "API ${report.moduleApi} · 核心正常"
            }
        }
        BridgeVisualState.ACTIVE -> {
            val ver = report.pluginVersion ?: status.pluginVersion ?: "未知"
            "API ${report.moduleApi} · 插件 $ver"
        }
    }

    val connectionBadge = when {
        !state.isChecked -> HeroBadgeSpec(
            text = "检测中",
            contentColor = colors.inkSecondary,
            containerColor = colors.well,
            dotColor = colors.inkTertiary,
        )
        !state.isModuleActive -> HeroBadgeSpec(
            text = "未激活",
            contentColor = colors.onDangerContainer,
            containerColor = colors.dangerContainer,
            dotColor = colors.danger,
        )
        telemetry.connectionType == WatchConnectionType.DISCONNECTED -> HeroBadgeSpec(
            text = "蓝牙断连",
            contentColor = colors.onDangerContainer,
            containerColor = colors.dangerContainer,
            dotColor = colors.danger,
        )
        telemetry.connectionType == WatchConnectionType.BLUETOOTH -> HeroBadgeSpec(
            text = "蓝牙直连",
            contentColor = colors.onSuccessContainer,
            containerColor = colors.successContainer,
            dotColor = colors.success,
        )
        telemetry.connectionType == WatchConnectionType.CLOUD -> HeroBadgeSpec(
            text = "云端通道",
            contentColor = colors.onTealContainer,
            containerColor = colors.tealContainer,
            dotColor = colors.teal,
        )
        !report.requiredOk -> HeroBadgeSpec(
            text = "环境待修",
            contentColor = colors.onWarningContainer,
            containerColor = colors.warningContainer,
            dotColor = colors.warning,
        )
        activePillars == 0 -> HeroBadgeSpec(
            text = "已暂停",
            contentColor = colors.onWarningContainer,
            containerColor = colors.warningContainer,
            dotColor = colors.warning,
        )
        else -> HeroBadgeSpec(
            text = "桥接就绪",
            contentColor = colors.onSuccessContainer,
            containerColor = colors.successContainer,
            dotColor = colors.success,
        )
    }

    val watchSleeping = status.watchBedtimeState == true
    val watchDndOn = status.watchDndState == true
    val phoneDndOn = report.dndFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        report.dndFilter != 0

    val watchModeValue = when {
        telemetry.theaterModeEnabled == true -> "影院模式"
        watchSleeping -> "睡眠中"
        watchDndOn -> "勿扰开启"
        telemetry.isPsm -> "省电待机"
        status.watchBedtimeState == false || status.watchDndState == false -> "清醒 · 正常"
        else -> "待机"
    }
    val watchModeColor = when {
        watchSleeping || watchDndOn || telemetry.theaterModeEnabled == true -> colors.primary
        telemetry.isPsm -> colors.warning
        else -> colors.inkPrimary
    }

    val phoneDndValue = dndFilterShortLabel(report.dndFilter)
    val linkValue = when (telemetry.connectionType) {
        WatchConnectionType.BLUETOOTH -> "蓝牙直连"
        WatchConnectionType.CLOUD -> "云端通道"
        WatchConnectionType.DISCONNECTED -> "蓝牙断连"
        WatchConnectionType.UNKNOWN -> {
            if (state.isModuleActive) {
                "等待遥测"
            } else {
                "未就绪"
            }
        }
    }
    val linkColor = when (telemetry.connectionType) {
        WatchConnectionType.BLUETOOTH -> colors.onSuccessContainer
        WatchConnectionType.CLOUD -> colors.teal
        WatchConnectionType.DISCONNECTED -> colors.danger
        WatchConnectionType.UNKNOWN -> colors.inkSecondary
    }
    val wearingValue = when (telemetry.isWearing) {
        true -> "已佩戴"
        false -> "未佩戴"
        null -> "未上报"
    }
    val wearingColor = when (telemetry.isWearing) {
        true -> colors.inkPrimary
        false -> colors.inkSecondary
        null -> colors.inkTertiary
    }

    val batteryLevel: Int? = if (telemetry.hasBatteryLevel) {
        telemetry.batteryLevel.coerceIn(0, 100)
    } else {
        null
    }
    val batterySubLabel = when {
        batteryLevel == null -> "等待电量"
        telemetry.isDisconnected -> "已断开"
        telemetry.isEffectivelyFull -> "已满电"
        telemetry.isCharging -> "充电中"
        batteryLevel <= 15 -> "低电量"
        telemetry.isPsm -> "省电中"
        batteryLevel <= 25 -> "电量偏低"
        else -> "手表电量"
    }
    val remainingDuration = WatchTelemetryPolicy.formatRemainingDuration(telemetry.effectiveRemainingTimeMs)
    val gaugeCaption = when {
        telemetry.isEffectivelyFull -> "可取下佩戴"
        telemetry.isCharging && remainingDuration != null -> "约 $remainingDuration 充满"
        telemetry.isCharging -> "正在充电"
        telemetry.isDisconnected -> "未在充电"
        batteryLevel != null && remainingDuration != null -> "约剩 $remainingDuration"
        batteryLevel != null -> "未在充电"
        else -> "点按查看遥测"
    }

    val guardValue = when {
        !state.isRootGranted -> "无 Root"
        ka.totalCount > 0 -> "${ka.runningCount}/${ka.totalCount}"
        ka.config.enabled -> "守护中"
        else -> "Root 就绪"
    }
    val guardColor = when {
        !state.isRootGranted -> colors.inkSecondary
        ka.frozenCount > 0 -> colors.warning
        ka.config.enabled -> colors.success
        else -> colors.inkPrimary
    }
    val guardDetail = when {
        !state.isRootGranted -> "需授予 Root"
        ka.frozenCount > 0 -> "${ka.frozenCount} 项已冻结"
        ka.oomProtectedCount > 0 -> "OOM -700 存活"
        ka.config.enabled -> "Doze 白名单"
        else -> "未开启保活"
    }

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
    val compatAlertLabel = when {
        enabledRuntimeFailedCount > 0 -> "$enabledRuntimeFailedCount 项 Hook 异常熔断，点按排查"
        enabledAutoDisabledCount > 0 -> "$enabledAutoDisabledCount 项已启用功能因版本变更自动禁用"
        state.hookCompat.totalRuntimeFailedUnits > 0 -> "${state.hookCompat.totalRuntimeFailedUnits} 项 Hook 异常熔断，点按排查"
        state.hookCompat.totalAutoDisabledUnits > 0 -> "${state.hookCompat.totalAutoDisabledUnits} 项 Hook 已自动禁用，点按查看"
        else -> null
    }

    val needsFix = state.isChecked && !report.requiredOk
    val hasCriticalState = (state.isChecked && !state.isModuleActive) ||
        compatAlertLabel != null ||
        telemetry.isDisconnected

    val cardBorderColor = when {
        hasCriticalState -> colors.danger.copy(
            alpha = if (colors.isDark) {
                0.34f
            } else {
                0.24f
            },
        )
        needsFix -> colors.warning.copy(
            alpha = if (colors.isDark) {
                0.32f
            } else {
                0.22f
            },
        )
        else -> Color.Transparent
    }

    val readinessBadge = when {
        !state.isChecked -> HeroBadgeSpec(
            text = "检测中",
            contentColor = colors.inkSecondary,
            containerColor = colors.well,
            dotColor = colors.inkTertiary,
        )
        report.allOk -> HeroBadgeSpec(
            text = "${report.readyCount}/${report.totalCount} 就绪",
            contentColor = colors.onSuccessContainer,
            containerColor = colors.successContainer,
            dotColor = colors.success,
        )
        !report.requiredOk -> HeroBadgeSpec(
            text = "${report.readyCount}/${report.totalCount} 待修",
            contentColor = colors.onDangerContainer,
            containerColor = colors.dangerContainer,
            dotColor = colors.danger,
        )
        else -> HeroBadgeSpec(
            text = "${report.readyCount}/${report.totalCount} 待修",
            contentColor = colors.onWarningContainer,
            containerColor = colors.warningContainer,
            dotColor = colors.warning,
        )
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        containerColor = colors.card,
        borderColor = cardBorderColor,
    ) {
        // Zone 1: Upper Watch Bezel Cockpit (taps directly into Watch Telemetry)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    role = Role.Button,
                    onClickLabel = "查看手表电量与状态遥测",
                    onClick = onOpenWatchTelemetry,
                )
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(
                modifier = Modifier.width(98.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                WatchBatteryGauge(
                    level = batteryLevel,
                    isCharging = telemetry.isCharging,
                    isFull = telemetry.isEffectivelyFull,
                    isPowerSave = telemetry.isPsm,
                    isDisconnected = telemetry.isDisconnected,
                    subLabel = batterySubLabel,
                    size = 94.dp,
                    strokeWidth = 8.dp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = gaugeCaption,
                    style = type.micro,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = watchTitle,
                        style = type.heroTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(
                            text = connectionBadge.text,
                            contentColor = connectionBadge.contentColor,
                            containerColor = connectionBadge.containerColor,
                            dotColor = connectionBadge.dotColor,
                        )
                        Text(
                            text = metaText,
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 2x2 Borderless Tonal Telemetry Wells
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TelemetryWellTile(
                            label = "手表状态",
                            value = watchModeValue,
                            valueColor = watchModeColor,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetryWellTile(
                            label = "手机勿扰",
                            value = phoneDndValue,
                            valueColor = if (phoneDndOn) {
                                colors.primary
                            } else {
                                colors.inkPrimary
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TelemetryWellTile(
                            label = "连接通道",
                            value = linkValue,
                            valueColor = linkColor,
                            modifier = Modifier.weight(1f),
                        )
                        TelemetryWellTile(
                            label = "佩戴状态",
                            value = wearingValue,
                            valueColor = wearingColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // Optional inline high-contrast red alert banner when Hook circuit breaker trips
        if (compatAlertLabel != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .heightIn(min = 44.dp)
                    .clip(WearBridgeTokens.WellShape)
                    .background(colors.dangerContainer)
                    .border(
                        width = WearBridgeTokens.HairlineBorder,
                        color = colors.danger.copy(
                            alpha = if (colors.isDark) {
                                0.42f
                            } else {
                                0.30f
                            },
                        ),
                        shape = WearBridgeTokens.WellShape,
                    )
                    .clickable(
                        role = Role.Button,
                        onClickLabel = "排查 Hook 兼容性异常",
                        onClick = onOpenCompat,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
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
                    style = type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onDangerContainer,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = colors.danger,
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = WearBridgeTokens.DividerThickness,
            color = colors.divider,
        )

        // Zone 2: Lower Environment & Guard Summary Strip (taps into Setup / Environment diagnostics)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(
                    role = Role.Button,
                    onClickLabel = "打开环境检查与权限向导",
                    onClick = onOpenSetup,
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1.05f)) {
                Text(
                    text = "今日联动",
                    style = type.micro,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${status.todayTotalCount} 次",
                    style = type.metricCompact,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "表→机 ${status.w2pCount} / 机→表 ${status.p2wCount}",
                    style = type.micro,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Column(modifier = Modifier.weight(0.95f)) {
                Text(
                    text = "进程守护",
                    style = type.micro,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = guardValue,
                    style = type.metricCompact,
                    color = guardColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = guardDetail,
                    style = type.micro,
                    color = if (ka.frozenCount > 0) {
                        colors.warning
                    } else {
                        colors.inkSecondary
                    },
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            StatusPill(
                text = readinessBadge.text,
                contentColor = readinessBadge.contentColor,
                containerColor = readinessBadge.containerColor,
                dotColor = readinessBadge.dotColor,
            )
        }
    }
}

@Composable
private fun TelemetryWellTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(
        modifier = modifier
            .clip(WearBridgeTokens.WellShape)
            .background(colors.well)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = type.micro,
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

private data class HeroBadgeSpec(
    val text: String,
    val contentColor: Color,
    val containerColor: Color,
    val dotColor: Color?,
)

private enum class BridgeVisualState {
    ACTIVE,
    PAUSED,
    INACTIVE,
    CHECKING,
}

fun dndFilterShortLabel(filter: Int): String {
    return when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "勿扰已关"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
        else -> "状态未知"
    }
}
