package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

private val SuppressWindowOptions = SyncConfig.SUPPRESS_WINDOW_CHOICES.map { ms ->
    val label = if (ms <= 0L) {
        "不过滤"
    } else {
        "${ms / 1000} 秒"
    }
    ChoiceOption(ms, label)
}

/** Phone -> Watch reverse DND rules, echo suppression window, and clean plugin restart row. */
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
        SectionHeader(title = "手机到手表")
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "手机勿扰同步到手表",
                summary = if (rootGranted) {
                    "手机切换勿扰时反向同步至手表"
                } else {
                    "首次开启后请手动强行停止并重开手表插件"
                },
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
                title = "回声过滤窗口",
                summary = null,
                options = SuppressWindowOptions,
                selected = config.suppressWindowMs,
                enabled = config.phoneDndToWatch,
                accentColor = colors.primary,
                onSelect = { ms ->
                    onAction(AppUiAction.UpdateConfig { it.copy(suppressWindowMs = ms) })
                },
            )
            if (rootGranted) {
                CardDivider()
                BridgeActionRow(
                    title = "重启手表插件",
                    summary = "首次开启反向同步后重启插件生效",
                    summaryMaxLines = 1,
                    enabled = canRunRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
            }
        }
    }
}
