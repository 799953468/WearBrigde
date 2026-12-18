package com.alfred.wearbridge.ui.system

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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val wifiSyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * Root-backed Wi-Fi password sync card rendered in System Segment 0 ("系统环境").
 * Reads saved personal networks from `WifiConfigStore.xml` via Root without persisting credentials.
 */
@Composable
fun WifiSyncCard(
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

    val badgeText = when {
        wifi.isSyncing -> "同步中"
        wifi.lastSuccess == true && wifi.lastSyncedCount > 0 -> "已同步 ${wifi.lastSyncedCount} 个"
        wifi.lastSuccess == true -> "已同步"
        wifi.lastSuccess == false -> "同步失败"
        else -> null
    }
    val badgeFg = when {
        wifi.isSyncing -> colors.primary
        wifi.lastSuccess == true -> colors.bridgeActive
        wifi.lastSuccess == false -> colors.danger
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        wifi.isSyncing -> colors.primaryContainer
        wifi.lastSuccess == true -> colors.bridgeActiveContainer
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
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            SwitchPreference(
                title = "启用 Wi-Fi 密码同步",
                summary = "自动跳过企业网与临时热点，密码明文不落盘、不写入日志",
                checked = config.wifiConfigSyncEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleWifiConfigSync(enabled))
                },
            )
            CardDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!rootOk) {
                    InlineCallout(
                        text = "读取系统 WifiConfigStore.xml 需要 Root 权限，请先在权限向导中授予 Root 后再执行同步。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                } else {
                    val resultText = wifi.lastResultText?.takeIf { it.isNotBlank() }
                    if (resultText != null) {
                        val statusTint = when (wifi.lastSuccess) {
                            true -> colors.bridgeActive
                            false -> colors.danger
                            null -> colors.inkSecondary
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .background(statusTint, CircleShape),
                            )
                            if (wifi.lastSyncedAt > 0L) {
                                Text(
                                    text = formatWifiSyncTime(wifi.lastSyncedAt),
                                    style = type.monoMeta,
                                    color = statusTint,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                text = resultText,
                                modifier = Modifier.weight(1f),
                                style = type.caption,
                                color = statusTint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            text = if (config.wifiConfigSyncEnabled) {
                                "尚未同步；点击下方按钮即可立即把手机已保存的个人 Wi-Fi 推送至手表。"
                            } else {
                                "请先开启上方开关以允许向手表推送 Wi-Fi 配置。"
                            },
                            style = type.caption,
                            color = colors.inkTertiary,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionChip(
                        text = if (wifi.isSyncing) "正在同步…" else "立即同步 Wi-Fi 到手表",
                        icon = MiuixIcons.Refresh,
                        prominent = rootOk && config.wifiConfigSyncEnabled,
                        enabled = canRoot && config.wifiConfigSyncEnabled && !wifi.isSyncing,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.TriggerWifiSync) },
                    )
                    if (wifi.isSyncing) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

private fun formatWifiSyncTime(epochMs: Long): String =
    wifiSyncTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
