package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh

private val SuppressWindowOptions = SyncConfig.SUPPRESS_WINDOW_CHOICES.map { ms ->
    val label = if (ms <= 0L) {
        "不过滤"
    } else {
        "${ms / 1000} 秒"
    }
    ChoiceOption(ms, label)
}

/** Phone -> Watch reverse DND rules, echo suppression window, and single plugin restart helper. */
@Composable
fun PhoneToWatchCard(
    config: SyncConfig,
    canRunRoot: Boolean,
    rootGranted: Boolean,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors

    Column(modifier = modifier) {
        SectionHeader(
            title = "手机到手表",
            badgeText = if (config.phoneDndToWatch) {
                "反向同步 · 已开"
            } else {
                "已关闭"
            },
            badgeContentColor = if (config.phoneDndToWatch) {
                colors.onTealContainer
            } else {
                colors.inkTertiary
            },
            badgeContainerColor = if (config.phoneDndToWatch) {
                colors.tealContainer
            } else {
                colors.well
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "手机勿扰同步到手表",
                summary = "手机开关勿扰时，手表自动跟随（并启用手表端「同步勿扰」）",
                checked = config.phoneDndToWatch,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_PHONE_DND_TO_WATCH,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(phoneDndToWatch = checked) })
                },
            )
            CardDivider()
            ChoiceChipsRow(
                title = "回写回声过滤时长",
                summary = if (config.suppressWindowMs <= 0L) {
                    "不忽略回写，可能把本模块引起的手机勿扰变化再次推回手表"
                } else {
                    "本模块切换手机勿扰后，在该窗口期内忽略反向推回，防止回声循环"
                },
                options = SuppressWindowOptions,
                selected = config.suppressWindowMs,
                enabled = config.phoneDndToWatch,
                accentColor = colors.primary,
                onSelect = { ms ->
                    onAction(AppUiAction.UpdateConfig { it.copy(suppressWindowMs = ms) })
                },
            )
            InlineCallout(
                text = if (rootGranted) {
                    "反向同步首次开启需重启手表插件以注册监听"
                } else {
                    "重启手表插件需要 Root 权限，或手动强行停止插件后打开 Galaxy Wearable"
                },
                tone = CalloutTone.WARNING,
                icon = MiuixIcons.Refresh,
                actionLabel = if (rootGranted) {
                    "重启插件"
                } else {
                    null
                },
                actionEnabled = canRunRoot,
                onAction = { onAction(AppUiAction.RestartPlugin) },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            )
        }
    }
}
