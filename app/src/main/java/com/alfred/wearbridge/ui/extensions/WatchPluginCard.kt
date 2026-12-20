package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.data.update.WatchPluginVersionSource
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.presentation.WatchPluginInstallPhase
import com.alfred.wearbridge.presentation.WatchPluginUpdateState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Update
import top.yukonga.miuix.kmp.window.WindowBottomSheet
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
    val pluginUpdate = state.watchPluginUpdate

    var showRootConfirm by remember { mutableStateOf(false) }
    var showReleaseSheet by remember { mutableStateOf(false) }
    var expandResult by remember(plugin.lastResult?.receivedAtMs) { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onAction(AppUiAction.RefreshWatchPlugin)
        if (!state.watchPluginUpdate.hasChecked && !state.watchPluginUpdate.isChecking) {
            onAction(AppUiAction.CheckWatchPluginUpdate(manual = false))
        }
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
                                if (plugin.appVersion.isNotBlank()) {
                                    append(" · v")
                                    append(plugin.appVersion.removePrefix("v").removePrefix("V"))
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

            CardDivider()

            WatchPluginUpdateSubSection(
                state = state,
                pluginUpdate = pluginUpdate,
                watchConnected = plugin.connected,
                onAction = onAction,
                onOpenDetails = { showReleaseSheet = true },
            )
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

    WatchPluginReleaseSheet(
        show = showReleaseSheet,
        state = state,
        pluginUpdate = pluginUpdate,
        onAction = onAction,
        onDismiss = { showReleaseSheet = false },
    )
}

@Composable
private fun WatchPluginUpdateSubSection(
    state: AppUiState,
    pluginUpdate: WatchPluginUpdateState,
    watchConnected: Boolean,
    onAction: (AppUiAction) -> Unit,
    onOpenDetails: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val latest = pluginUpdate.latestRelease
    val phase = pluginUpdate.installPhase
    val installedVer = pluginUpdate.installedVersion

    val statusPill = when {
        pluginUpdate.isChecking -> Triple("检测中", colors.primary, colors.primaryContainer)
        phase is WatchPluginInstallPhase.Downloading -> Triple(
            phase.percent?.let { "$it%" } ?: "下载中",
            if (latest?.isPrerelease == true) colors.warning else colors.primary,
            if (latest?.isPrerelease == true) colors.warningContainer else colors.primaryContainer,
        )
        phase is WatchPluginInstallPhase.Verifying -> Triple("校验中", colors.primary, colors.primaryContainer)
        phase is WatchPluginInstallPhase.Pushing -> Triple(
            if (phase.transport.label.isNotEmpty()) "${phase.transport.label}推送中" else "推送中",
            colors.primary,
            colors.primaryContainer,
        )
        phase is WatchPluginInstallPhase.Pushed -> Triple("已推送", colors.primary, colors.primaryContainer)
        phase is WatchPluginInstallPhase.Failed -> Triple("操作失败", colors.danger, colors.dangerContainer)
        latest != null && installedVer != null && pluginUpdate.hasUpdate -> Triple(
            "有更新 ${latest.tag}",
            if (latest.isPrerelease) colors.warning else colors.primary,
            if (latest.isPrerelease) colors.warningContainer else colors.primaryContainer,
        )
        latest != null && installedVer == null -> Triple(
            "可安装 ${latest.tag}",
            if (latest.isPrerelease) colors.warning else colors.primary,
            if (latest.isPrerelease) colors.warningContainer else colors.primaryContainer,
        )
        latest != null && !pluginUpdate.hasUpdate -> Triple("已是最新", colors.primary, colors.primaryContainer)
        else -> null
    }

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
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "手表端插件安装与更新",
                        style = type.tileTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (latest?.isPrerelease == true) {
                        MicroBadge(
                            text = "测试版",
                            contentColor = colors.warning,
                            containerColor = colors.warningContainer,
                        )
                    }
                }
                val versionLine = buildString {
                    if (installedVer != null) {
                        val prefix = when (pluginUpdate.versionSource) {
                            WatchPluginVersionSource.LIVE_WATCH -> "手表当前 v"
                            WatchPluginVersionSource.LAST_PUSHED -> "上次推送 v"
                            WatchPluginVersionSource.UNKNOWN -> "当前 v"
                        }
                        append(prefix)
                        append(installedVer)
                    } else {
                        append("手表当前版本未知")
                    }
                    if (latest != null) {
                        append(" · 最新 ")
                        append(latest.tag)
                        latest.apkSizeBytes?.takeIf { it > 0L }?.let { size ->
                            append(" (")
                            append(UpdateDownloader.formatByteSize(size))
                            append(")")
                        }
                    }
                }
                Text(
                    text = versionLine,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pluginUpdate.isBusy) {
                InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
            }
            if (statusPill != null) {
                StatusPill(
                    text = statusPill.first,
                    contentColor = statusPill.second,
                    containerColor = statusPill.third,
                )
            }
        }

        when (phase) {
            is WatchPluginInstallPhase.Downloading -> {
                val accentColor = if (latest?.isPrerelease == true) colors.warning else colors.primary
                val targetProgress = phase.progress ?: 0f
                val animatedProgress by animateFloatAsState(
                    targetValue = targetProgress,
                    label = "watch_plugin_download_progress",
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.TileShape)
                        .background(colors.well)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (phase.downloadedBytes > 0L) {
                                "正在下载手表插件 ${phase.tag}…"
                            } else {
                                "正在连接 GitHub 下载服务器…"
                            },
                            style = type.caption,
                            color = colors.inkPrimary,
                        )
                        phase.percent?.let { percent ->
                            Text(
                                text = "$percent%",
                                style = type.monoMeta,
                                color = accentColor,
                            )
                        }
                    }
                    if (phase.progress != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(WearBridgeTokens.PillShape)
                                .background(colors.divider),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(WearBridgeTokens.PillShape)
                                    .background(accentColor),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val downloadedText = UpdateDownloader.formatByteSize(phase.downloadedBytes)
                        val sizeText = if (phase.totalBytes > 0L) {
                            "$downloadedText / ${UpdateDownloader.formatByteSize(phase.totalBytes)}"
                        } else {
                            "已下载 $downloadedText"
                        }
                        Text(
                            text = sizeText,
                            style = type.monoMeta,
                            color = colors.inkSecondary,
                        )
                        if (phase.bytesPerSecond > 0L) {
                            Text(
                                text = "${UpdateDownloader.formatByteSize(phase.bytesPerSecond)}/s",
                                style = type.monoMeta,
                                color = colors.inkTertiary,
                            )
                        }
                    }
                }
            }

            is WatchPluginInstallPhase.Verifying -> {
                InlineCallout(
                    text = "正在校验 ${phase.tag} 的 SHA-256 摘要与 APK 签名完整性…",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
                )
            }

            is WatchPluginInstallPhase.Pushing -> {
                InlineCallout(
                    text = phase.detail,
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
                )
            }

            is WatchPluginInstallPhase.Pushed -> {
                InlineCallout(
                    text = "${phase.detail}（${formatWatchPluginTime(phase.pushedAtMs)}）",
                    tone = CalloutTone.SUCCESS,
                    icon = MiuixIcons.Info,
                )
            }

            is WatchPluginInstallPhase.Failed -> {
                InlineCallout(
                    text = phase.message,
                    tone = CalloutTone.DANGER,
                    icon = MiuixIcons.Info,
                )
            }

            is WatchPluginInstallPhase.ReadyToPush -> {
                InlineCallout(
                    text = "${phase.tag} 安装包已缓存就绪（${UpdateDownloader.formatByteSize(phase.fileSizeBytes)}），点击下方按钮免无线调试推送至手表安装。",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
                )
            }

            WatchPluginInstallPhase.Idle -> {
                val msg = pluginUpdate.statusMessage
                if (!msg.isNullOrBlank()) {
                    Text(
                        text = buildString {
                            append(msg)
                            if (pluginUpdate.usedPrereleaseFallback) {
                                append("（仓库暂无正式版，已显示最新测试版）")
                            }
                        },
                        style = type.caption,
                        color = colors.inkSecondary,
                    )
                }
            }
        }

        if (state.isChecked && !state.isModuleActive) {
            Text(
                text = "提示：免无线调试直推安装需在 LSPosed 启用 WearBridge 并勾选手表插件；也可点「版本详情」前往 GitHub 手动下载。",
                style = type.caption,
                color = colors.inkTertiary,
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (phase is WatchPluginInstallPhase.Downloading) {
                ActionChip(
                    text = "取消下载",
                    icon = MiuixIcons.Close,
                    accentColor = colors.inkSecondary,
                    onClick = { onAction(AppUiAction.CancelWatchPluginDownload) },
                )
            } else {
                val installLabel = when {
                    phase is WatchPluginInstallPhase.Verifying -> "校验中…"
                    phase is WatchPluginInstallPhase.Pushing -> "正在推送…"
                    phase is WatchPluginInstallPhase.Failed && phase.canRetryPushOnly -> "重试推送到手表"
                    phase is WatchPluginInstallPhase.Failed -> "重试下载并安装"
                    phase is WatchPluginInstallPhase.ReadyToPush -> "推送安装 (${phase.tag})"
                    latest != null && installedVer != null && pluginUpdate.hasUpdate -> "更新手表插件 (${latest.tag})"
                    latest != null && installedVer == null -> "安装手表插件 (${latest.tag})"
                    latest != null -> "重装手表插件"
                    else -> "获取并安装手表插件"
                }
                val highlightInstall = !pluginUpdate.isBusy && (
                    (latest != null && pluginUpdate.hasUpdate) ||
                        !watchConnected ||
                        phase is WatchPluginInstallPhase.ReadyToPush ||
                        phase is WatchPluginInstallPhase.Failed
                    )
                val installAccent = if (latest?.isPrerelease == true && pluginUpdate.hasUpdate) {
                    colors.warning
                } else {
                    colors.primary
                }
                ActionChip(
                    text = installLabel,
                    icon = MiuixIcons.Update,
                    prominent = highlightInstall,
                    enabled = !pluginUpdate.isBusy,
                    accentColor = installAccent,
                    onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = false)) },
                )
            }

            ActionChip(
                text = if (pluginUpdate.isChecking) "检测中…" else "检测更新",
                icon = MiuixIcons.Refresh,
                enabled = !pluginUpdate.isBusy,
                accentColor = colors.inkSecondary,
                onClick = { onAction(AppUiAction.CheckWatchPluginUpdate(manual = true)) },
            )

            if (latest != null) {
                ActionChip(
                    text = "版本详情",
                    icon = MiuixIcons.Info,
                    accentColor = colors.inkSecondary,
                    onClick = onOpenDetails,
                )
            } else {
                ActionChip(
                    text = "发布仓库",
                    icon = MiuixIcons.Info,
                    accentColor = colors.inkSecondary,
                    onClick = { onAction(AppUiAction.OpenUrl(PackageNames.WATCH_PLUGIN_REPO_URL)) },
                )
            }
        }
    }
}

