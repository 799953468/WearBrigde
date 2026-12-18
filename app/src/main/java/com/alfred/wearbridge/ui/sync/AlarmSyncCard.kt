package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * Alarm Sync card: bridges Xiaomi DeskClock (`com.android.deskclock`) with Samsung Galaxy Watch's
 * native Alarm app (alarm list sync, ringing alerts, watch dismiss/snooze, and watch edits).
 */
@Composable
fun AlarmSyncCard(
    config: SyncConfig,
    canRunRoot: Boolean,
    rootGranted: Boolean,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    showScopeCallout: Boolean = true,
) {
    val colors = WearBridgeTheme.colors
    val activeCount = listOf(
        config.alarmSync,
        config.alarmSync && config.alarmAlertSync,
        config.alarmSync && config.alarmWatchControl,
    ).count { it }

    Column(modifier = modifier) {
        SectionHeader(
            title = "闹钟双向同步",
            subtitle = PackageNames.DESKCLOCK,
            badgeText = "$activeCount/3",
            badgeContentColor = if (config.alarmSync) colors.phoneToWatch else colors.inkTertiary,
            badgeContainerColor = if (config.alarmSync) colors.phoneToWatchContainer else colors.well,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            SwitchPreference(
                title = "手机闹钟同步到手表",
                summary = "将小米时钟的闹钟列表实时同步到手表「闹钟」应用",
                checked = config.alarmSync,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmSync = checked) })
                },
            )
            CardDivider()
            SwitchPreference(
                title = "同步响铃提醒与控制",
                summary = "手机闹钟响铃时手表同步震动提醒，支持手表端关闭或贪睡",
                checked = config.alarmAlertSync,
                enabled = config.alarmSync,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmAlertSync = checked) })
                },
            )
            CardDivider()
            SwitchPreference(
                title = "允许手表管理手机闹钟",
                summary = "在手表上开关、修改时间或删除手机闹钟时同步写回手机时钟",
                checked = config.alarmWatchControl,
                enabled = config.alarmSync,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(alarmWatchControl = checked) })
                },
            )
            CardDivider()
            ArrowPreference(
                title = "立即全量同步闹钟到手表",
                summary = if (config.alarmSync) {
                    "立即读取小米时钟闹钟并推送到手表"
                } else {
                    "开启闹钟同步后可用"
                },
                enabled = config.alarmSync,
                onClick = { onAction(AppUiAction.SyncAlarmsNow) },
            )
        }
        if (showScopeCallout) {
            Spacer(Modifier.height(10.dp))
            InlineCallout(
                text = "请在 LSPosed 作用域勾选「时钟」(${PackageNames.DESKCLOCK}) 与手表插件，首次开启后重启时钟与插件即可生效。",
                tone = CalloutTone.INFO,
                icon = MiuixIcons.Info,
                actionLabel = if (rootGranted) "重启插件" else null,
                actionEnabled = canRunRoot,
                onAction = { onAction(AppUiAction.RestartPlugin) },
            )
        }
    }
}
