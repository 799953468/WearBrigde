package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.live.LiveBridgeCapability
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val liveSyncTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * Watch companion ecosystem tools card rendered inside Extensions Seg 0 ("生态解锁"):
 * 1. Watch Voice Recorder enhancement (Wi-Fi Direct high-speed transfer + Mi Sound Recorder import)
 * 2. Watch Camera Controller for Xiaomi Camera (experimental remote shutter / zoom / thumbnail)
 * 3. HyperOS Focus / Live Updates <-> Watch Now Bar bridge with live status & permission CTA
 */
@Composable
fun CompanionToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val live = state.liveUpdates
    val sreminder = state.sreminderBridge
    val listenerGranted = state.notificationListenerEnabled

    val recorderEnabled = config.voiceRecorderEnhanceEnabled || config.voiceRecorderMiImport
    val activeToolCount = listOf(
        recorderEnabled,
        config.cameraControllerEnabled,
        config.liveUpdatesBridgeEnabled,
        config.sreminderBridgeEnabled,
    ).count { it }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(
            title = "手表生态工具",
            subtitle = "录音高速导入、遥控小米相机、澎湃 OS 实况通知与生活助手桥接",
            badgeText = "$activeToolCount/4 已启用",
            badgeContentColor = if (activeToolCount > 0) colors.unlockAccent else colors.inkTertiary,
            badgeContainerColor = if (activeToolCount > 0) colors.unlockAccentContainer else colors.well,
        )

        // 1. Watch Voice Recorder Enhancement
        SurfaceCard {
            SwitchPreference(
                title = "手表录音增强（Wi-Fi Direct 提速）",
                summary = "解锁手表录音机 Wi-Fi Direct 高速传输，并去除 VoiceNote 强制更新弹窗",
                checked = config.voiceRecorderEnhanceEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderEnhance(enabled))
                },
            )
            CardDivider()
            SwitchPreference(
                title = "自动导入小米录音机",
                summary = "收到手表录音文件后自动导入小米录音机目录（蓝牙传输同样生效）",
                checked = config.voiceRecorderMiImport,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderMiImport(enabled))
                },
            )
        }

        // 2. Watch Camera Controller (Experimental)
        SurfaceCard {
            SwitchPreference(
                title = "手表遥控小米相机（实验）",
                summary = "解锁手表相机控制器 App，支持远程快门、定时拍摄、录像、变焦与实时缩略图回传",
                checked = config.cameraControllerEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleCameraController(enabled))
                },
            )
        }

        // 3. HyperOS Live Updates <-> Watch Now Bar
        SurfaceCard {
            SwitchPreference(
                title = "HyperOS 实况通知 ↔ 手表 Now Bar",
                summary = "监听小米澎湃 OS 焦点通知与实况卡片（打车/外卖/导航/航旅/计时），同步到手表 Now Bar",
                checked = config.liveUpdatesBridgeEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleLiveUpdatesBridge(enabled))
                },
            )
            CardDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val bridgeActive = config.liveUpdatesBridgeEnabled && listenerGranted
                val statusLabel = when {
                    !config.liveUpdatesBridgeEnabled -> "已关闭"
                    !listenerGranted -> "未授予通知使用权"
                    live.activeCount > 0 -> "已桥接 ${live.activeCount} 条实况"
                    live.capability == LiveBridgeCapability.NOWBAR_AND_NOTIFICATION_BRIDGE -> "Now Bar 已就绪"
                    live.capability == LiveBridgeCapability.NOTIFICATION_BRIDGE_ONLY -> "实时通知已就绪"
                    live.capability == LiveBridgeCapability.PLUGIN_DISCONNECTED -> "手表未连接"
                    live.listenerConnected -> "监听已连接 · 待触发"
                    else -> "监听服务就绪"
                }
                val statusFg = when {
                    !config.liveUpdatesBridgeEnabled -> colors.inkTertiary
                    !listenerGranted -> colors.warning
                    live.activeCount > 0 -> colors.bridgeActive
                    live.capability == LiveBridgeCapability.PLUGIN_DISCONNECTED -> colors.warning
                    else -> colors.unlockAccent
                }
                val statusBg = when {
                    !config.liveUpdatesBridgeEnabled -> colors.well
                    !listenerGranted -> colors.warningContainer
                    live.activeCount > 0 -> colors.bridgeActiveContainer
                    live.capability == LiveBridgeCapability.PLUGIN_DISCONNECTED -> colors.warningContainer
                    else -> colors.unlockAccentContainer
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "实况桥接状态",
                        modifier = Modifier.weight(1f),
                        style = type.label,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    StatusPill(
                        text = statusLabel,
                        contentColor = statusFg,
                        containerColor = statusBg,
                        dotColor = if (bridgeActive) statusFg else null,
                    )
                }

                if (!listenerGranted) {
                    InlineCallout(
                        text = "需要授予「通知使用权」才能读取澎湃 OS 实况通知并桥接到手表。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionChip(
                            text = "通知使用权",
                            icon = MiuixIcons.Settings,
                            prominent = true,
                            accentColor = colors.warning,
                            onClick = { onAction(AppUiAction.OpenNotificationListenerSettings) },
                        )
                    }
                } else {
                    val lastTitle = live.lastBridgedTitle?.takeIf { it.isNotBlank() }
                    if (lastTitle != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(WearBridgeTokens.TileShape)
                                .background(colors.well)
                                .border(
                                    WearBridgeTokens.HairlineBorder,
                                    colors.cardBorder,
                                    WearBridgeTokens.TileShape,
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .background(
                                            if (live.activeCount > 0) colors.bridgeActive else colors.unlockAccent,
                                            CircleShape,
                                        ),
                                )
                                Text(
                                    text = "最近同步：$lastTitle",
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.label,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                live.lastBridgedCategory?.let { cat ->
                                    MicroBadge(
                                        text = cat.label,
                                        contentColor = colors.unlockAccent,
                                        containerColor = colors.unlockAccentContainer,
                                    )
                                }
                            }
                            val detailParts = buildList {
                                live.lastBridgedText?.takeIf { it.isNotBlank() }?.let(::add)
                                if (live.lastBridgedAtMs > 0L) {
                                    add(formatLiveSyncTime(live.lastBridgedAtMs))
                                }
                            }
                            if (detailParts.isNotEmpty()) {
                                Text(
                                    text = detailParts.joinToString(" · "),
                                    style = type.caption,
                                    color = colors.inkSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Text(
                            text = if (config.liveUpdatesBridgeEnabled) {
                                "通知使用权已就绪；收到打车、外卖、导航或计时等澎湃 OS 实况通知时将自动桥接。"
                            } else {
                                "开启开关后将自动桥接澎湃 OS 实况通知到手表 Now Bar。"
                            },
                            style = type.caption,
                            color = colors.inkTertiary,
                        )
                    }
                }
            }
        }

        // 4. Samsung Assistant CN (`com.samsung.android.app.sreminder`) <-> HyperOS Express & Trip Bridge
        SurfaceCard {
            SwitchPreference(
                title = "三星生活助手 ↔ HyperOS 快递与行程",
                summary = "解锁三星生活助手国行/GMS 限制，自动捕获澎湃 OS 快递取件码、高铁、航班与打车通知并注入手表原生生活助手",
                checked = config.sreminderBridgeEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleSReminderBridge(enabled))
                },
            )
            CardDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val srStatusLabel = when {
                    !config.sreminderBridgeEnabled -> "已关闭"
                    !sreminder.sreminderInstalled -> "未安装生活助手"
                    !listenerGranted -> "未授予通知使用权"
                    sreminder.watchConnected -> "手表已连接 · ${sreminder.totalActiveCount} 条"
                    sreminder.hookConnected -> "Hook 已就绪 · 待手表连接"
                    else -> "待激活 Hook"
                }
                val srFg = when {
                    !config.sreminderBridgeEnabled -> colors.inkTertiary
                    !sreminder.sreminderInstalled || !listenerGranted -> colors.warning
                    sreminder.watchConnected -> colors.bridgeActive
                    else -> colors.unlockAccent
                }
                val srBg = when {
                    !config.sreminderBridgeEnabled -> colors.well
                    !sreminder.sreminderInstalled || !listenerGranted -> colors.warningContainer
                    sreminder.watchConnected -> colors.bridgeActiveContainer
                    else -> colors.unlockAccentContainer
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "生活助手桥接状态",
                        modifier = Modifier.weight(1f),
                        style = type.label,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    StatusPill(
                        text = srStatusLabel,
                        contentColor = srFg,
                        containerColor = srBg,
                        dotColor = if (config.sreminderBridgeEnabled && sreminder.sreminderInstalled) srFg else null,
                    )
                }

                if (!sreminder.sreminderInstalled) {
                    InlineCallout(
                        text = "请先在手机安装官方版三星生活助手（com.samsung.android.app.sreminder），并在 LSPosed 勾选其作用域；同时确保手表端生活助手已启用。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                } else {
                    val countSummary = "快递 ${sreminder.expressCount} · 高铁 ${sreminder.trainCount} · 航班 ${sreminder.flightCount} · 打车 ${sreminder.taxiCount}"
                    val detailLine = listOfNotNull(
                        sreminder.watchNodeName?.takeIf { it.isNotBlank() }?.let { "手表：$it" },
                        sreminder.statusDetail?.takeIf { it.isNotBlank() },
                        sreminder.lastSummary?.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")

                    Text(
                        text = if (detailLine.isNotBlank()) "$countSummary\n$detailLine" else countSummary,
                        style = type.caption,
                        color = colors.inkSecondary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!listenerGranted) {
                            ActionChip(
                                text = "通知使用权",
                                icon = MiuixIcons.Settings,
                                prominent = true,
                                accentColor = colors.warning,
                                onClick = { onAction(AppUiAction.OpenNotificationListenerSettings) },
                            )
                        }
                        ActionChip(
                            text = "立即同步",
                            accentColor = colors.unlockAccent,
                            onClick = { onAction(AppUiAction.SyncSReminderNow) },
                        )
                        ActionChip(
                            text = "推送测试卡",
                            accentColor = colors.primary,
                            onClick = { onAction(AppUiAction.SendSReminderTestCards) },
                        )
                        if (sreminder.totalActiveCount > 0) {
                            ActionChip(
                                text = "清空卡片",
                                accentColor = colors.inkSecondary,
                                onClick = { onAction(AppUiAction.ClearSReminderCards) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatLiveSyncTime(epochMs: Long): String =
    liveSyncTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
