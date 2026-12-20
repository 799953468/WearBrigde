package com.alfred.wearbridge.ui.sync

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.VolumeOff

private val SyncTabs = listOf("勿扰与睡眠", "时钟与日历")

/**
 * Device Linkage Studio ("联动") screen with Miuix [TabRowWithContour] separating
 * independent pillars:
 * - Segment 0: Bidirectional DND, Sleep, Theater Mode & Wearing Auto-Mute (Indigo)
 * - Segment 1: Xiaomi DeskClock ↔ Galaxy Watch Alarms, Timers, World Clock & Calendar (Amber)
 */
@Composable
fun SyncRulesScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
    selectedSegment: Int = 0,
    onSelectSegment: (Int) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val segment = selectedSegment.coerceIn(0, SyncTabs.lastIndex)

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        if (state.isChecked && !state.isModuleActive) {
            item(key = "inactive_warning") {
                InlineCallout(
                    text = "模块未激活：以下开关仍会保存，但在 LSPosed 启用并重启手机后才会生效。",
                    tone = CalloutTone.DANGER,
                    icon = MiuixIcons.Info,
                    actionLabel = "去检查",
                    onAction = onOpenSetup,
                )
            }
        }

        item(key = "sync_segment_bar") {
            TabRowWithContour(
                tabs = SyncTabs,
                selectedTabIndex = segment,
                onTabSelected = onSelectSegment,
                modifier = Modifier.fillMaxWidth(),
                colors = TabRowDefaults.tabRowColors(
                    backgroundColor = colors.well,
                    contentColor = colors.inkSecondary,
                    selectedBackgroundColor = colors.card,
                    selectedContentColor = colors.primary,
                ),
            )
        }

        item(key = "sync_segment_body") {
            AnimatedContent(
                targetState = segment,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "sync_segment",
            ) { currentSegment ->
                if (currentSegment == 0) {
                    DndSleepSegment(
                        state = state,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                } else {
                    ClockCalendarSegment(
                        state = state,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                }
            }
        }
    }
}

@Composable
private fun DndSleepSegment(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onInspectCompatPackage: (String) -> Unit,
) {
    val config = state.config

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        DndPillarHeader(config = config, onAction = onAction)
        WatchToPhoneCard(
            config = config,
            hookCompat = state.hookCompat,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
        PhoneToWatchCard(
            config = config,
            canRunRoot = state.canRunRoot,
            rootGranted = state.isRootGranted,
            hookCompat = state.hookCompat,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
        ModesAutoMuteCard(
            config = config,
            telemetry = state.watchTelemetry,
            hookCompat = state.hookCompat,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
        SyncExtrasCard(config = config, onAction = onAction)
    }
}

@Composable
private fun DndPillarHeader(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val w2pOn = config.syncEnabled && config.anyWatchToPhone
    val p2wOn = config.syncEnabled && config.phoneDndToWatch

    PillarHeaderCard(
        title = "双向勿扰与睡眠同步",
        subtitle = if (config.syncEnabled) {
            "手表睡眠、手动勿扰与手机勿扰按下方规则自动双向联动"
        } else {
            "勿扰双向联动已暂停，不影响闹钟同步、健康桥接与生态解锁"
        },
        icon = MiuixIcons.VolumeOff,
        accentColor = if (config.syncEnabled) colors.primary else colors.inkTertiary,
        accentContainer = if (config.syncEnabled) colors.primaryContainer else colors.well,
        borderActive = config.syncEnabled,
        trailing = {
            Switch(
                checked = config.syncEnabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(syncEnabled = checked) })
                },
            )
        },
        footer = {
            CardDivider(inset = 0.dp)
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MicroBadge(
                    text = if (config.syncEnabled) "总开关 · 运行中" else "总开关 · 已暂停",
                    contentColor = if (config.syncEnabled) colors.primary else colors.inkTertiary,
                    containerColor = if (config.syncEnabled) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = if (w2pOn) "手表 → 手机 · 开启" else "手表 → 手机 · 关闭",
                    contentColor = if (w2pOn) colors.primary else colors.inkTertiary,
                    containerColor = if (w2pOn) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = if (p2wOn) "手机 → 手表 · 开启" else "手机 → 手表 · 关闭",
                    contentColor = if (p2wOn) colors.primary else colors.inkTertiary,
                    containerColor = if (p2wOn) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = "级别 · ${config.dndLevel.label}",
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
                if (config.theaterModeSync) {
                    MicroBadge(
                        text = "影院联动 · 开",
                        contentColor = colors.primary,
                        containerColor = colors.primaryContainer,
                    )
                }
                if (config.wearingAutoMutePhone) {
                    MicroBadge(
                        text = "戴表静音 · 开",
                        contentColor = colors.primary,
                        containerColor = colors.primaryContainer,
                    )
                }
            }
        },
    )
}

@Composable
private fun ClockCalendarSegment(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onInspectCompatPackage: (String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val config = state.config
    val enabledCount = listOf(
        config.alarmSync,
        config.timerSyncEnabled,
        config.worldClockSyncEnabled,
        config.calendarEnhanceEnabled,
    ).count { it }
    val anyActive = enabledCount > 0

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PillarHeaderCard(
            title = "时钟与日历联动",
            subtitle = "小米时钟 ↔ 手表闹钟 / 倒计时 / 世界时钟 · 日历中国节假日增强",
            icon = MiuixIcons.Alarm,
            accentColor = if (anyActive) colors.primary else colors.inkTertiary,
            accentContainer = if (anyActive) colors.primaryContainer else colors.well,
            badgeText = if (anyActive) "$enabledCount/4 已启用" else "已关闭",
            badgeContentColor = if (anyActive) colors.primary else colors.inkTertiary,
            badgeContainerColor = if (anyActive) colors.primaryContainer else colors.well,
            badgeDotColor = if (anyActive) colors.primary else null,
            borderActive = anyActive,
            footer = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChip(
                        text = "立即同步闹钟",
                        icon = MiuixIcons.Refresh,
                        prominent = config.alarmSync,
                        enabled = config.alarmSync,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.SyncAlarmsNow) },
                    )
                    if (state.isRootGranted) {
                        ActionChip(
                            text = "重启手表插件",
                            icon = MiuixIcons.Refresh,
                            enabled = state.canRunRoot,
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.RestartPlugin) },
                        )
                    }
                }
            },
        )

        AlarmSyncCard(
            config = config,
            canRunRoot = state.canRunRoot,
            rootGranted = state.isRootGranted,
            hookCompat = state.hookCompat,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
            showScopeCallout = false,
        )

        ClockCalendarCard(
            config = config,
            hookCompat = state.hookCompat,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )

        InlineCallout(
            text = "请在 LSPosed 作用域勾选「时钟」(${PackageNames.DESKCLOCK}) 与对应手表插件，首次开启后重启时钟与插件即可生效。",
            tone = CalloutTone.INFO,
            icon = MiuixIcons.Info,
            actionLabel = if (state.isRootGranted) "重启插件" else null,
            actionEnabled = state.canRunRoot,
            onAction = { onAction(AppUiAction.RestartPlugin) },
        )
    }
}
