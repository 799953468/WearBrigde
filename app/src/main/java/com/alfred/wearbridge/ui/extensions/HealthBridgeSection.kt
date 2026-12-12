package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val QueueCategoryLabels = mapOf(
    "sleep" to "睡眠",
    "hr" to "心率",
    "spo2" to "血氧",
    "steps" to "步数",
    "active_stages" to "活动阶段",
    "mh_intensity" to "中高强度",
    "valid_stand" to "站立",
    "floors" to "爬楼",
    "calories" to "卡路里",
    "stress" to "压力",
)

/**
 * Samsung Health → Mi Health data bridge studio:
 * - Visual 3-node pipeline card
 * - Master export switch + 2-step manual dump & import stepper
 * - Inspectable queue & dump telemetry console (surfaces previously unused HealthBridgeState!)
 */
@Composable
fun HealthBridgeSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val health = state.healthBridge
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"
    var showRawConsole by remember { mutableStateOf(false) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Visual pipeline banner
        SurfaceCard(
            contentPadding = PaddingValues(16.dp),
            borderColor = if (config.miHealthSync) {
                colors.healthAccent.copy(alpha = 0.3f)
            } else {
                colors.cardBorder
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "健康数据同步链路",
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                )
                StatusPill(
                    text = if (config.miHealthSync) "桥接已开启" else "已关闭",
                    contentColor = if (config.miHealthSync) colors.healthAccent else colors.inkTertiary,
                    containerColor = if (config.miHealthSync) colors.healthAccentContainer else colors.well,
                    dotColor = if (config.miHealthSync) colors.healthAccent else null,
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(WearBridgeTokens.TileShape)
                    .background(colors.well)
                    .padding(horizontal = 10.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                PipelineNode(
                    title = "三星健康",
                    detail = if (health.hasDump) "${health.tableCount} 表" else "待导出",
                    active = config.miHealthSync && health.hasDump,
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.inkTertiary,
                )
                PipelineNode(
                    title = "同步队列",
                    detail = if (health.totalQueueRecords > 0) "${health.totalQueueRecords} 条" else "空队列",
                    active = health.totalQueueRecords > 0,
                )
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.inkTertiary,
                )
                PipelineNode(
                    title = "小米健康",
                    detail = when (health.lastImportOk) {
                        true -> "已写入"
                        false -> "写入异常"
                        null -> "待导入"
                    },
                    active = health.lastImportOk == true,
                )
            }
        }

        // Control switch & 2-step manual pipeline stepper
        Column {
            SectionHeader(title = "导出与导入步骤")
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                SwitchPreference(
                    title = "启用三星健康数据导出",
                    summary = "三星健康打开数据库时自动导出手表健康数据，供写入小米运动健康",
                    checked = config.miHealthSync,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(miHealthSync = v) })
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "第 1 步 · 导出手表健康数据",
                    summary = rootHint ?: if (!config.miHealthSync) {
                        "请先开启上方导出开关"
                    } else {
                        health.lastDumpAt?.let { "上次导出：$it · 点按重新导出（Root）" }
                            ?: "广播并启动三星健康触发一次完整导出（Root）"
                    },
                    enabled = canRoot && config.miHealthSync,
                    onClick = { onAction(AppUiAction.RequestHealthDump) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "第 2 步 · 写入小米运动健康",
                    summary = rootHint ?: if (!config.miHealthSync) {
                        "请先开启上方导出开关"
                    } else {
                        "将最近导出的增量队列推送并写入小米运动健康（Root）"
                    },
                    enabled = canRoot && config.miHealthSync,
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
                        text = "尚未检测到导出结果。完成第 1 步导出后点按「刷新」即可查看各维度记录数与写入结果。",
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
                                        contentColor = colors.healthAccent,
                                        containerColor = colors.healthAccentContainer,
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
            text = "LSPosed 作用域需勾选 ${PackageNames.SHEALTH} 与 ${PackageNames.MI_HEALTH}；先完成第 1 步导出再执行写入。",
            tone = CalloutTone.INFO,
            icon = MiuixIcons.Info,
        )
    }
}

@Composable
private fun PipelineNode(
    title: String,
    detail: String,
    active: Boolean,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = title,
            style = type.label,
            color = if (active) colors.inkPrimary else colors.inkSecondary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = detail,
            style = type.caption,
            color = if (active) colors.healthAccent else colors.inkTertiary,
        )
    }
}
