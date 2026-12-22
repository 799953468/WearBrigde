package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.core.config.DndLevel
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

private val DndLevelOptions = DndLevel.entries.map { level ->
    ChoiceOption(level, level.label)
}

private val OffDelayOptions = SyncConfig.OFF_DELAY_CHOICES.map { ms ->
    val label = when {
        ms == 0L -> "立即"
        ms % 1000L == 0L -> "${ms / 1000} 秒"
        else -> "${ms / 1000.0} 秒"
    }
    ChoiceOption(ms, label)
}

/** Watch -> Phone sync rules: triggers, DND level, off-delay debounce, and restore guard. */
@Composable
fun WatchToPhoneCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val active = config.anyWatchToPhone

    Column(modifier = modifier) {
        SectionHeader(
            title = "手表到手机",
            badgeText = if (active) {
                "主链路 · 已开"
            } else {
                "已关闭"
            },
            badgeContentColor = if (active) {
                colors.onSuccessContainer
            } else {
                colors.inkTertiary
            },
            badgeContainerColor = if (active) {
                colors.successContainer
            } else {
                colors.well
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "睡眠模式同步勿扰",
                summary = "手表进入睡眠模式时，手机自动开启勿扰",
                checked = config.sleepToDnd,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_SLEEP_TO_DND,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(sleepToDnd = checked) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "手表勿扰同步到手机",
                summary = "在手表上手动开关勿扰时，手机跟随切换",
                checked = config.watchDndToDnd,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_WATCH_DND_TO_DND,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(watchDndToDnd = checked) })
                },
            )
            CardDivider()
            ChoiceChipsRow(
                title = "手机勿扰级别",
                summary = "同步开启时手机进入的勿扰强度",
                options = DndLevelOptions,
                selected = config.dndLevel,
                enabled = active,
                accentColor = colors.primary,
                onSelect = { level ->
                    onAction(AppUiAction.UpdateConfig { it.copy(dndLevel = level) })
                },
            )
            CardDivider()
            ChoiceChipsRow(
                title = "退出防抖延迟",
                summary = "手表退出睡眠后稍作等待再关闭勿扰，避免状态抖动",
                options = OffDelayOptions,
                selected = config.offDelayMs,
                enabled = active,
                accentColor = colors.primary,
                onSelect = { ms ->
                    onAction(AppUiAction.UpdateConfig { it.copy(offDelayMs = ms) })
                },
            )
            CardDivider()
            BridgeSwitchRow(
                title = "只关闭本模块开启的勿扰",
                summary = if (config.onlyRestoreOwn) {
                    "睡眠前已手动开启、或睡眠中被修改过的勿扰保持不变"
                } else {
                    "手表醒来时总是关闭手机勿扰"
                },
                checked = config.onlyRestoreOwn,
                enabled = active,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(onlyRestoreOwn = checked) })
                },
            )
        }
    }
}
