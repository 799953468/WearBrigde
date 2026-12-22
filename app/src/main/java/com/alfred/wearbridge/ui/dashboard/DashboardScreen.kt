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
import com.alfred.wearbridge.ui.components.StatusPill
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
 * - Optional dismissible app update banner card (with in-app download progress & install CTA)
 * - Decoupled Dual-Zone Watch Bezel Cockpit ([BridgeHeroCard])
 * - 5-Pillar Capability Matrix (2x2 borderless tonal grid + full-width bottom bar)
 * - 7-day stacked bidirectional trend chart ([SyncTrendCard])
 * - Filterable event timeline ([EventTimelineCard])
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
                                "正在应用内下载 $percent%，已下载 $downloadedText / ${UpdateDownloader.formatByteSize(downloadState.totalBytes)}"
                            }
                            downloadState.downloadedBytes > 0L -> {
                                "正在应用内下载，已下载 $downloadedText"
                            }
                            else -> "正在连接下载服务器…"
                        }
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        val sizeText = UpdateDownloader.formatByteSize(downloadState.fileSizeBytes)
                        if (downloadState.needsInstallPermission) {
                            "安装包已就绪（$sizeText），授权安装未知应用后即可安装"
                        } else {
                            "安装包已下载完成（$sizeText），点按立即安装"
                        }
                    }

                    is UpdateDownloadState.Failed -> "应用内下载失败：${downloadState.message}"

                    UpdateDownloadState.Idle -> {
                        "当前 ${BuildConfig.VERSION_NAME} · 支持应用内直接下载更新"
                    }
                }

                SurfaceCard(
                    cornerRadius = WearBridgeTokens.CardRadius,
                    borderColor = if (downloadState is UpdateDownloadState.Failed) {
                        colors.danger.copy(
                            alpha = if (colors.isDark) {
                                0.36f
                            } else {
                                0.25f
                            },
                        )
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
                                    text = "发现新版本 ${updateInfo.tag}",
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
                                maxLines = 2,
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
                                    text = if (downloadState.needsInstallPermission) {
                                        "授权安装"
                                    } else {
                                        "立即安装"
                                    },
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
                                    text = "下载",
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

        item(key = "capability_header") {
            val allModulesReady = state.isChecked &&
                state.environment.report.requiredOk &&
                state.hookCompat.totalAutoDisabledUnits == 0 &&
                state.hookCompat.totalRuntimeFailedUnits == 0
            SectionHeader(
                title = "能力矩阵",
                trailing = if (allModulesReady) {
                    {
                        Text(
                            text = "全部模块就绪",
                            style = type.caption,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    null
                },
            )
        }

        // Row 1: DND/Modes Sync + Clock/Calendar Sync
        item(key = "capability_row_1") {
            val dndActive = (config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch || config.theaterModeSync)) ||
                config.wearingAutoMutePhone
            val dndValue = when {
                !config.syncEnabled && !config.wearingAutoMutePhone -> "总开关已暂停"
                config.syncEnabled && config.anyWatchToPhone && config.phoneDndToWatch -> "双向联动"
                config.syncEnabled && config.anyWatchToPhone -> "手表到手机"
                config.syncEnabled && config.phoneDndToWatch -> "手机到手表"
                config.syncEnabled && config.theaterModeSync -> "影院联动中"
                config.wearingAutoMutePhone -> "戴表静音中"
                else -> "方向未开启"
            }
            val modeTags = buildList {
                if (config.syncEnabled) {
                    add(shortDndLevelLabel(config.dndLevel.label))
                }
                if (config.theaterModeSync) {
                    add("影院")
                }
                if (config.wearingAutoMutePhone) {
                    add("戴表静音")
                }
            }
            val dndDetail = if (modeTags.isNotEmpty()) {
                modeTags.joinToString(" · ")
            } else {
                "勿扰 · 影院与戴表静音"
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
                    if (config.alarmSync) {
                        add(SyncConfig.KEY_ALARM_SYNC)
                    }
                    if (config.timerSyncEnabled) {
                        add(SyncConfig.KEY_TIMER_SYNC_ENABLED)
                    }
                    if (config.worldClockSyncEnabled) {
                        add(SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED)
                    }
                    if (config.calendarEnhanceEnabled) {
                        add(SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED)
                    }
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
                    icon = WearBridgeIcons.MoonSleep,
                    accentColor = if (dndActive) {
                        colors.success
                    } else {
                        colors.primary
                    },
                    accentContainer = if (dndActive) {
                        colors.successContainer
                    } else {
                        colors.primaryContainer
                    },
                    statusText = when {
                        dndCompatWarning -> "兼容异常"
                        dndActive -> "运行中"
                        else -> "已暂停"
                    },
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
                    detail = "闹钟 · Now Bar · 节假日",
                    icon = MiuixIcons.Alarm,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = if (clockCompatWarning) {
                        "兼容异常"
                    } else {
                        "$clockEnabledCount/4"
                    },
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
                healthError -> "同步异常"
                config.miHealthSync && config.healthAutoSync -> "$healthCategoryCount 类"
                config.miHealthSync -> "仅手动"
                else -> "未开启"
            }
            val healthValue = when {
                !config.miHealthSync -> "桥接已关闭"
                healthError -> "最近同步异常"
                health.totalQueueRecords > 0 -> "队列 ${health.totalQueueRecords} 条待入"
                else -> "$healthCategoryCount 类全桥接"
            }
            val healthDetail = when {
                !config.miHealthSync -> "支持 $healthCategoryCount 类三星到小米健康"
                config.healthAutoSync -> "自动静默 · ${formatHealthIntervalShort(config.healthSyncIntervalMin)}"
                else -> "手动触发后台写入"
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
                unlockCount == totalUnlocks && companionToolsCount > 0 -> "全解锁 + $companionToolsCount 工具"
                unlockCount > 0 && companionToolsCount > 0 -> "解锁 $unlockCount · 工具 $companionToolsCount"
                unlockCount > 0 -> "已解锁 $unlockCount/$totalUnlocks 项"
                companionToolsCount > 0 -> "已开 $companionToolsCount 项工具"
                else -> "未启用生态扩展"
            }

            val ecoCompatWarning = hasPillarCompatWarning(
                compat = state.hookCompat,
                enabledSwitchKeys = buildList {
                    if (config.shmRegionUnlock) {
                        add(SyncConfig.KEY_SHM_REGION_UNLOCK)
                    }
                    if (config.unlockShmAgeGate) {
                        add(SyncConfig.KEY_UNLOCK_SHM_AGE_GATE)
                    }
                    if (config.shealthRegionUnlock) {
                        add(SyncConfig.KEY_SHEALTH_REGION_UNLOCK)
                    }
                    if (config.unlockSHealthAdvanced) {
                        add(SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED)
                    }
                    if (config.watchVendorSpoof) {
                        add(SyncConfig.KEY_WATCH_VENDOR_SPOOF)
                    }
                    if (config.wearableDeviceUnlock) {
                        add(SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK)
                    }
                    if (config.wearableRegionUnlock) {
                        add(SyncConfig.KEY_WEARABLE_REGION_UNLOCK)
                    }
                    if (config.spayUpdateCheckDisabled) {
                        add(SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED)
                    }
                    if (config.spaySkipAccountCheck) {
                        add(SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK)
                    }
                    if (config.voiceRecorderEnhanceEnabled) {
                        add(SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED)
                    }
                    if (config.cameraControllerEnabled) {
                        add(SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED)
                    }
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
                    icon = WearBridgeIcons.HeartPulse,
                    accentColor = colors.success,
                    accentContainer = colors.successContainer,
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
                    detail = "解锁 · 伴侣 · DirtyFrag",
                    icon = MiuixIcons.Unlock,
                    accentColor = colors.primary,
                    accentContainer = colors.primaryContainer,
                    statusText = if (ecoCompatWarning) {
                        "兼容异常"
                    } else {
                        "$ecoEnabledCount/$ecoTotalCount"
                    },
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
            }
        }

        // Row 3: Full-width Root Process Keep-Alive & Wi-Fi Sync Bar
        item(key = "capability_row_keepalive") {
            val kaActive = state.isRootGranted && ka.config.enabled
            val wifiSuffix = if (config.wifiConfigSyncEnabled) {
                if (state.wifiSync.lastSyncedCount > 0) {
                    " · Wi-Fi ${state.wifiSync.lastSyncedCount} 组"
                } else {
                    " · Wi-Fi 同步已开"
                }
            } else {
                ""
            }
            val kaStatusText = when {
                !state.isRootGranted -> "需 Root"
                ka.frozenCount > 0 -> "${ka.frozenCount} 冻结"
                kaActive && ka.totalCount > 0 -> "守护 ${ka.runningCount}/${ka.totalCount}"
                kaActive -> "守护中"
                else -> "未开启"
            }
            val kaIconTint = when {
                !state.isRootGranted || ka.frozenCount > 0 -> colors.warning
                kaActive -> colors.success
                else -> colors.inkTertiary
            }
            val kaIconContainer = when {
                !state.isRootGranted || ka.frozenCount > 0 -> colors.warningContainer
                kaActive -> colors.successContainer
                else -> colors.well
            }
            val kaPillContent = when {
                !state.isRootGranted || ka.frozenCount > 0 -> colors.onWarningContainer
                kaActive -> colors.onSuccessContainer
                else -> colors.inkTertiary
            }
            val kaPillContainer = when {
                !state.isRootGranted || ka.frozenCount > 0 -> colors.warningContainer
                kaActive -> colors.successContainer
                else -> colors.well
            }
            val kaSubtitle = when {
                !state.isRootGranted -> "授予 Root 后可开启进程保活、Wi-Fi 密码同步与防冻结加固"
                ka.frozenCount > 0 -> "检测到 ${ka.frozenCount} 个目标被冻结，点按立即解冻加固"
                kaActive && ka.totalCount > 0 -> {
                    "核心 ${ka.coreRunningCount}/${ka.coreTargets.size} · OOM -700 加固 ${ka.oomProtectedCount} 项$wifiSuffix"
                }
                kaActive -> "Doze 白名单 · 活跃分组 · OOM -700$wifiSuffix"
                else -> "进程保活、手表电量焦点通知与 Root Wi-Fi 密码同步"
            }

            SurfaceCard(
                cornerRadius = WearBridgeTokens.TileRadius,
                borderColor = if (ka.frozenCount > 0) {
                    colors.warning.copy(
                        alpha = if (colors.isDark) {
                            0.36f
                        } else {
                            0.28f
                        },
                    )
                } else {
                    Color.Transparent
                },
                contentPadding = PaddingValues(14.dp),
                onClick = onOpenKeepAlive,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconBadge(
                        icon = WearBridgeIcons.ProcessGuard,
                        contentColor = kaIconTint,
                        containerColor = kaIconContainer,
                        size = 36.dp,
                        iconSize = 18.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "保活与 Wi-Fi 同步",
                            style = type.tileTitle,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = kaSubtitle,
                            style = type.caption,
                            color = if (ka.frozenCount > 0) {
                                colors.warning
                            } else {
                                colors.inkSecondary
                            },
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusPill(
                        text = kaStatusText,
                        contentColor = kaPillContent,
                        containerColor = kaPillContainer,
                        dotColor = if (kaActive || ka.frozenCount > 0 || !state.isRootGranted) {
                            kaIconTint
                        } else {
                            null
                        },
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
            SectionHeader(title = "联动趋势与事件")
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

private fun shortDndLevelLabel(full: String): String {
    return when {
        full.contains("优先") -> "优先打扰"
        full.contains("闹钟") -> "仅限闹钟"
        else -> "完全静音"
    }
}

private fun formatHealthIntervalShort(minutes: Int): String {
    return when {
        minutes <= 0 -> "事件触发"
        minutes < 60 -> "每 $minutes 分钟兜底"
        minutes % 60 == 0 -> "每 ${minutes / 60} 小时兜底"
        else -> "每 $minutes 分钟兜底"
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
