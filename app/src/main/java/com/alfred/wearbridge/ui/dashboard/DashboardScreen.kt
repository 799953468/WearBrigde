package com.alfred.wearbridge.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Background
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Favorites
import top.yukonga.miuix.kmp.icon.extended.Unlock
import top.yukonga.miuix.kmp.icon.extended.Update
import top.yukonga.miuix.kmp.icon.extended.VolumeOff

/**
 * Primary Dashboard ("概览") screen:
 * - Unified update notice card (when available)
 * - Full-suite Watch ↔ Phone Cockpit Hero card
 * - 5-Pillar Bento Capability Matrix with 1-tap deep links to each studio segment
 * - 7-day bidirectional trend chart & filterable activity timeline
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
                    downloadState is UpdateDownloadState.ReadyToInstall && !downloadState.needsInstallPermission ->
                        colors.primary
                    downloadState is UpdateDownloadState.Failed -> colors.danger
                    isBetaUpdate -> colors.warning
                    else -> colors.primary
                }
                val bannerAccentContainer = when {
                    downloadState is UpdateDownloadState.ReadyToInstall && !downloadState.needsInstallPermission ->
                        colors.primaryContainer
                    downloadState is UpdateDownloadState.Failed -> colors.dangerContainer
                    isBetaUpdate -> colors.warningContainer
                    else -> colors.primaryContainer
                }
                val updateSubtitle = when (downloadState) {
                    is UpdateDownloadState.Downloading -> {
                        val downloadedText = UpdateDownloader.formatByteSize(downloadState.downloadedBytes)
                        val percent = downloadState.percent
                        when {
                            percent != null && downloadState.totalBytes > 0L ->
                                "正在应用内下载 $percent% · $downloadedText / ${UpdateDownloader.formatByteSize(downloadState.totalBytes)}"
                            downloadState.downloadedBytes > 0L ->
                                "正在应用内下载 · 已下载 $downloadedText"
                            else -> "正在连接下载服务器…"
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        val sizeText = UpdateDownloader.formatByteSize(downloadState.fileSizeBytes)
                        if (downloadState.needsInstallPermission) {
                            "安装包已就绪（$sizeText）· 授权安装未知应用后即可安装"
                        } else {
                            "安装包已下载完成（$sizeText）· 点按直接安装"
                        }
                    }

                    is UpdateDownloadState.Failed -> "应用内下载失败：${downloadState.message}"

                    UpdateDownloadState.Idle ->
                        "当前 ${BuildConfig.VERSION_NAME} · ${if (isBetaUpdate) "测试版预发布" else "正式版"} · 支持应用内直接下载"
                }

                SurfaceCard(
                    cornerRadius = WearBridgeTokens.TileRadius,
                    borderColor = bannerAccent.copy(alpha = 0.30f),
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
                                    text = "发现新版本 ${updateInfo.tag}",
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.tileTitle,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isBetaUpdate) {
                                    MicroBadge(
                                        text = "测试版",
                                        contentColor = colors.warning,
                                        containerColor = colors.warningContainer,
                                    )
                                }
                            }
                            Text(
                                text = updateSubtitle,
                                style = type.caption,
                                color = if (downloadState is UpdateDownloadState.Failed) colors.danger else colors.inkSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (downloadState is UpdateDownloadState.Downloading && downloadState.progress != null) {
                        val animatedProgress by animateFloatAsState(
                            targetValue = downloadState.progress ?: 0f,
                            label = "dashboard_update_progress",
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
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
                                    text = "查看详情",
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
                                    icon = MiuixIcons.Close,
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                                )
                                ActionChip(
                                    text = "重试下载",
                                    prominent = true,
                                    accentColor = bannerAccent,
                                    onClick = { onAction(AppUiAction.DownloadUpdate(forceRedownload = true)) },
                                )
                            }

                            UpdateDownloadState.Idle -> {
                                ActionChip(
                                    text = "忽略",
                                    icon = MiuixIcons.Close,
                                    accentColor = colors.inkSecondary,
                                    onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                                )
                                ActionChip(
                                    text = "更新说明",
                                    accentColor = bannerAccent,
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
                onOpenCompat = onOpenCompat,
            )
        }

        item(key = "capability_header") {
            SectionHeader(
                title = "手表能力矩阵",
                subtitle = "点按进入对应配置与实时监控",
            )
        }

        // Row 1: Sleep/DND/Modes Sync + Clock/Calendar Sync
        item(key = "capability_row_1") {
            val dndActive = (config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch || config.theaterModeSync)) ||
                config.wearingAutoMutePhone
            val dndValue = when {
                !config.syncEnabled && !config.wearingAutoMutePhone -> "总开关已暂停"
                config.syncEnabled && config.anyWatchToPhone && config.phoneDndToWatch -> "双向联动"
                config.syncEnabled && config.anyWatchToPhone -> "手表 → 手机"
                config.syncEnabled && config.phoneDndToWatch -> "手机 → 手表"
                config.syncEnabled && config.theaterModeSync -> "影院联动中"
                config.wearingAutoMutePhone -> "戴表静音中"
                else -> "方向未开启"
            }
            val modeTags = buildList {
                if (config.syncEnabled) add(shortDndLevelLabel(config.dndLevel.label))
                if (config.theaterModeSync) add("影院")
                if (config.wearingAutoMutePhone) add("戴表静音")
            }
            val dndDetail = if (modeTags.isNotEmpty()) {
                modeTags.joinToString(" · ")
            } else {
                "勿扰 · 影院 · 戴表静音"
            }

            val clockEnabledCount = listOf(
                config.alarmSync,
                config.timerSyncEnabled,
                config.worldClockSyncEnabled,
                config.calendarEnhanceEnabled,
            ).count { it }
            val clockValue = when (clockEnabledCount) {
                4 -> "全套时钟日历"
                0 -> "未开启同步"
                else -> "已启用 $clockEnabledCount 项"
            }

            val dndCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.syncEnabled && config.sleepToDnd) add(SyncConfig.KEY_SLEEP_TO_DND)
                    if (config.syncEnabled && config.watchDndToDnd) add(SyncConfig.KEY_WATCH_DND_TO_DND)
                    if (config.syncEnabled && config.phoneDndToWatch) add(SyncConfig.KEY_PHONE_DND_TO_WATCH)
                    if (config.theaterModeSync) add(SyncConfig.KEY_THEATER_MODE_SYNC)
                },
            )
            val clockCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.alarmSync) add(SyncConfig.KEY_ALARM_SYNC)
                    if (config.timerSyncEnabled) add(SyncConfig.KEY_TIMER_SYNC_ENABLED)
                    if (config.worldClockSyncEnabled) add(SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED)
                    if (config.calendarEnhanceEnabled) add(SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED)
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CapabilityTile(
                    title = "勿扰与模式",
                    value = dndValue,
                    detail = dndDetail,
                    icon = MiuixIcons.VolumeOff,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = if (dndCompatWarning) "兼容异常" else if (dndActive) "运行中" else "已暂停",
                    statusActive = dndActive && !dndCompatWarning,
                    statusWarning = dndCompatWarning,
                    onClick = onOpenDndSync,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CapabilityTile(
                    title = "时钟与日历",
                    value = clockValue,
                    detail = "闹钟 · 倒计时 · 世界时钟 · 日历",
                    icon = MiuixIcons.Alarm,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = if (clockCompatWarning) "兼容异常" else "$clockEnabledCount/4",
                    statusActive = clockEnabledCount > 0 && !clockCompatWarning,
                    statusWarning = clockCompatWarning,
                    onClick = onOpenAlarmSync,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // Row 2: 21-Type Health Bridge + Ecosystem Unlocks & Companion Tools
        item(key = "capability_row_2") {
            val healthCategoryCount = state.totalHealthCategoryCount
            val healthCompatWarning = config.miHealthSync && hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = listOf(SyncConfig.KEY_MI_HEALTH_SYNC),
            )
            val healthError = (config.miHealthSync &&
                (health.lastImportOk == false || health.lastAutoSyncOk == false)) || healthCompatWarning
            val healthStatusText = when {
                healthCompatWarning -> "兼容异常"
                healthError -> "异常"
                config.miHealthSync && config.healthAutoSync -> "自动静默"
                config.miHealthSync -> "仅手动"
                else -> "未开启"
            }
            val healthValue = when {
                !config.miHealthSync -> "桥接已关闭"
                healthError -> "最近同步异常"
                health.totalQueueRecords > 0 -> "待同步 ${health.totalQueueRecords} 条"
                else -> "$healthCategoryCount 项健康全桥接"
            }
            val healthDetail = when {
                !config.miHealthSync -> "支持 $healthCategoryCount 项三星→小米健康"
                config.healthAutoSync -> "$healthCategoryCount 项 · ${formatHealthIntervalShort(config.healthSyncIntervalMin)}"
                else -> "$healthCategoryCount 项 · 手动触发写入"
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
                unlockCount == totalUnlocks && companionToolsCount > 0 -> "全套解锁 + $companionToolsCount 工具"
                unlockCount > 0 && companionToolsCount > 0 -> "解锁 $unlockCount · 工具 $companionToolsCount"
                unlockCount > 0 -> "已解锁 $unlockCount/$totalUnlocks 项"
                companionToolsCount > 0 -> "已开 $companionToolsCount 项手表工具"
                else -> "未启用生态扩展"
            }

            val ecoCompatWarning = hasPillarCompatWarning(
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
                    if (config.voiceRecorderEnhanceEnabled) add(SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED)
                    if (config.cameraControllerEnabled) add(SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED)
                },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CapabilityTile(
                    title = "健康桥接",
                    value = healthValue,
                    detail = healthDetail,
                    icon = MiuixIcons.Favorites,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = healthStatusText,
                    statusActive = config.miHealthSync && !healthError,
                    statusWarning = healthError,
                    onClick = onOpenHealthBridge,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CapabilityTile(
                    title = "生态与工具",
                    value = unlockValue,
                    detail = "解锁 · 相机 · 录音",
                    icon = MiuixIcons.Unlock,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = if (ecoCompatWarning) "兼容异常" else "$ecoEnabledCount/$ecoTotalCount",
                    statusActive = ecoEnabledCount > 0 && !ecoCompatWarning,
                    statusWarning = ecoCompatWarning,
                    onClick = onOpenUnlocks,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // Row 3: Full-width Root Process Keep-Alive & Wi-Fi Sync Guardian Strip
        item(key = "capability_row_keepalive") {
            val kaActive = state.isRootGranted && ka.config.enabled
            val kaWarning = !state.isRootGranted || ka.frozenCount > 0
            val wifiSuffix = if (config.wifiConfigSyncEnabled) {
                if (state.wifiSync.lastSyncedCount > 0) {
                    " · Wi-Fi 已同步 ${state.wifiSync.lastSyncedCount} 组"
                } else {
                    " · Wi-Fi 同步已开"
                }
            } else {
                ""
            }
            val (kaBadge, kaFg, kaBg, kaDot) = when {
                !state.isRootGranted -> KeepAliveBadge("需 Root", colors.warning, colors.warningContainer, null)
                ka.frozenCount > 0 -> KeepAliveBadge("存在冻结", colors.warning, colors.warningContainer, colors.warning)
                kaActive && ka.totalCount > 0 -> KeepAliveBadge(
                    "守护中 · ${ka.runningCount}/${ka.totalCount}",
                    colors.primary,
                    colors.primaryContainer,
                    colors.primary,
                )
                kaActive -> KeepAliveBadge("守护中", colors.primary, colors.primaryContainer, colors.primary)
                else -> KeepAliveBadge("未开启", colors.inkTertiary, colors.well, null)
            }
            val kaSubtitle = when {
                !state.isRootGranted -> "授予 Root 后可开启进程保活、Wi-Fi 密码同步与防冻结加固"
                ka.frozenCount > 0 -> "检测到 ${ka.frozenCount} 个目标被冻结，点按立即解冻加固"
                kaActive && ka.totalCount > 0 -> "核心进程 ${ka.coreRunningCount}/${ka.coreTargets.size} 存活 · OOM ${ka.oomProtectedCount} 项$wifiSuffix"
                kaActive -> "Doze 白名单 · 活跃分组 · OOM -700$wifiSuffix"
                else -> "进程保活、手表电量焦点通知与 Root Wi-Fi 密码同步"
            }

            SurfaceCard(
                cornerRadius = WearBridgeTokens.TileRadius,
                borderColor = when {
                    ka.frozenCount > 0 -> colors.warning.copy(alpha = 0.35f)
                    kaActive -> colors.primary.copy(alpha = if (colors.isDark) 0.30f else 0.22f)
                    else -> colors.cardBorder
                },
                contentPadding = PaddingValues(14.dp),
                onClick = onOpenKeepAlive,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    IconBadge(
                        icon = MiuixIcons.Background,
                        contentColor = if (kaActive || !kaWarning) colors.primary else colors.warning,
                        containerColor = if (kaActive || !kaWarning) colors.primaryContainer else colors.warningContainer,
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "保活与 Wi-Fi 同步",
                            style = type.tileTitle,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = kaSubtitle,
                            style = type.caption,
                            color = if (ka.frozenCount > 0) colors.warning else colors.inkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusPill(
                        text = kaBadge,
                        contentColor = kaFg,
                        containerColor = kaBg,
                        dotColor = kaDot,
                    )
                    Icon(
                        imageVector = MiuixIcons.ChevronForward,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = colors.inkTertiary,
                    )
                }
            }
        }

        item(key = "telemetry_header") {
            SectionHeader(title = "联动遥测与动态")
        }

        item(key = "trend_card") {
            SyncTrendCard(days = state.weeklyTrend)
        }

        item(key = "timeline_card") {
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

private data class KeepAliveBadge(
    val text: String,
    val fg: androidx.compose.ui.graphics.Color,
    val bg: androidx.compose.ui.graphics.Color,
    val dot: androidx.compose.ui.graphics.Color?,
)

private fun shortDndLevelLabel(full: String): String = when {
    full.contains("优先") -> "优先打扰"
    full.contains("闹钟") -> "仅限闹钟"
    else -> "完全静音"
}

private fun formatHealthIntervalShort(minutes: Int): String = when {
    minutes <= 0 -> "仅事件自动触发"
    minutes < 60 -> "每 $minutes 分钟兜底"
    minutes % 60 == 0 -> "每 ${minutes / 60} 小时兜底"
    else -> "每 $minutes 分钟兜底"
}

private fun hasPillarCompatWarning(
    compat: HookCompatUiState,
    enabledSwitchKeys: List<String>,
): Boolean = enabledSwitchKeys.any { key ->
    val st = compat.featureForSwitchKey(key)?.summary?.state
    st == HookAvailabilityState.INCOMPATIBLE_STATIC ||
        st == HookAvailabilityState.RUNTIME_FAILED ||
        st == HookAvailabilityState.DEGRADED
}
