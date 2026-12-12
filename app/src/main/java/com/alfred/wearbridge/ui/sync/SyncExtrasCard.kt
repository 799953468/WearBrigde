package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** Notification recording preferences and quick fallback-path sleep simulation strip. */
@Composable
fun SyncExtrasCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(modifier = modifier) {
        SectionHeader(title = "通知与事件记录")
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            SwitchPreference(
                title = "记录同步事件",
                summary = "在概览页时间线与趋势图中追踪每次同步",
                checked = config.reportEvents,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(reportEvents = checked) })
                },
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 0.5.dp,
                color = colors.divider,
            )
            SwitchPreference(
                title = "同步时弹出提示",
                summary = "后台自动切换勿扰时在手机屏幕弹出 Toast",
                checked = config.syncToast,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(syncToast = checked) })
                },
            )
        }

        Spacer(Modifier.height(14.dp))

        SectionHeader(
            title = "快捷联调测试",
            subtitle = "走本应用备用链路验证手机勿扰切换，不会影响手表状态",
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "模拟进入睡眠",
                    onClick = { onAction(AppUiAction.SimulateWatchSleep(true)) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "模拟退出睡眠",
                    onClick = { onAction(AppUiAction.SimulateWatchSleep(false)) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (!config.syncEnabled) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "当前总开关已暂停，模拟睡眠事件将被忽略。",
                    style = type.caption,
                    color = colors.warning,
                )
            }
        }
    }
}
