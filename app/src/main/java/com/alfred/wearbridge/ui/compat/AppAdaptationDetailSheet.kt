package com.alfred.wearbridge.ui.compat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationEvaluation
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.compat.adaptation.HostPlatform
import com.alfred.wearbridge.core.compat.adaptation.RemediationAction
import com.alfred.wearbridge.core.compat.adaptation.RuleSeverity
import com.alfred.wearbridge.core.compat.adaptation.VersionRangeMatchStatus
import com.alfred.wearbridge.data.compat.PackageCompatUiSummary
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/**
 * Unified per-app adaptation range, 3-layer verification, and Hook unit recovery detail sheet.
 *
 * Keyed by `appId` (works for installed apps, uninstalled apps, non-hook companions, unsupported
 * same-package variants, and offline Wear OS WatchLink companion).
 */
@Composable
fun AppAdaptationDetailSheet(
    evaluation: AppAdaptationEvaluation?,
    pkgSummary: PackageCompatUiSummary?,
    isModuleActive: Boolean,
    canRunRoot: Boolean,
    show: Boolean,
    onAction: (AppUiAction) -> Unit,
    isXiaomiRom: Boolean = false,
    onOpenWatchPlugin: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var pendingForceEnableUnit by remember(evaluation?.appId) { mutableStateOf<String?>(null) }
    var showSpayRepairConfirm by remember(evaluation?.appId) { mutableStateOf(false) }

    val hasHookIssue = evaluation?.state == AppAdaptationState.INCOMPATIBLE_BYTECODE ||
        evaluation?.state == AppAdaptationState.RUNTIME_CIRCUIT_OPEN ||
        evaluation?.state == AppAdaptationState.COMPATIBLE_DEGRADED
    var showHookUnits by remember(evaluation?.appId, hasHookIssue) { mutableStateOf(hasHookIssue) }

    WindowBottomSheet(
        show = show && evaluation != null,
        title = evaluation?.spec?.displayName,
        onDismissRequest = onDismiss,
    ) {
        if (evaluation != null) {
            val spec = evaluation.spec
            val isPhoneApp = spec.platform == HostPlatform.PHONE_ANDROID
            val pill = adaptationStatePillStyle(
                state = evaluation.state,
                requiresLsposedScope = spec.requiresLsposedScope,
            )
            val activeRange = spec.variants
                .firstOrNull { it.variantId == evaluation.detectedVariantId }
                ?.versionRangeOverride
                ?: spec.versionRange

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. Package name (tap to copy) & status badges
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.ChipShape)
                        .clickable(role = Role.Button) {
                            onAction(AppUiAction.CopyText(spec.displayName, spec.packageName))
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = spec.packageName,
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.monoMeta,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = MiuixIcons.Copy,
                        contentDescription = "复制包名",
                        modifier = Modifier.size(13.dp),
                        tint = colors.inkTertiary,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(
                        text = pill.label,
                        contentColor = pill.fg,
                        containerColor = pill.bg,
                        dotColor = pill.dot,
                    )
                    evaluation.detectedVariantLabel?.takeIf { it.isNotBlank() }?.let { variantLabel ->
                        val isUnsupported = evaluation.state == AppAdaptationState.UNSUPPORTED_VARIANT
                        MicroBadge(
                            text = variantLabel,
                            contentColor = if (isUnsupported) colors.onWarningContainer else colors.onTealContainer,
                            containerColor = if (isUnsupported) colors.warningContainer else colors.tealContainer,
                        )
                    }
                    if (pkgSummary != null && pkgSummary.splitCount > 0) {
                        StatusPill(
                            text = "${pkgSummary.splitCount} splits",
                            contentColor = colors.inkSecondary,
                            containerColor = colors.well,
                        )
                    }
                    if (pkgSummary != null && pkgSummary.scannedAtMs > 0L) {
                        StatusPill(
                            text = "扫描 ${formatCompatTime(pkgSummary.scannedAtMs)}",
                            contentColor = colors.inkTertiary,
                            containerColor = colors.well,
                        )
                    }
                }

                if (spec.roleSummary.isNotBlank()) {
                    Text(
                        text = spec.roleSummary,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }

                // 2. Prominent Version Range vs Installed Version + 3-Layer Verification Card
                TonalWell(
                    cornerRadius = WearBridgeTokens.WellRadius,
                    containerColor = colors.well,
                    contentPadding = PaddingValues(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = if (isPhoneApp) "当前已装版本" else "手表端版本",
                                style = type.caption,
                                color = colors.inkTertiary,
                            )
                            val installedHeadline = when {
                                !isPhoneApp && evaluation.state == AppAdaptationState.WATCH_NOT_CONNECTED ->
                                    evaluation.installedVersionName?.takeIf { it.isNotBlank() }
                                        ?.let { "v$it（离线）" } ?: "未连接"
                                evaluation.installed && !evaluation.installedVersionName.isNullOrBlank() ->
                                    "v${evaluation.installedVersionName}"
                                evaluation.installed -> "已安装"
                                else -> "未安装"
                            }
                            Text(
                                text = installedHeadline,
                                style = type.rowTitle.copy(fontWeight = FontWeight.SemiBold),
                                color = when (evaluation.versionMatchStatus) {
                                    VersionRangeMatchStatus.BELOW_MIN,
                                    VersionRangeMatchStatus.DENYLIST_BLOCKING,
                                    -> colors.danger
                                    VersionRangeMatchStatus.DENYLIST_WARNING -> colors.warning
                                    VersionRangeMatchStatus.ABOVE_TESTED_MAX -> colors.teal
                                    else -> if (evaluation.installed) colors.inkPrimary else colors.inkTertiary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            evaluation.installedVersionCode?.takeIf { it > 0L }?.let { vc ->
                                Text(
                                    text = "versionCode $vc",
                                    style = type.monoMeta,
                                    color = colors.inkTertiary,
                                    maxLines = 1,
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1.15f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "适配版本范围",
                                style = type.caption,
                                color = colors.inkTertiary,
                            )
                            Text(
                                text = activeRange.displaySummary(),
                                style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.inkPrimary,
                            )
                            val minStr = activeRange.minSupported?.versionName?.takeIf { it.isNotBlank() }
                            val maxStr = activeRange.testedMax?.versionName?.takeIf { it.isNotBlank() }
                            if (minStr != null || maxStr != null) {
                                Text(
                                    text = buildList {
                                        if (minStr != null) add("最低 $minStr")
                                        if (maxStr != null) add("已测上限 $maxStr")
                                    }.joinToString(" · "),
                                    style = type.monoMeta,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                    Spacer(Modifier.height(10.dp))

                    // Three-layer verification breakdown
                    VerificationLayerRow(
                        layer = "① 版本与变体",
                        summary = evaluation.layer1Summary,
                    )
                    Spacer(Modifier.height(6.dp))
                    VerificationLayerRow(
                        layer = "② 字节码扫描",
                        summary = evaluation.layer2Summary,
                    )
                    Spacer(Modifier.height(6.dp))
                    VerificationLayerRow(
                        layer = "③ 作用域与运行态",
                        summary = evaluation.layer3Summary,
                    )
                }

                // Reason / denylist / behavior notes
                if (!evaluation.reason.isNullOrBlank()) {
                    val calloutTone = when (evaluation.state) {
                        AppAdaptationState.INCOMPATIBLE_VERSION,
                        AppAdaptationState.INCOMPATIBLE_BYTECODE,
                        AppAdaptationState.RUNTIME_CIRCUIT_OPEN,
                        AppAdaptationState.NOT_INSTALLED_REQUIRED,
                        -> CalloutTone.DANGER
                        AppAdaptationState.MISSING_LSPOSED_SCOPE,
                        AppAdaptationState.UNSUPPORTED_VARIANT,
                        AppAdaptationState.COMPATIBLE_DEGRADED,
                        -> CalloutTone.WARNING
                        else -> CalloutTone.INFO
                    }
                    InlineCallout(
                        text = evaluation.reason,
                        tone = calloutTone,
                        icon = MiuixIcons.Info,
                    )
                }

                when (pkgSummary?.scanFallbackReason) {
                    ScanFallbackReason.DEX_STRIPPED_APK -> InlineCallout(
                        text = "系统预编译 APK，已采用运行期反射验证",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                    )

                    ScanFallbackReason.APK_UNREADABLE -> InlineCallout(
                        text = "APK 无法直读，已退回反射验证（授予 Root 可静态扫描）",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )

                    ScanFallbackReason.DEXKIT_INIT_ERROR -> InlineCallout(
                        text = "静态扫描异常，已退回运行期反射验证",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )

                    null -> Unit
                }

                if (evaluation.activeNotes.isNotEmpty() || activeRange.denylist.isNotEmpty()) {
                    TonalWell(
                        cornerRadius = WearBridgeTokens.WellRadius,
                        containerColor = colors.cardTinted,
                        contentPadding = PaddingValues(12.dp),
                    ) {
                        Text(
                            text = "版本说明与注意事项",
                            style = type.label.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.inkPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        val lines = buildList {
                            addAll(evaluation.activeNotes)
                            if (evaluation.activeNotes.isEmpty()) {
                                activeRange.denylist.forEach { rule ->
                                    val tag = if (rule.severity == RuleSeverity.BLOCKING) "不兼容" else "降级提示"
                                    add("[$tag] ${rule.reason}")
                                }
                            }
                        }.distinct()
                        lines.forEach { line ->
                            Text(
                                text = "• $line",
                                style = type.caption,
                                color = colors.inkSecondary,
                            )
                        }
                    }
                }

                // 3. Contextual remediation action chips
                val actions = evaluation.remediationActions
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isPhoneApp && evaluation.installed && spec.requiresLsposedScope &&
                        evaluation.state != AppAdaptationState.UNSUPPORTED_VARIANT
                    ) {
                        ActionChip(
                            text = if (pkgSummary?.isScanning == true) "扫描中…" else "重新扫描",
                            icon = MiuixIcons.Refresh,
                            prominent = true,
                            enabled = pkgSummary?.isScanning != true,
                            accentColor = colors.primary,
                            onClick = {
                                onAction(AppUiAction.ScanPackageCompat(spec.packageName, force = true))
                            },
                        )
                    }

                    if (RemediationAction.REQUEST_LSP_SCOPE in actions && isModuleActive) {
                        ActionChip(
                            text = "请求作用域",
                            prominent = true,
                            accentColor = colors.warning,
                            onClick = { onAction(AppUiAction.RequestLspScope(spec.packageName)) },
                        )
                    }

                    if (RemediationAction.REMOVE_LSP_SCOPE in actions && canRunRoot) {
                        ActionChip(
                            text = "打开 LSPosed 取消勾选",
                            prominent = true,
                            accentColor = colors.warning,
                            onClick = { onAction(AppUiAction.OpenLsposedManager) },
                        )
                    }

                    if (RemediationAction.REPAIR_SPAY_DB in actions && canRunRoot) {
                        ActionChip(
                            text = "修复 5.x 数据库",
                            accentColor = colors.warning,
                            onClick = { showSpayRepairConfirm = true },
                        )
                    }

                    if (RemediationAction.OPEN_WATCH_PLUGIN in actions) {
                        ActionChip(
                            text = "前往手表插件",
                            prominent = true,
                            accentColor = colors.primary,
                            onClick = {
                                onDismiss()
                                onOpenWatchPlugin()
                            },
                        )
                    }

                    if (isPhoneApp && (!evaluation.installed || RemediationAction.OPEN_STORE in actions)) {
                        ActionChip(
                            text = if (evaluation.installed) "前往应用商店更新" else "前往应用商店安装",
                            prominent = !evaluation.installed,
                            accentColor = colors.primary,
                            onClick = { onAction(AppUiAction.OpenStore(spec.packageName)) },
                        )
                    }

                    if (isPhoneApp && evaluation.installed) {
                        ActionChip(
                            text = "应用信息",
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.OpenAppInfo(spec.packageName)) },
                        )
                    }

                    if (isPhoneApp && evaluation.installed && spec.requiresLsposedScope && canRunRoot) {
                        ActionChip(
                            text = "重启应用",
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.RestartTargetPackage(spec.packageName)) },
                        )
                    }

                    if (isPhoneApp && spec.requiresLsposedScope) {
                        ActionChip(
                            text = "导出诊断",
                            icon = MiuixIcons.Share,
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.ExportCompatDiagnostics(spec.packageName)) },
                        )
                        ActionChip(
                            text = "复制摘要",
                            icon = MiuixIcons.Copy,
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.CopyCompatDiagnosticsSummary(spec.packageName)) },
                        )
                    }
                }

                // 4. Affected / supported WearBridge features
                val visibleFeatures = spec.affectedFeatureIds.filter { featureId ->
                    isXiaomiRom || (featureId != "watch_device_center_bridge" && featureId != "voice_recorder_mi_import")
                }
                if (visibleFeatures.isNotEmpty()) {
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                    Text(
                        text = "承载与受影响功能（${visibleFeatures.size}）",
                        style = type.sectionHeader,
                        color = colors.inkSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        visibleFeatures.forEach { featureId ->
                            MicroBadge(
                                text = adaptationFeatureLabel(featureId),
                                contentColor = colors.inkPrimary,
                                containerColor = colors.well,
                            )
                        }
                    }
                }

                // 5. Underlying Hook Units & Runtime Faults (collapsible; auto-expanded on issues)
                if (pkgSummary != null && (pkgSummary.units.isNotEmpty() || pkgSummary.recentFaults.isNotEmpty())) {
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 40.dp)
                            .clickable(role = Role.Button) { showHookUnits = !showHookUnits },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "底层 Hook 单元诊断（${pkgSummary.units.size}）",
                            modifier = Modifier.weight(1f),
                            style = type.sectionHeader,
                            color = colors.inkSecondary,
                        )
                        if (pkgSummary.recentFaults.isNotEmpty()) {
                            MicroBadge(
                                text = "${pkgSummary.recentFaults.size} 条异常",
                                contentColor = colors.onDangerContainer,
                                containerColor = colors.dangerContainer,
                            )
                        }
                        Icon(
                            imageVector = if (showHookUnits) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                            contentDescription = if (showHookUnits) "收起" else "展开",
                            modifier = Modifier.size(16.dp),
                            tint = colors.inkTertiary,
                        )
                    }

                    AnimatedVisibility(visible = showHookUnits) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (unit in pkgSummary.units) {
                                UnitCompatFlatCard(
                                    unit = unit,
                                    onResetBreaker = {
                                        onAction(
                                            AppUiAction.ResetUnitCircuitBreaker(
                                                pkgSummary.packageName,
                                                unit.unitId,
                                            ),
                                        )
                                    },
                                    onSetOverride = { ov ->
                                        if (ov == UnitOverride.FORCE_ENABLE) {
                                            pendingForceEnableUnit = unit.unitId
                                        } else {
                                            onAction(
                                                AppUiAction.SetUnitOverride(
                                                    pkgSummary.packageName,
                                                    unit.unitId,
                                                    ov,
                                                ),
                                            )
                                        }
                                    },
                                )
                            }

                            if (pkgSummary.recentFaults.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(WearBridgeTokens.WellShape)
                                        .background(colors.dangerContainer)
                                        .border(
                                            width = WearBridgeTokens.HairlineBorder,
                                            color = colors.danger.copy(alpha = if (colors.isDark) 0.36f else 0.25f),
                                            shape = WearBridgeTokens.WellShape,
                                        )
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "最近运行期异常（${pkgSummary.recentFaults.size}）",
                                        style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.onDangerContainer,
                                    )
                                    pkgSummary.recentFaults.take(10).forEachIndexed { index, fault ->
                                        if (index > 0) {
                                            HorizontalDivider(
                                                thickness = WearBridgeTokens.DividerThickness,
                                                color = colors.danger.copy(alpha = 0.20f),
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(
                                                text = "[RuntimeFault x${fault.payload.failureCount}] ${fault.payload.unitId} / ${fault.payload.phase.name}",
                                                style = type.codeMono,
                                                color = colors.onDangerContainer,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = "${fault.payload.errorClass}: ${fault.payload.errorMessage}",
                                                style = type.codeMono,
                                                color = colors.danger,
                                            )
                                            if (fault.payload.stackTop.isNotBlank()) {
                                                Text(
                                                    text = fault.payload.stackTop,
                                                    style = type.codeMono,
                                                    color = colors.inkSecondary,
                                                )
                                            }
                                            Text(
                                                text = "${formatCompatTime(fault.timestampMs)} · proc=${fault.processName}",
                                                style = type.monoMeta,
                                                color = colors.inkTertiary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    ConfirmDialog(
        show = pendingForceEnableUnit != null && pkgSummary != null,
        title = "开启安全探测覆盖 (FORCE_ENABLE)？",
        summary = "仅用于开发与新版本适配测试：将绕过熔断状态与降级拦截；若静态符号缺失仅尝试安全运行时探测，绝不会盲目 Hook 空目标。重启目标应用后生效。",
        confirmText = "确认开启",
        onConfirm = {
            val targetUnit = pendingForceEnableUnit
            val targetPkg = pkgSummary?.packageName
            pendingForceEnableUnit = null
            if (targetUnit != null && targetPkg != null) {
                onAction(AppUiAction.SetUnitOverride(targetPkg, targetUnit, UnitOverride.FORCE_ENABLE))
            }
        },
        onDismiss = { pendingForceEnableUnit = null },
    )

    ConfirmDialog(
        show = showSpayRepairConfirm,
        title = "修复三星智能卡数据库？",
        summary = "将停止三星智能卡进程并为 spay.db 补建 inbox_message 表，修复降级或覆盖安装 5.x 后的启动闪退。已有卡片与账号数据会被保留。",
        confirmText = "开始修复",
        onConfirm = {
            showSpayRepairConfirm = false
            onAction(AppUiAction.RepairSpayDatabase)
        },
        onDismiss = { showSpayRepairConfirm = false },
    )
}

@Composable
private fun VerificationLayerRow(
    layer: String,
    summary: String,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = layer,
            style = type.caption.copy(fontWeight = FontWeight.Medium),
            color = colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = summary,
            modifier = Modifier.weight(1f),
            style = type.caption,
            color = colors.inkPrimary,
        )
    }
}
