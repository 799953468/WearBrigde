package com.alfred.wearbridge.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CapabilityTile
import com.alfred.wearbridge.ui.components.IconBadge
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Unlock
import top.yukonga.miuix.kmp.icon.extended.Update

/**
 * Primary Dashboard ("总览") screen:
 * - Optional dismissible app update banner card
 * - Clean Watch Overview Hero Card ([BridgeHeroCard])
 * - Unified 2x2 Capability Grid + System Guardian row (calm single-accent palette, 2-line hierarchy)
 * - Compact 7-day sync chart ([SyncTrendCard]) & recent event list ([EventTimelineCard])
 */
@Composable
fun DashboardScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenDndSync: () -> Unit,
    onOpenAlarmSync: () -> Unit,
    onOpenUnlocks: () -> Unit,
    onOpenHealthBridge: () -> Unit,
    onOpenKeepAlive: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onOpenCompat: () -> Unit = {},
    onOpenWatchTelemetry: () -> Unit = {},
    onOpenToolsPlugin: () -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val health = state.healthBridge
    val ka = state.keepAlive
    val updateInfo = state.update.available?.takeIf { !state.update.dismissedBanner }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = state.environment.isChecking,
        onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
    ) {
        if (updateInfo != null) {
            item(key = "update_card") {
                val isBetaUpdate = updateInfo.isPrerelease
                val downloadState = state.update.download
                val bannerAccent = when {
                    downloadState is UpdateDownloadState.ReadyToInstall && !downloadState.needsInstallPermission -> {
                        colors.success
                    }
                    downloadState is UpdateDownloadState.Failed -> colors.danger
                    isBetaUpdate -> colors.warning
                    else -> colors.primary
                }
                val bannerAccentContainer = when {
                    downloadState is UpdateDownloadState.ReadyToInstall && !downloadState.needsInstallPermission -> {
                        colors.successContainer
                    }
                    downloadState is UpdateDownloadState.Failed -> colors.dangerContainer
                    isBetaUpdate -> colors.warningContainer
                    else -> colors.primaryContainer
                }
                val updateSubtitle = when (downloadState) {
                    is UpdateDownloadState.Downloading -> {
                        val downloadedText = UpdateDownloader.formatByteSize(downloadState.downloadedBytes)
                        val percent = downloadState.percent
                        when {
                            percent != null && downloadState.totalBytes > 0L -> {
                                "已下载 $percent%（$downloadedText / ${UpdateDownloader.formatByteSize(downloadState.totalBytes)}）"
                            }
                            downloadState.downloadedBytes > 0L -> "已下载 $downloadedText"
                            else -> "正在连接下载服务器…"
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        val sizeText = UpdateDownloader.formatByteSize(downloadState.fileSizeBytes)
                        if (downloadState.needsInstallPermission) {
                            "安装包已就绪（$sizeText），请授权安装"
                        } else {
                            "安装包已下载（$sizeText），点按安装"
                        }
                    }

                    is UpdateDownloadState.Failed -> "下载失败：${downloadState.message}"

                    UpdateDownloadState.Idle -> "当前版本 ${BuildConfig.VERSION_NAME}，支持应用内更新"
                }

                SurfaceCard(
                    cornerRadius = WearBridgeTokens.CardRadius,
                    borderColor = if (downloadState is UpdateDownloadState.Failed) {
                        colors.danger.copy(alpha = if (colors.isDark) 0.36f else 0.25f)
                    } else {
                        Color.Transparent
                    },
                    containerColor = colors.cardTinted,
                    contentPadding = PaddingValues(14.dp),
                    onClick = onOpenReleaseNotes,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconBadge(
                            icon = MiuixIcons.Update,
                            contentColor = bannerAccent,
                            containerColor = bannerAccentContainer,
                            size = 36.dp,
                            iconSize = 18.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "新版本 ${updateInfo.tag}",
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.tileTitle,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isBetaUpdate) {
                                    MicroBadge(
                                        text = "测试版",
                                        contentColor = colors.onWarningContainer,
                                        containerColor = colors.warningContainer,
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = updateSubtitle,
                                style = type.cardSummary,
                                color = if (downloadState is UpdateDownloadState.Failed) {
                                    colors.danger
                                } else {
                                    colors.inkSecondary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (downloadState is UpdateDownloadState.Downloading && downloadState.progress != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = downloadState.progress ?: 0f,
                            animationSpec = WearBridgeTokens.gentleSpring(),
                            label = "dashboard_update_progress",
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(WearBridgeTokens.PillShape)
                                .background(colors.divider),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(WearBridgeTokens.PillShape)
                                    .background(bannerAccent),
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        when (downloadState) {
                            is UpdateDownloadState.Downloading -> {
                                ActionChip(
                                    text = "取消",
                                    icon = MiuixIcons.Close,
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.CancelUpdateDownload) },
                                )
                                ActionChip(
                                    text = "详情",
                                    prominent = true,
                                    accentColor = bannerAccent,
                                    onClick = onOpenReleaseNotes,
                                )
                            }

                            is UpdateDownloadState.ReadyToInstall -> {
                                ActionChip(
                                    text = "更新说明",
                                    accentColor = colors.inkSecondary,
                                    onClick = onOpenReleaseNotes,
                                )
                                ActionChip(
                                    text = if (downloadState.needsInstallPermission) "授权安装" else "立即安装",
                                    prominent = true,
                                    accentColor = bannerAccent,
                                    onClick = { onAction(AppUiAction.InstallDownloadedUpdate) },
                                )
                            }

                            is UpdateDownloadState.Failed -> {
                                ActionChip(
                                    text = "忽略",
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                                )
                                ActionChip(
                                    text = "重试",
                                    prominent = true,
                                    accentColor = bannerAccent,
                                    onClick = { onAction(AppUiAction.DownloadUpdate(forceRedownload = true)) },
                                )
                            }

                            UpdateDownloadState.Idle -> {
                                ActionChip(
                                    text = "忽略",
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                                )
                                ActionChip(
                                    text = "更新说明",
                                    accentColor = colors.inkSecondary,
                                    onClick = onOpenReleaseNotes,
                                )
                                ActionChip(
                                    text = "下载更新",
                                    prominent = true,
                                    accentColor = bannerAccent,
                                    onClick = { onAction(AppUiAction.DownloadUpdate()) },
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "bridge_hero") {
            BridgeHeroCard(
                state = state,
                onOpenSetup = onOpenSetup,
                onOpenWatchTelemetry = onOpenWatchTelemetry,
                onOpenCompat = onOpenCompat,
            )
        }

        item(key = "capability_section") {
            val effective = state.effectiveConfig
            val showHealthBridge = state.showHealthBridge
            val hasAdaptedClock = state.hasAdaptedClock

            val dndActive = (config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch || config.theaterModeSync)) ||
                config.wearingAutoMutePhone
            val dndValue = when {
                !config.syncEnabled && !config.wearingAutoMutePhone -> "未开启同步"
                config.syncEnabled && config.anyWatchToPhone && config.phoneDndToWatch -> "双向勿扰与睡眠"
                config.syncEnabled && config.anyWatchToPhone -> "手表同步至手机"
                config.syncEnabled && config.phoneDndToWatch -> "手机同步至手表"
                config.syncEnabled && config.theaterModeSync -> "影院模式联动"
                config.wearingAutoMutePhone -> "戴表熄屏静音"
                else -> "待选择同步方向"
            }

            val clockEnabledCount = if (hasAdaptedClock) {
                listOf(
                    effective.alarmSync,
                    effective.timerSyncEnabled,
                    effective.worldClockSyncEnabled,
                    config.calendarEnhanceEnabled,
                ).count { it }
            } else {
                if (config.calendarEnhanceEnabled) 1 else 0
            }
            val clockTileTitle = if (hasAdaptedClock) "时钟与日历" else "日历增强"
            val clockTileIcon = if (hasAdaptedClock) MiuixIcons.Alarm else WearBridgeIcons.TimerCalendar
            val clockValue = if (hasAdaptedClock) {
                when (clockEnabledCount) {
                    4 -> "闹钟、倒计时与日历"
                    0 -> "未开启同步"
                    else -> "已启用 $clockEnabledCount 项联动"
                }
            } else {
                if (config.calendarEnhanceEnabled) "节假日显示与提醒消除" else "未开启日历增强"
            }

            val dndCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.syncEnabled && config.sleepToDnd) {
                        add(SyncConfig.KEY_SLEEP_TO_DND)
                    }
                    if (config.syncEnabled && config.watchDndToDnd) {
                        add(SyncConfig.KEY_WATCH_DND_TO_DND)
                    }
                    if (config.syncEnabled && config.phoneDndToWatch) {
                        add(SyncConfig.KEY_PHONE_DND_TO_WATCH)
                    }
                    if (config.theaterModeSync) {
                        add(SyncConfig.KEY_THEATER_MODE_SYNC)
                    }
                },
            )
            val clockCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (hasAdaptedClock && effective.alarmSync) {
                        add(SyncConfig.KEY_ALARM_SYNC)
                    }
                    if (hasAdaptedClock && effective.timerSyncEnabled) {
                        add(SyncConfig.KEY_TIMER_SYNC_ENABLED)
                    }
                    if (hasAdaptedClock && effective.worldClockSyncEnabled) {
                        add(SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED)
                    }
                    if (config.calendarEnhanceEnabled) {
                        add(SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED)
                    }
                },
            )

            val healthCategoryCount = state.totalHealthCategoryCount
            val healthCompatWarning = showHealthBridge && effective.miHealthSync && hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = listOf(SyncConfig.KEY_MI_HEALTH_SYNC),
            )
            val healthError = showHealthBridge && ((effective.miHealthSync &&
                (health.lastImportOk == false || health.lastAutoSyncOk == false)) || healthCompatWarning)
            val healthStatusText = when {
                healthCompatWarning -> "异常"
                healthError -> "异常"
                effective.miHealthSync -> "${healthCategoryCount}类"
                else -> "已关"
            }
            val healthValue = when {
                !effective.miHealthSync -> "未开启桥接"
                healthError -> "最近同步异常"
                health.totalQueueRecords > 0 -> "${health.totalQueueRecords} 条记录待写入"
                effective.healthAutoSync -> "后台自动静默同步"
                else -> "手动同步模式"
            }

            val unlockCount = state.enabledUnlockCount
            val totalUnlocks = state.totalUnlockCount
            val companionToolsCount = listOf(
                config.voiceRecorderEnhanceEnabled,
                config.cameraControllerEnabled,
            ).count { it }
            val ecoTotalCount = totalUnlocks + 2
            val ecoEnabledCount = unlockCount + companionToolsCount
            val unlockValue = when {
                ecoEnabledCount == 0 -> "未启用扩展"
                unlockCount > 0 && companionToolsCount > 0 -> "解锁 $unlockCount 项，工具 $companionToolsCount 项"
                unlockCount > 0 -> "已开启 $unlockCount 项功能解锁"
                else -> "已开启 $companionToolsCount 项手表工具"
            }
            val unlockOnlyCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.shmRegionUnlock) add(SyncConfig.KEY_SHM_REGION_UNLOCK)
                    if (config.unlockShmAgeGate) add(SyncConfig.KEY_UNLOCK_SHM_AGE_GATE)
                    if (config.shealthRegionUnlock) add(SyncConfig.KEY_SHEALTH_REGION_UNLOCK)
                    if (config.unlockSHealthAdvanced) add(SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED)
                    if (config.watchVendorSpoof) add(SyncConfig.KEY_WATCH_VENDOR_SPOOF)
                    if (config.wearableDeviceUnlock) add(SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK)
                    if (config.wearableRegionUnlock) add(SyncConfig.KEY_WEARABLE_REGION_UNLOCK)
                    if (config.spayUpdateCheckDisabled) add(SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED)
                    if (config.spaySkipAccountCheck) add(SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK)
                },
            )
            val toolsOnlyCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.voiceRecorderEnhanceEnabled) add(SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED)
                    if (config.cameraControllerEnabled) add(SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED)
                },
            )
            val ecoCompatWarning = unlockOnlyCompatWarning || toolsOnlyCompatWarning

            val kaActive = state.isRootGranted && ka.config.enabled
            val kaHasWarning = !state.isRootGranted || ka.frozenCount > 0
            val kaStatusText = when {
                !state.isRootGranted -> "需 Root"
                ka.frozenCount > 0 -> "${ka.frozenCount} 项冻结"
                kaActive && ka.totalCount > 0 -> "${ka.runningCount}/${ka.totalCount} 运行"
                kaActive -> "守护中"
                else -> "未开启"
            }
            val kaSubtitle = when {
                !state.isRootGranted -> "授予 Root 后支持后台防杀与 Wi-Fi 密码同步"
                ka.frozenCount > 0 -> "检测到受管应用被冻结，点按解冻加固"
                kaActive && config.wifiConfigSyncEnabled -> "进程防杀守护与 Wi-Fi 密码同步运行中"
                kaActive -> "Doze 白名单与 OOM 进程防杀守护中"
                else -> "管理后台进程防杀、电量通知与 Wi-Fi 同步"
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(title = "核心功能")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CapabilityTile(
                        title = "勿扰与模式",
                        value = dndValue,
                        detail = "",
                        icon = WearBridgeIcons.MoonSleep,
                        accentColor = colors.primary,
                        accentContainer = colors.primaryContainer,
                        statusText = when {
                            dndCompatWarning -> "异常"
                            dndActive -> "已开"
                            else -> "已关"
                        },
                        statusActive = dndActive && !dndCompatWarning,
                        statusWarning = dndCompatWarning,
                        onClick = onOpenDndSync,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                    CapabilityTile(
                        title = clockTileTitle,
                        value = clockValue,
                        detail = "",
                        icon = clockTileIcon,
                        accentColor = colors.primary,
                        accentContainer = colors.primaryContainer,
                        statusText = when {
                            clockCompatWarning -> "异常"
                            hasAdaptedClock -> "$clockEnabledCount/4"
                            config.calendarEnhanceEnabled -> "已开"
                            else -> "已关"
                        },
                        statusActive = clockEnabledCount > 0 && !clockCompatWarning,
                        statusWarning = clockCompatWarning,
                        onClick = onOpenAlarmSync,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (showHealthBridge) {
                        CapabilityTile(
                            title = "健康桥接",
                            value = healthValue,
                            detail = "",
                            icon = WearBridgeIcons.HeartPulse,
                            accentColor = colors.primary,
                            accentContainer = colors.primaryContainer,
                            statusText = healthStatusText,
                            statusActive = effective.miHealthSync && !healthError,
                            statusWarning = healthError,
                            onClick = onOpenHealthBridge,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        CapabilityTile(
                            title = "生态与工具",
                            value = unlockValue,
                            detail = "",
                            icon = MiuixIcons.Unlock,
                            accentColor = colors.primary,
                            accentContainer = colors.primaryContainer,
                            statusText = if (ecoCompatWarning) "异常" else "$ecoEnabledCount/$ecoTotalCount",
                            statusActive = ecoEnabledCount > 0 && !ecoCompatWarning,
                            statusWarning = ecoCompatWarning,
                            onClick = {
                                if (unlockCount == 0 && companionToolsCount > 0) {
                                    onOpenToolsPlugin()
                                } else {
                                    onOpenUnlocks()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    } else {
                        // Balanced 2x2 grid when Health Bridge is hidden on non-Xiaomi devices
                        CapabilityTile(
                            title = "生态解锁",
                            value = if (unlockCount > 0) "已开启 $unlockCount 项功能解锁" else "未开启解锁",
                            detail = "",
                            icon = MiuixIcons.Unlock,
                            accentColor = colors.primary,
                            accentContainer = colors.primaryContainer,
                            statusText = if (unlockOnlyCompatWarning) "异常" else "$unlockCount/$totalUnlocks",
                            statusActive = unlockCount > 0 && !unlockOnlyCompatWarning,
                            statusWarning = unlockOnlyCompatWarning,
                            onClick = onOpenUnlocks,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                        val toolsValue = when {
                            state.watchPlugin.connected -> "手表插件已连接"
                            companionToolsCount > 0 -> "已开启 $companionToolsCount 项手表工具"
                            else -> "遥控相机、录音与手表插件"
                        }
                        val toolsActive = state.watchPlugin.connected || companionToolsCount > 0
                        CapabilityTile(
                            title = "工具与插件",
                            value = toolsValue,
                            detail = "",
                            icon = WearBridgeIcons.WatchTerminal,
                            accentColor = colors.primary,
                            accentContainer = colors.primaryContainer,
                            statusText = when {
                                toolsOnlyCompatWarning -> "异常"
                                state.watchPlugin.connected -> "已连"
                                companionToolsCount > 0 -> "$companionToolsCount/2"
                                else -> "就绪"
                            },
                            statusActive = toolsActive && !toolsOnlyCompatWarning,
                            statusWarning = toolsOnlyCompatWarning,
                            onClick = onOpenToolsPlugin,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }

                SurfaceCard(
                    cornerRadius = WearBridgeTokens.TileRadius,
                    borderColor = if (ka.frozenCount > 0) {
                        colors.warning.copy(alpha = if (colors.isDark) 0.36f else 0.28f)
                    } else {
                        Color.Transparent
                    },
                    contentPadding = PaddingValues(15.dp),
                    onClick = onOpenKeepAlive,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        IconBadge(
                            icon = WearBridgeIcons.ProcessGuard,
                            contentColor = when {
                                kaHasWarning -> colors.warning
                                kaActive -> colors.primary
                                else -> colors.inkTertiary
                            },
                            containerColor = when {
                                kaHasWarning -> colors.warningContainer
                                kaActive -> colors.primaryContainer
                                else -> colors.well
                            },
                            size = 36.dp,
                            iconSize = 18.dp,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "进程保活与系统守护",
                                style = type.tileTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = kaSubtitle,
                                style = type.cardSummary,
                                color = if (ka.frozenCount > 0) colors.warning else colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = kaStatusText,
                            style = type.caption,
                            color = if (kaHasWarning) colors.warning else colors.inkTertiary,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Icon(
                            imageVector = MiuixIcons.ChevronForward,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = colors.inkTertiary,
                        )
                    }
                }
            }
        }

        item(key = "telemetry_section") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(title = "联动记录")
                SyncTrendCard(days = state.weeklyTrend)
                EventTimelineCard(
                    events = state.events,
                    reportEventsEnabled = state.config.reportEvents,
                    onEnableEventReporting = {
                        onAction(AppUiAction.UpdateConfig { it.copy(reportEvents = true) })
                    },
                    onClearEvents = {
                        onAction(AppUiAction.ClearEventLogs)
                        onAction(AppUiAction.ClearSyncStats)
                    },
                )
            }
        }
    }
}

private fun hasPillarCompatWarning(
    compat: HookCompatUiState,
    enabledSwitchKeys: List<String>,
): Boolean {
    return enabledSwitchKeys.any { key ->
        val st = compat.featureForSwitchKey(key)?.summary?.state
        st == HookAvailabilityState.INCOMPATIBLE_STATIC ||
            st == HookAvailabilityState.RUNTIME_FAILED ||
            st == HookAvailabilityState.DEGRADED
    }
}