@Composable
private fun WatchPluginReleaseSheet(
    show: Boolean,
    state: AppUiState,
    pluginUpdate: WatchPluginUpdateState,
    onAction: (AppUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val latest: UpdateInfo? = pluginUpdate.latestRelease
    val phase = pluginUpdate.installPhase
    val transferOptions = remember {
        WatchApkTransferMode.entries.map { mode -> ChoiceOption(mode, mode.label) }
    }

    WindowBottomSheet(
        show = show && latest != null,
        title = latest?.let { "手表插件 ${it.tag}" },
        onDismissRequest = onDismiss,
    ) {
        if (latest != null) {
            val accentColor = if (latest.isPrerelease) colors.warning else colors.primary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = if (latest.isPrerelease) "测试版" else "正式版",
                        contentColor = accentColor,
                        containerColor = if (latest.isPrerelease) colors.warningContainer else colors.primaryContainer,
                    )
                    StatusPill(
                        text = pluginUpdate.installedVersion?.let { ver ->
                            when (pluginUpdate.versionSource) {
                                WatchPluginVersionSource.LIVE_WATCH -> "手表当前 v$ver"
                                WatchPluginVersionSource.LAST_PUSHED -> "上次推送 v$ver"
                                WatchPluginVersionSource.UNKNOWN -> "当前 v$ver"
                            }
                        } ?: "手表版本未知",
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                    latest.apkSizeBytes?.takeIf { it > 0L }?.let { apkSize ->
                        StatusPill(
                            text = UpdateDownloader.formatByteSize(apkSize),
                            contentColor = colors.inkSecondary,
                            containerColor = colors.well,
                        )
                    }
                    if (latest.publishedAt.isNotBlank()) {
                        Text(
                            text = latest.publishedAt.take(10),
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(WearBridgeTokens.TileShape)
                        .background(colors.well)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    Text(
                        text = latest.notes.ifBlank {
                            "此手表插件通过 GitHub Releases（WearDirtyFrag-Release）发布，下载校验完成后可通过手表插件免无线调试直推安装。"
                        },
                        style = type.cardSummary,
                        color = colors.inkPrimary,
                    )
                }

                SurfaceCard {
                    ChoiceChipsRow(
                        title = "推送传输通道",
                        summary = "优先 Wi-Fi Direct 传输更快，失败自动回退蓝牙",
                        options = transferOptions,
                        selected = state.watchApkInstall.transferMode,
                        enabled = !pluginUpdate.isBusy,
                        onSelect = { mode -> onAction(AppUiAction.SetWatchApkTransferMode(mode)) },
                    )
                }

                when (phase) {
                    is WatchPluginInstallPhase.Downloading -> {
                        val percentText = phase.percent?.let { "（$it%）" }.orEmpty()
                        InlineCallout(
                            text = "正在下载 ${latest.tag}$percentText · ${UpdateDownloader.formatByteSize(phase.downloadedBytes)}",
                            tone = CalloutTone.INFO,
                        )
                        TextButton(
                            text = "取消下载",
                            onClick = { onAction(AppUiAction.CancelWatchPluginDownload) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is WatchPluginInstallPhase.Verifying -> {
                        InlineCallout(
                            text = "正在校验安装包 SHA-256 与签名…",
                            tone = CalloutTone.INFO,
                        )
                    }

                    is WatchPluginInstallPhase.Pushing -> {
                        InlineCallout(
                            text = phase.detail,
                            tone = CalloutTone.INFO,
                        )
                    }

                    is WatchPluginInstallPhase.Pushed -> {
                        InlineCallout(
                            text = phase.detail,
                            tone = CalloutTone.SUCCESS,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "重新下载",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = true)) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "再次推送",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = false)) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }

                    is WatchPluginInstallPhase.Failed -> {
                        InlineCallout(
                            text = phase.message,
                            tone = CalloutTone.DANGER,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "重新下载",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = true)) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = if (phase.canRetryPushOnly) "重试推送" else "重试下载安装",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = false)) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }

                    is WatchPluginInstallPhase.ReadyToPush -> {
                        InlineCallout(
                            text = "安装包已就绪（${UpdateDownloader.formatByteSize(phase.fileSizeBytes)}），点击即可推送至手表安装。",
                            tone = CalloutTone.SUCCESS,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "重新下载",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = true)) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "推送到手表安装",
                                onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = false)) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }

                    WatchPluginInstallPhase.Idle -> {
                        val sizeSuffix = latest.apkSizeBytes
                            ?.takeIf { it > 0L }
                            ?.let { "（${UpdateDownloader.formatByteSize(it)}）" }
                            .orEmpty()
                        TextButton(
                            text = "下载并推送到手表安装$sizeSuffix",
                            onClick = { onAction(AppUiAction.InstallWatchPluginUpdate(forceRedownload = false)) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }

                TextButton(
                    text = "打开 GitHub 发布页（支持手动 / ADB 安装）",
                    onClick = { onAction(AppUiAction.OpenUrl(latest.releaseUrl)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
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
