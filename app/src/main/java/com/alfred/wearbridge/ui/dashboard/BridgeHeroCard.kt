package com.alfred.wearbridge.ui.dashboard

import android.app.NotificationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BridgeSignalCanvas
import com.alfred.wearbridge.ui.components.BridgeVisualState
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text

/**
 * Live Watch ↔ Phone Bridge Hero card displaying:
 * - Precision animated signal canvas reflecting watch sleep/DND and phone DND in real time
 * - Node state pills for Watch (left) and Phone (right)
 * - Footer bar with clickable module readiness badge + inline master sync toggle
 */
@Composable
fun BridgeHeroCard(
    state: AppUiState,
    onToggleSync: (Boolean) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val status = state.syncStatus
    val config = state.config

    val visualState = when {
        !state.isChecked -> BridgeVisualState.CHECKING
        !state.isModuleActive || !report.requiredOk -> BridgeVisualState.INACTIVE
        !config.syncEnabled -> BridgeVisualState.PAUSED
        else -> BridgeVisualState.ACTIVE
    }

    val (headline, subtitle, badgeColor, badgeBg) = when (visualState) {
        BridgeVisualState.CHECKING -> Quadruple(
            "正在检测桥接状态",
            "读取框架激活、插件版本与勿扰通道…",
            colors.inkSecondary,
            colors.well,
        )
        BridgeVisualState.INACTIVE -> if (!state.isModuleActive) {
            Quadruple(
                "模块未激活",
                "在 LSPosed 启用模块并重启手机，点按检查详情",
                colors.danger,
                colors.dangerContainer,
            )
        } else {
            Quadruple(
                "权限待配置",
                "有必需的权限或插件尚未就绪，点按前往修复",
                colors.warning,
                colors.warningContainer,
            )
        }
        BridgeVisualState.PAUSED -> Quadruple(
            "自动同步已暂停",
            "Hook 正常运行中 · 手动开关勿扰不受影响",
            colors.warning,
            colors.warningContainer,
        )
        BridgeVisualState.ACTIVE -> {
            val ver = report.pluginVersion ?: status.pluginVersion ?: "未知"
            Quadruple(
                "桥接工作中",
                "libxposed API ${report.moduleApi} · 插件 $ver",
                colors.bridgeActive,
                colors.bridgeActiveContainer,
            )
        }
    }

    val watchSleeping = status.watchBedtimeState == true
    val watchDndOn = status.watchDndState == true
    val phoneDndOn = report.dndFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
        report.dndFilter != 0

    val watchLabel = when {
        watchSleeping -> "手表 · 睡眠中"
        watchDndOn -> "手表 · 勿扰开"
        status.watchBedtimeState == false || status.watchDndState == false -> "手表 · 清醒"
        else -> "手表 · 等待信号"
    }
    val phoneLabel = "手机 · ${dndFilterShortLabel(report.dndFilter)}"

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        borderColor = when (visualState) {
            BridgeVisualState.ACTIVE -> colors.bridgeActive.copy(alpha = if (colors.isDark) 0.35f else 0.25f)
            BridgeVisualState.INACTIVE -> colors.danger.copy(alpha = 0.35f)
            else -> colors.cardBorder
        },
        contentPadding = PaddingValues(18.dp),
        onClick = onOpenSetup,
    ) {
        // Top status headline & readiness badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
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

        // Bespoke Watch ↔ Phone live connection canvas
        BridgeSignalCanvas(
            state = visualState,
            watchSleeping = watchSleeping,
            watchDndOn = watchDndOn,
            phoneDndOn = phoneDndOn,
            watchToPhoneEnabled = config.anyWatchToPhone,
            phoneToWatchEnabled = config.phoneDndToWatch,
            modifier = Modifier
                .fillMaxWidth()
                .height(98.dp)
                .clip(WearBridgeTokens.TileShape)
                .background(colors.well.copy(alpha = if (colors.isDark) 0.72f else 0.55f)),
        )

        Spacer(Modifier.height(10.dp))

        // Live node readouts aligned directly beneath watch & phone nodes
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(
                text = watchLabel,
                contentColor = if (watchSleeping) colors.watchToPhone else colors.inkSecondary,
                containerColor = if (watchSleeping) colors.watchToPhoneContainer else colors.well,
            )
            StatusPill(
                text = phoneLabel,
                contentColor = if (phoneDndOn) colors.phoneToWatch else colors.inkSecondary,
                containerColor = if (phoneDndOn) colors.phoneToWatchContainer else colors.well,
            )
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(thickness = 0.5.dp, color = colors.divider)
        Spacer(Modifier.height(12.dp))

        // Inline master sync switch strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "自动勿扰同步",
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                )
                Text(
                    text = if (config.syncEnabled) {
                        val dirs = buildList {
                            if (config.anyWatchToPhone) add("手表 → 手机")
                            if (config.phoneDndToWatch) add("手机 → 手表")
                        }
                        if (dirs.isEmpty()) "所有同步方向已关闭" else dirs.joinToString(" · ")
                    } else {
                        "已暂停所有自动同步"
                    },
                    style = type.caption,
                    color = colors.inkSecondary,
                )
            }
            Switch(
                checked = config.syncEnabled,
                onCheckedChange = onToggleSync,
            )
        }
    }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

fun dndFilterShortLabel(filter: Int): String = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_ALL -> "勿扰已关"
    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先"
    NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
    NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
    else -> "状态未知"
}
