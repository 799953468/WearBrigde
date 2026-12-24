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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val compatTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

/**
 * Flattened 2-level per-APK compatibility diagnostic & recovery sheet:
 * - Level 1: `WindowBottomSheet` with package metadata pills, reflection fallback notice, and quick actions
 * - Level 2: Single-depth borderless `TonalWell` cards per `HookUnit` with flat divider-separated
 *   `HookPoint` rows (no 3rd-level card nesting), direct recovery controls, and recent runtime faults.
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
        title = pkg?.let { "${it.displayName} · Hook 兼容诊断" },
        onDismissRequest = onDismiss,
    ) {
        if (pkg != null) {
            val pill = compatStatePillColors(pkg)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = pkg.packageName,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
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
                        true -> StatusPill(
                            text = "作用域已勾选",
                            contentColor = colors.onSuccessContainer,
                            containerColor = colors.successContainer,
                        )

                        false -> StatusPill(
                            text = "未勾选作用域",
                            contentColor = colors.onWarningContainer,
                            containerColor = colors.warningContainer,
                        )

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
                        text = "系统预编译 APK，已使用运行期反射验证",
                        tone = CalloutTone.INFO,
                        icon = MiuixIcons.Info,
                    )

                    ScanFallbackReason.APK_UNREADABLE -> InlineCallout(
                        text = "APK 无法直读，已退回反射验证（Root 可静态扫描）",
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

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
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

                HorizontalDivider(
                    thickness = WearBridgeTokens.DividerThickness,
                    color = colors.divider,
                )

                Text(
                    text = "Hook 单元详情（${pkg.units.size}）",
                    style = type.sectionHeader,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (pkg.units.isEmpty()) {
                    Text(
                        text = "暂未注册声明式扫描单元",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (unit in pkg.units) {
                            UnitCompatFlatCard(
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

                if (pkg.recentFaults.isNotEmpty()) {
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                    Text(
                        text = "最近运行期异常（${pkg.recentFaults.size}）",
                        style = type.sectionHeader,
                        color = colors.danger,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val faultsToShow = pkg.recentFaults.take(10)
                        faultsToShow.forEachIndexed { index, fault ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = WearBridgeTokens.DividerThickness,
                                    color = colors.danger.copy(alpha = 0.20f),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "[RuntimeFault x${fault.payload.failureCount}] ${fault.payload.unitId} / ${fault.payload.phase.name}",
                                        style = type.codeMono,
                                        color = colors.onDangerContainer,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (fault.payload.tripped) {
                                        MicroBadge(
                                            text = "已熔断",
                                            contentColor = colors.onDangerContainer,
                                            containerColor = colors.danger.copy(alpha = 0.16f),
                                        )
                                    }
                                }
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
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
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

/**
 * Single-depth unit block inside [ApkCompatDetailSheet] — points render as flat divider-separated rows
 * rather than 3rd-level nested cards.
 */
@Composable
internal fun UnitCompatFlatCard(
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
    val isTripped = unit.trippedRecord != null || unit.effectiveState == HookAvailabilityState.RUNTIME_FAILED

    TonalWell(
        cornerRadius = WearBridgeTokens.WellRadius,
        containerColor = colors.well,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = unit.unitId,
                    style = type.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!unit.summaryReason.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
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
            Icon(
                imageVector = if (expanded) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                modifier = Modifier.size(16.dp),
                tint = colors.inkTertiary,
            )
        }

        if (unit.override != null || unit.runtimeObservation != null) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                unit.override?.let { ov ->
                    MicroBadge(
                        text = "覆盖：${ov.name}",
                        contentColor = colors.onWarningContainer,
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
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (unit.points.isNotEmpty()) {
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                    val pointEntries = unit.points.entries.toList()
                    pointEntries.forEachIndexed { index, (pointId, rec) ->
                        if (index > 0) {
                            HorizontalDivider(
                                thickness = WearBridgeTokens.DividerThickness,
                                color = colors.divider,
                            )
                        }
                        val pointColor = when (rec.status) {
                            PointResolveStatus.RESOLVED -> colors.onSuccessContainer
                            PointResolveStatus.RUNTIME_DEFERRED -> colors.inkSecondary
                            PointResolveStatus.MISSING_OPTIONAL -> colors.onWarningContainer
                            PointResolveStatus.MISSING_REQUIRED,
                            PointResolveStatus.MISSING_GUARD,
                            PointResolveStatus.AMBIGUOUS,
                            -> colors.onDangerContainer
                        }
                        val strategyName = rec.strategyUsed?.name?.lowercase() ?: "none"
                        val statusTag = when (rec.status) {
                            PointResolveStatus.RESOLVED -> "$strategyName · 正常"
                            PointResolveStatus.RUNTIME_DEFERRED -> "runtime · 延迟"
                            PointResolveStatus.MISSING_OPTIONAL -> "可选缺失"
                            else -> rec.status.name
                        }
                        val memberSummary = rec.members.firstOrNull()?.let { m ->
                            if (m.name.isNotEmpty()) {
                                "${m.owner}#${m.name}${m.descriptor}"
                            } else {
                                m.owner
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = pointId,
                                    style = type.monoMeta,
                                    color = colors.inkPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = statusTag,
                                    style = type.monoMeta,
                                    color = pointColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!memberSummary.isNullOrBlank()) {
                                Text(
                                    text = "$memberSummary (candidates=${rec.candidatesFound})",
                                    style = type.monoMeta,
                                    color = colors.inkSecondary,
                                )
                            } else {
                                Text(
                                    text = "strategy=$strategyName · candidates=${rec.candidatesFound}",
                                    style = type.monoMeta,
                                    color = colors.inkSecondary,
                                )
                            }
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

                HorizontalDivider(
                    thickness = WearBridgeTokens.DividerThickness,
                    color = colors.divider,
                )

                // Direct primary recovery actions + collapsible advanced overrides
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (isTripped) {
                        ActionChip(
                            text = "重置熔断并重试",
                            prominent = true,
                            accentColor = colors.warning,
                            onClick = onResetBreaker,
                        )
                    }
                    if (unit.override != null) {
                        ActionChip(
                            text = "恢复自动策略",
                            accentColor = colors.primary,
                            onClick = { onSetOverride(null) },
                        )
                    }
                    ActionChip(
                        text = if (showAdvanced) "收起高级控制" else "高级控制",
                        icon = if (showAdvanced) MiuixIcons.ExpandLess else MiuixIcons.ExpandMore,
                        accentColor = colors.inkSecondary,
                        onClick = { showAdvanced = !showAdvanced },
                    )
                }

                AnimatedVisibility(visible = showAdvanced) {
                    FlowRow(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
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
                    }
                }
            }
        }
    }
}

internal fun formatCompatTime(epochMs: Long): String {
    return compatTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
