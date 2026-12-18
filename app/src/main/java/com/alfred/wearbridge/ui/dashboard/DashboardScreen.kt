package com.alfred.wearbridge.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.config.SyncConfig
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
                val bannerAccent = if (isBetaUpdate) colors.warning else colors.primary
                val bannerAccentContainer = if (isBetaUpdate) colors.warningContainer else colors.primaryContainer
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
                                text = "当前 ${BuildConfig.VERSION_NAME} · ${if (isBetaUpdate) "测试版预发布" else "正式版"} · 点按查看更新说明",
                                style = type.caption,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        ActionChip(
                            text = "忽略",
                            icon = MiuixIcons.Close,
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.DismissUpdateBanner) },
                        )
                        ActionChip(
                            text = "查看更新",
                            prominent = true,
                            accentColor = bannerAccent,
                            onClick = onOpenReleaseNotes,
                        )
                    }
                }
            }
        }

        item(key = "bridge_hero") {
            BridgeHeroCard(
                state = state,
                onOpenSetup = onOpenSetup,
            )
        }

        item(key = "capability_header") {
            SectionHeader(
                title = "手表能力矩阵",
                subtitle = "点按进入对应配置与实时监控",
            )
        }

        // Row 1: Sleep/DND Sync + Alarm Sync
        item(key = "capability_row_1") {
            val dndActive = config.syncEnabled && (config.anyWatchToPhone || config.phoneDndToWatch)
            val dndValue = when {
                !config.syncEnabled -> "总开关已暂停"
                config.anyWatchToPhone && config.phoneDndToWatch -> "双向联动"
                config.anyWatchToPhone -> "手表 → 手机"
                config.phoneDndToWatch -> "手机 → 手表"
                else -> "方向未开启"
            }
            val dndDetail = "${shortDndLevelLabel(config.dndLevel.label)} · 延迟 ${formatDelayShort(config.offDelayMs)}"

            val alarmValue = when {
                !config.alarmSync -> "未开启同步"
                config.alarmAlertSync && config.alarmWatchControl -> "响铃 + 双向控制"
                config.alarmAlertSync -> "列表 + 响铃提醒"
                config.alarmWatchControl -> "列表 + 手表控制"
                else -> "仅同步列表"
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CapabilityTile(
                    title = "勿扰与睡眠",
                    value = dndValue,
                    detail = dndDetail,
                    icon = MiuixIcons.VolumeOff,
                    accentColor = colors.watchToPhone,
                    accentContainer = colors.watchToPhoneContainer,
                    statusText = if (dndActive) "运行中" else "已暂停",
                    statusActive = dndActive,
                    onClick = onOpenDndSync,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CapabilityTile(
                    title = "闹钟同步",
                    value = alarmValue,
                    detail = "小米时钟 ↔ 手表闹钟",
                    icon = MiuixIcons.Alarm,
                    accentColor = colors.phoneToWatch,
                    accentContainer = colors.phoneToWatchContainer,
                    statusText = if (config.alarmSync) "已开启" else "已关闭",
                    statusActive = config.alarmSync,
                    onClick = onOpenAlarmSync,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // Row 2: Health Bridge + Ecosystem Unlocks
        item(key = "capability_row_2") {
            val healthError = config.miHealthSync &&
                (health.lastImportOk == false || health.lastAutoSyncOk == false)
            val healthStatusText = when {
                healthError -> "异常"
                config.miHealthSync && config.healthAutoSync -> "自动静默"
                config.miHealthSync -> "仅手动"
                else -> "未开启"
            }
            val healthValue = when {
                !config.miHealthSync -> "桥接已关闭"
                healthError -> "最近同步异常"
                health.totalQueueRecords > 0 -> "待同步 ${health.totalQueueRecords} 条"
                else -> "三星 → 小米健康"
            }
            val healthDetail = when {
                !config.miHealthSync -> "点击配置导出链路"
                config.healthAutoSync -> formatHealthIntervalShort(config.healthSyncIntervalMin)
                else -> "手动触发导出写入"
            }

            val unlockCount = state.enabledUnlockCount
            val unlockValue = when (unlockCount) {
                SyncConfig.TOTAL_UNLOCK_SWITCHES -> "全套生态已解锁"
                0 -> "未启用解锁"
                else -> "已启用 $unlockCount 项"
            }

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
                    accentColor = colors.healthAccent,
                    accentContainer = colors.healthAccentContainer,
                    statusText = healthStatusText,
                    statusActive = config.miHealthSync && !healthError,
                    statusWarning = healthError,
                    onClick = onOpenHealthBridge,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
                CapabilityTile(
                    title = "生态解锁",
                    value = unlockValue,
                    detail = "伪装 · ECG/血压 · 智能卡",
                    icon = MiuixIcons.Unlock,
                    accentColor = colors.unlockAccent,
                    accentContainer = colors.unlockAccentContainer,
                    statusText = "$unlockCount/${SyncConfig.TOTAL_UNLOCK_SWITCHES}",
                    statusActive = unlockCount > 0,
                    onClick = onOpenUnlocks,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }

        // Row 3: Full-width Root Process Keep-Alive Guardian Strip
        item(key = "capability_row_keepalive") {
            val kaActive = state.isRootGranted && ka.config.enabled
            val kaWarning = !state.isRootGranted || ka.frozenCount > 0
            val (kaBadge, kaFg, kaBg, kaDot) = when {
                !state.isRootGranted -> KeepAliveBadge("需 Root", colors.warning, colors.warningContainer, null)
                ka.frozenCount > 0 -> KeepAliveBadge("存在冻结", colors.warning, colors.warningContainer, colors.warning)
                kaActive && ka.totalCount > 0 -> KeepAliveBadge(
                    "守护中 · ${ka.runningCount}/${ka.totalCount}",
                    colors.bridgeActive,
                    colors.bridgeActiveContainer,
                    colors.bridgeActive,
                )
                kaActive -> KeepAliveBadge("守护中", colors.bridgeActive, colors.bridgeActiveContainer, colors.bridgeActive)
                else -> KeepAliveBadge("未开启", colors.inkTertiary, colors.well, null)
            }
            val kaSubtitle = when {
                !state.isRootGranted -> "授予 Root 后可防止手表插件被系统冻结与杀后台"
                ka.frozenCount > 0 -> "检测到 ${ka.frozenCount} 个目标被冻结，点按立即解冻加固"
                kaActive && ka.totalCount > 0 -> "核心进程 ${ka.coreRunningCount}/${ka.coreTargets.size} 存活 · OOM 防杀 ${ka.oomProtectedCount} 项"
                kaActive -> "Doze 白名单 · 活跃分组 · OOM -700 自动巡检"
                else -> "保障手表插件常驻，避免勿扰与闹钟提醒漏推"
            }

            SurfaceCard(
                cornerRadius = WearBridgeTokens.TileRadius,
                borderColor = when {
                    ka.frozenCount > 0 -> colors.warning.copy(alpha = 0.35f)
                    kaActive -> colors.bridgeActive.copy(alpha = if (colors.isDark) 0.30f else 0.22f)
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
                        contentColor = if (kaActive || !kaWarning) colors.bridgeActive else colors.warning,
                        containerColor = if (kaActive || !kaWarning) colors.bridgeActiveContainer else colors.warningContainer,
                        size = 38.dp,
                        iconSize = 19.dp,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Root 进程保活",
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

private fun formatDelayShort(ms: Long): String = when {
    ms <= 0L -> "立即"
    ms % 1000L == 0L -> "${ms / 1000}s"
    else -> "${ms / 1000.0}s"
}

private fun formatHealthIntervalShort(minutes: Int): String = when {
    minutes <= 0 -> "仅事件自动触发"
    minutes < 60 -> "每 $minutes 分钟兜底"
    minutes % 60 == 0 -> "每 ${minutes / 60} 小时兜底"
    else -> "每 $minutes 分钟兜底"
}
