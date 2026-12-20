package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Background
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
 * Root Process Keep-Alive Guardian segment ("进程保活"):
 * - Left-accent Guardian Header with live running/OOM/frozen mini-stats and quick actions
 * - Process monitor card with scannable flags per target process
 * - Guard policy configuration switches & cadence
 * - HyperOS / MIUI battery & autostart shortcuts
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

    val (badgeText, badgeFg, badgeBg, badgeDot) = when {
        !rootOk -> Quad("需要 Root", colors.warning, colors.warningContainer, colors.warning)
        config.enabled && ka.frozenCount > 0 -> Quad("存在冻结", colors.warning, colors.warningContainer, colors.warning)
        config.enabled && ka.totalCount > 0 -> Quad(
            "守护 ${ka.runningCount}/${ka.totalCount}",
            colors.primary,
            colors.primaryContainer,
            colors.primary,
        )
        config.enabled -> Quad("已开启", colors.primary, colors.primaryContainer, colors.primary)
        else -> Quad("未开启", colors.inkTertiary, colors.well, null)
    }

    val headerAccent = when {
        ka.frozenCount > 0 -> colors.warning
        config.enabled && rootOk -> colors.primary
        else -> colors.inkTertiary
    }
    val headerContainer = when {
        ka.frozenCount > 0 -> colors.warningContainer
        config.enabled && rootOk -> colors.primaryContainer
        else -> colors.well
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PillarHeaderCard(
            title = "Root 进程保活",
            subtitle = "Doze 白名单 / 活跃分组 / AppOps / OOM ${KeepAliveConfig.TARGET_OOM_ADJ} 防杀",
            icon = MiuixIcons.Background,
            accentColor = headerAccent,
            accentContainer = headerContainer,
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
            badgeDotColor = badgeDot,
            borderActive = (config.enabled && rootOk) || ka.frozenCount > 0,
            footer = {
                if (rootOk && ka.totalCount > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(WearBridgeTokens.ChipShape)
                            .background(colors.well)
                            .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.ChipShape)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GuardianMiniStat(
                            label = "运行中",
                            value = "${ka.runningCount}/${ka.totalCount}",
                            valueColor = if (ka.allCoreRunning) colors.primary else colors.inkPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .fillMaxHeight()
                                .background(colors.divider),
                        )
                        GuardianMiniStat(
                            label = "OOM 防杀",
                            value = "${ka.oomProtectedCount}/${ka.totalCount}",
                            valueColor = if (ka.oomProtectedCount > 0) colors.primary else colors.inkSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .fillMaxHeight()
                                .background(colors.divider),
                        )
                        GuardianMiniStat(
                            label = "已冻结",
                            value = "${ka.frozenCount}",
                            valueColor = if (ka.frozenCount > 0) colors.warning else colors.primary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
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
            },
        )

        // Live Process Monitor Card
        Column {
            SectionHeader(
                title = "受管进程实时状态",
                subtitle = if (ka.totalCount > 0) "共监测 ${ka.totalCount} 个目标应用" else null,
                trailing = {
                    if (ka.isLoading) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    }
                },
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard(
                contentPadding = PaddingValues(16.dp),
                borderColor = when {
                    ka.frozenCount > 0 -> colors.warning.copy(alpha = 0.42f)
                    config.enabled && ka.allCoreRunning -> colors.primary.copy(alpha = 0.30f)
                    else -> colors.cardBorder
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
                            Spacer(Modifier.height(10.dp))
                            CardDivider(inset = 0.dp)
                            Spacer(Modifier.height(10.dp))
                        }
                        TargetStatusRow(status = status)
                    }
                }

                if (ka.lastRunAt > 0L) {
                    val statusTint = when (ka.lastRunOk) {
                        true -> colors.primary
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

        // Keep-alive configuration controls
        Column {
            SectionHeader(title = "守护策略配置")
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                BridgeSwitchRow(
                    title = "启用 Root 进程保活",
                    summary = "自动配置 Doze 白名单、活跃分组、后台权限、MIUI 自启动并定时巡检加固",
                    checked = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(enabled = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "进程 OOM 防杀加固 (${KeepAliveConfig.TARGET_OOM_ADJ})",
                    summary = "将受保活进程 oom_score_adj 设为 ${KeepAliveConfig.TARGET_OOM_ADJ}，降低被 LMKD 回收概率",
                    checked = config.protectOom,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(protectOom = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "手表插件掉线无头拉起",
                    summary = "巡检发现手表插件进程退出时，通过后台 Provider 静默唤醒，保障勿扰与闹钟响铃提醒",
                    checked = config.autoRevivePlugin,
                    enabled = config.enabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(autoRevivePlugin = checked) })
                    },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "开机自动应用保活",
                    summary = "手机重启完成后自动恢复保活策略并重新注册守护任务",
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

        Column {
            SectionHeader(
                title = "系统省电与自启动",
                subtitle = "HyperOS / MIUI 系统级后台策略入口",
                badgeText = if (batteryOkCount == 2) "已优化" else null,
                badgeContentColor = colors.primary,
                badgeContainerColor = colors.primaryContainer,
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                BridgeActionRow(
                    title = "一键加入电池白名单",
                    summary = rootHint ?: if (batteryOkCount == 2) {
                        "本应用与插件已在 Doze 白名单（可再次应用活跃分组）"
                    } else {
                        "Doze 白名单 + 活跃待机分组 + 允许后台运行（Root）"
                    },
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.ApplyBatteryWhitelist) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "本应用省电策略",
                    summary = "在 HyperOS / MIUI 中选择「无限制」",
                    onClick = {
                        onAction(AppUiAction.OpenBatteryConfig(PackageNames.MODULE, "WearBridge"))
                    },
                )
                CardDivider()
                BridgeActionRow(
                    title = "手表插件省电策略",
                    summary = "插件无桌面图标，从此入口直接进入设置",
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
                    summary = "允许后台自启动以降低 HyperOS / MIUI 冻结延迟",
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
private fun GuardianMiniStat(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = type.metricCompact,
            color = valueColor,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
        )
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
            colors.warning,
            colors.warningContainer,
            colors.warning,
        )
        status.isRunning && status.isOomProtected -> Quad(
            "运行 adj ${status.bestOomAdj}",
            colors.primary,
            colors.primaryContainer,
            colors.primary,
        )
        status.isRunning -> Quad(
            "运行 adj ${status.bestOomAdj ?: "?"}",
            colors.primary,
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
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (status.target.tier == KeepAliveTargetTier.EXTENDED) {
                        MicroBadge(
                            text = "扩展",
                            contentColor = colors.inkSecondary,
                            containerColor = colors.well,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = status.target.packageName,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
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
                text = if (status.inDozeWhitelist) "Doze ✓" else "Doze ✗",
                contentColor = if (status.inDozeWhitelist) colors.primary else colors.warning,
                containerColor = if (status.inDozeWhitelist) colors.primaryContainer else colors.warningContainer,
            )
            MicroBadge(
                text = "分组 ${status.standbyBucket.label}",
                contentColor = if (status.standbyBucket.isOptimal) colors.primary else colors.warning,
                containerColor = if (status.standbyBucket.isOptimal) colors.primaryContainer else colors.warningContainer,
            )
            MicroBadge(
                text = if (status.backgroundAllowed) "后台 ✓" else "后台 ✗",
                contentColor = if (status.backgroundAllowed) colors.primary else colors.warning,
                containerColor = if (status.backgroundAllowed) colors.primaryContainer else colors.warningContainer,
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

private fun formatKeepAliveTime(epochMs: Long): String =
    keepAliveTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
