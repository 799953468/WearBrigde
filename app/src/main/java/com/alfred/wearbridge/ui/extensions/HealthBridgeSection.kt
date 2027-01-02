package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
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

private data class PipelineModeBadge(
    val label: String,
    val contentColor: Color,
    val containerColor: Color,
    val dotColor: Color?,
)

/**
 * Samsung Health -> Mi Health data bridge workbench (Segment 1: "健康桥接"):
 * 1. Clean 3-stage pipeline status & primary sync actions
 * 2. Sync configuration switches & single-line fallback interval picker (immediately accessible)
 * 3. Collapsible 21-category matrix grouped into 5 structured rows (auto-expands when items are queued)
 * 4. Manual export/push maintenance & collapsible raw diagnostic output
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
    val miHealthCompatError = state.hasMiHealthSink && (miHealthCompat?.autoDisabledCount ?: 0) > 0
    val showMiHealthControls = state.isXiaomiRom || state.hasMiHealthSink
    val showHealthConnectControls = state.hasHealthConnectSink || health.healthConnectAvailable
    val effective = state.effectiveConfig
    val anySinkEnabled = effective.anyHealthSinkEnabled ||
        (showMiHealthControls && config.miHealthSync) ||
        (showHealthConnectControls && config.healthConnectSync)
    val importStatus = when {
        effective.miHealthSync && effective.healthConnectSync -> {
            if (health.lastImportOk == false || health.lastHealthConnectOk == false) {
                false
            } else if (health.lastImportOk == true || health.lastHealthConnectOk == true) {
                true
            } else {
                health.lastAutoSyncOk
            }
        }
        effective.healthConnectSync && !effective.miHealthSync -> {
            health.lastHealthConnectOk ?: health.lastAutoSyncOk
        }
        else -> health.lastImportOk ?: health.lastAutoSyncOk
    }
    val hasPipelineError = shealthCompatError || miHealthCompatError || importStatus == false

    val missingSHealthScope = shealthCompat?.installed == true && shealthCompat.inLspScope == false
    val missingMiHealthScope = showMiHealthControls &&
        config.miHealthSync &&
        miHealthCompat?.installed == true &&
        miHealthCompat.inLspScope == false
    val missingHealthScope = missingSHealthScope || missingMiHealthScope

    val targetNodeTitle = when {
        effective.miHealthSync && effective.healthConnectSync -> "双目标健康库"
        showHealthConnectControls && !showMiHealthControls -> "Health Connect"
        effective.healthConnectSync && !effective.miHealthSync -> "Health Connect"
        else -> "小米运动健康"
    }

    val modeBadge = when {
        hasPipelineError && anySinkEnabled -> PipelineModeBadge(
            label = "桥接异常",
            contentColor = colors.onDangerContainer,
            containerColor = colors.dangerContainer,
            dotColor = colors.danger,
        )

        anySinkEnabled && config.healthAutoSync -> PipelineModeBadge(
            label = "自动静默同步",
            contentColor = colors.onSuccessContainer,
            containerColor = colors.successContainer,
            dotColor = colors.success,
        )

        anySinkEnabled -> PipelineModeBadge(
            label = "手动同步模式",
            contentColor = colors.onPrimaryContainer,
            containerColor = colors.primaryContainer,
            dotColor = colors.primary,
        )

        else -> PipelineModeBadge(
            label = "桥接未开启",
            contentColor = colors.inkTertiary,
            containerColor = colors.well,
            dotColor = null,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        if (missingHealthScope) {
            val scopeHint = if (missingSHealthScope && missingMiHealthScope) {
                "请在 LSPosed 作用域中同时勾选三星健康与小米运动健康并重启手机。"
            } else if (missingSHealthScope) {
                "请在 LSPosed 作用域中勾选三星健康（com.sec.android.app.shealth）并重启手机。"
            } else {
                "请在 LSPosed 作用域中勾选小米运动健康（com.mi.health）并重启手机。"
            }
            InlineCallout(
                text = scopeHint,
                tone = CalloutTone.WARNING,
                icon = MiuixIcons.Info,
            )
        }

        // 1. 3-Node Pipeline Flow & Quick Sync Card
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
                    Text(
                        text = "上次 ${formatAutoSyncTime(health.lastAutoSyncAt)}",
                        style = type.caption,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        softWrap = false,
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
                        else -> "数据源"
                    },
                    active = anySinkEnabled && health.hasDump && !shealthCompatError,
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
                    title = "待写队列",
                    detail = if (health.totalQueueRecords > 0) "${health.totalQueueRecords} 条" else "已清空",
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
                    title = targetNodeTitle,
                    detail = when {
                        miHealthCompatError -> "兼容异常"
                        importStatus == true -> "已写入"
                        importStatus == false -> "写入异常"
                        else -> "目标库"
                    },
                    active = importStatus == true && !miHealthCompatError,
                    accentColor = if (importStatus == false || miHealthCompatError) colors.danger else colors.success,
                    accentTextColor = if (importStatus == false || miHealthCompatError) colors.onDangerContainer else colors.onSuccessContainer,
                    accentContainer = if (importStatus == false || miHealthCompatError) colors.dangerContainer else colors.successContainer,
                    error = importStatus == false || miHealthCompatError,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!health.lastAutoSyncSummary.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = health.lastAutoSyncSummary,
                    style = type.caption,
                    color = if (health.lastAutoSyncOk == false) colors.danger else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(14.dp))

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
                    modifier = Modifier.weight(1.4f),
                )
                PipelineActionButton(
                    text = if (health.isLoadingSummary) "刷新中" else "刷新状态",
                    prominent = false,
                    loading = health.isLoadingSummary,
                    enabled = rootOk && !health.isLoadingSummary,
                    onClick = { onAction(AppUiAction.RefreshHealthSummary) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 2. Sync Settings Card (immediately accessible without scrolling past 21 pills)
        Column {
            SectionHeader(title = "同步设置与目标生态")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                if (showMiHealthControls) {
                    CompatAwareSwitchPreference(
                        title = "写入小米运动健康",
                        summary = "静默导出三星健康 21 类数据并写入小米运动健康",
                        checked = config.miHealthSync,
                        hookCompat = state.hookCompat,
                        configSwitchKey = SyncConfig.KEY_MI_HEALTH_SYNC,
                        onInspectPackage = onInspectCompatPackage,
                        onCheckedChange = { enabled ->
                            onAction(AppUiAction.UpdateConfig { it.copy(miHealthSync = enabled) })
                        },
                    )
                    CardDivider()
                }
                if (showHealthConnectControls) {
                    val hcPermSummary = if (health.hasAnyHealthConnectPermission) {
                        "零 Hook 官方直写（已授权 ${health.healthConnectGrantedCount}/${health.healthConnectTotalPermissions} 项），打通 Google Fit / Fitbit / Strava / Keep"
                    } else {
                        "零 Hook 官方直写 Android Health Connect（需先授权写入权限）"
                    }
                    BridgeSwitchRow(
                        title = "写入 Android Health Connect",
                        summary = hcPermSummary,
                        summaryMaxLines = 2,
                        checked = config.healthConnectSync,
                        onCheckedChange = { enabled ->
                            onAction(AppUiAction.ToggleHealthConnectSync(enabled))
                        },
                    )
                    CardDivider()
                    BridgeActionRow(
                        title = if (health.hasAnyHealthConnectPermission) {
                            "管理 Health Connect 写入权限"
                        } else {
                            "授权 Health Connect 写入权限"
                        },
                        summary = health.lastHealthConnectResult
                            ?: "已授权 ${health.healthConnectGrantedCount}/${health.healthConnectTotalPermissions} 项健康数据类型",
                        summaryMaxLines = 2,
                        onClick = { onAction(AppUiAction.RequestHealthConnectPermissions) },
                    )
                    CardDivider()
                }
                CompatAwareSwitchPreference(
                    title = "后台自动同步",
                    summary = "手表数据更新后自动在后台增量写入已启用的目标库",
                    checked = config.healthAutoSync,
                    enabled = anySinkEnabled,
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
                    summary = null,
                    options = HealthSyncIntervalOptions,
                    selected = config.healthSyncIntervalMin,
                    enabled = anySinkEnabled && config.healthAutoSync,
                    accentColor = colors.primary,
                    onSelect = { minutes ->
                        onAction(AppUiAction.UpdateConfig { it.copy(healthSyncIntervalMin = minutes) })
                    },
                )
            }
        }

        // 3. Structured 21-Category Health Matrix (clean 5-row grouped summary, expandable)
        val groupedCategories = remember(state.healthCategories) {
            state.healthCategories.groupBy { it.group }
        }
        val activeCategoryCount = state.activeHealthCategoryCount
        CollapsibleSectionCard(
            title = "支持的数据类型（${state.totalHealthCategoryCount} 类）",
            subtitle = if (activeCategoryCount > 0) {
                "当前有 $activeCategoryCount 类数据在队列中待写入"
            } else {
                "涵盖核心体征、运动轨迹、体成分、恢复与睡眠"
            },
            badgeText = if (activeCategoryCount > 0) "$activeCategoryCount 类待写" else null,
            badgeContentColor = colors.onSuccessContainer,
            badgeContainerColor = colors.successContainer,
            initiallyExpanded = activeCategoryCount > 0,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HealthCategoryGroup.entries.forEachIndexed { index, group ->
                    val items = groupedCategories[group].orEmpty()
                    val groupRecords = items.sumOf { it.queuedCount }
                    if (index > 0) {
                        CardDivider(inset = 0.dp)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "${group.title}（${items.size}）",
                                modifier = Modifier.weight(1f),
                                style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (groupRecords > 0) {
                                MicroBadge(
                                    text = "待写入 $groupRecords 条",
                                    contentColor = colors.onSuccessContainer,
                                    containerColor = colors.successContainer,
                                )
                            }
                        }
                        Text(
                            text = items.joinToString("、") { item ->
                                if (item.queuedCount > 0) "${item.label} (${item.queuedCount})" else item.label
                            },
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }
        }

        // 4. Manual Maintenance & Raw Diagnostics
        Column(verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap)) {
            Column {
                SectionHeader(title = "维护与诊断")
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    BridgeActionRow(
                        title = "完整导出诊断数据",
                        summary = rootHint,
                        summaryMaxLines = 1,
                        enabled = canRoot,
                        onClick = { onAction(AppUiAction.RequestHealthDump) },
                    )
                    if (showMiHealthControls) {
                        CardDivider()
                        BridgeActionRow(
                            title = "重新推送队列至小米运动健康",
                            summary = rootHint,
                            summaryMaxLines = 1,
                            enabled = canRoot,
                            onClick = { onAction(AppUiAction.PushToMiHealth) },
                        )
                    }
                    if (showHealthConnectControls) {
                        CardDivider()
                        BridgeActionRow(
                            title = "立即写入 Android Health Connect",
                            summary = if (!rootOk) {
                                rootHint
                            } else if (!health.hasAnyHealthConnectPermission) {
                                "请先授予 Health Connect 写入权限"
                            } else {
                                "将最新导出队列幂等写入系统健康连接"
                            },
                            summaryMaxLines = 1,
                            enabled = canRoot && health.hasAnyHealthConnectPermission,
                            onClick = { onAction(AppUiAction.PushToHealthConnect) },
                        )
                    }
                }
            }

            val diagBadgeText = when {
                health.lastImportOk == false -> "导入异常"
                health.hasDump -> "${health.tableCount}表 / ${health.totalRows}行"
                else -> null
            }

            CollapsibleSectionCard(
                title = "原始诊断日志",
                subtitle = health.lastDumpAt?.let { "最近导出：$it" },
                badgeText = diagBadgeText,
                badgeContentColor = if (health.lastImportOk == false) colors.onDangerContainer else colors.inkSecondary,
                badgeContainerColor = if (health.lastImportOk == false) colors.dangerContainer else colors.well,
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
                            text = "授予 Root 权限后可读取三星健康与小米运动健康队列明细。",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    } else if (!health.hasDump && health.queueCounts.isEmpty() && health.lastImportResult == null) {
                        Text(
                            text = "暂无导出记录，执行一次「立即静默同步」后点按「刷新状态」即可查看。",
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    } else {
                        if (health.lastDumpAt != null) {
                            val sizeSuffix = health.dumpSize?.let { "，大小 $it" }.orEmpty()
                            Text(
                                text = "已导出 ${health.tableCount} 张表，共 ${health.totalRows} 行$sizeSuffix",
                                style = type.caption,
                                color = colors.inkSecondary,
                            )
                        }

                        if (health.lastImportResult != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "最近导入返回",
                                    style = type.label,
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
                                        style = type.codeMono,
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
                                    text = "队列原始输出",
                                    style = type.label,
                                    color = colors.inkSecondary,
                                )
                                TonalWell(
                                    cornerRadius = WearBridgeTokens.ChipRadius,
                                    containerColor = colors.well,
                                    contentPadding = PaddingValues(12.dp),
                                ) {
                                    Text(
                                        text = health.rawSummary,
                                        style = type.codeMono,
                                        color = colors.inkSecondary,
                                    )
                                }
                                ActionChip(
                                    text = "复制诊断日志",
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
            .heightIn(min = 44.dp)
            .clip(WearBridgeTokens.WellShape)
            .alpha(if (enabled) 1f else 0.45f)
            .background(fillColor)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (loading) {
            InfiniteProgressIndicator(modifier = Modifier.size(15.dp))
        }
        Text(
            text = text,
            style = type.label.copy(fontWeight = FontWeight.Medium),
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
            style = type.label.copy(fontWeight = FontWeight.Medium),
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
