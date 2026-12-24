package com.alfred.wearbridge.ui.compat

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationEvaluation
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.compat.adaptation.HostPlatform
import com.alfred.wearbridge.core.compat.adaptation.RequirementTier
import com.alfred.wearbridge.core.compat.adaptation.VersionRangeMatchStatus
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SegmentedTabBar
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
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share

private enum class AdaptationFilter(val label: String) {
    ALL("全部"),
    ISSUES("需处理"),
    INSTALLED("仅已安装"),
}

/**
 * Unified "Supported Software Adaptation Range & Current Device Status" matrix section.
 *
 * Highlights side-by-side comparison of **installed version** vs **supported adaptation range**
 * for every visible app, renders all 14 fused [AppAdaptationState] statuses, collapses uninstalled
 * sibling watch plugins automatically, and keeps non-Xiaomi devices completely free of Xiaomi clutter.
 */
@Composable
fun SupportedAppMatrixSection(
    adaptation: AppAdaptationUiState,
    hookCompat: HookCompatUiState,
    isModuleActive: Boolean,
    onAction: (AppUiAction) -> Unit,
    onInspectApp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var filterIndex by rememberSaveable { mutableIntStateOf(0) }
    var expandSiblingPlugins by rememberSaveable { mutableStateOf(false) }

    val selectedFilter = AdaptationFilter.entries[filterIndex.coerceIn(0, AdaptationFilter.entries.lastIndex)]
    val visibleAll = adaptation.visibleEvaluations
    val issueTotal = adaptation.issueCount
    val installedTotal = visibleAll.count { it.installed }

    val filterTabs = listOf(
        "全部 (${adaptation.totalCount})",
        if (issueTotal > 0) "需处理 ($issueTotal)" else "需处理",
        "已安装 ($installedTotal)",
    )

    fun matchesFilter(eval: AppAdaptationEvaluation): Boolean = when (selectedFilter) {
        AdaptationFilter.ALL -> true
        AdaptationFilter.ISSUES -> isActionableState(eval.state)
        AdaptationFilter.INSTALLED -> eval.installed
    }

    val pluginGroup = adaptation.watchPluginGroup
    val installedPlugins = pluginGroup.filter { it.installed }
    val siblingPlugins = pluginGroup.filter { it.state == AppAdaptationState.NOT_INSTALLED_SIBLING }
    val primaryPlugins = if (selectedFilter == AdaptationFilter.ALL && installedPlugins.isNotEmpty()) {
        pluginGroup.filter { it.state != AppAdaptationState.NOT_INSTALLED_SIBLING }
    } else {
        pluginGroup.filter(::matchesFilter)
    }

    val samsungGroup = adaptation.samsungEcosystemGroup.filter(::matchesFilter)
    val systemOemGroup = adaptation.systemAndOemGroup
        .filter { it.state != AppAdaptationState.NOT_INSTALLED_SIBLING }
        .filter(::matchesFilter)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        SegmentedTabBar(
            tabs = filterTabs,
            selectedIndex = filterIndex,
            onSelect = { filterIndex = it },
        )

        val anyGroupVisible = primaryPlugins.isNotEmpty() ||
            samsungGroup.isNotEmpty() ||
            systemOemGroup.isNotEmpty()

        if (!anyGroupVisible) {
            SurfaceCard(contentPadding = PaddingValues(16.dp)) {
                Text(
                    text = when (selectedFilter) {
                        AdaptationFilter.ISSUES -> "当前所有可见软件均已完成适配，暂无待处理项"
                        AdaptationFilter.INSTALLED -> "暂未检测到已安装的适配软件"
                        AdaptationFilter.ALL -> "正在加载软件适配范围清单…"
                    },
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
            }
        }

        // Group 1: Watch Plugins (5-choose-1 required)
        if (primaryPlugins.isNotEmpty()) {
            val installedCount = installedPlugins.size
            val badgeText = when {
                installedCount > 0 -> "已装 $installedCount 款"
                else -> "缺少必需插件"
            }
            val badgeFg = if (installedCount > 0) colors.onSuccessContainer else colors.onDangerContainer
            val badgeBg = if (installedCount > 0) colors.successContainer else colors.dangerContainer

            Column {
                SectionHeader(
                    title = "手表插件（必需 · 任选其一）",
                    subtitle = "按手表型号安装对应一代插件并在 LSPosed 勾选作用域",
                    badgeText = badgeText,
                    badgeContentColor = badgeFg,
                    badgeContainerColor = badgeBg,
                )
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    primaryPlugins.forEachIndexed { idx, eval ->
                        if (idx > 0) CardDivider()
                        SupportedAppRow(
                            evaluation = eval,
                            isScanning = hookCompat.packageSummary(eval.spec.packageName)?.isScanning == true,
                            isModuleActive = isModuleActive,
                            onRequestScope = { onAction(AppUiAction.RequestLspScope(eval.spec.packageName)) },
                            onClick = { onInspectApp(eval.appId) },
                        )
                    }

                    if (selectedFilter == AdaptationFilter.ALL &&
                        installedPlugins.isNotEmpty() &&
                        siblingPlugins.isNotEmpty()
                    ) {
                        CardDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) {
                                    expandSiblingPlugins = !expandSiblingPlugins
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = if (expandSiblingPlugins) {
                                    "收起其他支持的手表插件（${siblingPlugins.size} 款）"
                                } else {
                                    "查看其他支持的手表插件（${siblingPlugins.size} 款）"
                                },
                                modifier = Modifier.weight(1f),
                                style = type.label,
                                color = colors.inkSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = if (expandSiblingPlugins) {
                                    MiuixIcons.ExpandLess
                                } else {
                                    MiuixIcons.ExpandMore
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = colors.inkTertiary,
                            )
                        }
                        AnimatedVisibility(visible = expandSiblingPlugins) {
                            Column {
                                siblingPlugins.forEach { sibling ->
                                    CardDivider()
                                    SupportedAppRow(
                                        evaluation = sibling,
                                        isScanning = false,
                                        isModuleActive = isModuleActive,
                                        onRequestScope = {},
                                        onClick = { onInspectApp(sibling.appId) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Group 2: Samsung Ecosystem & WatchLink Wear Companion
        if (samsungGroup.isNotEmpty()) {
            val installedInGroup = samsungGroup.count { it.installed }
            Column {
                SectionHeader(
                    title = "三星穿戴生态与手表伴侣",
                    subtitle = "主控应用与按需功能解锁组件，点按任意项查看版本要求",
                    badgeText = "$installedInGroup/${samsungGroup.size} 已装",
                    badgeContentColor = colors.inkSecondary,
                    badgeContainerColor = colors.well,
                )
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    samsungGroup.forEachIndexed { idx, eval ->
                        if (idx > 0) CardDivider()
                        SupportedAppRow(
                            evaluation = eval,
                            isScanning = eval.spec.platform == HostPlatform.PHONE_ANDROID &&
                                hookCompat.packageSummary(eval.spec.packageName)?.isScanning == true,
                            isModuleActive = isModuleActive,
                            onRequestScope = { onAction(AppUiAction.RequestLspScope(eval.spec.packageName)) },
                            onClick = { onInspectApp(eval.appId) },
                        )
                    }
                }
            }
        }

        // Group 3: Platform System Integrations & Applicable OEM Extensions
        if (systemOemGroup.isNotEmpty()) {
            val installedInGroup = systemOemGroup.count { it.installed }
            Column {
                SectionHeader(
                    title = "系统联动与可选扩展",
                    subtitle = if (adaptation.romProfile.isXiaomiRom) {
                        "系统服务与本机适用的联动组件"
                    } else {
                        "仅展示当前系统适用的系统服务与已装扩展"
                    },
                    badgeText = "$installedInGroup/${systemOemGroup.size} 已装",
                    badgeContentColor = colors.inkSecondary,
                    badgeContainerColor = colors.well,
                )
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    systemOemGroup.forEachIndexed { idx, eval ->
                        if (idx > 0) CardDivider()
                        SupportedAppRow(
                            evaluation = eval,
                            isScanning = hookCompat.packageSummary(eval.spec.packageName)?.isScanning == true,
                            isModuleActive = isModuleActive,
                            onRequestScope = { onAction(AppUiAction.RequestLspScope(eval.spec.packageName)) },
                            onClick = { onInspectApp(eval.appId) },
                        )
                    }
                }
            }
        }

        // Footer capability notes + batch diagnostic actions
        if (adaptation.notes.isNotEmpty()) {
            SurfaceCard(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Info,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = colors.primary,
                        )
                        Text(
                            text = "无需额外安装说明",
                            style = type.label.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                    }
                    adaptation.notes.forEachIndexed { idx, note ->
                        if (idx > 0) CardDivider(inset = 0.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = note.title,
                                style = type.caption.copy(fontWeight = FontWeight.Medium),
                                color = colors.inkPrimary,
                            )
                            Text(
                                text = note.summary,
                                style = type.caption,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Batch scan & diagnostic footer card
        SurfaceCard {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ActionChip(
                    text = if (hookCompat.isScanningAny) "扫描中…" else "重新扫描字节码",
                    icon = MiuixIcons.Refresh,
                    prominent = true,
                    enabled = !hookCompat.isScanningAny,
                    accentColor = colors.primary,
                    onClick = { onAction(AppUiAction.ScanAllCompat(force = true)) },
                )
                ActionChip(
                    text = "导出诊断报告",
                    icon = MiuixIcons.Share,
                    accentColor = colors.inkSecondary,
                    onClick = { onAction(AppUiAction.ExportCompatDiagnostics(null)) },
                )
                ActionChip(
                    text = "复制摘要",
                    icon = MiuixIcons.Copy,
                    accentColor = colors.inkSecondary,
                    onClick = { onAction(AppUiAction.CopyCompatDiagnosticsSummary(null)) },
                )
            }
            if (adaptation.catalogVersion.isNotBlank()) {
                CardDivider()
                Text(
                    text = "适配基线版本 ${adaptation.catalogVersion} · 点按任意软件查看详细版本范围与三层检验",
                    style = type.caption,
                    color = colors.inkTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

/**
 * Compact core adaptation card for `SetupScreen` so fresh installs never render a blank box:
 * shows required base apps (Galaxy Wearable + installed/available watch plugin) plus any already
 * installed applicable companion apps.
 */
@Composable
fun SetupCoreAppsCard(
    adaptation: AppAdaptationUiState,
    hookCompat: HookCompatUiState,
    isModuleActive: Boolean,
    onAction: (AppUiAction) -> Unit,
    onInspectApp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val items = buildList {
        val plugins = adaptation.watchPluginGroup
        val installedPlugins = plugins.filter { it.installed }
        if (installedPlugins.isNotEmpty()) {
            addAll(installedPlugins)
        } else {
            // Show primary Watch8+/Ultra plugin as the required install anchor on cold start.
            plugins.firstOrNull()?.let(::add)
        }
        adaptation.samsungEcosystemGroup.forEach { eval ->
            if (eval.spec.tier == RequirementTier.REQUIRED || eval.installed) {
                add(eval)
            }
        }
        adaptation.systemAndOemGroup.forEach { eval ->
            if (eval.installed && eval.state != AppAdaptationState.NOT_INSTALLED_SIBLING) {
                add(eval)
            }
        }
    }.distinctBy { it.appId }

    val issueCount = items.count { isActionableState(it.state) }
    val (badgeText, badgeFg, badgeBg) = when {
        hookCompat.isScanningAny -> Triple("扫描中…", colors.onPrimaryContainer, colors.primaryContainer)
        issueCount > 0 -> Triple("$issueCount 项待处理", colors.onWarningContainer, colors.warningContainer)
        items.isNotEmpty() -> Triple("状态良好", colors.onSuccessContainer, colors.successContainer)
        else -> Triple("待检测", colors.inkSecondary, colors.well)
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "核心软件与适配状态",
            subtitle = "点按任意条目查看适配版本范围与排障操作",
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            if (items.isEmpty()) {
                Text(
                    text = "正在加载软件适配清单…",
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                items.forEachIndexed { idx, eval ->
                    if (idx > 0) CardDivider()
                    SupportedAppRow(
                        evaluation = eval,
                        isScanning = eval.spec.platform == HostPlatform.PHONE_ANDROID &&
                            hookCompat.packageSummary(eval.spec.packageName)?.isScanning == true,
                        isModuleActive = isModuleActive,
                        onRequestScope = { onAction(AppUiAction.RequestLspScope(eval.spec.packageName)) },
                        onClick = { onInspectApp(eval.appId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SupportedAppRow(
    evaluation: AppAdaptationEvaluation,
    isScanning: Boolean,
    isModuleActive: Boolean,
    onRequestScope: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val spec = evaluation.spec
    val pill = adaptationStatePillStyle(
        state = evaluation.state,
        requiresLsposedScope = spec.requiresLsposedScope,
    )

    val activeRange = spec.variants
        .firstOrNull { it.variantId == evaluation.detectedVariantId }
        ?.versionRangeOverride
        ?: spec.versionRange
    val rangeText = activeRange.displaySummary()

    val installedText = when {
        spec.platform == HostPlatform.WEAR_OS && evaluation.state == AppAdaptationState.WATCH_NOT_CONNECTED ->
            evaluation.installedVersionName?.takeIf { it.isNotBlank() }?.let { "上次 v$it" } ?: "未连手表"
        evaluation.installed && !evaluation.installedVersionName.isNullOrBlank() ->
            "已装 v${evaluation.installedVersionName}"
        evaluation.installed -> "已安装"
        else -> "未安装"
    }

    val versionTagColor = when (evaluation.versionMatchStatus) {
        VersionRangeMatchStatus.BELOW_MIN,
        VersionRangeMatchStatus.DENYLIST_BLOCKING,
        -> colors.danger
        VersionRangeMatchStatus.DENYLIST_WARNING -> colors.warning
        VersionRangeMatchStatus.ABOVE_TESTED_MAX -> colors.teal
        else -> if (evaluation.installed) colors.inkPrimary else colors.inkTertiary
    }

    val tierTag = when (spec.tier) {
        RequirementTier.REQUIRED -> "必需"
        RequirementTier.REQUIRED_FAMILY_ANY -> "任选其一"
        RequirementTier.ROM_ENHANCEMENT -> "系统增强"
        RequirementTier.INFO_REFERENCE -> "参考"
        RequirementTier.FEATURE_OPTIONAL -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = WearBridgeTokens.RowMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Row 1: App title + status pill + chevron
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = spec.displayName,
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.rowTitle,
                        color = if (evaluation.installed ||
                            evaluation.state == AppAdaptationState.NOT_INSTALLED_REQUIRED
                        ) {
                            colors.inkPrimary
                        } else {
                            colors.inkSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tierTag != null) {
                        val isReq = spec.tier == RequirementTier.REQUIRED ||
                            spec.tier == RequirementTier.REQUIRED_FAMILY_ANY
                        MicroBadge(
                            text = tierTag,
                            contentColor = if (isReq) colors.onPrimaryContainer else colors.inkSecondary,
                            containerColor = if (isReq) colors.primaryContainer else colors.well,
                        )
                    }
                }
            }

            if (isScanning) {
                InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
            } else {
                StatusPill(
                    text = pill.label,
                    contentColor = pill.fg,
                    containerColor = pill.bg,
                    dotColor = pill.dot,
                )
            }

            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colors.inkTertiary,
            )
        }

        // Row 2: Prominent installed version vs adaptation range comparison well
        TonalWell(
            cornerRadius = WearBridgeTokens.ChipRadius,
            containerColor = colors.well.copy(alpha = if (colors.isDark) 0.72f else 0.75f),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = installedText,
                    style = type.monoMeta.copy(fontWeight = FontWeight.SemiBold),
                    color = versionTagColor,
                    maxLines = 1,
                    softWrap = false,
                )
                Box(
                    modifier = Modifier
                        .size(width = 1.dp, height = 11.dp)
                        .background(colors.divider),
                )
                Text(
                    text = "适配 $rangeText",
                    modifier = Modifier.weight(1f),
                    style = type.monoMeta,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Row 3: Variant badge / actionable hint / quick scope button
        val hasVariant = !evaluation.detectedVariantLabel.isNullOrBlank()
        val showReason = !evaluation.reason.isNullOrBlank() &&
            evaluation.state != AppAdaptationState.COMPATIBLE_VERIFIED &&
            evaluation.state != AppAdaptationState.NOT_INSTALLED_OPTIONAL &&
            evaluation.state != AppAdaptationState.NOT_INSTALLED_SIBLING
        val showQuickScope = evaluation.state == AppAdaptationState.MISSING_LSPOSED_SCOPE &&
            isModuleActive &&
            spec.requiresLsposedScope

        if (hasVariant || showReason || showQuickScope) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                evaluation.detectedVariantLabel?.takeIf { it.isNotBlank() }?.let { variantLabel ->
                    val isUnsupported = evaluation.state == AppAdaptationState.UNSUPPORTED_VARIANT
                    MicroBadge(
                        text = variantLabel,
                        contentColor = if (isUnsupported) colors.onWarningContainer else colors.onTealContainer,
                        containerColor = if (isUnsupported) colors.warningContainer else colors.tealContainer,
                    )
                }
                if (showReason) {
                    Text(
                        text = evaluation.reason.orEmpty(),
                        style = type.caption,
                        color = when (evaluation.state) {
                            AppAdaptationState.INCOMPATIBLE_VERSION,
                            AppAdaptationState.INCOMPATIBLE_BYTECODE,
                            AppAdaptationState.RUNTIME_CIRCUIT_OPEN,
                            AppAdaptationState.NOT_INSTALLED_REQUIRED,
                            -> colors.danger
                            AppAdaptationState.MISSING_LSPOSED_SCOPE,
                            AppAdaptationState.COMPATIBLE_DEGRADED,
                            AppAdaptationState.UNSUPPORTED_VARIANT,
                            -> colors.warning
                            else -> colors.inkSecondary
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showQuickScope) {
                    ActionChip(
                        text = "请求作用域",
                        accentColor = colors.warning,
                        onClick = onRequestScope,
                    )
                }
            }
        }
    }
}

private fun isActionableState(state: AppAdaptationState): Boolean = when (state) {
    AppAdaptationState.NOT_INSTALLED_REQUIRED,
    AppAdaptationState.INCOMPATIBLE_VERSION,
    AppAdaptationState.INCOMPATIBLE_BYTECODE,
    AppAdaptationState.RUNTIME_CIRCUIT_OPEN,
    AppAdaptationState.UNSUPPORTED_VARIANT,
    AppAdaptationState.MISSING_LSPOSED_SCOPE,
    AppAdaptationState.COMPATIBLE_DEGRADED,
    -> true

    else -> false
}

/** Semantic pill styling covering all 14 [AppAdaptationState] states using WearBridgeColors tokens. */
@Composable
internal fun adaptationStatePillStyle(
    state: AppAdaptationState,
    requiresLsposedScope: Boolean = true,
): CompatPillStyle {
    val colors = WearBridgeTheme.colors
    return when (state) {
        AppAdaptationState.COMPATIBLE_VERIFIED -> CompatPillStyle(
            label = if (requiresLsposedScope) "完全适配" else "版本适配",
            fg = colors.onSuccessContainer,
            bg = colors.successContainer,
            dot = colors.success,
        )

        AppAdaptationState.COMPATIBLE_BEYOND_TESTED -> CompatPillStyle(
            label = "超测可用",
            fg = colors.onTealContainer,
            bg = colors.tealContainer,
            dot = colors.teal,
        )

        AppAdaptationState.COMPATIBLE_DEGRADED -> CompatPillStyle(
            label = "部分降级",
            fg = colors.onWarningContainer,
            bg = colors.warningContainer,
            dot = colors.warning,
        )

        AppAdaptationState.PENDING_VERIFICATION -> CompatPillStyle(
            label = "待扫描",
            fg = colors.onPrimaryContainer,
            bg = colors.primaryContainer,
            dot = colors.primary,
        )

        AppAdaptationState.MISSING_LSPOSED_SCOPE -> CompatPillStyle(
            label = "待勾作用域",
            fg = colors.onWarningContainer,
            bg = colors.warningContainer,
            dot = colors.warning,
        )

        AppAdaptationState.UNSUPPORTED_VARIANT -> CompatPillStyle(
            label = "非适配版",
            fg = colors.onWarningContainer,
            bg = colors.warningContainer,
            dot = colors.warning,
        )

        AppAdaptationState.INCOMPATIBLE_VERSION -> CompatPillStyle(
            label = "版本不兼容",
            fg = colors.onDangerContainer,
            bg = colors.dangerContainer,
            dot = colors.danger,
        )

        AppAdaptationState.INCOMPATIBLE_BYTECODE -> CompatPillStyle(
            label = "字节码不兼容",
            fg = colors.onDangerContainer,
            bg = colors.dangerContainer,
            dot = colors.danger,
        )

        AppAdaptationState.RUNTIME_CIRCUIT_OPEN -> CompatPillStyle(
            label = "异常熔断",
            fg = colors.onDangerContainer,
            bg = colors.dangerContainer,
            dot = colors.danger,
        )

        AppAdaptationState.NOT_INSTALLED_REQUIRED -> CompatPillStyle(
            label = "缺少必需",
            fg = colors.onDangerContainer,
            bg = colors.dangerContainer,
            dot = colors.danger,
        )

        AppAdaptationState.WATCH_NOT_CONNECTED -> CompatPillStyle(
            label = "未连手表",
            fg = colors.inkSecondary,
            bg = colors.well,
            dot = null,
        )

        AppAdaptationState.NOT_INSTALLED_OPTIONAL -> CompatPillStyle(
            label = "未安装",
            fg = colors.inkTertiary,
            bg = colors.well,
            dot = null,
        )

        AppAdaptationState.NOT_INSTALLED_SIBLING -> CompatPillStyle(
            label = "其他型号",
            fg = colors.inkTertiary,
            bg = colors.well,
            dot = null,
        )

        AppAdaptationState.NOT_APPLICABLE_ROM -> CompatPillStyle(
            label = "不适用",
            fg = colors.inkTertiary,
            bg = colors.well,
            dot = null,
        )
    }
}

/** Human-readable display labels for `affectedFeatureIds` declared in `supported_apps_v1.json`. */
internal fun adaptationFeatureLabel(featureId: String): String = when (featureId) {
    "wearable_device_unlock" -> "穿戴设备与智能卡解锁"
    "camera_controller" -> "手表遥控相机"
    "sleep_dnd_sync" -> "双向睡眠与勿扰联动"
    "watch_telemetry" -> "手表电量与佩戴遥测"
    "wifi_sync" -> "Root Wi-Fi 密码同步"
    "calendar_enhance" -> "日历日程增强"
    "voice_recorder_enhance" -> "手表录音高速传输"
    "voice_recorder_mi_import" -> "录音自动导入小米录音机"
    "shealth_region_unlock" -> "三星健康地区解锁"
    "shealth_advanced_unlock" -> "三星健康进阶功能"
    "health_bridge" -> "21 类健康数据桥接"
    "shm_region_unlock" -> "ECG / 血压地区解锁"
    "shm_age_gate_unlock" -> "SHM 解除 22 岁限制"
    "spay_update_bypass" -> "智能卡跳过更新检测"
    "spay_account_fix" -> "智能卡国行账号修复"
    "watchlink_toolkit" -> "手表端特权工具箱"
    "watch_silent_apk_install" -> "手表免点击静默装 APK"
    "watch_bt_battery_broadcast" -> "系统蓝牙电量显示"
    "watch_device_center_bridge" -> "HyperOS 融合设备中心"
    "alarm_sync" -> "闹钟双向同步"
    "timer_sync" -> "倒计时双向同步"
    "world_clock_sync" -> "世界时钟同步"
    else -> featureId
}
