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
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info

/**
 * Alarm Sync card: bridges Xiaomi DeskClock (`com.android.deskclock`) with Samsung Galaxy Watch's
 * native Alarm app (alarm list sync, ringing alerts, watch dismiss/snooze, and watch edits).
 *
 * Consolidates manual full-sync and plugin restart into a single clean action row with zero duplicate CTAs.
 */
@Composable
fun AlarmSyncCard(
    config: SyncConfig,
    canRunRoot: Boolean,
    rootGranted: Boolean,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
    showScopeCallout: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val activeCount = listOf(
        config.alarmSync,
        config.alarmSync && config.alarmAlertSync,
        config.alarmSync && config.alarmWatchControl,
    ).count { it }

    Column(modifier = modifier) {
        SectionHeader(
            title = "闹钟双向同步（小米时钟）",
            badgeText = "$activeCount/3 已开",
            badgeContentColor = if (config.alarmSync) {
                colors.onSuccessContainer
            } else {
                colors.inkTertiary
            },
            badgeContainerColor = if (config.alarmSync) {
                colors.successContainer
            } else {
                colors.well
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "手机闹钟同步到手表",
                summary = "将小米时钟闹钟列表实时同步到手表「闹钟」",
                checked = config.alarmSync,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_ALARM_SYNC,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmSync = checked) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "同步响铃提醒与控制",
                summary = "手机闹钟响铃时手表同步震动，支持抬腕关闭或贪睡",
                checked = config.alarmAlertSync,
                enabled = config.alarmSync,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_ALARM_ALERT_SYNC,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmAlertSync = checked) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "允许手表管理手机闹钟",
                summary = "手表开关、修改或删除闹钟时自动写回手机时钟",
                checked = config.alarmWatchControl,
                enabled = config.alarmSync,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_ALARM_WATCH_CONTROL,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmWatchControl = checked) })
                },
            )
            CardDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "立即全量同步闹钟",
                    onClick = { onAction(AppUiAction.SyncAlarmsNow) },
                    enabled = config.alarmSync,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1.35f),
                )
                if (rootGranted) {
                    TextButton(
                        text = "重启插件",
                        onClick = { onAction(AppUiAction.RestartPlugin) },
                        enabled = canRunRoot,
                        modifier = Modifier.weight(0.85f),
                    )
                }
            }
        }
        if (showScopeCallout) {
            Spacer(Modifier.height(10.dp))
            InlineCallout(
                text = "需在 LSPosed 作用域勾选小米时钟 (${PackageNames.DESKCLOCK}) 与手表插件，首次开启后重启时钟与插件即可生效。",
                tone = CalloutTone.INFO,
                icon = MiuixIcons.Info,
            )
        }
    }
}
