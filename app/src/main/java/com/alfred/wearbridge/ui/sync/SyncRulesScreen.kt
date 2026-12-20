package com.alfred.wearbridge.ui.sync

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.InstrumentSwitch
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.ModuleNavigationRow
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.VolumeOff

/** Secondary module pages under the Device Linkage ("联动") tab. */
enum class LinkModule(val title: String) {
    DND_SLEEP("勿扰与睡眠同步"),
    MODES_AUTO_MUTE("影院与戴表静音"),
    ALARM_SYNC("闹钟双向同步"),
    CLOCK_CALENDAR("倒计时、世界时钟与日历"),
}

/**
 * Device Linkage ("联动") two-level screen:
 * - Level 1 (`activeModule == null`): compact module directory grouped by domain
 * - Level 2 (`activeModule != null`): focused module detail page
 */
@Composable
fun SyncRulesScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
    activeModule: LinkModule? = null,
    onOpenModule: (LinkModule) -> Unit = {},
) {
    AnimatedContent(
        targetState = activeModule,
        transitionSpec = {
            if (targetState != null && initialState == null) {
                (slideInHorizontally(initialOffsetX = { it / 5 }) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = { -it / 10 }) + fadeOut())
            } else if (targetState == null && initialState != null) {
                (slideInHorizontally(initialOffsetX = { -it / 10 }) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = { it / 5 }) + fadeOut())
            } else {
                fadeIn() togetherWith fadeOut()
            }
        },
        label = "sync_module_nav",
    ) { module ->
        if (module == null) {
            SyncModulesHub(
                state = state,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                onOpenSetup = onOpenSetup,
                onOpenModule = onOpenModule,
            )
        } else {
            SyncModuleDetailPage(
                module = module,
                state = state,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                onAction = onAction,
                onInspectCompatPackage = onInspectCompatPackage,
            )
        }
    }
}

