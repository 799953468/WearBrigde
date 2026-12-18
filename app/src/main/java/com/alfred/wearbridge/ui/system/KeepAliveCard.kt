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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.data.keepalive.KeepAliveConfig
import com.alfred.wearbridge.data.keepalive.KeepAliveTargetTier
import com.alfred.wearbridge.data.keepalive.TargetKeepAliveStatus
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val GuardIntervalOptions = KeepAliveConfig.GUARD_INTERVAL_CHOICES.map { (minutes, label) ->
    ChoiceOption(minutes, label)
}

private val keepAliveTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

/**
 * Root Process Keep-Alive panel for the System screen:
 * - Live process liveness, OOM score, cgroup freeze state, and Doze/Standby/AppOps readiness
 * - Master toggle, OOM -700 protection, headless watch-plugin revival, boot auto-apply,
 *   extended app scope, and JobScheduler periodic guard cadence
 * - One-tap immediate enforcement and confirmed clean restoration to system defaults
 */
@Composable
fun KeepAliveCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val ka = state.keepAlive
    val config = ka.config
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    var showRestoreConfirm by remember { mutableStateOf(false) }

    val (badgeText, badgeFg, badgeBg) = when {
        !rootOk -> Triple("需要 Root", colors.warning, colors.warningContainer)
        config.enabled && ka.frozenCount > 0 -> Triple("存在冻结", colors.warning, colors.warningContainer)
        config.enabled && ka.totalCount > 0 && ka.allCoreRunning -> Triple(
            "守护中 · ${ka.runningCount}/${ka.totalCount}",
            colors.bridgeActive,
            colors.bridgeActiveContainer,
        )
        config.enabled && ka.totalCount > 0 -> Triple(
            "守护中 · ${ka.runningCount}/${ka.totalCount}",
            colors.primary,
            colors.primaryContainer,
        )
        config.enabled -> Triple("已开启", colors.bridgeActive, colors.bridgeActiveContainer)
        else -> Triple("未开启", colors.inkTertiary, colors.well)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SectionHeader(
            title = "Root 进程保活",
            subtitle = "Doze 白名单 · 活跃分组 · AppOps · OOM 防杀",
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
            trailing = {
                if (ka.isLoading) {
                    InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                } else {
                    ActionChip(
                        text = "刷新",
                        icon = MiuixIcons.Refresh,
                        enabled = rootOk && !ka.isLoading,
                        onClick = { onAction(AppUiAction.RefreshKeepAliveStatus) },
                    )
                }
            },
        )

        // Live target process status + immediate actions
        SurfaceCard(
            contentPadding = PaddingValues(16.dp),
            borderColor = when {
                config.enabled && ka.allCoreRunning -> colors.bridgeActive.copy(alpha = 0.35f)
                ka.frozenCount > 0 -> colors.warning.copy(alpha = 0.35f)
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
                    text = "尚未获取进程状态，点按右上角「刷新」或下方「立即执行保活」开始检测。",
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
            } else {
                ka.targets.forEachIndexed { index, status ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 10.dp),
                            thickness = 0.5.dp,
                            color = colors.divider,
                        )
                    }
                    TargetStatusRow(status = status)
                }
            }

            if (ka.lastRunAt > 0L) {
                val statusTint = when (ka.lastRunOk) {
                    true -> colors.bridgeActive
                    false -> colors.danger
                    null -> colors.inkSecondary
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(thickness = 0.5.dp, color = colors.divider)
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

            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionChip(
                    text = "立即执行保活",
                    prominent = rootOk,
                    enabled = canRoot,
                    accentColor = colors.bridgeActive,
                    onClick = { onAction(AppUiAction.ApplyKeepAliveNow) },
                )
                ActionChip(
                    text = "恢复默认策略",
                    enabled = canRoot,
                    accentColor = colors.danger,
                    onClick = { showRestoreConfirm = true },
                )
            }
        }

        // Keep-alive configuration controls
        SurfaceCard {
            SwitchPreference(
                title = "启用 Root 进程保活",
                summary = "自动配置 Doze 白名单、活跃分组、后台权限、MIUI 自启动并定时巡检加固",
                checked = config.enabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(enabled = checked) })
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
            SwitchPreference(
                title = "进程 OOM 防杀加固 (${KeepAliveConfig.TARGET_OOM_ADJ})",
                summary = "将受保活进程 oom_score_adj 设为 ${KeepAliveConfig.TARGET_OOM_ADJ}，降低被 LMKD 回收概率",
                checked = config.protectOom,
                enabled = config.enabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(protectOom = checked) })
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
            SwitchPreference(
                title = "手表插件掉线无头拉起",
                summary = "巡检发现手表插件进程退出时，通过后台 Provider 静默唤醒，保障勿扰与闹钟响铃提醒",
                checked = config.autoRevivePlugin,
                enabled = config.enabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(autoRevivePlugin = checked) })
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
            SwitchPreference(
                title = "开机自动应用保活",
                summary = "手机重启完成后自动恢复保活策略并重新注册守护任务",
                checked = config.applyOnBoot,
                enabled = config.enabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(applyOnBoot = checked) })
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
            SwitchPreference(
                title = "同时保活扩展关联应用",
                summary = "额外覆盖已安装的三星健康、小米运动健康与系统时钟",
                checked = config.includeExtendedApps,
                enabled = config.enabled,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(includeExtendedApps = checked) })
                },
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
            ChoiceChipsRow(
                title = "定时巡检加固周期",
                summary = "通过系统 JobScheduler 低耗巡检（无常驻通知栏），定期解冻并复写 OOM 优先级",
                options = GuardIntervalOptions,
                selected = config.guardIntervalMin,
                enabled = config.enabled,
                accentColor = colors.bridgeActive,
                onSelect = { minutes ->
                    onAction(AppUiAction.UpdateKeepAliveConfig { it.copy(guardIntervalMin = minutes) })
                },
            )
            InlineCallout(
                text = "手表插件常驻是勿扰同步与闹钟响铃推送到手表的前提。在 HyperOS / MIUI 上建议配合下方「省电策略 → 无限制」使用。",
                tone = CalloutTone.INFO,
                icon = MiuixIcons.Info,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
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
            "运行 · adj ${status.bestOomAdj}",
            colors.bridgeActive,
            colors.bridgeActiveContainer,
            colors.bridgeActive,
        )
        status.isRunning -> Quad(
            "运行 · adj ${status.bestOomAdj ?: "?"}",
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

    val policyParts = buildList {
        add(if (status.inDozeWhitelist) "Doze ✓" else "Doze ✗")
        add("分组 ${status.standbyBucket.label}")
        add(if (status.backgroundAllowed) "后台 ✓" else "后台 ✗")
        if (status.processes.size > 1) {
            add("${status.processes.size} 进程")
        }
    }.joinToString(" · ")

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
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (status.target.tier == KeepAliveTargetTier.EXTENDED) {
                    StatusPill(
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
            Spacer(Modifier.height(2.dp))
            Text(
                text = policyParts,
                style = type.caption,
                color = if (status.policyReady) colors.inkSecondary else colors.warning,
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
