package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.presentation.HealthCategoryGroup
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.Info
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HealthSyncIntervalOptions = SyncConfig.HEALTH_SYNC_INTERVAL_CHOICES.map { (minutes, label) ->
    ChoiceOption(minutes, label)
}

private val autoSyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val autoSyncShortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private data class PipelineModeBadge(
    val label: String,
    val contentColor: Color,
    val containerColor: Color,
    val dotColor: Color?,
)

/**
 * Samsung Health -> Mi Health data bridge workbench (Segment 1: "健康桥接"):
 * 1. 3-node visual pipeline flow card (`三星健康` -> `同步队列` -> `小米健康`) with single deduplicated action bar
 * 2. Single-source 21-category Health Matrix grouped into 5 groups with inline emerald count badges
 * 3. Background headless auto-sync configuration card
 * 4. Manual & diagnostic Root tools + collapsible raw queue/diagnostic console
 */
@Composable
fun HealthBridgeSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val health = state.healthBridge
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"

    val shealthCompat = state.hookCompat.packageSummary(PackageNames.SHEALTH)
    val shealthCompatError = (shealthCompat?.autoDisabledCount ?: 0) > 0
    val miHealthCompat = state.hookCompat.packageSummary(PackageNames.MI_HEALTH)
    val miHealthCompatError = (miHealthCompat?.autoDisabledCount ?: 0) > 0
    val importStatus = health.lastImportOk ?: health.lastAutoSyncOk
    val hasPipelineError = shealthCompatError || miHealthCompatError || importStatus == false

    val modeBadge = when {
        hasPipelineError && config.miHealthSync -> PipelineModeBadge(
            label = "桥接异常",
            contentColor = colors.onDangerContainer,
            containerColor = colors.dangerContainer,
            dotColor = colors.danger,
        )

        config.miHealthSync && config.healthAutoSync -> PipelineModeBadge(
            label = "自动静默同步",
            contentColor = colors.onSuccessContainer,
            containerColor = colors.successContainer,
            dotColor = colors.success,
        )

        config.miHealthSync -> PipelineModeBadge(
            label = "仅手动模式",
            contentColor = colors.onPrimaryContainer,
            containerColor = colors.primaryContainer,
            dotColor = colors.primary,
        )

        else -> PipelineModeBadge(
            label = "未开启",
            contentColor = colors.inkTertiary,
            containerColor = colors.well,
            dotColor = null,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        // =====================================================================
        // 1. 3-Node Visual Pipeline Flow Card (Deduplicated Single Action Bar)
        // =====================================================================
        SurfaceCard(
            contentPadding = PaddingValues(16.dp),
            borderColor = if (hasPipelineError && config.miHealthSync) {
                colors.danger.copy(alpha = if (colors.isDark) 0.34f else 0.25f)
            } else {
                Color.Transparent
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StatusPill(
                    text = modeBadge.label,
                    contentColor = modeBadge.contentColor,
                    containerColor = modeBadge.containerColor,
                    dotColor = modeBadge.dotColor,
                )
                Spacer(Modifier.weight(1f))
                if (health.lastAutoSyncAt > 0L) {
                    val outcomeLabel = when (health.lastAutoSyncOk) {
                        true -> "成功"
                        false -> "异常"
                        null -> "已同步"
                    }
                    Text(
                        text = "上次 ${formatAutoSyncShortTime(health.lastAutoSyncAt)} · $outcomeLabel",
                        style = type.monoMeta,
                        color = if (health.lastAutoSyncOk == false) colors.danger else colors.inkTertiary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "覆盖 ${state.totalHealthCategoryCount} 类数据",
                        style = type.monoMeta,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                PipelineNode(
                    title = "三星健康",
                    detail = when {
                        shealthCompatError -> "兼容异常"
                        health.hasDump -> "${health.tableCount} 张表"
                        shealthCompat?.versionName != null -> "v${shealthCompat.versionName}"
                        else -> "待导出"
                    },
                    active = config.miHealthSync && health.hasDump && !shealthCompatError,
                    accentColor = if (shealthCompatError) colors.danger else colors.primary,
                    accentTextColor = if (shealthCompatError) colors.onDangerContainer else colors.onPrimaryContainer,
                    accentContainer = if (shealthCompatError) colors.dangerContainer else colors.primaryContainer,
                    error = shealthCompatError,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = colors.inkTertiary,
                )
                PipelineNode(
                    title = "同步队列",
                    detail = if (health.totalQueueRecords > 0) "${health.totalQueueRecords} 条" else "空队列",
                    active = health.totalQueueRecords > 0,
                    accentColor = colors.teal,
                    accentTextColor = colors.onTealContainer,
                    accentContainer = colors.tealContainer,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                    tint = colors.inkTertiary,
                )
                PipelineNode(
                    title = "小米健康",
                    detail = when {
                        miHealthCompatError -> "兼容异常"
                        importStatus == true -> "已写入"
                        importStatus == false -> "写入异常"
                        miHealthCompat?.versionName != null -> "v${miHealthCompat.versionName}"
                        else -> "待导入"
                    },
                    active = importStatus == true && !miHealthCompatError,
                    accentColor = if (importStatus == false || miHealthCompatError) colors.danger else colors.success,
                    accentTextColor = if (importStatus == false || miHealthCompatError) colors.onDangerContainer else colors.onSuccessContainer,
                    accentContainer = if (importStatus == false || miHealthCompatError) colors.dangerContainer else colors.successContainer,
                    error = importStatus == false || miHealthCompatError,
                    modifier = Modifier.weight(1f),
                )
            }

            if (health.lastAutoSyncAt > 0L && !health.lastAutoSyncSummary.isNullOrBlank()) {
                val statusTint = when (health.lastAutoSyncOk) {
                    true -> colors.success
                    false -> colors.danger
                    null -> colors.inkSecondary
                }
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
                        text = "${formatAutoSyncTime(health.lastAutoSyncAt)}  ${health.lastAutoSyncSummary}",
                        modifier = Modifier.weight(1f),
                        style = type.caption,
                        color = if (health.lastAutoSyncOk == false) colors.danger else colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Deduplicated single primary/secondary action bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PipelineActionButton(
                    text = "立即静默同步",
                    prominent = true,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RunHealthSyncNow) },
                    modifier = Modifier.weight(1.45f),
                )
                PipelineActionButton(
                    text = if (health.isLoadingSummary) "刷新中" else "刷新队列",
                    prominent = false,
                    loading = health.isLoadingSummary,
                    enabled = rootOk && !health.isLoadingSummary,
                    onClick = { onAction(AppUiAction.RefreshHealthSummary) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // =====================================================================
        // 2. Single-Source 21-Category Health Matrix (5 Groups + Inline Emerald Badges)
        // =====================================================================
        val groupedCategories = remember(state.healthCategories) {
            state.healthCategories.groupBy { it.group }
        }
        Column {
            SectionHeader(
                title = "${state.totalHealthCategoryCount} 类健康数据桥接矩阵",
                subtitle = if (health.totalQueueRecords > 0) {
                    "当前队列共 ${health.totalQueueRecords} 条记录，直接高亮显示各维度待写入计数"
                } else {
                    "覆盖全部 ${state.totalHealthCategoryCount} 类手表健康维度，有入队记录时以翠绿徽章高亮"
                },
                badgeText = if (state.activeHealthCategoryCount > 0) {
                    "${state.activeHealthCategoryCount} 类入队"
                } else {
                    "全量 ${state.totalHealthCategoryCount} 类"
                },
                badgeContentColor = if (state.activeHealthCategoryCount > 0) {
                    colors.onSuccessContainer
                } else if (config.miHealthSync) {
                    colors.onPrimaryContainer
                } else {
                    colors.inkTertiary
                },
                badgeContainerColor = if (state.activeHealthCategoryCount > 0) {
                    colors.successContainer
                } else if (config.miHealthSync) {
                    colors.primaryContainer
                } else {
                    colors.well
                },
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HealthCategoryGroup.entries.forEachIndexed { index, group ->
                        val items = groupedCategories[group].orEmpty()
                        val groupRecords = items.sumOf { it.queuedCount }
                        if (index > 0) {
                            CardDivider(inset = 0.dp)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${group.title} (${items.size})",
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (groupRecords > 0) {
                                    MicroBadge(
                                        text = "$groupRecords 条待入",
                                        contentColor = colors.onSuccessContainer,
                                        containerColor = colors.successContainer,
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items.forEach { item ->
                                    HealthCategoryMatrixPill(
                                        label = item.label,
                                        queuedCount = item.queuedCount,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // =====================================================================
        // 3. Background Headless Auto-Sync Configuration Card
        // =====================================================================
        Column {
            SectionHeader(
                title = "后台静默同步配置",
                badgeText = "双作用域",
                badgeContentColor = colors.inkSecondary,
                badgeContainerColor = colors.well,
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                CompatAwareSwitchPreference(
                    title = "启用三星健康桥接",
                    summary = "需勾选 com.sec.android.app.shealth 与 com.mi.health 作用域，通过 Hook 采集手表健康数据",
                    checked = config.miHealthSync,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_MI_HEALTH_SYNC,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.UpdateConfig { it.copy(miHealthSync = enabled) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "后台自动静默同步",
                    summary = "手表数据同步到三星健康后自动后台增量写入小米运动健康，全程不切前台",
                    checked = config.healthAutoSync,
                    enabled = config.miHealthSync,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_HEALTH_AUTO_SYNC,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.UpdateConfig { it.copy(healthAutoSync = enabled) })
                    },
                )
                CardDivider()
                ChoiceChipsRow(
                    title = "定时兜底周期",
                    summary = "事件监听已自动触发，定时周期用于防止进程被杀后漏同步",
                    options = HealthSyncIntervalOptions,
                    selected = config.healthSyncIntervalMin,
                    enabled = config.miHealthSync && config.healthAutoSync,
                    accentColor = colors.primary,
                    onSelect = { minutes ->
                        onAction(AppUiAction.UpdateConfig { it.copy(healthSyncIntervalMin = minutes) })
                    },
                )
            }
        }

        // =====================================================================
        // 4. Manual Diagnostic Tools & Collapsible Raw Console
        // =====================================================================
        Column(verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap)) {
            Column {
                SectionHeader(
                    title = "手动与诊断工具",
                    subtitle = if (rootOk) {
                        "无头执行完整导出或重推队列，不打扰前台应用"
                    } else {
                        "以下操作需要 Root 权限"
                    },
                )
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    BridgeActionRow(
                        title = "完整导出诊断数据",
                        summary = rootHint ?: "无头导出全部数据表 JSONL 与队列快照，供排查分析",
                        enabled = canRoot,
                        onClick = { onAction(AppUiAction.RequestHealthDump) },
                    )
                    CardDivider()
                    BridgeActionRow(
                        title = "重新推送队列到小米健康",
                        summary = rootHint ?: "无头唤醒小米健康后台进程并重新导入当前队列",
                        enabled = canRoot,
                        onClick = { onAction(AppUiAction.PushToMiHealth) },
                    )
                }
            }

            val diagBadgeText = when {
                health.lastImportOk == false -> "导入异常"
                health.hasDump -> "${health.tableCount}表 · ${health.totalRows}行"
                else -> "暂无记录"
            }
            val diagBadgeFg = when {
                health.lastImportOk == false -> colors.onDangerContainer
                health.hasDump -> colors.onSuccessContainer
                else -> colors.inkTertiary
            }
            val diagBadgeBg = when {
                health.lastImportOk == false -> colors.dangerContainer
                health.hasDump -> colors.successContainer
                else -> colors.well
            }
            val diagSubtitle = when {
                !rootOk -> "需要 Root 权限读取导出表与导入日志"
                health.lastDumpAt != null -> "最近导出 ${health.lastDumpAt}"
                else -> "展开查看导出明细、最近导入结果与原始 JSONL 诊断日志"
            }

            CollapsibleSectionCard(
                title = "原始导出与导入诊断日志",
                subtitle = diagSubtitle,
                icon = WearBridgeIcons.HeartPulse,
                iconTint = if (health.lastImportOk == false) colors.danger else colors.teal,
                iconContainer = if (health.lastImportOk == false) colors.dangerContainer else colors.tealContainer,
                badgeText = diagBadgeText,
                badgeContentColor = diagBadgeFg,
                badgeContainerColor = diagBadgeBg,
                initiallyExpanded = false,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!rootOk) {
                        Text(
                            text = "需要 Root 权限以读取三星健康与小米运动健康的导出队列状态。",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    } else if (!health.hasDump && health.queueCounts.isEmpty() && health.lastImportResult == null) {
                        Text(
                            text = "尚未检测到导出结果。执行顶部「立即静默同步」或等待后台自动同步后，点按「刷新队列」即可查看明细。",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    } else {
                        if (health.lastDumpAt != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "导出完成：${health.lastDumpAt}",
                                    style = type.monoMeta,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sizeSuffix = health.dumpSize?.let { "，占用 $it" }.orEmpty()
                                Text(
                                    text = "数据表 ${health.tableCount} 张，共 ${health.totalRows} 行$sizeSuffix",
                                    style = type.caption,
                                    color = colors.inkSecondary,
                                )
                            }
                        }

                        if (health.lastImportResult != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "最近导入结果",
                                    style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkSecondary,
                                )
                                TonalWell(
                                    cornerRadius = WearBridgeTokens.ChipRadius,
                                    containerColor = if (health.lastImportOk == false) {
                                        colors.dangerContainer
                                    } else {
                                        colors.well
                                    },
                                    contentPadding = PaddingValues(12.dp),
                                ) {
                                    Text(
                                        text = health.lastImportResult,
                                        style = type.monoMeta,
                                        color = if (health.lastImportOk == false) {
                                            colors.onDangerContainer
                                        } else {
                                            colors.inkPrimary
                                        },
                                    )
                                }
                            }
                        }

                        if (!health.rawSummary.isNullOrBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "原始诊断输出",
                                    style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                    color = colors.inkSecondary,
                                )
                                TonalWell(
                                    cornerRadius = WearBridgeTokens.ChipRadius,
                                    containerColor = colors.well,
                                    contentPadding = PaddingValues(12.dp),
                                ) {
                                    Text(
                                        text = health.rawSummary,
                                        style = type.monoMeta,
                                        color = colors.inkSecondary,
                                    )
                                }
                                ActionChip(
                                    text = "复制原始诊断",
                                    icon = MiuixIcons.Copy,
                                    accentColor = colors.inkSecondary,
                                    onClick = {
                                        onAction(
                                            AppUiAction.CopyText(
                                                label = "健康桥接诊断日志",
                                                text = health.rawSummary,
                                            ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        InlineCallout(
            text = "LSPosed 作用域需勾选 ${PackageNames.SHEALTH} 与 ${PackageNames.MI_HEALTH}；开启后台自动静默同步后，手表数据同步到三星健康时会自动在后台写入小米运动健康。",
            tone = CalloutTone.INFO,
            icon = MiuixIcons.Info,
        )
    }
}

@Composable
private fun HealthCategoryMatrixPill(
    label: String,
    queuedCount: Int,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val hasQueued = queuedCount > 0

    Row(
        modifier = Modifier
            .clip(WearBridgeTokens.PillShape)
            .background(if (hasQueued) colors.successContainer else colors.well)
            .padding(
                start = 10.dp,
                end = if (hasQueued) 6.dp else 10.dp,
                top = 5.dp,
                bottom = 5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = type.chip.copy(
                fontWeight = if (hasQueued) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = if (hasQueued) colors.onSuccessContainer else colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (hasQueued) {
            Box(
                modifier = Modifier
                    .clip(WearBridgeTokens.PillShape)
                    .background(colors.successSolid)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = queuedCount.toString(),
                    style = type.micro.copy(fontWeight = FontWeight.Bold),
                    color = colors.onSuccess,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun PipelineActionButton(
    text: String,
    prominent: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val fillColor = if (prominent) colors.primarySolid else colors.well
    val textColor = if (prominent) colors.onPrimary else colors.inkPrimary

    Row(
        modifier = modifier
            .heightIn(min = WearBridgeTokens.MinTouchTarget)
            .clip(WearBridgeTokens.WellShape)
            .alpha(if (enabled) 1f else 0.45f)
            .background(fillColor)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (loading) {
            InfiniteProgressIndicator(modifier = Modifier.size(15.dp))
        }
        Text(
            text = text,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PipelineNode(
    title: String,
    detail: String,
    active: Boolean,
    accentColor: Color,
    accentTextColor: Color,
    accentContainer: Color,
    modifier: Modifier = Modifier,
    error: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val highlighted = active || error

    Column(
        modifier = modifier
            .clip(WearBridgeTokens.WellShape)
            .background(if (highlighted) accentContainer else colors.well)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) colors.inkPrimary else colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (highlighted) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(accentColor, CircleShape),
                )
            }
            Text(
                text = detail,
                style = type.micro,
                color = if (highlighted) accentTextColor else colors.inkTertiary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatAutoSyncTime(epochMs: Long): String {
    return autoSyncTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}

private fun formatAutoSyncShortTime(epochMs: Long): String {
    return autoSyncShortTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
