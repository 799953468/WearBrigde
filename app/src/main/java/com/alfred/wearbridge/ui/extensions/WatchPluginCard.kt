package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.data.update.WatchPluginVersionSource
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.WatchPluginInstallPhase
import com.alfred.wearbridge.presentation.WatchPluginUpdateState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Update
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val watchPluginTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
private val watchPluginShortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * Channel 2: DirtyFrag Watch Plugin Console (Wear OS Data Layer).
 *
 * Includes:
 * - Connection, certificate verification, and device/version status header (`更新` / `刷新`)
 * - 7-phase watch plugin APK installation & update manager + [WatchPluginReleaseSheet]
 * - 5 distinct collapsible accordion groups covering all privileged watch commands ([WatchPluginToolkitSections])
 * - Live streaming & final command output surfaced via sticky [WatchPluginTerminalBar] + [WatchPluginTerminalSheet]
 */
@Composable
fun WatchPluginCard(
    plugin: WatchPluginUiState,
    pluginUpdate: WatchPluginUpdateState,
    transferMode: WatchApkTransferMode,
    transferModeLocked: Boolean = false,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onOpenTerminal: () -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    var showReleaseSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onAction(AppUiAction.RefreshWatchPlugin)
        if (!pluginUpdate.hasChecked && !pluginUpdate.isChecking) {
            onAction(AppUiAction.CheckWatchPluginUpdate(manual = false))
        }
    }

    val badgeText = when {
        plugin.securityError != null -> "校验失败"
        plugin.silentApkUploading -> "传输中"
        plugin.executing -> "执行中"
        plugin.connected -> "已校验连接"
        plugin.isRefreshing -> "探测中"
        else -> "未连接"
    }
    val badgeFg = when {
        plugin.securityError != null -> colors.onDangerContainer
        plugin.silentApkUploading || plugin.executing -> colors.onPrimaryContainer
        plugin.connected -> colors.onSuccessContainer
        plugin.isRefreshing -> colors.onPrimaryContainer
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        plugin.securityError != null -> colors.dangerContainer
        plugin.silentApkUploading || plugin.executing -> colors.primaryContainer
        plugin.connected -> colors.successContainer
        plugin.isRefreshing -> colors.primaryContainer
        else -> colors.well
    }
    val badgeDot = when {
        plugin.securityError != null -> colors.danger
        plugin.silentApkUploading || plugin.executing || plugin.isRefreshing -> colors.primary
        plugin.connected -> colors.success
        else -> null
    }

    val capability = remember(plugin) { WatchPluginCapabilityPolicy.snapshot(plugin) }
    val remoteReady = capability.canRunPrivileged && plugin.remoteProto >= WatchRemoteControlProtocol.PROTO_VERSION

    val deviceMeta = buildString {
        if (plugin.connected && plugin.model.isNotBlank()) {
            append(plugin.model)
            if (capability.shortFirmwareLabel.isNotBlank()) {
                append(" · ")
                append(capability.shortFirmwareLabel)
            }
            if (plugin.sdk > 0) {
                append(" · API ")
                append(plugin.sdk)
            }
            if (plugin.appVersion.isNotBlank()) {
                append(" · v")
                append(plugin.appVersion.removePrefix("v").removePrefix("V"))
            }
        } else if (pluginUpdate.installedVersion != null) {
            append("已记录 v")
            append(pluginUpdate.installedVersion.removePrefix("v").removePrefix("V"))
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap),
    ) {
        Column {
            SectionHeader(title = "手表端高级插件")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))

            SurfaceCard(
                borderColor = if (plugin.securityError != null) {
                    colors.danger.copy(alpha = if (colors.isDark) 0.34f else 0.25f)
                } else {
                    Color.Transparent
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Connection, auth & version header row with quick `更新` / `刷新` actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StatusPill(
                            text = badgeText,
                            contentColor = badgeFg,
                            containerColor = badgeBg,
                            dotColor = badgeDot,
                        )
                        Spacer(Modifier.weight(1f))

                        if (plugin.executing || plugin.silentApkUploading || plugin.isRefreshing) {
                            InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                        }
                        HeaderMiniButton(
                            text = "控屏",
                            highlighted = remoteReady,
                            enabled = remoteReady,
                            onClick = { onAction(AppUiAction.OpenWatchRemoteControl) },
                        )
                        HeaderMiniButton(
                            text = "终端",
                            highlighted = false,
                            enabled = true,
                            onClick = onOpenTerminal,
                        )
                        HeaderMiniButton(
                            text = "刷新",
                            highlighted = false,
                            enabled = !plugin.isRefreshing && !plugin.executing && !plugin.silentApkUploading,
                            onClick = { onAction(AppUiAction.RefreshWatchPlugin) },
                        )
                    }

                    if (deviceMeta.isNotBlank() || capability.statusPillText != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (deviceMeta.isNotBlank()) {
                                Text(
                                    text = deviceMeta,
                                    style = type.monoMeta,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            capability.statusPillText?.let { supportPill ->
                                val (pillFg, pillBg) = when (capability.support) {
                                    WatchTargetSupport.SUPPORTED_AZL2 -> {
                                        colors.onSuccessContainer to colors.successContainer
                                    }

                                    WatchTargetSupport.SUPPORTED_AZJ3 -> {
                                        colors.onPrimaryContainer to colors.primaryContainer
                                    }

                                    else -> {
                                        colors.onWarningContainer to colors.warningContainer
                                    }
                                }
                                MicroBadge(
                                    text = supportPill,
                                    contentColor = pillFg,
                                    containerColor = pillBg,
                                )
                            }
                        }
                    }

                    Text(
                        text = sanitizeWatchPluginText(plugin.statusText),
                        style = type.cardSummary,
                        color = if (plugin.securityError != null) colors.danger else colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    plugin.securityError?.let { errorMsg ->
                        InlineCallout(
                            text = errorMsg,
                            tone = CalloutTone.DANGER,
                            icon = MiuixIcons.Info,
                        )
                    }

                    if (plugin.securityError == null && capability.restrictionCallout != null) {
                        InlineCallout(
                            text = capability.restrictionCallout,
                            tone = if (capability.support == WatchTargetSupport.SUPPORTED_AZJ3) {
                                CalloutTone.INFO
                            } else {
                                CalloutTone.WARNING
                            },
                            icon = MiuixIcons.Info,
                        )
                    }

                    if (plugin.executing || plugin.silentApkUploading || plugin.lastResult != null) {
                        val summaryHint = when {
                            plugin.executing || plugin.silentApkUploading -> {
                                plugin.progressLines.lastOrNull()?.takeIf { it.isNotBlank() }
                                    ?: "正在接收手表实时日志…"
                            }

                            plugin.lastResult != null -> {
                                val res = plugin.lastResult
                                val titleText = res.title.ifBlank { res.command?.title ?: "执行结果" }
                                if (res.ok) "最近完成：$titleText" else "最近失败：$titleText"
                            }

                            else -> ""
                        }
                        Text(
                            text = summaryHint,
                            style = type.caption,
                            color = when {
                                plugin.executing || plugin.silentApkUploading -> colors.primary
                                plugin.lastResult?.ok == false -> colors.danger
                                plugin.lastResult?.ok == true -> colors.success
                                else -> colors.inkSecondary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                CardDivider()

                WatchRemoteControlLaunchRow(
                    plugin = plugin,
                    remoteReady = remoteReady,
                    supportsPrivileged = capability.supportsPrivileged,
                    onOpenRemote = { onAction(AppUiAction.OpenWatchRemoteControl) },
                )

                CardDivider()

                WatchPluginUpdateSubSection(
                    pluginUpdate = pluginUpdate,
                    watchConnected = plugin.connected,
                    onAction = onAction,
                    onOpenDetails = { showReleaseSheet = true },
                )
            }
        }

        // 5 Distinct Collapsible Accordion Groups
        WatchPluginToolkitSections(
            watchPlugin = plugin,
            onAction = onAction,
        )
    }

    WatchPluginReleaseSheet(
        show = showReleaseSheet,
        transferMode = transferMode,
        transferModeLocked = transferModeLocked,
        pluginUpdate = pluginUpdate,
        onAction = onAction,
        onDismiss = { showReleaseSheet = false },
    )
}

/**
 * Sticky bottom live terminal log bar anchored above the bottom navigation bar in Segment 2 (`工具与插件`).
 * Displays latest live streaming output or completed result summary with a 1-tap `终端` button.
 */
@Composable
fun WatchPluginTerminalBar(
    plugin: WatchPluginUiState,
    onOpenTerminal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val isRunning = plugin.executing || plugin.silentApkUploading
    val lastResult = plugin.lastResult

    val dotColor: Color? = when {
        isRunning -> null
        plugin.securityError != null -> colors.danger
        lastResult != null -> if (lastResult.ok) colors.success else colors.danger
        else -> null
    }

    val lineText = when {
        isRunning -> {
            val latestProgress = plugin.progressLines.lastOrNull { it.isNotBlank() }
            latestProgress ?: plugin.activeCommand?.title?.let { "正在执行：$it…" } ?: "正在执行手表命令…"
        }

        plugin.securityError != null -> plugin.securityError

        lastResult != null -> {
            val titleText = lastResult.title.ifBlank { lastResult.command?.title ?: "命令已完成" }
            val statePrefix = if (lastResult.ok) "成功" else "失败"
            val timeSuffix = if (lastResult.receivedAtMs > 0L) {
                " · ${formatWatchPluginShortTime(lastResult.receivedAtMs)}"
            } else {
                ""
            }
            "$statePrefix · $titleText$timeSuffix"
        }

        else -> "终端就绪"
    }

    val textColor = when {
        isRunning -> colors.primary
        plugin.securityError != null -> colors.danger
        lastResult?.ok == false -> colors.danger
        lastResult?.ok == true -> colors.inkPrimary
        else -> colors.inkSecondary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (colors.isDark) 10.dp else 6.dp,
                shape = WearBridgeTokens.WellShape,
                clip = false,
            )
            .clip(WearBridgeTokens.WellShape)
            .background(colors.cardElevated)
            .border(
                width = WearBridgeTokens.HairlineBorder,
                color = if (isRunning) {
                    colors.primary.copy(alpha = 0.45f)
                } else {
                    colors.controlBorder
                },
                shape = WearBridgeTokens.WellShape,
            )
            .clickable(
                role = Role.Button,
                onClick = onOpenTerminal,
            )
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (isRunning) {
            InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
        } else if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape),
            )
        } else {
            Icon(
                imageVector = WearBridgeIcons.WatchTerminal,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = colors.inkTertiary,
            )
        }

        Text(
            text = lineText,
            modifier = Modifier.weight(1f),
            style = type.monoMeta,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )

        Box(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .clip(WearBridgeTokens.ChipShape)
                .background(if (isRunning) colors.primarySolid else colors.primaryContainer)
                .clickable(
                    role = Role.Button,
                    onClick = onOpenTerminal,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "终端",
                style = type.chip.copy(fontWeight = FontWeight.SemiBold),
                color = if (isRunning) colors.onPrimary else colors.onPrimaryContainer,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * Full scrollable live terminal sheet for DirtyFrag watch plugin streaming output & completed results,
 * providing 1-tap full copy and clear controls.
 */
@Composable
fun WatchPluginTerminalSheet(
    show: Boolean,
    plugin: WatchPluginUiState,
    onAction: (AppUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val isRunning = plugin.executing || plugin.silentApkUploading
    val result = plugin.lastResult

    WindowBottomSheet(
        show = show,
        title = "手表插件终端日志",
        onDismissRequest = onDismiss,
    ) {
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
                when {
                    isRunning -> {
                        StatusPill(
                            text = plugin.activeCommand?.title ?: "命令执行中",
                            contentColor = colors.onPrimaryContainer,
                            containerColor = colors.primaryContainer,
                            dotColor = colors.primary,
                        )
                    }

                    result != null -> {
                        StatusPill(
                            text = if (result.ok) "执行成功" else "执行失败",
                            contentColor = if (result.ok) colors.onSuccessContainer else colors.onDangerContainer,
                            containerColor = if (result.ok) colors.successContainer else colors.dangerContainer,
                            dotColor = if (result.ok) colors.success else colors.danger,
                        )
                    }

                    else -> {
                        StatusPill(
                            text = if (plugin.connected) "已连接就绪" else "未连接",
                            contentColor = if (plugin.connected) colors.onSuccessContainer else colors.inkTertiary,
                            containerColor = if (plugin.connected) colors.successContainer else colors.well,
                            dotColor = if (plugin.connected) colors.success else null,
                        )
                    }
                }

                if (plugin.connected && plugin.model.isNotBlank()) {
                    val terminalCapability = remember(plugin) { WatchPluginCapabilityPolicy.snapshot(plugin) }
                    val terminalDevicePill = if (terminalCapability.shortFirmwareLabel.isNotBlank()) {
                        "${plugin.model} · ${terminalCapability.shortFirmwareLabel}"
                    } else {
                        plugin.model
                    }
                    StatusPill(
                        text = terminalDevicePill,
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                }

                if (result != null && result.receivedAtMs > 0L) {
                    Text(
                        text = formatWatchPluginTime(result.receivedAtMs),
                        style = type.monoMeta,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }

            if (isRunning) {
                val streamText = if (plugin.progressLines.isNotEmpty()) {
                    plugin.progressLines.joinToString("\n")
                } else {
                    "已发送命令，正在等待手表端回传实时日志…"
                }
                LogPreviewBox(
                    text = streamText,
                    autoScrollToEnd = true,
                )
            } else if (result != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = result.title.ifBlank { result.command?.title ?: "执行结果" },
                        style = type.rowTitle,
                        color = if (result.ok) colors.inkPrimary else colors.danger,
                    )
                    if (result.summary.isNotBlank()) {
                        Text(
                            text = result.summary,
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    }
                    if (result.text.isNotBlank()) {
                        LogPreviewBox(
                            text = result.text,
                            autoScrollToEnd = false,
                        )
                    }
                }
            } else {
                TonalWell(
                    cornerRadius = WearBridgeTokens.WellRadius,
                    containerColor = colors.well,
                    contentPadding = PaddingValues(16.dp),
                ) {
                    Text(
                        text = "尚未产生命令输出。展开下方 5 组工具箱并执行任意手表命令后，实时流式进度与完整返回日志将汇聚在此处。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }
            }

            val copyPayload = when {
                isRunning && plugin.progressLines.isNotEmpty() -> plugin.progressLines.joinToString("\n")
                result != null -> buildString {
                    appendLine(result.title)
                    if (result.summary.isNotBlank()) {
                        appendLine(result.summary)
                    }
                    if (result.text.isNotBlank()) {
                        appendLine()
                        append(result.text)
                    }
                }.trim()

                else -> ""
            }

            val hasClear = !isRunning && result != null
            val hasCopy = copyPayload.isNotBlank()
            val canExportAllZip = !isRunning
            if (hasClear || hasCopy || canExportAllZip) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (hasClear || canExportAllZip) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (hasClear) {
                                TextButton(
                                    text = "清除记录",
                                    onClick = { onAction(AppUiAction.ClearWatchPluginResult) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (canExportAllZip) {
                                TextButton(
                                    text = "导出全部日志",
                                    onClick = {
                                        onDismiss()
                                        onAction(AppUiAction.ExportAllLogsZip)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    if (hasCopy) {
                        TextButton(
                            text = "复制完整结果",
                            onClick = {
                                onAction(
                                    AppUiAction.CopyText(
                                        label = "手表插件结果",
                                        text = copyPayload,
                                    ),
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchRemoteControlLaunchRow(
    plugin: WatchPluginUiState,
    remoteReady: Boolean,
    supportsPrivileged: Boolean,
    onOpenRemote: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val subtitle = when {
        remoteReady -> "局域网/蓝牙低延迟实时投屏、触控滑动、虚拟表圈与中文输入"
        !plugin.connected -> "请先在手表上打开 WearBridge 手表端插件完成安全连接"
        plugin.remoteProto < WatchRemoteControlProtocol.PROTO_VERSION -> "当前手表端插件暂不支持远程控屏，请先在下方更新手表端插件"
        !supportsPrivileged -> "仅支持已适配提权的 SM-L350 AZJ3 / AZL2 固件"
        else -> "当前有其他手表任务正在执行，完成后可进入控屏"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = remoteReady,
                role = Role.Button,
                onClick = onOpenRemote,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "手机远程控屏",
                    style = type.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                )
                if (remoteReady) {
                    MicroBadge(
                        text = "实时投屏",
                        contentColor = colors.onPrimaryContainer,
                        containerColor = colors.primaryContainer,
                    )
                } else if (plugin.connected && plugin.remoteProto < WatchRemoteControlProtocol.PROTO_VERSION) {
                    MicroBadge(
                        text = "需更新插件",
                        contentColor = colors.onWarningContainer,
                        containerColor = colors.warningContainer,
                    )
                }
            }
            Text(
                text = subtitle,
                style = type.caption,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HeaderMiniButton(
            text = "进入控屏",
            highlighted = remoteReady,
            enabled = remoteReady,
            onClick = onOpenRemote,
        )
    }
}

@Composable
private fun HeaderMiniButton(
    text: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(WearBridgeTokens.ChipShape)
            .alpha(if (enabled) 1f else 0.42f)
            .background(if (highlighted) colors.primaryContainer else colors.well)
            .border(
                width = WearBridgeTokens.HairlineBorder,
                color = if (highlighted) colors.primary.copy(alpha = 0.35f) else colors.controlBorder,
                shape = WearBridgeTokens.ChipShape,
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = type.chip.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) colors.onPrimaryContainer else colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WatchPluginUpdateSubSection(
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
        pluginUpdate.isChecking -> Triple("检测中", colors.onPrimaryContainer, colors.primaryContainer)
        phase is WatchPluginInstallPhase.Downloading -> Triple(
            phase.percent?.let { "$it%" } ?: "下载中",
            if (latest?.isPrerelease == true) colors.onWarningContainer else colors.onPrimaryContainer,
            if (latest?.isPrerelease == true) colors.warningContainer else colors.primaryContainer,
        )

        phase is WatchPluginInstallPhase.Verifying -> Triple("校验中", colors.onPrimaryContainer, colors.primaryContainer)
        phase is WatchPluginInstallPhase.Pushing -> {
            val pct = phase.percent
            val label = when {
                pct != null && phase.transport.label.isNotEmpty() -> "${phase.transport.label} $pct%"
                phase.transport == WatchApkTransport.WATCH_PLUGIN -> "手表插件安装中"
                phase.transport.label.isNotEmpty() -> "${phase.transport.label}推送中"
                else -> "推送中"
            }
            Triple(label, colors.onPrimaryContainer, colors.primaryContainer)
        }

        phase is WatchPluginInstallPhase.Pushed -> Triple("已推送", colors.onSuccessContainer, colors.successContainer)
        phase is WatchPluginInstallPhase.Failed -> Triple("操作失败", colors.onDangerContainer, colors.dangerContainer)
        latest != null && installedVer != null && pluginUpdate.hasUpdate -> Triple(
            "有更新 ${latest.tag}",
            if (latest.isPrerelease) colors.onWarningContainer else colors.onPrimaryContainer,
            if (latest.isPrerelease) colors.warningContainer else colors.primaryContainer,
        )

        latest != null && installedVer == null -> Triple(
            "可安装 ${latest.tag}",
            if (latest.isPrerelease) colors.onWarningContainer else colors.onPrimaryContainer,
            if (latest.isPrerelease) colors.warningContainer else colors.primaryContainer,
        )

        latest != null && !pluginUpdate.hasUpdate -> Triple("已是最新", colors.onSuccessContainer, colors.successContainer)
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
            Text(
                text = "插件安装与更新",
                modifier = Modifier.weight(1f),
                style = type.rowTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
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
        if (latest?.isPrerelease == true) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MicroBadge(
                    text = "测试版通道",
                    contentColor = colors.onWarningContainer,
                    containerColor = colors.warningContainer,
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
                TonalWell(
                    cornerRadius = WearBridgeTokens.WellRadius,
                    containerColor = colors.well,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (phase.downloadedBytes > 0L) {
                                "正在下载手表插件 ${phase.tag}…"
                            } else {
                                "正在连接 GitHub 下载服务器…"
                            },
                            modifier = Modifier.weight(1f),
                            style = type.caption,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        phase.percent?.let { percent ->
                            Text(
                                text = "$percent%",
                                style = type.monoMeta,
                                color = accentColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (phase.progress != null) {
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(WearBridgeTokens.PillShape)
                                .background(colors.gaugeTrack),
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
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val downloadedText = UpdateDownloader.formatByteSize(phase.downloadedBytes)
                        val sizeText = if (phase.totalBytes > 0L) {
                            "$downloadedText / ${UpdateDownloader.formatByteSize(phase.totalBytes)}"
                        } else {
                            "已下载 $downloadedText"
                        }
                        Text(
                            text = sizeText,
                            modifier = Modifier.weight(1f),
                            style = type.monoMeta,
                            color = colors.inkSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (phase.bytesPerSecond > 0L) {
                            Text(
                                text = "${UpdateDownloader.formatByteSize(phase.bytesPerSecond)}/s",
                                style = type.monoMeta,
                                color = colors.inkTertiary,
                                maxLines = 1,
                                softWrap = false,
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

            WatchPluginInstallPhase.Idle -> Unit
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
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
                val installAccent = when {
                    !highlightInstall -> colors.inkSecondary
                    latest?.isPrerelease == true && pluginUpdate.hasUpdate -> colors.warning
                    else -> colors.primary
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
    transferMode: WatchApkTransferMode,
    transferModeLocked: Boolean,
    pluginUpdate: WatchPluginUpdateState,
    onAction: (AppUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val latest: UpdateInfo? = pluginUpdate.latestRelease
    val phase = pluginUpdate.installPhase
    val transferOptions = remember(transferModeLocked) {
        if (transferModeLocked) {
            listOf(ChoiceOption(WatchApkTransferMode.WATCH_PLUGIN, WatchApkTransferMode.WATCH_PLUGIN.label))
        } else {
            WatchApkTransferMode.selectableFallbackModes.map { mode -> ChoiceOption(mode, mode.label) }
        }
    }

    WindowBottomSheet(
        show = show && latest != null,
        title = latest?.let { "手表插件 ${it.tag}" },
        onDismissRequest = onDismiss,
    ) {
        if (latest != null) {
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
                        contentColor = if (latest.isPrerelease) colors.onWarningContainer else colors.onPrimaryContainer,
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
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .clip(WearBridgeTokens.WellShape)
                        .background(colors.well)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    Text(
                        text = latest.notes.ifBlank {
                            "此手表插件通过 GitHub Releases 发布，下载校验完成后可直接推送至手表安装。"
                        },
                        style = type.body,
                        color = colors.inkPrimary,
                    )
                }

                SurfaceCard {
                    ChoiceChipsRow(
                        title = "推送传输通道",
                        summary = null,
                        options = transferOptions,
                        selected = transferMode,
                        enabled = !pluginUpdate.isBusy && !transferModeLocked,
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
                                text = if (phase.canRetryPushOnly) "重试推送" else "重试安装",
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
                                text = "推送安装",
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
    autoScrollToEnd: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val scrollState = rememberScrollState()
    if (autoScrollToEnd) {
        LaunchedEffect(text) {
            scrollState.scrollTo(scrollState.maxValue)
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 100.dp, max = 320.dp)
            .clip(WearBridgeTokens.WellShape)
            .background(colors.well)
            .verticalScroll(scrollState)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = text,
            style = type.codeMono,
            color = colors.inkSecondary,
        )
    }
}

private fun sanitizeWatchPluginText(raw: String): String {
    return raw.replace("DirtyFrag 插件", "手表插件")
        .replace("DirtyFrag", "手表")
        .replace("手表手表", "手表")
}

private fun formatWatchPluginTime(epochMs: Long): String {
    return watchPluginTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}

private fun formatWatchPluginShortTime(epochMs: Long): String {
    return watchPluginShortTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
