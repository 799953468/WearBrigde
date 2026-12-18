package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * Extended Clock & Calendar bridge card:
 * - Bidirectional Timer sync (Xiaomi DeskClock <-> Galaxy Watch Timer)
 * - World Clock city list sync
 * - Calendar enhancement (China holidays, incremental & cross-device reminder dismissal)
 */
@Composable
fun ClockCalendarCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val enabledCount = listOf(
        config.timerSyncEnabled,
        config.worldClockSyncEnabled,
        config.calendarEnhanceEnabled,
    ).count { it }

    Column(modifier = modifier) {
        SectionHeader(
            title = "倒计时、世界时钟与日历",
            subtitle = "扩展时钟双向同步与手表日历本土化增强",
            badgeText = "$enabledCount/3",
            badgeContentColor = if (enabledCount > 0) colors.phoneToWatch else colors.inkTertiary,
            badgeContainerColor = if (enabledCount > 0) colors.phoneToWatchContainer else colors.well,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            SwitchPreference(
                title = "倒计时双向同步",
                summary = "小米时钟启动倒计时即同步实时倒计时卡片到手表（支持手表暂停/继续/取消），到点时自动切换手表原生全屏响铃与关闭/重计",
                checked = config.timerSyncEnabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleTimerSync(checked))
                },
            )
            CardDivider()
            SwitchPreference(
                title = "世界时钟同步",
                summary = "将小米时钟中的世界时钟城市列表自动同步到手表「世界时钟」",
                checked = config.worldClockSyncEnabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleWorldClockSync(checked))
                },
            )
            CardDivider()
            SwitchPreference(
                title = "日历增强（中国节假日 & 提醒消除）",
                summary = "解锁手表日历中国节假日显示、增量同步与跨端提醒消除",
                checked = config.calendarEnhanceEnabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleCalendarEnhance(checked))
                },
            )
        }
    }
}
