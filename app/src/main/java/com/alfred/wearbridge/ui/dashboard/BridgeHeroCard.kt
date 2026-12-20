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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Ok
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Signature Horological Watch <-> Phone Bridge Cockpit displaying:
 * - Precision circular dial gauge (live Watch Battery % or active suite readiness arc)
 * - Structured live device telemetry readout (watch mode, phone DND, link, wrist wearing)
 * - Compatibility fault alert strip when any hooked unit is tripped/auto-disabled
 * - 3-part instrument footer: today's sync volume, Root guardian state, and environment setup action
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
        BridgeVisualState.ACTIVE -> colors.cockpitAccent
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) colors.danger else colors.warning
        BridgeVisualState.PAUSED -> colors.warning
        BridgeVisualState.CHECKING -> colors.cockpitInkSecondary
    }

    val headline = when (visualState) {
        BridgeVisualState.CHECKING -> "正在检测手表套件"
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) "模块未激活" else "环境待完善"
        BridgeVisualState.PAUSED -> "功能均已暂停"
        BridgeVisualState.ACTIVE -> "全功能桥接就绪"
    }

    val subtitle = when (visualState) {
        BridgeVisualState.CHECKING -> "读取框架激活、手表插件与系统权限…"
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) {
            "请在 LSPosed 启用模块并重启手机"
        } else {
            "必需权限或手表插件尚未就绪"
        }
        BridgeVisualState.PAUSED -> "核心框架正常，可在下方按需开启"
        BridgeVisualState.ACTIVE -> {
            val ver = report.pluginVersion ?: status.pluginVersion ?: "未知"
            "API ${report.moduleApi} / 插件 $ver / 能力 $activePillars/5"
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
        WatchConnectionType.BLUETOOTH, WatchConnectionType.CLOUD -> colors.cockpitAccent
        WatchConnectionType.DISCONNECTED -> colors.danger
        WatchConnectionType.UNKNOWN -> colors.cockpitInkSecondary
    }
    val wearingValue = when (telemetry.isWearing) {
        true -> "已佩戴"
        false -> "未佩戴"
        null -> "未上报"
    }

    val dialProgress: Float
    val dialValueText: String
    val dialSubLabel: String
    val dialAccent: Color
    if (telemetry.hasBatteryLevel) {
        val level = telemetry.batteryLevel.coerceIn(0, 100)
        dialProgress = level / 100f
        dialValueText = "$level%"
        dialSubLabel = when {
            telemetry.isEffectivelyFull -> "已满电"
            telemetry.isCharging -> "充电中"
            telemetry.isPsm -> "省电中"
            level <= 15 -> "低电量"
            else -> "手表电量"
        }
        dialAccent = when {
            telemetry.isDisconnected -> colors.warning
            level <= 15 && !telemetry.isCharging -> colors.danger
            telemetry.isPsm || (level <= 25 && !telemetry.isCharging) -> colors.warning
            else -> colors.cockpitAccent
        }
    } else {
        dialProgress = if (visualState == BridgeVisualState.ACTIVE) activePillars / 5f else 0f
        dialValueText = if (visualState == BridgeVisualState.CHECKING) "--" else "$activePillars/5"
        dialSubLabel = when (visualState) {
            BridgeVisualState.ACTIVE -> "启用能力"
            BridgeVisualState.PAUSED -> "已暂停"
            BridgeVisualState.INACTIVE -> "需处理"
            BridgeVisualState.CHECKING -> "检测中"
        }
        dialAccent = statusAccent
    }

    val guardValue = when {
        !state.isRootGranted -> "无 Root"
        ka.frozenCount > 0 -> "${ka.frozenCount} 冻结"
        ka.config.enabled && ka.totalCount > 0 -> "${ka.runningCount}/${ka.totalCount}"
        ka.config.enabled -> "已开启"
        else -> "Root 就绪"
    }
    val guardColor = when {
        !state.isRootGranted -> colors.cockpitInkSecondary
        ka.frozenCount > 0 -> colors.warning
        else -> colors.cockpitAccent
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

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        containerColor = colors.cockpitSurface,
        borderColor = colors.cockpitBorder,
        onClick = onOpenSetup,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
        ) {
            // Top instrument deck: Circular Watch Dial + Live Status Readout
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                WatchDialGauge(
                    progress = dialProgress,
                    valueText = dialValueText,
                    subLabel = dialSubLabel,
                    accentColor = dialAccent,
                    trackColor = colors.cockpitTrack,
                    tickColor = colors.cockpitInkSecondary.copy(alpha = 0.42f),
                    valueColor = colors.cockpitInkPrimary,
                    subLabelColor = colors.cockpitInkSecondary,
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
                                color = colors.cockpitInkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = subtitle,
                            style = type.caption,
                            color = colors.cockpitInkSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Structured 2x2 live telemetry matrix (no pill soup)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TelemetryDatum(
                                label = "手表",
                                value = watchModeValue,
                                valueColor = if (watchSleeping || telemetry.theaterModeEnabled == true) {
                                    colors.cockpitAccent
                                } else {
                                    colors.cockpitInkPrimary
                                },
                                modifier = Modifier.weight(1f),
                            )
                            TelemetryDatum(
                                label = "手机",
                                value = phoneDndValue,
                                valueColor = if (phoneDndOn) colors.cockpitAccent else colors.cockpitInkPrimary,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                                    colors.cockpitAccent
                                } else {
                                    colors.cockpitInkSecondary
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (compatAlertLabel != null) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.ChipShape)
                        .background(colors.danger.copy(alpha = 0.16f))
                        .border(WearBridgeTokens.HairlineBorder, colors.danger.copy(alpha = 0.45f), WearBridgeTokens.ChipShape)
                        .clickable(onClick = onOpenCompat)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                        color = Color(0xFFFFB4B4),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = MiuixIcons.ChevronForward,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = Color(0xFFFFB4B4),
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(thickness = 0.6.dp, color = colors.cockpitBorder)
            Spacer(Modifier.height(12.dp))

            // Architectural 3-cell bottom instrument strip
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1.15f)) {
                    Text(
                        text = "今日联动",
                        style = type.microBadge,
                        color = colors.cockpitInkSecondary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${status.todayTotalCount} 次",
                        style = type.metricCompact,
                        color = colors.cockpitInkPrimary,
                    )
                    Text(
                        text = "表→机 ${status.w2pCount} / 机→表 ${status.p2wCount}",
                        style = type.microBadge,
                        color = colors.cockpitInkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Box(
                    modifier = Modifier
                        .padding(horizontal = 10.dp)
                        .width(0.8.dp)
                        .fillMaxHeight()
                        .background(colors.cockpitBorder),
                )

                Column(modifier = Modifier.weight(0.85f)) {
                    Text(
                        text = "进程守护",
                        style = type.microBadge,
                        color = colors.cockpitInkSecondary,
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
                        color = colors.cockpitInkSecondary,
                        maxLines = 1,
                    )
                }

                Spacer(Modifier.width(8.dp))

                Row(
                    modifier = Modifier
                        .clip(WearBridgeTokens.ChipShape)
                        .background(
                            if (needsFix) colors.warning else colors.cockpitTrack,
                        )
                        .border(
                            WearBridgeTokens.HairlineBorder,
                            if (needsFix) colors.warning else colors.cockpitBorder,
                            WearBridgeTokens.ChipShape,
                        )
                        .clickable(onClick = onOpenSetup)
                        .padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Ok,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = if (needsFix) Color(0xFF141C24) else colors.cockpitAccent,
                    )
                    Text(
                        text = if (needsFix) "去修复" else "环境检查",
                        style = type.label.copy(fontWeight = FontWeight.SemiBold),
                        color = if (needsFix) Color(0xFF141C24) else colors.cockpitInkPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchDialGauge(
    progress: Float,
    valueText: String,
    subLabel: String,
    accentColor: Color,
    trackColor: Color,
    tickColor: Color,
    valueColor: Color,
    subLabelColor: Color,
) {
    val type = WearBridgeTheme.typography
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "dial_progress",
    )

    Box(
        modifier = Modifier.size(100.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(100.dp)) {
            val s = size.minDimension
            val center = Offset(s / 2f, s / 2f)
            val outerTickR = s / 2f - 1.dp.toPx()
            val arcInset = 10.dp.toPx()
            val arcStroke = 5.5.dp.toPx()

            // 24 precision horological bezel ticks
            for (i in 0 until 24) {
                val angleRad = (i * 15.0 - 90.0) * PI / 180.0
                val isMajor = i % 6 == 0
                val innerR = outerTickR - if (isMajor) 5.dp.toPx() else 3.dp.toPx()
                drawLine(
                    color = if (isMajor) accentColor.copy(alpha = 0.75f) else tickColor,
                    start = Offset(
                        center.x + (cos(angleRad) * innerR).toFloat(),
                        center.y + (sin(angleRad) * innerR).toFloat(),
                    ),
                    end = Offset(
                        center.x + (cos(angleRad) * outerTickR).toFloat(),
                        center.y + (sin(angleRad) * outerTickR).toFloat(),
                    ),
                    strokeWidth = if (isMajor) 1.6.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Full dial track ring
            val arcTopLeft = Offset(arcInset, arcInset)
            val arcSize = Size(s - arcInset * 2, s - arcInset * 2)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = arcStroke, cap = StrokeCap.Round),
            )

            // Active sweeping telemetry arc
            if (animatedProgress > 0.005f) {
                drawArc(
                    color = accentColor,
                    startAngle = -90f,
                    sweepAngle = animatedProgress * 360f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = arcStroke, cap = StrokeCap.Round),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = valueText,
                style = type.dialNumber,
                color = valueColor,
                maxLines = 1,
            )
            Text(
                text = subLabel,
                style = type.microBadge,
                color = subLabelColor,
                maxLines = 1,
            )
        }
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
            color = colors.cockpitInkSecondary,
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
