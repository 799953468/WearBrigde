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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val watchPluginTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
private const val RESULT_PREVIEW_CHARS = 1_800
private const val RESULT_PREVIEW_LINES = 18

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

    var showRootConfirm by remember { mutableStateOf(false) }
    var expandResult by remember(plugin.lastResult?.receivedAtMs) { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onAction(AppUiAction.RefreshWatchPlugin)
    }

    val badgeText = when {
        plugin.securityError != null -> "校验失败"
        plugin.executing -> "执行中"
        plugin.connected -> "已校验连接"
        plugin.isRefreshing -> "探测中"
        else -> "未连接"
    }
    val badgeFg = when {
        plugin.securityError != null -> colors.danger
        plugin.executing || plugin.connected -> colors.primary
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        plugin.securityError != null -> colors.dangerContainer
        plugin.executing || plugin.connected -> colors.primaryContainer
        else -> colors.well
    }
    val statusTint = when {
        plugin.securityError != null -> colors.danger
        plugin.executing || plugin.connected -> colors.primary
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
                            val deviceMeta = buildString {
                                append("手表：")
                                append(plugin.model)
                                if (plugin.sdk > 0) {
                                    append(" · API ")
                                    append(plugin.sdk)
                                }
                                if (plugin.verifiedCertFingerprint.isNotBlank()) {
                                    append(" · 签名 ")
                                    append(plugin.verifiedCertFingerprint)
                                }
                            }
                            Text(
                                text = deviceMeta,
                                style = type.monoMeta,
                                color = colors.inkTertiary,
                            )
                        }
                    }
                    if (plugin.executing || plugin.isRefreshing) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    }
                }

                plugin.securityError?.let { errorMsg ->
                    InlineCallout(
                        text = "$errorMsg（仅允许同签名密钥编译且未被修改的手机端与手表端互通）",
                        tone = CalloutTone.DANGER,
                        icon = MiuixIcons.Info,
                    )
                }

                if (plugin.securityError == null && !plugin.connected && !plugin.executing) {
                    InlineCallout(
                        text = "请先在手表上打开「DirtyFrag 插件」，打开后将进行双向 APK 签名与完整性校验并等待手机端下发指令。",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                    )
                }

                if (plugin.executing && plugin.progressLines.isNotEmpty()) {
                    LogPreviewBox(
                        text = plugin.progressLines.takeLast(12).joinToString("\n") { it.take(240) },
                        scrollable = false,
                        maxLines = 14,
                    )
                }

                plugin.lastResult?.let { result ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = (if (result.ok) "✓ " else "✗ ") + result.title.ifBlank {
                                    result.command?.title ?: "执行结果"
                                },
                                modifier = Modifier.weight(1f),
                                style = type.tileTitle,
                                color = if (result.ok) colors.primary else colors.danger,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (result.receivedAtMs > 0L) {
                                Text(
                                    text = formatWatchPluginTime(result.receivedAtMs),
                                    style = type.monoMeta,
                                    color = colors.inkTertiary,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                        if (result.summary.isNotBlank()) {
                            Text(
                                text = result.summary,
                                style = type.cardSummary,
                                color = colors.inkSecondary,
                            )
                        }
                        if (result.text.isNotBlank()) {
                            val isTruncatable = result.text.length > RESULT_PREVIEW_CHARS ||
                                result.text.count { it == '\n' } >= RESULT_PREVIEW_LINES
                            val displayText = if (expandResult || !isTruncatable) {
                                result.text
                            } else {
                                result.text
                                    .lineSequence()
                                    .take(RESULT_PREVIEW_LINES)
                                    .joinToString("\n")
                                    .take(RESULT_PREVIEW_CHARS) + "\n…"
                            }
                            LogPreviewBox(
                                text = displayText,
                                scrollable = expandResult,
                                maxLines = if (expandResult) Int.MAX_VALUE else RESULT_PREVIEW_LINES + 1,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (result.text.isNotBlank()) {
                                val isTruncatable = result.text.length > RESULT_PREVIEW_CHARS ||
                                    result.text.count { it == '\n' } >= RESULT_PREVIEW_LINES
                                if (isTruncatable) {
                                    ActionChip(
                                        text = if (expandResult) "收起" else "展开完整结果",
                                        icon = if (expandResult) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                                        accentColor = colors.primary,
                                        onClick = { expandResult = !expandResult },
                                    )
                                }
                                ActionChip(
                                    text = "复制完整结果",
                                    icon = MiuixIcons.Copy,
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
                            if (!plugin.executing) {
                                ActionChip(
                                    text = "清除",
                                    icon = MiuixIcons.Close,
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.ClearWatchPluginResult) },
                                )
                            }
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    val canSend = plugin.connected && !plugin.executing && plugin.securityError == null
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
                            onClick = {
                                if (command == WatchPluginCommand.ROOT) {
                                    showRootConfirm = true
                                } else {
                                    onAction(AppUiAction.RunWatchPluginCommand(command))
                                }
                            },
                        )
                    }
                    ActionChip(
                        text = if (plugin.isRefreshing) "探测中…" else "刷新连接",
                        icon = MiuixIcons.Refresh,
                        enabled = !plugin.isRefreshing && !plugin.executing,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.RefreshWatchPlugin) },
                    )
                }

                Text(
                    text = "双向连接前会校验本机与对端 APK 的 v2/v3 签名及全文件完整性，指令均附带会话 HMAC 签名；请保持手表插件界面打开。",
                    style = type.caption,
                    color = colors.inkTertiary,
                )
            }
        }
    }

    ConfirmDialog(
        show = showRootConfirm,
        title = "在手表上执行一键 Root？",
        summary = "将通过 CVE-2026-43284 仅为手表端的 DirtyFrag 插件进程提权至 uid=0（保留 SELinux 强制模式，不修改 adbd 或系统文件，重启手表后自动失效）。执行耗时约 10~30 秒，请保持手表端插件界面打开。",
        confirmText = "开始提权",
        onConfirm = {
            showRootConfirm = false
            onAction(AppUiAction.RunWatchPluginCommand(WatchPluginCommand.ROOT))
        },
        onDismiss = { showRootConfirm = false },
    )
}

@Composable
private fun LogPreviewBox(
    text: String,
    scrollable: Boolean,
    maxLines: Int,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val baseModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(colors.well)
    val boxModifier = if (scrollable) {
        baseModifier
            .heightIn(max = 360.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 8.dp)
    } else {
        baseModifier.padding(horizontal = 10.dp, vertical = 8.dp)
    }
    Box(modifier = boxModifier) {
        Text(
            text = text,
            style = type.monoMeta,
            color = colors.inkSecondary,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatWatchPluginTime(epochMs: Long): String =
    watchPluginTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
