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
    showClockSync: Boolean = true,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
) {
    Column(modifier = modifier) {
        SectionHeader(title = if (showClockSync) "倒计时、世界时钟与日历" else "日历日程增强")
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            if (showClockSync) {
                CompatAwareSwitchPreference(
                    title = "倒计时双向同步",
                    summary = "联动手表倒计时并推送 Now Bar 实时读秒卡片",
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
                    summary = "同步小米时钟城市列表至手表世界时钟",
                    checked = config.worldClockSyncEnabled,
                    hookCompat = hookCompat,
                    configSwitchKey = SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.ToggleWorldClockSync(checked))
                    },
                )
                CardDivider()
            }
            CompatAwareSwitchPreference(
                title = "日历日程增强",
                summary = "解锁中国节假日显示并支持手表端消除提醒",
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
