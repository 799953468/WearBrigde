package com.alfred.wearbridge.ui.compat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.PointResolveStatus
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.data.compat.PackageCompatUiSummary
import com.alfred.wearbridge.data.compat.UnitCompatUiItem
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.ExpandLess
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val compatTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

/**
 * Per-APK compatibility diagnostic & recovery sheet displaying:
 * - Target APK metadata (`packageName`, `versionName (longVersionCode)`, split count, scan mode,
 *   LSPosed scope state, last scan time)
 * - Quick actions (`重新扫描`, `请求作用域`, `重启应用`, `导出 JSON`, `复制摘要`)
 * - Expandable `HookUnit` -> per-`HookPoint` resolution table + collapsible `高级控制`
 *   (`重置熔断`, `FORCE_DISABLE`, and `ConfirmDialog`-guarded `FORCE_ENABLE`)
 * - Recent `RUNTIME_FAULT` stack tops
 */
@Composable
fun ApkCompatDetailSheet(
    pkg: PackageCompatUiSummary?,
    isModuleActive: Boolean,
    canRunRoot: Boolean,
    show: Boolean,
    onAction: (AppUiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var pendingForceEnableUnit by remember { mutableStateOf<String?>(null) }

    WindowBottomSheet(
        show = show && pkg != null,
        title = pkg?.displayName,
        onDismissRequest = onDismiss,
    ) {
        if (pkg != null) {
            val pill = compatStatePillColors(pkg)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Metadata header pills
                Text(
                    text = pkg.packageName,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                )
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
                    if (pkg.versionName != null) {
                        StatusPill(
                            text = "v${pkg.versionName} (${pkg.longVersionCode ?: -1L})",
                            contentColor = colors.inkSecondary,
                            containerColor = colors.well,
                        )
                    }
                    if (pkg.splitCount > 0) {
                        StatusPill(
                            text = "${pkg.splitCount} splits",
                            contentColor = colors.inkSecondary,
                            containerColor = colors.well,
                        )
                    }
                    when (pkg.inLspScope) {
                        true -> StatusPill("作用域已勾选", colors.primary, colors.primaryContainer)
                        false -> StatusPill("未勾选作用域", colors.warning, colors.warningContainer)
                        null -> Unit
                    }
                    if (pkg.scannedAtMs > 0L) {
                        StatusPill(
                            text = "扫描 ${formatCompatTime(pkg.scannedAtMs)}",
                            contentColor = colors.inkTertiary,
                            containerColor = colors.well,
                        )
                    }
                }

                when (pkg.scanFallbackReason) {
                    ScanFallbackReason.DEX_STRIPPED_APK -> InlineCallout(
                        text = "运行期反射验证（系统预编译 APK 无内嵌 DEX）：支持运行时反射的 Hook 正常生效，无需静态 DEX 扫描。",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                    )
                    ScanFallbackReason.APK_UNREADABLE -> InlineCallout(
                        text = "目标 APK 文件受限无法直读，已退回运行期反射验证；授予 Root 权限后可启用静态扫描。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                    ScanFallbackReason.DEXKIT_INIT_ERROR -> InlineCallout(
                        text = "静态扫描引擎初始化异常，已自动退回运行期反射验证。",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                    null -> Unit
                }

                // Quick action chips
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChip(
                        text = if (pkg.isScanning) "扫描中…" else "重新扫描",
                        icon = MiuixIcons.Refresh,
                        prominent = true,
                        enabled = !pkg.isScanning,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.ScanPackageCompat(pkg.packageName, force = true)) },
                    )
                    if (pkg.inLspScope == false && isModuleActive) {
                        ActionChip(
                            text = "请求作用域",
                            accentColor = colors.warning,
                            onClick = { onAction(AppUiAction.RequestLspScope(pkg.packageName)) },
                        )
                    }
                    if (canRunRoot) {
                        ActionChip(
                            text = "重启应用",
                            accentColor = colors.inkSecondary,
                            onClick = { onAction(AppUiAction.RestartTargetPackage(pkg.packageName)) },
                        )
                    }
                    ActionChip(
                        text = "导出诊断",
                        icon = MiuixIcons.Share,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.ExportCompatDiagnostics(pkg.packageName)) },
                    )
                    ActionChip(
                        text = "复制摘要",
                        icon = MiuixIcons.Copy,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.CopyCompatDiagnosticsSummary(pkg.packageName)) },
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = colors.divider)

                // HookUnit breakdown
                Text(
                    text = "Hook 单元详情（${pkg.units.size}）",
                    style = type.label,
                    color = colors.inkPrimary,
                )
                if (pkg.units.isEmpty()) {
                    Text(
                        text = "当前阶段该应用尚未注册声明式扫描单元（仍由现有 Hook 正常运行，将在后续迁移阶段逐步接入自动扫描）。",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pkg.units.forEach { unit ->
                            UnitCompatExpandableCard(
                                unit = unit,
                                onResetBreaker = {
                                    onAction(AppUiAction.ResetUnitCircuitBreaker(pkg.packageName, unit.unitId))
                                },
                                onSetOverride = { ov ->
                                    if (ov == UnitOverride.FORCE_ENABLE) {
                                        pendingForceEnableUnit = unit.unitId
                                    } else {
                                        onAction(AppUiAction.SetUnitOverride(pkg.packageName, unit.unitId, ov))
                                    }
                                },
                            )
                        }
                    }
                }

                // Recent runtime faults
                if (pkg.recentFaults.isNotEmpty()) {
                    HorizontalDivider(thickness = 0.5.dp, color = colors.divider)
                    Text(
                        text = "最近运行期异常（${pkg.recentFaults.size}）",
                        style = type.label,
                        color = colors.danger,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pkg.recentFaults.take(10).forEach { fault ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(WearBridgeTokens.TileShape)
                                    .background(colors.well)
                                    .border(WearBridgeTokens.HairlineBorder, colors.danger.copy(alpha = 0.25f), WearBridgeTokens.TileShape)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${fault.payload.unitId} · ${fault.payload.phase.name}",
                                        style = type.label,
                                        color = colors.inkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (fault.payload.tripped) {
                                        MicroBadge("已熔断", colors.danger, colors.dangerContainer)
                                    }
                                }
                                Text(
                                    text = "${fault.payload.errorClass}: ${fault.payload.errorMessage}",
                                    style = type.monoMeta,
                                    color = colors.danger,
                                )
                                if (fault.payload.stackTop.isNotBlank()) {
                                    Text(
                                        text = fault.payload.stackTop,
                                        style = type.monoMeta,
                                        color = colors.inkSecondary,
                                    )
                                }
                                Text(
                                    text = "${formatCompatTime(fault.timestampMs)} · proc=${fault.processName} · count=${fault.payload.failureCount}",
                                    style = type.caption,
                                    color = colors.inkTertiary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ConfirmDialog(
        show = pendingForceEnableUnit != null && pkg != null,
        title = "开启安全探测覆盖 (FORCE_ENABLE)？",
        summary = "仅用于开发与新版本适配测试：将绕过熔断状态与降级拦截；若静态符号缺失仅尝试安全运行时探测，绝不会盲目 Hook 空目标。重启目标应用后生效。",
        confirmText = "确认开启",
        onConfirm = {
            val targetUnit = pendingForceEnableUnit
            val targetPkg = pkg?.packageName
            pendingForceEnableUnit = null
            if (targetUnit != null && targetPkg != null) {
                onAction(AppUiAction.SetUnitOverride(targetPkg, targetUnit, UnitOverride.FORCE_ENABLE))
            }
        },
        onDismiss = { pendingForceEnableUnit = null },
    )
}

@Composable
private fun UnitCompatExpandableCard(
    unit: UnitCompatUiItem,
    onResetBreaker: () -> Unit,
    onSetOverride: (UnitOverride?) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var expanded by remember(unit.unitId) {
        mutableStateOf(
            unit.effectiveState == HookAvailabilityState.INCOMPATIBLE_STATIC ||
                unit.effectiveState == HookAvailabilityState.RUNTIME_FAILED,
        )
    }
    var showAdvanced by remember(unit.unitId) { mutableStateOf(false) }
    val pill = unitStatePillStyle(unit.effectiveState)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(WearBridgeTokens.TileShape)
            .background(colors.well)
            .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.TileShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = unit.unitId,
                    style = type.label,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!unit.summaryReason.isNullOrBlank()) {
                    Text(
                        text = unit.summaryReason,
                        style = type.caption,
                        color = if (unit.effectiveState == HookAvailabilityState.RUNTIME_FAILED ||
                            unit.effectiveState == HookAvailabilityState.INCOMPATIBLE_STATIC
                        ) {
                            colors.danger
                        } else {
                            colors.inkSecondary
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            StatusPill(
                text = pill.label,
                contentColor = pill.fg,
                containerColor = pill.bg,
                dotColor = pill.dot,
            )
        }

        if (unit.override != null || unit.runtimeObservation != null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                unit.override?.let { ov ->
                    MicroBadge(
                        text = "覆盖：${ov.name}",
                        contentColor = colors.warning,
                        containerColor = colors.warningContainer,
                    )
                }
                unit.runtimeObservation?.let { obs ->
                    MicroBadge(
                        text = "运行态：${obs.installedHooks} hooks (${obs.elapsedMs}ms)",
                        contentColor = colors.inkSecondary,
                        containerColor = colors.card,
                    )
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (unit.points.isNotEmpty()) {
                    unit.points.forEach { (pointId, rec) ->
                        val pointColor = when (rec.status) {
                            PointResolveStatus.RESOLVED -> colors.primary
                            PointResolveStatus.RUNTIME_DEFERRED -> colors.inkSecondary
                            PointResolveStatus.MISSING_OPTIONAL -> colors.warning
                            PointResolveStatus.MISSING_REQUIRED,
                            PointResolveStatus.MISSING_GUARD,
                            PointResolveStatus.AMBIGUOUS,
                            -> colors.danger
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(WearBridgeTokens.TileShape)
                                .background(colors.card)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = pointId,
                                    style = type.monoMeta,
                                    color = colors.inkPrimary,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = rec.status.name,
                                    style = type.microBadge,
                                    color = pointColor,
                                )
                            }
                            val strat = rec.strategyUsed?.name ?: "NONE"
                            val memberSummary = rec.members.firstOrNull()?.let { m ->
                                if (m.name.isNotEmpty()) "${m.owner}#${m.name}${m.descriptor}" else m.owner
                            }
                            Text(
                                text = "strategy=$strat · candidates=${rec.candidatesFound}" +
                                    (memberSummary?.let { "\n$it" } ?: ""),
                                style = type.monoMeta,
                                color = colors.inkSecondary,
                            )
                            if (!rec.diagnosticHint.isNullOrBlank()) {
                                Text(
                                    text = rec.diagnosticHint,
                                    style = type.caption,
                                    color = colors.inkTertiary,
                                )
                            }
                        }
                    }
                }

                // Collapsible Advanced Developer Controls
                ActionChip(
                    text = if (showAdvanced) "收起高级控制" else "高级控制",
                    icon = if (showAdvanced) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                    accentColor = colors.inkSecondary,
                    onClick = { showAdvanced = !showAdvanced },
                )
                AnimatedVisibility(visible = showAdvanced) {
                    FlowRow(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (unit.trippedRecord != null || unit.effectiveState == HookAvailabilityState.RUNTIME_FAILED) {
                            ActionChip(
                                text = "重置熔断",
                                prominent = true,
                                accentColor = colors.warning,
                                onClick = onResetBreaker,
                            )
                        }
                        if (unit.override != UnitOverride.FORCE_DISABLE) {
                            ActionChip(
                                text = "强制禁用",
                                accentColor = colors.danger,
                                onClick = { onSetOverride(UnitOverride.FORCE_DISABLE) },
                            )
                        }
                        if (unit.override != UnitOverride.FORCE_ENABLE) {
                            ActionChip(
                                text = "强制探测覆盖",
                                accentColor = colors.warning,
                                onClick = { onSetOverride(UnitOverride.FORCE_ENABLE) },
                            )
                        }
                        if (unit.override != null) {
                            ActionChip(
                                text = "恢复自动策略",
                                accentColor = colors.primary,
                                onClick = { onSetOverride(null) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatCompatTime(epochMs: Long): String =
    compatTimeFormatter.format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))
