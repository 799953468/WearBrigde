package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.IconBadge
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.InstrumentSwitch
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val wifiSyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * Inlined Root Wi-Fi password sync block rendered directly inside the
 * "手表连接与系统集成" card on System Home, eliminating the old sparse subpage.
 * Reads saved personal networks from `WifiConfigStore.xml` via Root without persisting credentials.
 */
@Composable
fun WifiSyncInlineBlock(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val wifi = state.wifiSync
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot

    val iconTint = when {
        wifi.lastSuccess == false -> colors.danger
        !rootOk -> colors.warning
        config.wifiConfigSyncEnabled -> colors.primary
        else -> colors.inkTertiary
    }
    val iconContainer = when {
        wifi.lastSuccess == false -> colors.dangerContainer
        !rootOk -> colors.warningContainer
        config.wifiConfigSyncEnabled -> colors.primaryContainer
        else -> colors.well
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WearBridgeTokens.RowMinHeight)
                .clickable(
                    role = Role.Switch,
                    onClick = {
                        onAction(AppUiAction.ToggleWifiConfigSync(!config.wifiConfigSyncEnabled))
                    },
                )
                .padding(
                    horizontal = WearBridgeTokens.RowHorizontalPadding,
                    vertical = WearBridgeTokens.RowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconBadge(
                icon = WearBridgeIcons.WifiSync,
                contentColor = iconTint,
                containerColor = iconContainer,
                size = 38.dp,
                iconSize = 19.dp,
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Root Wi-Fi 密码同步",
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.rowTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    MicroBadge(
                        text = "不落盘",
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "自动跳过企业网与临时热点，密码明文不落盘、不写日志",
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            InstrumentSwitch(
                checked = config.wifiConfigSyncEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWifiConfigSync(enabled))
                },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!rootOk) {
                InlineCallout(
                    text = "读取系统 WifiConfigStore.xml 需要 Root 权限，请先在权限向导中授予 Root。",
                    tone = CalloutTone.WARNING,
                    icon = MiuixIcons.Info,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val resultText = wifi.lastResultText?.takeIf { it.isNotBlank() }
                    if (wifi.isSyncing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            InfiniteProgressIndicator(modifier = Modifier.size(14.dp))
                            Text(
                                text = "正在读取并推送个人 Wi-Fi 配置…",
                                style = type.caption,
                                color = colors.primary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else if (rootOk && (resultText != null || wifi.lastSuccess != null)) {
                        val statusTint = when (wifi.lastSuccess) {
                            true -> colors.success
                            false -> colors.danger
                            null -> colors.inkSecondary
                        }
                        val displaySummary = when {
                            resultText != null -> resultText
                            wifi.lastSuccess == true && wifi.lastSyncedCount > 0 ->
                                "已同步 ${wifi.lastSyncedCount} 组 Wi-Fi"
                            wifi.lastSuccess == true -> "已完成 Wi-Fi 同步"
                            else -> "最近同步失败，点按重试"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(statusTint, CircleShape),
                            )
                            val timePrefix = if (wifi.lastSyncedAt > 0L) {
                                "${formatWifiSyncTime(wifi.lastSyncedAt)} · "
                            } else {
                                ""
                            }
                            Text(
                                text = "$timePrefix$displaySummary",
                                style = type.caption,
                                color = statusTint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = if (!rootOk) {
                                "授予 Root 后可一键推送个人 Wi-Fi"
                            } else if (config.wifiConfigSyncEnabled) {
                                "尚未同步，点按右侧按钮立即推送"
                            } else {
                                "开启上方开关后即可推送个人 Wi-Fi"
                            },
                            style = type.caption,
                            color = colors.inkTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ActionChip(
                    text = if (wifi.isSyncing) "同步中…" else "立即同步",
                    icon = MiuixIcons.Refresh,
                    prominent = rootOk && config.wifiConfigSyncEnabled && !wifi.isSyncing,
                    enabled = canRoot && config.wifiConfigSyncEnabled && !wifi.isSyncing,
                    accentColor = colors.primary,
                    onClick = { onAction(AppUiAction.TriggerWifiSync) },
                )
            }
        }
    }
}

/**
 * Standalone Root Wi-Fi password sync card preserved for compatibility with direct route access.
 */
@Composable
fun WifiSyncCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val wifi = state.wifiSync

    val badgeText = when {
        wifi.isSyncing -> "同步中"
        wifi.lastSuccess == true && wifi.lastSyncedCount > 0 -> "已同步 ${wifi.lastSyncedCount} 组"
        wifi.lastSuccess == true -> "已同步"
        wifi.lastSuccess == false -> "同步失败"
        else -> null
    }
    val badgeFg = when {
        wifi.isSyncing -> colors.onPrimaryContainer
        wifi.lastSuccess == true -> colors.onSuccessContainer
        wifi.lastSuccess == false -> colors.onDangerContainer
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        wifi.isSyncing -> colors.primaryContainer
        wifi.lastSuccess == true -> colors.successContainer
        wifi.lastSuccess == false -> colors.dangerContainer
        else -> colors.well
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "Root Wi-Fi 密码一键同步",
            subtitle = "读取本机已保存的个人 Wi-Fi 配置并推送到 Galaxy Watch",
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            WifiSyncInlineBlock(
                state = state,
                onAction = onAction,
            )
        }
    }
}

private fun formatWifiSyncTime(epochMs: Long): String {
    return wifiSyncTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