@Composable
private fun SyncModulesHub(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onOpenSetup: () -> Unit,
    onOpenModule: (LinkModule) -> Unit,
) {
    val config = state.config
    val telemetry = state.watchTelemetry

    val dndActive = config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch)
    val dndSummary = when {
        !config.syncEnabled -> "总开关已暂停"
        config.anyWatchToPhone && config.phoneDndToWatch -> "双向联动 / ${config.dndLevel.label}"
        config.anyWatchToPhone -> "手表到手机 / ${config.dndLevel.label}"
        config.phoneDndToWatch -> "手机到手表"
        else -> "未开启同步方向"
    }
    val dndCompatWarning = hasModuleCompatWarning(
        compat = state.hookCompat,
        switchKeys = listOf(
            SyncConfig.KEY_SLEEP_TO_DND,
            SyncConfig.KEY_WATCH_DND_TO_DND,
            SyncConfig.KEY_PHONE_DND_TO_WATCH,
        ),
    )

    val modesCount = listOf(config.theaterModeSync, config.wearingAutoMutePhone).count { it }
    val modesSummary = buildList {
        if (config.theaterModeSync) add("影院联动")
        if (config.wearingAutoMutePhone) add("戴表熄屏静音")
        when (telemetry.isWearing) {
            true -> add("已佩戴")
            false -> add("未佩戴")
            null -> Unit
        }
    }.joinToString(" / ").ifEmpty { "影院模式同步与戴表自动静音" }
    val modesCompatWarning = hasModuleCompatWarning(
        compat = state.hookCompat,
        switchKeys = listOf(
            SyncConfig.KEY_THEATER_MODE_SYNC,
            SyncConfig.KEY_WEARING_AUTO_MUTE_PHONE,
        ),
    )

    val alarmActiveCount = listOf(
        config.alarmSync,
        config.alarmSync && config.alarmAlertSync,
        config.alarmSync && config.alarmWatchControl,
    ).count { it }
    val alarmSummary = when {
        !config.alarmSync -> "列表同步、响铃提醒与手表管理"
        config.alarmAlertSync && config.alarmWatchControl -> "列表同步 / 响铃提醒 / 手表控制"
        config.alarmAlertSync -> "列表同步 / 响铃提醒"
        config.alarmWatchControl -> "列表同步 / 手表控制"
        else -> "仅同步小米时钟闹钟列表"
    }
    val alarmCompatWarning = hasModuleCompatWarning(
        compat = state.hookCompat,
        switchKeys = listOf(
            SyncConfig.KEY_ALARM_SYNC,
            SyncConfig.KEY_ALARM_ALERT_SYNC,
            SyncConfig.KEY_ALARM_WATCH_CONTROL,
        ),
    )

    val clockEnabledItems = buildList {
        if (config.timerSyncEnabled) add("倒计时")
        if (config.worldClockSyncEnabled) add("世界时钟")
        if (config.calendarEnhanceEnabled) add("日历增强")
    }
    val clockEnabledCount = clockEnabledItems.size
    val clockSummary = if (clockEnabledItems.isNotEmpty()) {
        clockEnabledItems.joinToString(" / ")
    } else {
        "倒计时、世界时钟与日历节假日增强"
    }
    val clockCompatWarning = hasModuleCompatWarning(
        compat = state.hookCompat,
        switchKeys = listOf(
            SyncConfig.KEY_TIMER_SYNC_ENABLED,
            SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED,
            SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED,
        ),
    )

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

        item(key = "group_dnd_modes") {
            Column {
                SectionHeader(title = "勿扰与模式")
                Spacer(Modifier.height(4.dp))
                SurfaceCard {
                    ModuleNavigationRow(
                        title = LinkModule.DND_SLEEP.title,
                        summary = dndSummary,
                        icon = MiuixIcons.VolumeOff,
                        statusText = when {
                            dndCompatWarning -> "兼容异常"
                            dndActive -> "运行中"
                            else -> "已暂停"
                        },
                        active = dndActive && !dndCompatWarning,
                        warning = dndCompatWarning,
                        onClick = { onOpenModule(LinkModule.DND_SLEEP) },
                    )
                    CardDivider()
                    ModuleNavigationRow(
                        title = LinkModule.MODES_AUTO_MUTE.title,
                        summary = modesSummary,
                        icon = MiuixIcons.Link,
                        statusText = if (modesCompatWarning) "兼容异常" else "$modesCount/2",
                        active = modesCount > 0 && !modesCompatWarning,
                        warning = modesCompatWarning,
                        onClick = { onOpenModule(LinkModule.MODES_AUTO_MUTE) },
                    )
                }
            }
        }

        item(key = "group_clock_calendar") {
            Column {
                SectionHeader(title = "时钟与日历")
                Spacer(Modifier.height(4.dp))
                SurfaceCard {
                    ModuleNavigationRow(
                        title = LinkModule.ALARM_SYNC.title,
                        summary = alarmSummary,
                        icon = MiuixIcons.Alarm,
                        statusText = when {
                            alarmCompatWarning -> "兼容异常"
                            config.alarmSync -> "$alarmActiveCount/3"
                            else -> "已关闭"
                        },
                        active = config.alarmSync && !alarmCompatWarning,
                        warning = alarmCompatWarning,
                        onClick = { onOpenModule(LinkModule.ALARM_SYNC) },
                    )
                    CardDivider()
                    ModuleNavigationRow(
                        title = LinkModule.CLOCK_CALENDAR.title,
                        summary = clockSummary,
                        icon = MiuixIcons.GridView,
                        statusText = when {
                            clockCompatWarning -> "兼容异常"
                            clockEnabledCount > 0 -> "$clockEnabledCount/3"
                            else -> "已关闭"
                        },
                        active = clockEnabledCount > 0 && !clockCompatWarning,
                        warning = clockCompatWarning,
                        onClick = { onOpenModule(LinkModule.CLOCK_CALENDAR) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncModuleDetailPage(
    module: LinkModule,
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onInspectCompatPackage: (String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val config = state.config

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        when (module) {
            LinkModule.DND_SLEEP -> {
                item(key = "dnd_header") {
                    DndPillarHeader(config = config, onAction = onAction)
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
                item(key = "sync_extras") {
                    SyncExtrasCard(config = config, onAction = onAction)
                }
            }

            LinkModule.MODES_AUTO_MUTE -> {
                item(key = "modes_header") {
                    val telemetry = state.watchTelemetry
                    val enabledCount = listOf(config.theaterModeSync, config.wearingAutoMutePhone).count { it }
                    PillarHeaderCard(
                        title = "模式与佩戴联动",
                        subtitle = "",
                        icon = MiuixIcons.Link,
                        accentColor = if (enabledCount > 0) colors.primary else colors.inkTertiary,
                        accentContainer = if (enabledCount > 0) colors.primaryContainer else colors.well,
                        badgeText = if (enabledCount > 0) "$enabledCount/2 已启用" else "已关闭",
                        badgeContentColor = if (enabledCount > 0) colors.primary else colors.inkTertiary,
                        badgeContainerColor = if (enabledCount > 0) colors.primaryContainer else colors.well,
                        badgeDotColor = if (enabledCount > 0) colors.primary else null,
                        borderActive = enabledCount > 0,
                        footer = {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                MicroBadge(
                                    text = when (telemetry.isWearing) {
                                        true -> "手表已佩戴"
                                        false -> "手表未佩戴"
                                        null -> "佩戴状态未知"
                                    },
                                    contentColor = if (telemetry.isWearing == true) colors.primary else colors.inkSecondary,
                                    containerColor = if (telemetry.isWearing == true) colors.primaryContainer else colors.well,
                                )
                                MicroBadge(
                                    text = when (telemetry.theaterModeEnabled) {
                                        true -> "影院模式 开启"
                                        false -> "影院模式 关闭"
                                        null -> "影院状态未知"
                                    },
                                    contentColor = if (telemetry.theaterModeEnabled == true) colors.primary else colors.inkSecondary,
                                    containerColor = if (telemetry.theaterModeEnabled == true) colors.primaryContainer else colors.well,
                                )
                            }
                        },
                    )
                }
                item(key = "modes_card") {
                    ModesAutoMuteCard(
                        config = config,
                        telemetry = state.watchTelemetry,
                        hookCompat = state.hookCompat,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                }
            }

            LinkModule.ALARM_SYNC -> {
                item(key = "alarm_header") {
                    val activeCount = listOf(
                        config.alarmSync,
                        config.alarmSync && config.alarmAlertSync,
                        config.alarmSync && config.alarmWatchControl,
                    ).count { it }
                    PillarHeaderCard(
                        title = "闹钟双向同步",
                        subtitle = "",
                        icon = MiuixIcons.Alarm,
                        accentColor = if (config.alarmSync) colors.primary else colors.inkTertiary,
                        accentContainer = if (config.alarmSync) colors.primaryContainer else colors.well,
                        badgeText = if (config.alarmSync) "$activeCount/3 已启用" else "已关闭",
                        badgeContentColor = if (config.alarmSync) colors.primary else colors.inkTertiary,
                        badgeContainerColor = if (config.alarmSync) colors.primaryContainer else colors.well,
                        badgeDotColor = if (config.alarmSync) colors.primary else null,
                        borderActive = config.alarmSync,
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
                }
                item(key = "alarm_card") {
                    AlarmSyncCard(
                        config = config,
                        canRunRoot = state.canRunRoot,
                        rootGranted = state.isRootGranted,
                        hookCompat = state.hookCompat,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                        showScopeCallout = true,
                    )
                }
            }

            LinkModule.CLOCK_CALENDAR -> {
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
                        text = "请在 LSPosed 作用域勾选「时钟」(${PackageNames.DESKCLOCK}) 与对应手表插件，首次开启后重启时钟与插件即可生效。",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                        actionLabel = if (state.isRootGranted) "重启插件" else null,
                        actionEnabled = state.canRunRoot,
                        onAction = { onAction(AppUiAction.RestartPlugin) },
                    )
                }
            }
        }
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
                MicroBadge(
                    text = if (config.syncEnabled) "总开关 运行中" else "总开关 已暂停",
                    contentColor = if (config.syncEnabled) colors.primary else colors.inkTertiary,
                    containerColor = if (config.syncEnabled) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = if (w2pOn) "表→机 开启" else "表→机 关闭",
                    contentColor = if (w2pOn) colors.primary else colors.inkTertiary,
                    containerColor = if (w2pOn) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = if (p2wOn) "机→表 开启" else "机→表 关闭",
                    contentColor = if (p2wOn) colors.primary else colors.inkTertiary,
                    containerColor = if (p2wOn) colors.primaryContainer else colors.well,
                )
                MicroBadge(
                    text = config.dndLevel.label,
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
            }
        },
    )
}

private fun hasModuleCompatWarning(
    compat: HookCompatUiState,
    switchKeys: List<String>,
): Boolean = switchKeys.any { key ->
    val st = compat.featureForSwitchKey(key)?.summary?.state
    st == HookAvailabilityState.INCOMPATIBLE_STATIC ||
        st == HookAvailabilityState.RUNTIME_FAILED ||
        st == HookAvailabilityState.DEGRADED
}
