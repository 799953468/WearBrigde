package com.alfred.wearbridge.ui.dashboard

import android.app.NotificationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Ok

/**
 * Full-suite Galaxy Watch ↔ Android Phone Hero Cockpit card displaying:
 * - Overall suite readiness (module API, watch plugin version, enabled pillar count out of 5)
 * - Real-time node pills (Watch sleep/DND, Phone DND, Keep-Alive/Root state)
 * - Footer telemetry strip with today's sync count and 1-tap environment check CTA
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

    val (headline, subtitle, badgeColor, badgeBg) = when (visualState) {
        BridgeVisualState.CHECKING -> Quadruple(
            "正在检测手表套件",
            "读取框架激活、手表插件与系统权限…",
            colors.inkSecondary,
            colors.well,
        )
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) {
            Quadruple(
                "模块未激活",
                "在 LSPosed 启用模块并重启手机，点按查看详情",
                colors.danger,
                colors.dangerContainer,
            )
        } else {
            Quadruple(
                "环境待完善",
                "必需权限或手表插件尚未就绪，点按前往修复",
                colors.warning,
                colors.warningContainer,
            )
        }
        BridgeVisualState.PAUSED -> Quadruple(
            "功能均已暂停",
            "核心框架正常 · 可在下方能力矩阵按需开启",
            colors.warning,
            colors.warningContainer,
        )
        BridgeVisualState.ACTIVE -> {
            val ver = report.pluginVersion ?: status.pluginVersion ?: "未知"
            Quadruple(
                "全功能桥接就绪",
                "API ${report.moduleApi} · 插件 $ver · 已启用 $activePillars/5 项能力",
                colors.primary,
                colors.primaryContainer,
            )
        }
    }

    val watchSleeping = status.watchBedtimeState == true
    val watchDndOn = status.watchDndState == true
    val phoneDndOn = report.dndFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        report.dndFilter != 0

    val watchLabel = when {
        telemetry.theaterModeEnabled == true -> "手表 · 影院中"
        watchSleeping -> "手表 · 睡眠中"
        watchDndOn -> "手表 · 勿扰开"
        status.watchBedtimeState == false || status.watchDndState == false -> "手表 · 清醒"
        else -> "手表 · 待机"
    }
    val phoneLabel = "手机 · ${dndFilterShortLabel(report.dndFilter)}"

    val batteryPill: Triple<String, Color, Color>? = if (telemetry.hasBatteryLevel) {
        val level = telemetry.batteryLevel
        when {
            telemetry.isEffectivelyFull -> Triple(
                "手表 $level% · 满电",
                colors.primary,
                colors.primaryContainer,
            )
            telemetry.isCharging -> Triple(
                "手表 $level% · 充电中",
                colors.primary,
                colors.primaryContainer,
            )
            telemetry.isPsm -> Triple(
                "手表 $level% · 省电",
                colors.warning,
                colors.warningContainer,
            )
            level <= 15 -> Triple(
                "手表 $level% · 低电",
                colors.danger,
                colors.dangerContainer,
            )
            level <= 25 -> Triple(
                "手表 $level%",
                colors.warning,
                colors.warningContainer,
            )
            else -> Triple(
                "手表 $level%",
                colors.primary,
                colors.primaryContainer,
            )
        }
    } else {
        null
    }

    val connectionPill: Triple<String, Color, Color>? = when (telemetry.connectionType) {
        WatchConnectionType.BLUETOOTH -> Triple("蓝牙已连", colors.primary, colors.primaryContainer)
        WatchConnectionType.CLOUD -> Triple("云端连接", colors.primary, colors.primaryContainer)
        WatchConnectionType.DISCONNECTED -> Triple("蓝牙断连", colors.danger, colors.dangerContainer)
        WatchConnectionType.UNKNOWN -> null
    }

    val wearingPill: Triple<String, Color, Color>? = when (telemetry.isWearing) {
        true -> Triple("已佩戴", colors.primary, colors.primaryContainer)
        false -> Triple("未佩戴", colors.inkSecondary, colors.well)
        null -> null
    }

    val (guardLabel, guardFg, guardBg) = when {
        !state.isRootGranted -> Triple("无 Root", colors.inkTertiary, colors.well)
        ka.frozenCount > 0 -> Triple("保活 · ${ka.frozenCount} 冻结", colors.warning, colors.warningContainer)
        ka.config.enabled && ka.totalCount > 0 -> Triple(
            "保活 · ${ka.runningCount}/${ka.totalCount}",
            colors.primary,
            colors.primaryContainer,
        )
        ka.config.enabled -> Triple("保活 · 已开启", colors.primary, colors.primaryContainer)
        else -> Triple("Root 已就绪", colors.primary, colors.primaryContainer)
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
        enabledRuntimeFailedCount > 0 -> "$enabledRuntimeFailedCount 项异常熔断"
        enabledAutoDisabledCount > 0 -> "$enabledAutoDisabledCount 项已自动禁用"
        state.hookCompat.totalRuntimeFailedUnits > 0 -> "${state.hookCompat.totalRuntimeFailedUnits} 项异常熔断"
        state.hookCompat.totalAutoDisabledUnits > 0 -> "${state.hookCompat.totalAutoDisabledUnits} 项已自动禁用"
        else -> null
    }

    val washTint = when (visualState) {
        BridgeVisualState.ACTIVE -> colors.primary
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) colors.danger else colors.warning
        BridgeVisualState.PAUSED -> colors.warning
        BridgeVisualState.CHECKING -> colors.primary
    }
    val washAlpha = if (colors.isDark) 0.14f else 0.08f

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        borderColor = when (visualState) {
            BridgeVisualState.ACTIVE -> colors.primary.copy(alpha = if (colors.isDark) 0.35f else 0.25f)
            BridgeVisualState.INACTIVE -> washTint.copy(alpha = 0.35f)
            else -> colors.cardBorder
        },
        onClick = onOpenSetup,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(washTint.copy(alpha = washAlpha), Color.Transparent),
                    ),
                )
                .padding(18.dp),
        ) {
            // Top status headline & readiness badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = headline,
                        style = type.heroTitle,
                        color = colors.inkPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }
                StatusPill(
                    text = when (visualState) {
                        BridgeVisualState.ACTIVE -> "运行中"
                        BridgeVisualState.PAUSED -> "已暂停"
                        BridgeVisualState.INACTIVE -> "需处理"
                        BridgeVisualState.CHECKING -> "检查中"
                    },
                    contentColor = badgeColor,
                    containerColor = badgeBg,
                    dotColor = badgeColor,
                )
            }

            Spacer(Modifier.height(14.dp))

            // Live device, battery telemetry & guard readouts
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                batteryPill?.let { (label, fg, bg) ->
                    StatusPill(
                        text = label,
                        contentColor = fg,
                        containerColor = bg,
                        dotColor = if (telemetry.isCharging || telemetry.isEffectivelyFull) fg else null,
                    )
                }
                connectionPill?.let { (label, fg, bg) ->
                    StatusPill(
                        text = label,
                        contentColor = fg,
                        containerColor = bg,
                        dotColor = fg,
                    )
                }
                wearingPill?.let { (label, fg, bg) ->
                    StatusPill(
                        text = label,
                        contentColor = fg,
                        containerColor = bg,
                    )
                }
                StatusPill(
                    text = watchLabel,
                    contentColor = if (watchSleeping || telemetry.theaterModeEnabled == true) {
                        colors.primary
                    } else {
                        colors.inkSecondary
                    },
                    containerColor = if (watchSleeping || telemetry.theaterModeEnabled == true) {
                        colors.primaryContainer
                    } else {
                        colors.well
                    },
                )
                StatusPill(
                    text = phoneLabel,
                    contentColor = if (phoneDndOn) colors.primary else colors.inkSecondary,
                    containerColor = if (phoneDndOn) colors.primaryContainer else colors.well,
                )
                StatusPill(
                    text = guardLabel,
                    contentColor = guardFg,
                    containerColor = guardBg,
                )
                if (compatAlertLabel != null) {
                    StatusPill(
                        text = compatAlertLabel,
                        contentColor = colors.danger,
                        containerColor = colors.dangerContainer,
                        dotColor = colors.danger,
                        modifier = Modifier.clickable(onClick = onOpenCompat),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(thickness = 0.5.dp, color = colors.divider)
            Spacer(Modifier.height(12.dp))

            // Bottom telemetry summary + quick environment wizard entry
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = "今日联动 ${status.todayTotalCount} 次",
                        style = type.cardTitle,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "手表→手机 ${status.w2pCount} · 手机→手表 ${status.p2wCount}",
                        style = type.caption,
                        color = colors.inkSecondary,
                    )
                }
                ActionChip(
                    text = if (state.isChecked && !report.requiredOk) "去修复" else "环境检查",
                    icon = MiuixIcons.Ok,
                    prominent = state.isChecked && !report.requiredOk,
                    accentColor = if (state.isChecked && !report.requiredOk) colors.warning else colors.primary,
                    onClick = onOpenSetup,
                )
            }
        }
    }
}

private enum class BridgeVisualState {
    ACTIVE,
    PAUSED,
    INACTIVE,
    CHECKING,
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

fun dndFilterShortLabel(filter: Int): String = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_ALL -> "勿扰已关"
    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先"
    NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
    NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
    else -> "状态未知"
}
