package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh

/**
 * Watch plugin bridge card for the DirtyFrag Wear OS app (`/Users/alfred/Developer/DirtyFragCheck`).
 *
 * The watch plugin opens into a minimal waiting screen and advertises itself via the Wear OS
 * Data Layer; this card shows the link status and lets the phone trigger the watch-side
 * vulnerability check, exploit probe, and one-tap root while streaming results back.
 */
@Composable
fun WatchPluginCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val plugin = state.watchPlugin

    LaunchedEffect(Unit) {
        onAction(AppUiAction.RefreshWatchPlugin)
    }

    val badgeText = when {
        plugin.executing -> "执行中"
        plugin.connected -> "已连接"
        else -> "未连接"
    }
    val badgeFg = when {
        plugin.executing || plugin.connected -> colors.primary
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        plugin.executing || plugin.connected -> colors.primaryContainer
        else -> colors.well
    }
    val statusTint = when {
        plugin.executing -> colors.primary
        plugin.connected -> colors.primary
        else -> colors.inkTertiary
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "手表插件 · DirtyFrag",
            subtitle = "手表端执行 CVE 检测 / 利用尝试 / 自身提权 Root，手机端下发指令",
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(statusTint, CircleShape),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = plugin.statusText,
                            style = type.caption,
                            color = statusTint,
                        )
                        if (plugin.connected && plugin.model.isNotBlank()) {
                            Text(
                                text = "手表：${plugin.model}",
                                style = type.monoMeta,
                                color = colors.inkTertiary,
                            )
                        }
                    }
                    if (plugin.executing) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    }
                }

                if (!plugin.connected && !plugin.executing) {
                    InlineCallout(
                        text = "请先在手表上打开「DirtyFrag 插件」，打开后会自动连接并等待手机端下发指令。",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                    )
                }

                if (plugin.executing && plugin.progressLines.isNotEmpty()) {
                    ProgressBox(
                        text = plugin.progressLines.takeLast(12).joinToString("\n") { it.take(240) },
                    )
                }

                plugin.lastResult?.let { result ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = (if (result.ok) "✓ " else "✗ ") + result.title.ifBlank {
                                result.command?.title ?: "执行结果"
                            },
                            style = type.tileTitle,
                            color = if (result.ok) colors.primary else colors.danger,
                        )
                        if (result.summary.isNotBlank()) {
                            Text(
                                text = result.summary,
                                style = type.cardSummary,
                                color = colors.inkSecondary,
                            )
                        }
                        if (result.text.isNotBlank()) {
                            ProgressBox(
                                text = result.text.take(2400),
                            )
                            ActionChip(
                                text = "复制完整结果",
                                accentColor = colors.inkSecondary,
                                onClick = {
                                    onAction(
                                        AppUiAction.CopyText(
                                            label = "手表插件结果",
                                            text = buildString {
                                                appendLine(result.title)
                                                if (result.summary.isNotBlank()) appendLine(result.summary)
                                                if (result.text.isNotBlank()) appendLine().append(result.text)
                                            }.trim(),
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val canSend = plugin.connected && !plugin.executing
                    WatchPluginCommand.entries.forEach { command ->
                        ActionChip(
                            text = command.title,
                            prominent = command == WatchPluginCommand.CHECK && canSend,
                            enabled = canSend,
                            accentColor = if (command == WatchPluginCommand.ROOT) {
                                colors.warning
                            } else {
                                colors.primary
                            },
                            onClick = { onAction(AppUiAction.RunWatchPluginCommand(command)) },
                        )
                    }
                    ActionChip(
                        text = "刷新连接",
                        icon = MiuixIcons.Refresh,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.RefreshWatchPlugin) },
                    )
                }

                Text(
                    text = "指令在手表本地执行，结果通过 Wear OS 数据层回传到手机；请保持手表插件界面打开。",
                    style = type.caption,
                    color = colors.inkTertiary,
                )
            }
        }
    }
}

@Composable
private fun ProgressBox(text: String) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.well)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            style = type.monoMeta,
            color = colors.inkSecondary,
            maxLines = 24,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
