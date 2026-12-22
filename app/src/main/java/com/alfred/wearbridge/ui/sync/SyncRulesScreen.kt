package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.InstrumentSwitch
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SegmentedTabBar
import com.alfred.wearbridge.ui.components.StatusPill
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

private val SyncSegmentTitles = listOf("勿扰与模式", "时钟与日历")

/**
 * Device Linkage ("设备联动") flat segmented screen:
 * - Segment 0 (`勿扰与模式`): Master DND/Sleep toggle card, Watch -> Phone rules,
 *   Phone -> Watch reverse sync, Theater & Wearing auto-mute, event logging & collapsible sleep simulation.
 * - Segment 1 (`时钟与日历`): Xiaomi DeskClock bidirectional alarm sync (with single clean action row),
 *   extended Timer (Now Bar) / World Clock / Calendar enhancements, and scope callout.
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
    val resolvedSegment = when {
        activeModule == LinkModule.ALARM_SYNC || activeModule == LinkModule.CLOCK_CALENDAR -> 1
        activeModule == LinkModule.DND_SLEEP || activeModule == LinkModule.MODES_AUTO_MUTE -> 0
        else -> selectedSegment.coerceIn(0, SyncSegmentTitles.lastIndex)
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        item(key = "sync_segment_bar") {
            SegmentedTabBar(
                tabs = SyncSegmentTitles,
                selectedIndex = resolvedSegment,
                onSelect = onSelectSegment,
            )
        }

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
            item(key = "alarm_sync_card") {
                AlarmSyncCard(
                    config = config,
                    canRunRoot = state.canRunRoot,
                    rootGranted = state.isRootGranted,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                    showScopeCallout = false,
                )
            }

            item(key = "clock_calendar_card") {
                ClockCalendarCard(
                    config = config,
                    hookCompat = state.hookCompat,
                    onAction = onAction,
                    onInspectCompatPackage = onInspectCompatPackage,
                )
            }

            item(key = "clock_scope_callout") {
                InlineCallout(
                    text = "需在 LSPosed 作用域勾选小米时钟 (${PackageNames.DESKCLOCK}) 与对应手表插件，首次开启后重启时钟与插件即可生效。",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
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
    val w2pOn = config.syncEnabled && config.anyWatchToPhone
    val p2wOn = config.syncEnabled && config.phoneDndToWatch

    PillarHeaderCard(
        title = "双向勿扰与睡眠总开关",
        subtitle = if (config.syncEnabled) {
            "手表睡眠、手动勿扰与手机勿扰自动双向联动"
        } else {
            "勿扰联动已暂停，不影响闹钟同步、健康桥接与生态解锁"
        },
        icon = WearBridgeIcons.MoonSleep,
        accentColor = if (config.syncEnabled) {
            colors.primary
        } else {
            colors.inkTertiary
        },
        accentContainer = if (config.syncEnabled) {
            colors.primaryContainer
        } else {
            colors.well
        },
        trailing = {
            InstrumentSwitch(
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
                StatusPill(
                    text = if (w2pOn) {
                        "表→机 已开"
                    } else {
                        "表→机 已关"
                    },
                    contentColor = if (w2pOn) {
                        colors.onSuccessContainer
                    } else {
                        colors.inkTertiary
                    },
                    containerColor = if (w2pOn) {
                        colors.successContainer
                    } else {
                        colors.well
                    },
                    dotColor = if (w2pOn) {
                        colors.success
                    } else {
                        null
                    },
                )
                StatusPill(
                    text = if (p2wOn) {
                        "机→表 已开"
                    } else {
                        "机→表 已关"
                    },
                    contentColor = if (p2wOn) {
                        colors.onTealContainer
                    } else {
                        colors.inkTertiary
                    },
                    containerColor = if (p2wOn) {
                        colors.tealContainer
                    } else {
                        colors.well
                    },
                    dotColor = if (p2wOn) {
                        colors.teal
                    } else {
                        null
                    },
                )
                StatusPill(
                    text = config.dndLevel.label,
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
            }
        },
    )
}
