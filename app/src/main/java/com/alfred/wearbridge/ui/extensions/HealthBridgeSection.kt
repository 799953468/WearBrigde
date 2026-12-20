package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.presentation.BridgedHealthCategoryCatalog
import com.alfred.wearbridge.presentation.HealthCategoryGroup
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Favorites
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.ArrowPreference
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val QueueCategoryLabels: Map<String, String> =
    BridgedHealthCategoryCatalog.associate { it.key to it.label } + mapOf(
        // Legacy snake_case fallbacks for pre-expansion queue_stats.json snapshots
        "active_stages" to "活动阶段",
        "mh_intensity" to "中高强度",
        "valid_stand" to "站立",
    )

private val HealthSyncIntervalOptions = SyncConfig.HEALTH_SYNC_INTERVAL_CHOICES.map { (minutes, label) ->
    ChoiceOption(minutes, label)
}

private val autoSyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

private data class PipelineModeBadge(
    val label: String,
    val contentColor: Color,
    val containerColor: Color,
    val dotColor: Color?,
)

/**
 * Samsung Health → Mi Health data bridge studio:
 * - Rose [PillarHeaderCard] with upgraded 3-node pipeline, last auto-sync status, and quick silent sync CTA
 * - Background headless auto-sync configuration card
 * - Separated diagnostic & manual operation tools
 * - Inspectable queue & dump telemetry console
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
    var showRawConsole by remember { mutableStateOf(false) }

    val modeBadge = when {
        config.miHealthSync && config.healthAutoSync -> PipelineModeBadge(
            label = "自动静默同步",
            contentColor = colors.primary,
            containerColor = colors.primaryContainer,
            dotColor = colors.primary,
        )
        config.miHealthSync -> PipelineModeBadge(
            label = "仅手动模式",
            contentColor = colors.primary,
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
    val importStatus = health.lastImportOk ?: health.lastAutoSyncOk

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Upgraded Rose 3-Node Pipeline Header Card
        PillarHeaderCard(
            title = "健康数据桥接",
            subtitle = "三星健康采集 ${state.totalHealthCategoryCount} 类手表数据，后台静默写入小米运动健康",
            icon = MiuixIcons.Favorites,
            accentColor = if (config.miHealthSync) colors.primary else colors.inkTertiary,
            accentContainer = if (config.miHealthSync) colors.primaryContainer else colors.well,
            badgeText = modeBadge.label,
            badgeContentColor = modeBadge.contentColor,
            badgeContainerColor = modeBadge.containerColor,
            badgeDotColor = modeBadge.dotColor,
            borderActive = config.miHealthSync,
            footer = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val shealthCompat = state.hookCompat.packageSummary(PackageNames.SHEALTH)
                    val shealthCompatError = (shealthCompat?.autoDisabledCount ?: 0) > 0
                    val miHealthCompat = state.hookCompat.packageSummary(PackageNames.MI_HEALTH)
                    val miHealthCompatError = (miHealthCompat?.autoDisabledCount ?: 0) > 0
                    PipelineNode(
                        title = "三星健康",
                        detail = when {
                            shealthCompatError -> "兼容异常"
                            health.hasDump -> "${health.tableCount} 表"
                            shealthCompat?.versionName != null -> "v${shealthCompat.versionName}"
                            else -> "待导出"
                        },
                        active = config.miHealthSync && health.hasDump && !shealthCompatError,
                        accentColor = if (shealthCompatError) colors.danger else colors.primary,
                        accentContainer = if (shealthCompatError) colors.dangerContainer else colors.primaryContainer,
                        error = shealthCompatError,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = MiuixIcons.ChevronForward,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = colors.inkTertiary,
                    )
                    PipelineNode(
                        title = "同步队列",
                        detail = if (health.totalQueueRecords > 0) "${health.totalQueueRecords} 条" else "空队列",
                        active = health.totalQueueRecords > 0,
                        accentColor = colors.primary,
                        accentContainer = colors.primaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = MiuixIcons.ChevronForward,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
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
                        accentColor = if (importStatus == false || miHealthCompatError) colors.danger else colors.primary,
                        accentContainer = if (importStatus == false || miHealthCompatError) colors.dangerContainer else colors.primaryContainer,
                        error = importStatus == false || miHealthCompatError,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (health.lastAutoSyncAt > 0L) {
                    val statusTint = when (health.lastAutoSyncOk) {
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
                            text = formatAutoSyncTime(health.lastAutoSyncAt),
                            style = type.monoMeta,
                            color = statusTint,
                            maxLines = 1,
                        )
                        Text(
                            text = health.lastAutoSyncSummary?.takeIf { it.isNotBlank() }
                                ?: if (health.lastAutoSyncOk == false) "后台静默同步异常" else "已完成后台静默同步",
                            modifier = Modifier.weight(1f),
                            style = type.caption,
                            color = statusTint,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChip(
                        text = "立即静默同步",
                        icon = MiuixIcons.Refresh,
                        prominent = rootOk,
                        enabled = canRoot,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.RunHealthSyncNow) },
                    )
                    ActionChip(
                        text = "刷新队列",
                        enabled = rootOk && !health.isLoadingSummary,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.RefreshHealthSummary) },
                    )
                }
            },
        )

        // 21-Category Health Bridge Capability Matrix
        val groupedCategories = remember(state.healthCategories) {
            state.healthCategories.groupBy { it.group }
        }
        Column {
            SectionHeader(
                title = "${state.totalHealthCategoryCount} 类健康数据桥接能力",
                subtitle = if (health.totalQueueRecords > 0) {
                    "当前队列共 ${health.totalQueueRecords} 条记录，覆盖 ${state.activeHealthCategoryCount}/${state.totalHealthCategoryCount} 类数据"
                } else {
                    "按健康维度全量覆盖，已入队类别自动高亮显示条数"
                },
                badgeText = if (state.activeHealthCategoryCount > 0) {
                    "${state.activeHealthCategoryCount}/${state.totalHealthCategoryCount} 有数据"
                } else {
                    "全量 ${state.totalHealthCategoryCount} 类"
                },
                badgeContentColor = if (config.miHealthSync) colors.primary else colors.inkTertiary,
                badgeContainerColor = if (config.miHealthSync) colors.primaryContainer else colors.well,
            )
            Spacer(Modifier.height(4.dp))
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
                                    text = group.title,
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = type.label,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                MicroBadge(
                                    text = if (groupRecords > 0) "${items.size} 项 · $groupRecords 条" else "${items.size} 项",
                                    contentColor = if (groupRecords > 0) colors.primary else colors.inkTertiary,
                                    containerColor = if (groupRecords > 0) colors.primaryContainer else colors.well,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items.forEach { item ->
                                    val hasQueued = item.queuedCount > 0
                                    StatusPill(
                                        text = if (hasQueued) "${item.label} ${item.queuedCount}" else item.label,
                                        contentColor = if (hasQueued) colors.primary else colors.inkSecondary,
                                        containerColor = if (hasQueued) colors.primaryContainer else colors.well,
                                        dotColor = if (hasQueued) colors.primary else null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Auto-Sync Configuration Card
        Column {
            SectionHeader(title = "后台静默同步配置")
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                CompatAwareSwitchPreference(
                    title = "启用三星健康桥接",
                    summary = "通过 Hook 采集三星健康手表数据并同步到小米运动健康",
                    checked = config.miHealthSync,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_MI_HEALTH_SYNC,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(miHealthSync = v) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "后台自动静默同步",
                    summary = "手表同步到三星健康后自动后台写入小米运动健康，全程不切前台",
                    checked = config.healthAutoSync,
                    enabled = config.miHealthSync,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_HEALTH_AUTO_SYNC,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(healthAutoSync = v) })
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

        // Separated Manual & Diagnostic Operations Card
        Column {
            SectionHeader(
                title = "手动与诊断工具",
                subtitle = if (rootOk) "无头执行导出与推送，不打扰前台应用" else "以下操作需要 Root 权限",
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                ArrowPreference(
                    title = "立即静默同步",
                    summary = rootHint ?: "后台无打扰完成增量导出并写入小米运动健康",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RunHealthSyncNow) },
                )
                CardDivider()
                ArrowPreference(
                    title = "完整导出诊断数据",
                    summary = rootHint ?: "无头导出全部数据表 JSONL 与队列，供排查使用",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RequestHealthDump) },
                )
                CardDivider()
                ArrowPreference(
                    title = "重新推送队列到小米健康",
                    summary = rootHint ?: "无头唤醒小米健康后台进程并导入当前队列",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.PushToMiHealth) },
                )
            }
        }

        // Inspectable Telemetry Console
        Column {
            SectionHeader(
                title = "队列与导出详情",
                trailing = {
                    if (health.isLoadingSummary) {
                        InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                    } else {
                        ActionChip(
                            text = "刷新",
                            icon = MiuixIcons.Refresh,
                            enabled = rootOk && !health.isLoadingSummary,
                            onClick = { onAction(AppUiAction.RefreshHealthSummary) },
                        )
                    }
                },
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard(contentPadding = PaddingValues(16.dp)) {
                if (!rootOk) {
                    Text(
                        text = "需要 Root 权限以读取三星健康与小米运动健康的导出队列状态。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                } else if (!health.hasDump && health.queueCounts.isEmpty() && health.lastImportResult == null) {
                    Text(
                        text = "尚未检测到导出结果。执行「立即静默同步」或等待后台自动同步后，点按「刷新」即可查看各维度记录数与写入结果。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                } else {
                    if (health.lastDumpAt != null) {
                        Text(
                            text = "导出完成：${health.lastDumpAt}",
                            style = type.monoMeta,
                            color = colors.inkPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "数据表 ${health.tableCount} 张 · 共 ${health.totalRows} 行" +
                                (health.dumpSize?.let { " · 占用 $it" } ?: ""),
                            style = type.caption,
                            color = colors.inkSecondary,
                        )
                    }

                    if (health.queueCounts.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            health.queueCounts.entries
                                .filter { it.value > 0 }
                                .forEach { (key, count) ->
                                    val label = QueueCategoryLabels[key] ?: key
                                    StatusPill(
                                        text = "$label $count",
                                        contentColor = colors.primary,
                                        containerColor = colors.primaryContainer,
                                    )
                                }
                        }
                    }

                    if (health.lastImportResult != null) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "最近导入结果：",
                            style = type.label,
                            color = colors.inkSecondary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = health.lastImportResult,
                            style = type.monoMeta,
                            color = if (health.lastImportOk == false) colors.danger else colors.inkPrimary,
                        )
                    }

                    if (!health.rawSummary.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        ActionChip(
                            text = if (showRawConsole) "收起原始诊断" else "展开原始诊断",
                            icon = if (showRawConsole) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                            accentColor = colors.inkSecondary,
                            onClick = { showRawConsole = !showRawConsole },
                        )
                        AnimatedVisibility(visible = showRawConsole) {
                            Column(
                                modifier = Modifier
                                    .padding(top = 10.dp)
                                    .fillMaxWidth()
                                    .clip(WearBridgeTokens.TileShape)
                                    .background(colors.well)
                                    .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.TileShape)
                                    .padding(12.dp),
                            ) {
                                Text(
                                    text = health.rawSummary,
                                    style = type.monoMeta,
                                    color = colors.inkSecondary,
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

private fun formatAutoSyncTime(epochMs: Long): String =
    autoSyncTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )

@Composable
private fun PipelineNode(
    title: String,
    detail: String,
    active: Boolean,
    accentColor: Color,
    accentContainer: Color,
    modifier: Modifier = Modifier,
    error: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val highlighted = active || error

    Column(
        modifier = modifier
            .clip(WearBridgeTokens.TileShape)
            .background(if (highlighted) accentContainer.copy(alpha = if (colors.isDark) 0.55f else 0.72f) else colors.well)
            .border(
                width = WearBridgeTokens.HairlineBorder,
                color = if (highlighted) accentColor.copy(alpha = 0.32f) else colors.cardBorder,
                shape = WearBridgeTokens.TileShape,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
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
                text = title,
                style = type.label,
                color = if (highlighted) colors.inkPrimary else colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = detail,
            style = type.microBadge,
            color = if (highlighted) accentColor else colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
