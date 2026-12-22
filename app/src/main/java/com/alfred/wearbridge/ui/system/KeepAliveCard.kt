package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.keepalive.KeepAliveConfig
import com.alfred.wearbridge.data.keepalive.KeepAliveTargetTier
import com.alfred.wearbridge.data.keepalive.TargetKeepAliveStatus
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val GuardIntervalOptions = KeepAliveConfig.GUARD_INTERVAL_CHOICES.map { (minutes, label) ->
    ChoiceOption(minutes, label)
}

private val keepAliveTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * Root Process Keep-Alive Guardian console ("进程保活与防冻结"):
 * - Top KPI strip (运行中 / OOM 防杀 / 已冻结) + action bar (立即执行保活 / 刷新 / 恢复默认)
 * - Managed process live status cards with Doze 白名单 / Bucket / adj -700 pills
 * - Guard policy configuration switches (5 switches + patrol interval) with full summaries
 * - System battery & autostart 4-entry shortcut card
 */
@Composable
fun KeepAliveCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val ka = state.keepAlive
    val config = ka.config
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"
    val batteryOkCount = listOf(CheckItem.BATTERY_APP, CheckItem.BATTERY_PLUGIN)
        .count { report[it] == true }
    var showRestoreConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        // Top 3-metric KPI strip + action bar
        SurfaceCard(
            cornerRadius = WearBridgeTokens.CardRadius,
            borderColor = if (ka.frozenCount > 0) {
                colors.warning.copy(alpha = if (colors.isDark) 0.36f else 0.28f)
            } else {
                Color.Transparent
            },
            contentPadding = PaddingValues(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GuardianKpiTile(
                    label = "运行中",
                    value = if (rootOk && ka.totalCount > 0) "${ka.runningCount}/${ka.totalCount}" else "--",
                    valueColor = when {
                        !rootOk || ka.totalCount == 0 -> colors.inkTertiary
                        ka.allCoreRunning -> colors.onSuccessContainer
                        else -> colors.inkPrimary
                    },
                    modifier = Modifier.weight(1f),
                )
                GuardianKpiTile(
                    label = "OOM\u00A0防杀",
                    value = if (rootOk && ka.totalCount > 0) "${ka.oomProtectedCount}/${ka.totalCount}" else "--",
                    valueColor = when {
                        !rootOk || ka.totalCount == 0 -> colors.inkTertiary
                        ka.oomProtectedCount > 0 -> colors.primary
                        else -> colors.inkSecondary
                    },
                    modifier = Modifier.weight(1f),
                )
                GuardianKpiTile(
                    label = "已冻结",
                    value = if (rootOk && ka.totalCount > 0) "${ka.frozenCount}" else "--",
                    valueColor = when {
                        !rootOk || ka.totalCount == 0 -> colors.inkTertiary
                        ka.frozenCount > 0 -> colors.onWarningContainer
                        else -> colors.onSuccessContainer
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionChip(
                    text = "立即执行保活",
                    prominent = rootOk,
                    enabled = canRoot,
                    accentColor = colors.primary,
                    onClick = { onAction(AppUiAction.ApplyKeepAliveNow) },
                )
                ActionChip(
                    text = if (ka.isLoading) "刷新中…" else "刷新",
                    icon = MiuixIcons.Refresh,
                    enabled = rootOk && !ka.isLoading,
                    accentColor = colors.inkSecondary,
                    onClick = { onAction(AppUiAction.RefreshKeepAliveStatus) },
                )
                ActionChip(
                    text = "恢复默认",
                    enabled = canRoot,
                    accentColor = colors.danger,
                    onClick = { showRestoreConfirm = true },
                )
            }
        }

        // Managed process live status cards
        Column {
            SectionHeader(
                title = "受管进程实时状态",
                subtitle = if (ka.totalCount > 0) "共监测 ${ka.totalCount} 个目标进程" else null,
                trailing = {
                    if (ka.isLoading) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    } else if (ka.lastRunAt > 0L) {
                        Text(
                            text = "上次 ${formatKeepAliveTime(ka.lastRunAt)}",
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard(
                contentPadding = PaddingValues(16.dp),
                borderColor = if (ka.frozenCount > 0) {
                    colors.warning.copy(alpha = if (colors.isDark) 0.36f else 0.28f)
                } else {
                    Color.Transparent
                },
            ) {
                if (!rootOk) {
                    Text(
                        text = "授予 Root 权限后，可实时查看核心进程存活、OOM 优先级与冻结状态，并自动执行保活加固。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                } else if (!ka.hasChecked && ka.isLoading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                        Text(
                            text = "正在检测核心进程与保活策略状态…",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    }
                } else if (ka.targets.isEmpty()) {
                    Text(
                        text = "尚未获取进程状态，点按上方「刷新」或「立即执行保活」开始检测。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                } else {
                    ka.targets.forEachIndexed { index, status ->
                        if (index > 0) {
                            Spacer(Modifier.height(12.dp))
                            CardDivider(inset = 0.dp)
                            Spacer(Modifier.height(12.dp))
                        }
                        TargetStatusRow(status = status)
                    }
                }

                if (ka.lastRunAt > 0L) {
                    val statusTint = when (ka.lastRunOk) {
                        true -> colors.success
                        false -> colors.danger
                        null -> colors.inkSecondary
                    }
                    Spacer(Modifier.height(12.dp))
                    CardDivider(inset = 0.dp)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(statusTint, CircleShape),
                        )
                        Text(
                            text = formatKeepAliveTime(ka.lastRunAt),
                            style = type.monoMeta,
                            color = statusTint,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = ka.lastRunSummary?.takeIf { it.isNotBlank() }
                                ?: if (ka.lastRunOk == false) "保活执行异常" else "已完成保活加固",
                            modifier = Modifier.weight(1f),
                            style = type.caption,
                            color = statusTint,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Guard policy configuration switches
        Column {
            SectionHeader(
                title = "守护策略配置",
                badgeText = if (!rootOk) "需 Root" else null,
                badgeContentColor = colors.onWarningContainer,
                badgeContainerColor = colors.warningContainer,
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeSwitchRow(
                    title = "启用 Root 保活守护",
                    summary = "解除墓碑冻结、自动配置 Doze 白名单、活跃分组、后台权限并定时巡检加固",
                    checked = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(enabled = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "OOM ${KeepAliveConfig.TARGET_OOM_ADJ} 进程防杀",
                    summary = "将受保活进程 oom_score_adj 设为 ${KeepAliveConfig.TARGET_OOM_ADJ}，显著降低被 LMKD 内存回收概率",
                    checked = config.protectOom,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(protectOom = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "手表插件掉线无头拉起",
                    summary = "巡检检测到手表插件被杀退出时，通过后台 Provider 无界面静默唤醒，保障勿扰与闹钟提醒",
                    checked = config.autoRevivePlugin,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(autoRevivePlugin = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "开机自动应用保活",
                    summary = "系统重启完成后自动加固全部受管进程并重新注册定时巡检任务",
                    checked = config.applyOnBoot,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(applyOnBoot = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "同时保活扩展关联应用",
                    summary = "额外覆盖已安装的三星健康、小米运动健康与系统时钟",
                    checked = config.includeExtendedApps,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(includeExtendedApps = checked) })
                    },
                )
                CardDivider()
                ChoiceChipsRow(
                    title = "定时巡检加固周期",
                    summary = "通过系统 JobScheduler 低耗巡检（无常驻通知栏），定期解冻并复写 OOM 优先级",
                    options = GuardIntervalOptions,
                    selected = config.guardIntervalMin,
                    enabled = config.enabled,
                    accentColor = colors.primary,
                    onSelect = { minutes ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(guardIntervalMin = minutes) })
                    },
                )
            }
        }

        InlineCallout(
            text = "手表插件常驻是勿扰联动与闹钟响铃推送到手表的前提。在 HyperOS / MIUI 上建议配合下方「省电策略 -> 无限制」与「自启动管理」使用。",
            tone = CalloutTone.INFO,
            icon = MiuixIcons.Info,
        )

        // System battery & autostart 4-entry shortcut card
        Column {
            SectionHeader(
                title = "系统省电与自启动",
                subtitle = "HyperOS / MIUI 系统级后台策略快捷入口",
                badgeText = if (batteryOkCount == 2) "已优化" else null,
                badgeContentColor = colors.onSuccessContainer,
                badgeContainerColor = colors.successContainer,
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeActionRow(
                    title = "一键加入电池白名单",
                    summary = rootHint ?: if (batteryOkCount == 2) {
                        "本应用与手表插件已在 Doze 白名单（点按可再次应用活跃分组）"
                    } else {
                        "Doze 白名单 + 活跃待机分组 + 允许后台运行（需 Root）"
                    },
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.ApplyBatteryWhitelist) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "本应用省电策略",
                    summary = "在 HyperOS / MIUI 省电策略中选择「无限制」",
                    onClick = {
                        onAction(AppUiAction.OpenBatteryConfig(PackageNames.MODULE, "WearBridge"))
                    },
                )
                CardDivider()
                BridgeActionRow(
                    title = "手表插件省电策略",
                    summary = "手表插件无桌面图标，从此入口直接进入系统省电设置",
                    onClick = {
                        onAction(
                            AppUiAction.OpenBatteryConfig(
                                report.pluginPackage,
                                "Galaxy Wearable 插件",
                            ),
                        )
                    },
                )
                CardDivider()
                BridgeActionRow(
                    title = "自启动管理",
                    summary = "允许后台自启动以降低 HyperOS / MIUI 墓碑冻结延迟",
                    onClick = { onAction(AppUiAction.OpenAutostart) },
                )
            }
        }
    }

    ConfirmDialog(
        show = showRestoreConfirm,
        title = "恢复系统默认策略？",
        summary = "将关闭 Root 进程保活定时守护，并把受管应用的 Doze 白名单、待机分组与后台运行 AppOps 恢复为系统默认（不会强杀运行中的进程）。",
        confirmText = "确认恢复",
        onConfirm = {
            showRestoreConfirm = false
            onAction(AppUiAction.RestoreKeepAliveDefaults)
        },
        onDismiss = { showRestoreConfirm = false },
    )
}

@Composable
private fun GuardianKpiTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    TonalWell(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.WellRadius,
        containerColor = colors.well,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = type.metricValue,
                color = valueColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                style = type.caption,
                color = colors.inkSecondary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TargetStatusRow(
    status: TargetKeepAliveStatus,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val (pillText, pillFg, pillBg, dotColor) = when {
        status.isFrozen -> Quad(
            "已冻结",
            colors.onWarningContainer,
            colors.warningContainer,
            colors.warning,
        )

        status.isRunning && status.isOomProtected -> Quad(
            "运行 · adj ${status.bestOomAdj}",
            colors.onSuccessContainer,
            colors.successContainer,
            colors.success,
        )

        status.isRunning -> Quad(
            "运行 · adj ${status.bestOomAdj ?: "?"}",
            colors.onPrimaryContainer,
            colors.primaryContainer,
            colors.primary,
        )

        else -> Quad(
            "未运行",
            colors.inkTertiary,
            colors.well,
            null,
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = status.target.label,
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.tileTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    MicroBadge(
                        text = if (status.target.tier == KeepAliveTargetTier.CORE) "核心" else "扩展",
                        contentColor = if (status.target.tier == KeepAliveTargetTier.CORE) {
                            colors.onPrimaryContainer
                        } else {
                            colors.inkSecondary
                        },
                        containerColor = if (status.target.tier == KeepAliveTargetTier.CORE) {
                            colors.primaryContainer
                        } else {
                            colors.well
                        },
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = status.target.packageName,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            StatusPill(
                text = pillText,
                contentColor = pillFg,
                containerColor = pillBg,
                dotColor = dotColor,
            )
        }

        Spacer(Modifier.height(8.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MicroBadge(
                text = if (status.inDozeWhitelist) "Doze 白名单" else "Doze 未加白",
                contentColor = if (status.inDozeWhitelist) colors.onSuccessContainer else colors.onWarningContainer,
                containerColor = if (status.inDozeWhitelist) colors.successContainer else colors.warningContainer,
            )
            MicroBadge(
                text = "Bucket ${status.standbyBucket.label}",
                contentColor = if (status.standbyBucket.isOptimal) colors.onPrimaryContainer else colors.onWarningContainer,
                containerColor = if (status.standbyBucket.isOptimal) colors.primaryContainer else colors.warningContainer,
            )
            MicroBadge(
                text = if (status.backgroundAllowed) "后台允许" else "后台受限",
                contentColor = if (status.backgroundAllowed) colors.onSuccessContainer else colors.onWarningContainer,
                containerColor = if (status.backgroundAllowed) colors.successContainer else colors.warningContainer,
            )
            if (status.processes.size > 1) {
                MicroBadge(
                    text = "${status.processes.size} 进程",
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

private fun formatKeepAliveTime(epochMs: Long): String {
    return keepAliveTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
