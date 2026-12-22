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
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Extended Clock & Calendar bridge card:
 * - Bidirectional Timer sync (Xiaomi DeskClock <-> Galaxy Watch Timer & Now Bar)
 * - World Clock city list sync
 * - Calendar enhancement (China holidays, incremental sync & cross-device reminder dismissal)
 */
@Composable
fun ClockCalendarCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val enabledCount = listOf(
        config.timerSyncEnabled,
        config.worldClockSyncEnabled,
        config.calendarEnhanceEnabled,
    ).count { it }

    Column(modifier = modifier) {
        SectionHeader(
            title = "扩展时钟与日历增强",
            badgeText = "$enabledCount/3 已开",
            badgeContentColor = if (enabledCount > 0) {
                colors.onSuccessContainer
            } else {
                colors.inkTertiary
            },
            badgeContainerColor = if (enabledCount > 0) {
                colors.successContainer
            } else {
                colors.well
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "倒计时双向同步（Now Bar）",
                summary = "同步实时卡片与全屏响铃",
                checked = config.timerSyncEnabled,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_TIMER_SYNC_ENABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleTimerSync(checked))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "世界时钟同步",
                summary = "",
                checked = config.worldClockSyncEnabled,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleWorldClockSync(checked))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "日历增强",
                summary = "中国节假日 · 跨端提醒消除",
                checked = config.calendarEnhanceEnabled,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleCalendarEnhance(checked))
                },
            )
        }
    }
}
