package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info

/**
 * Event telemetry preferences and collapsible fallback-path sleep simulation accordion
 * (collapsed by default to avoid accidental triggers).
 */
@Composable
fun SyncExtrasCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors

    Column(modifier = modifier) {
        SectionHeader(title = "事件记录与提示")
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            BridgeSwitchRow(
                title = "记录联动事件",
                summary = null,
                checked = config.reportEvents,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(reportEvents = checked) })
                },
            )
            CardDivider()
            BridgeSwitchRow(
                title = "切换勿扰时弹出提示",
                summary = null,
                checked = config.syncToast,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(syncToast = checked) })
                },
            )
        }

        Spacer(Modifier.height(WearBridgeTokens.CardGap))

        CollapsibleSectionCard(
            title = "快捷联调测试",
            subtitle = "模拟睡眠状态",
            icon = WearBridgeIcons.WatchTerminal,
            iconTint = colors.primary,
            iconContainer = colors.primaryContainer,
            initiallyExpanded = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SyncActionButton(
                        text = "模拟进入睡眠",
                        primary = true,
                        enabled = true,
                        onClick = { onAction(AppUiAction.SimulateWatchSleep(true)) },
                        modifier = Modifier.weight(1f),
                    )
                    SyncActionButton(
                        text = "模拟退出睡眠",
                        primary = false,
                        enabled = true,
                        onClick = { onAction(AppUiAction.SimulateWatchSleep(false)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (!config.syncEnabled) {
                    InlineCallout(
                        text = "总开关已暂停，模拟睡眠事件将被忽略。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                }
            }
        }
    }
}
