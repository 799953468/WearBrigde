package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.InstrumentSwitch
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SegmentedTabBar
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info

/**
 * Legacy secondary module enum retained for navigation state compatibility with [WearBridgeAppRoot].
 */
enum class LinkModule(val title: String) {
    DND_SLEEP("勿扰与睡眠同步"),
    MODES_AUTO_MUTE("影院与戴表静音"),
    ALARM_SYNC("闹钟双向同步"),
    CLOCK_CALENDAR("倒计时、世界时钟与日历"),
}

/**
 * Device Linkage ("设备联动") segmented settings screen:
 * - Segment 0 (`勿扰与模式`): clean master toggle, Watch -> Phone, Phone -> Watch, Theater & Wearing auto-mute.
 * - Segment 1 (`时钟与日历` on adapted clock hosts / `日历增强` on other Android ROMs):
 *   Xiaomi DeskClock alarm/timer/world-clock sync (hidden when unavailable) + universal Calendar enhancement.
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
    @Suppress("UNUSED_PARAMETER") activeModule: LinkModule? = null,
    @Suppress("UNUSED_PARAMETER") onOpenModule: (LinkModule) -> Unit = {},
) {
    val config = state.config
    val hasAdaptedClock = state.hasAdaptedClock
    val segmentTitles = listOf("勿扰与模式", if (hasAdaptedClock) "时钟与日历" else "日历增强")
    val resolvedSegment = when {
        activeModule == LinkModule.ALARM_SYNC || activeModule == LinkModule.CLOCK_CALENDAR -> 1
        activeModule == LinkModule.DND_SLEEP || activeModule == LinkModule.MODES_AUTO_MUTE -> 0
        else -> selectedSegment.coerceIn(0, segmentTitles.lastIndex)
    }

    val deskClockCompat = if (hasAdaptedClock) {
        state.hookCompat.packageSummary(PackageNames.DESKCLOCK)
    } else {
        null
    }
    val deskClockMissingScope = hasAdaptedClock &&
        deskClockCompat != null &&
        deskClockCompat.installed &&
        deskClockCompat.inLspScope == false

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        item(key = "sync_segment_bar") {
            SegmentedTabBar(
                tabs = segmentTitles,
                selectedIndex = resolvedSegment,
                onSelect = onSelectSegment,
            )
        }

        if (state.isChecked && !state.isModuleActive) {
            item(key = "inactive_warning") {
                InlineCallout(
                    text = "模块未激活，请在 LSPosed 启用并重启手机。",
                    tone = CalloutTone.DANGER,
                    icon = MiuixIcons.Info,
                    actionLabel = "去检查",
                    onAction = onOpenSetup,
                )
            }
        }

        if (resolvedSegment == 0) {
            item(key = "dnd_master_header") {
                DndMasterHeaderCard(
                    config = config,
                    onAction = onAction,
                )
            }

            item(key = "watch_to_phone") {
                WatchToPhoneCard(
                    config = config,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                )
            }

            item(key = "phone_to_watch") {
                PhoneToWatchCard(
                    config = config,
                    canRunRoot = state.canRunRoot,
                    rootGranted = state.isRootGranted,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                )
            }

            item(key = "modes_auto_mute") {
                ModesAutoMuteCard(
                    config = config,
                    telemetry = state.watchTelemetry,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                )
            }

            item(key = "sync_extras") {
                SyncExtrasCard(
                    config = config,
                    onAction = onAction,
                )
            }
        } else {
            if (deskClockMissingScope) {
                item(key = "clock_scope_callout") {
                    InlineCallout(
                        text = "小米时钟尚未加入 LSPosed 作用域，勾选后重启即可生效。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                        actionLabel = if (state.isModuleActive) "请求作用域" else null,
                        onAction = { onAction(AppUiAction.RequestLspScope(PackageNames.DESKCLOCK)) },
                    )
                }
            }

            if (hasAdaptedClock) {
                item(key = "alarm_sync_card") {
                    AlarmSyncCard(
                        config = config,
                        canRunRoot = state.canRunRoot,
                        rootGranted = state.isRootGranted,
                        hookCompat = state.hookCompat,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                }
            }

            item(key = "clock_calendar_card") {
                ClockCalendarCard(
                    config = config,
                    showClockSync = hasAdaptedClock,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                )
            }
        }
    }
}

@Composable
private fun DndMasterHeaderCard(
    config: SyncConfig,
    onAction: (AppUiAction) -> Unit,
) {
    val colors = WearBridgeTheme.colors

    PillarHeaderCard(
        title = "勿扰与睡眠同步",
        subtitle = if (config.syncEnabled) {
            "总开关已开启，按下方规则自动同步"
        } else {
            "已暂停所有双向勿扰与睡眠联动"
        },
        icon = WearBridgeIcons.MoonSleep,
        accentColor = if (config.syncEnabled) colors.primary else colors.inkTertiary,
        accentContainer = if (config.syncEnabled) colors.primaryContainer else colors.well,
        trailing = {
            InstrumentSwitch(
                checked = config.syncEnabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateConfig { it.copy(syncEnabled = checked) })
                },
            )
        },
    )
}
