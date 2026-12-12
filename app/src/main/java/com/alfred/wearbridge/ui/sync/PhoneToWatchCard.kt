package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val SuppressWindowOptions = SyncConfig.SUPPRESS_WINDOW_CHOICES.map { ms ->
    ChoiceOption(ms, if (ms <= 0L) "不过滤" else "${ms / 1000} 秒")
}

/** Phone → Watch reverse DND rules, echo suppression window, and plugin restart helper. */
@Composable
fun PhoneToWatchCard(
    config: SyncConfig,
    canRunRoot: Boolean,
    rootGranted: Boolean,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors

    Column(modifier = modifier) {
        SectionHeader(
            title = "手机 → 手表",
            badgeText = if (config.phoneDndToWatch) "已启用" else "已关闭",
            badgeContentColor = if (config.phoneDndToWatch) colors.phoneToWatch else colors.inkTertiary,
            badgeContainerColor = if (config.phoneDndToWatch) colors.phoneToWatchContainer else colors.well,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            SwitchPreference(
                title = "手机勿扰同步到手表",
                summary = "手机开关勿扰时，手表自动跟随（并启用手表端「同步勿扰」）",
                checked = config.phoneDndToWatch,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(phoneDndToWatch = checked) })
                },
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                thickness = 0.5.dp,
                color = colors.divider,
            )
            ChoiceChipsRow(
                title = "回写回声过滤时长",
                summary = if (config.suppressWindowMs <= 0L) {
                    "不忽略回写，可能把本模块引起的手机勿扰变化再次推回手表"
                } else {
                    "本模块切换手机勿扰后，在该窗口期内忽略反向推回，避免回声循环"
                },
                options = SuppressWindowOptions,
                selected = config.suppressWindowMs,
                enabled = config.phoneDndToWatch,
                accentColor = colors.phoneToWatch,
                onSelect = { ms ->
                    onAction(AppUiAction.UpdateConfig { it.copy(suppressWindowMs = ms) })
                },
            )
            InlineCallout(
                text = if (rootGranted) {
                    "反向同步从关到开需重启手表插件以注册监听"
                } else {
                    "重启手表插件需要 Root 权限，或手动强行停止插件后打开 Galaxy Wearable"
                },
                tone = CalloutTone.WARNING,
                icon = MiuixIcons.Refresh,
                actionLabel = if (rootGranted) "重启插件" else null,
                actionEnabled = canRunRoot,
                onAction = { onAction(AppUiAction.RestartPlugin) },
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }
    }
}
