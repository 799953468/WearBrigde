package com.alfred.wearbridge.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MetricTile
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Update

/**
 * Primary Dashboard ("概览") screen: live Watch↔Phone bridge cockpit,
 * 3-tile KPI Bento strip, interactive 7-day trend chart, and filterable timeline.
 */
@Composable
fun DashboardScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenSyncTab: () -> Unit,
    onOpenExtensionsTab: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val updateInfo = state.update.available?.takeIf { !state.update.dismissedBanner }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = state.environment.isChecking,
        onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
    ) {
        if (updateInfo != null) {
            item(key = "update_banner") {
                InlineCallout(
                    text = "发现新版本 ${updateInfo.tag}（当前 ${BuildConfig.VERSION_NAME}）",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Update,
                    actionLabel = "查看",
                    onAction = onOpenReleaseNotes,
                )
            }
            item(key = "update_dismiss_row") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ActionChip(
                        text = "忽略此提示",
                        icon = MiuixIcons.Close,
                        accentColor = colors.inkTertiary,
                        onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                    )
                }
            }
        }

        item(key = "bridge_hero") {
            BridgeHeroCard(
                state = state,
                onToggleSync = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(syncEnabled = enabled) })
                },
                onOpenSetup = onOpenSetup,
            )
        }

        item(key = "kpi_bento") {
            val todayTotal = state.syncStatus.todayTotalCount
            val w2p = state.syncStatus.w2pCount
            val p2w = state.syncStatus.p2wCount
            val offDelayText = formatDelayShort(state.config.offDelayMs)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "今日同步",
                    value = "$todayTotal",
                    detail = "↗$w2p  ↙$p2w",
                    accentColor = colors.bridgeActive,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                MetricTile(
                    label = "勿扰策略",
                    value = shortDndLevelLabel(state.config.dndLevel.label),
                    detail = "延迟 $offDelayText",
                    accentColor = colors.watchToPhone,
                    onClick = onOpenSyncTab,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                MetricTile(
                    label = "扩展解锁",
                    value = "${state.enabledUnlockCount}/${SyncConfig.TOTAL_UNLOCK_SWITCHES}",
                    detail = if (state.config.miHealthSync) "健康导出开" else "健康导出关",
                    accentColor = colors.healthAccent,
                    onClick = onOpenExtensionsTab,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        item(key = "trend_card") {
            SyncTrendCard(days = state.weeklyTrend)
        }

        item(key = "timeline_card") {
            EventTimelineCard(
                events = state.events,
                reportEventsEnabled = state.config.reportEvents,
                onEnableEventReporting = {
                    onAction(AppUiAction.UpdateConfig { it.copy(reportEvents = true) })
                },
                onClearEvents = {
                    onAction(AppUiAction.ClearEventLogs)
                    onAction(AppUiAction.ClearSyncStats)
                },
            )
        }
    }
}

private fun shortDndLevelLabel(full: String): String = when {
    full.contains("优先") -> "优先打扰"
    full.contains("闹钟") -> "仅限闹钟"
    else -> "完全静音"
}

private fun formatDelayShort(ms: Long): String = when {
    ms <= 0L -> "立即"
    ms % 1000L == 0L -> "${ms / 1000}s"
    else -> "${ms / 1000.0}s"
}
