package com.alfred.wearbridge.ui.dashboard

import android.app.NotificationManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Ok

/**
 * Native-surface Watch <-> Phone Bridge Overview Card:
 * - Left upright battery indicator with terminal cap, animated level fill, and charging bolt
 * - Right status headline + recessed 2x2 live device telemetry grid
 * - Optional compat fault banner & crisp 3-column footer with today's sync count, keep-alive, and setup CTA
 */
@Composable
fun BridgeHeroCard(
    state: AppUiState,
    onOpenSetup: () -> Unit,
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

    val statusAccent = when (visualState) {
        BridgeVisualState.ACTIVE -> colors.primary
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) colors.danger else colors.warning
        BridgeVisualState.PAUSED -> colors.warning
        BridgeVisualState.CHECKING -> colors.inkTertiary
    }

    val headline = when (visualState) {
        BridgeVisualState.CHECKING -> "正在检测手表套件"
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) "模块未激活" else "环境待完善"
        BridgeVisualState.PAUSED -> "功能均已暂停"
        BridgeVisualState.ACTIVE -> "全功能桥接就绪"
    }

    val metaText = when (visualState) {
        BridgeVisualState.CHECKING -> "读取框架与权限状态…"
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) {
            "请在 LSPosed 启用并重启手机"
        } else {
            "必需权限或手表插件未就绪"
        }
        BridgeVisualState.PAUSED -> "核心框架正常"
        BridgeVisualState.ACTIVE -> {
            val ver = report.pluginVersion ?: status.pluginVersion ?: "未知"
            "API ${report.moduleApi} / 插件 $ver"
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
        status.watchBedtimeState == false || status.watchDndState == false -> "清醒"
        else -> "待机"
    }
    val phoneDndValue = dndFilterShortLabel(report.dndFilter)
    val linkValue = when (telemetry.connectionType) {
        WatchConnectionType.BLUETOOTH -> "蓝牙直连"
        WatchConnectionType.CLOUD -> "云端通道"
        WatchConnectionType.DISCONNECTED -> "蓝牙断连"
        WatchConnectionType.UNKNOWN -> if (state.isModuleActive) "等待遥测" else "未就绪"
    }
    val linkColor = when (telemetry.connectionType) {
        WatchConnectionType.BLUETOOTH, WatchConnectionType.CLOUD -> colors.primary
        WatchConnectionType.DISCONNECTED -> colors.danger
        WatchConnectionType.UNKNOWN -> colors.inkSecondary
    }
    val wearingValue = when (telemetry.isWearing) {
        true -> "已佩戴"
        false -> "未佩戴"
        null -> "未上报"
    }

    val batteryLevel: Int? = if (telemetry.hasBatteryLevel) telemetry.batteryLevel.coerceIn(0, 100) else null
    val batterySubLabel = when {
        batteryLevel == null -> "等待电量"
        telemetry.isEffectivelyFull -> "已满电"
        telemetry.isCharging -> "充电中"
        telemetry.isPsm -> "省电中"
        batteryLevel <= 15 -> "低电量"
        else -> "手表电量"
    }
    val batteryAccent = when {
        batteryLevel == null -> colors.inkTertiary
        telemetry.isDisconnected -> colors.warning
        batteryLevel <= 15 && !telemetry.isCharging -> colors.danger
        telemetry.isPsm || (batteryLevel <= 25 && !telemetry.isCharging) -> colors.warning
        else -> colors.primary
    }

    val guardValue = when {
        !state.isRootGranted -> "无 Root"
        ka.frozenCount > 0 -> "${ka.frozenCount} 冻结"
        ka.config.enabled && ka.totalCount > 0 -> "${ka.runningCount}/${ka.totalCount}"
        ka.config.enabled -> "已开启"
        else -> "Root 就绪"
    }
    val guardColor = when {
        !state.isRootGranted -> colors.inkSecondary
        ka.frozenCount > 0 -> colors.warning
        else -> colors.primary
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
        enabledRuntimeFailedCount > 0 -> "$enabledRuntimeFailedCount 项 Hook 运行异常熔断，点按排查"
        enabledAutoDisabledCount > 0 -> "$enabledAutoDisabledCount 项已启用功能因版本变更自动禁用"
        state.hookCompat.totalRuntimeFailedUnits > 0 -> "${state.hookCompat.totalRuntimeFailedUnits} 项 Hook 异常熔断，点按查看"
        state.hookCompat.totalAutoDisabledUnits > 0 -> "${state.hookCompat.totalAutoDisabledUnits} 项 Hook 已自动禁用，点按查看"
        else -> null
    }

    val needsFix = state.isChecked && !report.requiredOk
    val cardBorderColor = when {
        visualState == BridgeVisualState.INACTIVE && !state.isModuleActive -> colors.danger.copy(alpha = 0.35f)
        needsFix -> colors.warning.copy(alpha = 0.42f)
        else -> colors.cardBorder
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        containerColor = colors.card,
        borderColor = cardBorderColor,
        onClick = onOpenSetup,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            // Top section: Upright Battery Gauge + Status & Live 2x2 telemetry
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                WatchBatteryGauge(
                    level = batteryLevel,
                    isCharging = telemetry.isCharging,
                    subLabel = batterySubLabel,
                    accentColor = batteryAccent,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(statusAccent, CircleShape),
                            )
                            Text(
                                text = headline,
                                style = type.heroTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = metaText,
                            style = type.caption,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Recessed 2x2 live telemetry panel on native tonal surface
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(WearBridgeTokens.ChipShape)
                            .background(colors.well)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TelemetryDatum(
                                label = "手表",
                                value = watchModeValue,
                                valueColor = if (watchSleeping || telemetry.theaterModeEnabled == true) {
                                    colors.primary
                                } else {
                                    colors.inkPrimary
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TelemetryDatum(
                                label = "手机",
                                value = phoneDndValue,
                                valueColor = if (phoneDndOn) colors.primary else colors.inkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TelemetryDatum(
                                label = "连接",
                                value = linkValue,
                                valueColor = linkColor,
                                modifier = Modifier.weight(1f),
                            )
                            TelemetryDatum(
                                label = "佩戴",
                                value = wearingValue,
                                valueColor = if (telemetry.isWearing == true) {
                                    colors.primary
                                } else {
                                    colors.inkSecondary
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (compatAlertLabel != null) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.ChipShape)
                        .background(colors.dangerContainer)
                        .border(WearBridgeTokens.HairlineBorder, colors.danger.copy(alpha = 0.30f), WearBridgeTokens.ChipShape)
                        .clickable(onClick = onOpenCompat)
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(colors.danger, CircleShape),
                    )
                    Text(
                        text = compatAlertLabel,
                        modifier = Modifier.weight(1f),
                        style = type.caption.copy(fontWeight = FontWeight.Medium),
                        color = colors.danger,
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

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 0.6.dp, color = colors.divider)
            Spacer(Modifier.height(12.dp))

            // Clean 3-column summary footer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1.1f)) {
                    Text(
                        text = "今日联动",
                        style = type.microBadge,
                        color = colors.inkTertiary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${status.todayTotalCount} 次",
                        style = type.metricCompact,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "表→机 ${status.w2pCount} / 机→表 ${status.p2wCount}",
                        style = type.microBadge,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .width(0.8.dp)
                        .fillMaxHeight()
                        .background(colors.divider),
                )

                Column(modifier = Modifier.weight(0.85f)) {
                    Text(
                        text = "进程守护",
                        style = type.microBadge,
                        color = colors.inkTertiary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = guardValue,
                        style = type.metricCompact,
                        color = guardColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (state.isChecked) "环境 ${report.readyCount}/${report.totalCount}" else "检测中",
                        style = type.microBadge,
                        color = colors.inkSecondary,
                        maxLines = 1,
                    )
                }

                Spacer(Modifier.width(8.dp))

                ActionChip(
                    text = if (needsFix) "去修复" else "环境检查",
                    icon = MiuixIcons.Ok,
                    prominent = needsFix,
                    accentColor = if (needsFix) colors.warning else colors.primary,
                    onClick = onOpenSetup,
                )
            }
        }
    }
}

/**
 * Upright tactile battery widget with top terminal cap, animated level fill,
 * crisp charge meniscus line, and charging bolt glyph.
 */
@Composable
private fun WatchBatteryGauge(
    level: Int?,
    isCharging: Boolean,
    subLabel: String,
    accentColor: Color,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val targetFraction = (level ?: 0) / 100f
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction.coerceIn(0f, 1f),
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "battery_fill",
    )
    val bodyShape = RoundedCornerShape(12.dp)
    val fillShape = RoundedCornerShape(8.5.dp)
    val capShape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
    val frameColor = if (level != null) accentColor.copy(alpha = 0.50f) else colors.cardBorder
    val fillColor = accentColor.copy(alpha = if (colors.isDark) 0.36f else 0.22f)

    Column(
        modifier = Modifier.width(66.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Battery top positive terminal cap
        Box(
            modifier = Modifier
                .width(22.dp)
                .height(4.5.dp)
                .clip(capShape)
                .background(frameColor),
        )
        Spacer(Modifier.height(1.5.dp))
        // Battery body
        Box(
            modifier = Modifier
                .width(60.dp)
                .height(82.dp)
                .clip(bodyShape)
                .background(colors.well)
                .border(1.5.dp, frameColor, bodyShape)
                .padding(3.5.dp),
        ) {
            if (animatedFraction > 0.01f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(animatedFraction)
                        .clip(fillShape)
                        .background(fillColor),
                ) {
                    if (animatedFraction in 0.06f..0.97f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(accentColor),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (isCharging) {
                    ChargingBoltIcon(
                        color = accentColor,
                        modifier = Modifier.size(width = 11.dp, height = 14.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                }
                Text(
                    text = level?.let { "$it%" } ?: "--",
                    style = type.metricCompact.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = if (level != null) colors.inkPrimary else colors.inkTertiary,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = subLabel,
            style = type.microBadge,
            color = if (level != null) colors.inkSecondary else colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChargingBoltIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w * 0.12f, h * 0.56f)
            lineTo(w * 0.48f, h * 0.56f)
            lineTo(w * 0.36f, h)
            lineTo(w * 0.88f, h * 0.42f)
            lineTo(w * 0.52f, h * 0.42f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun TelemetryDatum(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Column(modifier = modifier) {
        Text(
            text = label,
            style = type.microBadge,
            color = colors.inkTertiary,
            maxLines = 1,
        )
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = valueColor,
            maxLines = 1,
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

fun dndFilterShortLabel(filter: Int): String = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_ALL -> "勿扰已关"
    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先"
    NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
    NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
    else -> "状态未知"
}
