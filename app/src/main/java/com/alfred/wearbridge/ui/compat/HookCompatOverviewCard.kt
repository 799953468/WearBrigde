package com.alfred.wearbridge.ui.compat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.ScanFallbackReason
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.compat.PackageCompatUiSummary
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share

/**
 * Multi-version APK compatibility matrix card displaying per-APK scan status, LSPosed scope
 * coverage, dex-stripped reflection mode notice, and 1-tap rescan/diagnostic export controls.
 *
 * Used in System Seg 0 ([EnvironmentToolsSection]) and compactly as Group 4 on [SetupScreen].
 */
@Composable
fun HookCompatOverviewCard(
    compat: HookCompatUiState,
    isModuleActive: Boolean,
    onAction: (AppUiAction) -> Unit,
    onInspectPackage: (String) -> Unit,
    modifier: Modifier = Modifier,
    installedOnly: Boolean = false,
    title: String = "目标应用兼容性扫描",
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val orderedPackages = PackageNames.ALL_HOOK_SCOPES.map { pkg ->
        compat.packages[pkg] ?: PackageCompatUiSummary(
            packageName = pkg,
            displayName = TargetPackageLabels.displayName(pkg),
            installed = false,
        )
    }.let { list ->
        if (installedOnly) {
            list.filter { it.installed }
        } else {
            list.sortedByDescending { it.installed }
        }
    }

    val (badgeText, badgeFg, badgeBg) = when {
        compat.isScanningAny -> Triple("扫描中…", colors.primary, colors.primaryContainer)
        compat.totalRuntimeFailedUnits > 0 -> Triple(
            "${compat.totalRuntimeFailedUnits} 项异常熔断",
            colors.danger,
            colors.dangerContainer,
        )
        compat.totalAutoDisabledUnits > 0 -> Triple(
            "${compat.totalAutoDisabledUnits} 项已自动禁用",
            colors.danger,
            colors.dangerContainer,
        )
        compat.totalDegradedUnits > 0 -> Triple(
            "${compat.totalDegradedUnits} 项降级",
            colors.warning,
            colors.warningContainer,
        )
        compat.installedPackageCount > 0 -> Triple("全部兼容", colors.primary, colors.primaryContainer)
        else -> Triple("待检测", colors.inkTertiary, colors.well)
    }

    val subtitle = if (compat.installedPackageCount > 0) {
        "已检测到 ${compat.installedPackageCount}/${PackageNames.ALL_HOOK_SCOPES.size} 个作用域应用 · 点按查看详情与诊断"
    } else {
        "自动扫描目标 APK 符号兼容性，缺失或异常的 Hook 将自动禁用避免宿主闪退"
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            if (orderedPackages.isEmpty()) {
                Text(
                    text = "暂未检测到已安装的目标应用，安装后将自动扫描并缓存兼容性信息。",
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                orderedPackages.forEachIndexed { idx, pkg ->
                    if (idx > 0) CardDivider()
                    PackageCompatRow(
                        pkg = pkg,
                        isModuleActive = isModuleActive,
                        onRequestScope = { onAction(AppUiAction.RequestLspScope(pkg.packageName)) },
                        onClick = { onInspectPackage(pkg.packageName) },
                    )
                }
            }

            CardDivider()
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ActionChip(
                    text = if (compat.isScanningAny) "扫描中…" else "重新扫描全部",
                    icon = MiuixIcons.Refresh,
                    prominent = true,
                    enabled = !compat.isScanningAny,
                    accentColor = colors.primary,
                    onClick = { onAction(AppUiAction.ScanAllCompat(force = true)) },
                )
                if (!installedOnly) {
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
            }
        }
    }
}

@Composable
private fun PackageCompatRow(
    pkg: PackageCompatUiSummary,
    isModuleActive: Boolean,
    onRequestScope: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val (pillText, pillFg, pillBg, pillDot) = compatStatePillColors(pkg)
    val versionLine = when {
        !pkg.installed -> "未安装"
        pkg.versionName != null && pkg.longVersionCode != null ->
            "v${pkg.versionName} (${pkg.longVersionCode})" +
                if (pkg.splitCount > 0) " · ${pkg.splitCount} splits" else ""
        pkg.versionName != null -> "v${pkg.versionName}"
        else -> "已安装"
    }
    val modeNote = when (pkg.scanFallbackReason) {
        ScanFallbackReason.DEX_STRIPPED_APK -> "运行期反射验证（系统预编译 APK）"
        ScanFallbackReason.APK_UNREADABLE -> "APK 受限无法直读，已退回反射验证"
        ScanFallbackReason.DEXKIT_INIT_ERROR -> "静态引擎异常，已退回反射验证"
        null -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = pkg.installed, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pkg.displayName,
                    style = type.cardTitle,
                    color = if (pkg.installed) colors.inkPrimary else colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = versionLine,
                    style = type.monoMeta,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (modeNote != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = modeNote,
                        style = type.caption,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (pkg.isScanning) {
                InfiniteProgressIndicator(modifier = Modifier.size(18.dp))
            } else {
                StatusPill(
                    text = pillText,
                    contentColor = pillFg,
                    containerColor = pillBg,
                    dotColor = pillDot,
                )
            }

            if (pkg.installed) {
                Icon(
                    imageVector = MiuixIcons.ChevronForward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.inkTertiary,
                )
            }
        }

        if (pkg.installed && pkg.inLspScope == false) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MicroBadge(
                    text = "未勾选 LSPosed 作用域",
                    contentColor = colors.warning,
                    containerColor = colors.warningContainer,
                )
                if (isModuleActive) {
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

@Composable
internal fun compatStatePillColors(
    pkg: PackageCompatUiSummary,
): CompatPillStyle {
    val colors = WearBridgeTheme.colors
    return when {
        !pkg.installed -> CompatPillStyle("未安装", colors.inkTertiary, colors.well, null)
        pkg.isScanning -> CompatPillStyle("扫描中", colors.primary, colors.primaryContainer, null)
        pkg.runtimeFailedCount > 0 -> CompatPillStyle(
            "${pkg.runtimeFailedCount} 项熔断",
            colors.danger,
            colors.dangerContainer,
            colors.danger,
        )
        pkg.incompatibleCount > 0 -> CompatPillStyle(
            "${pkg.incompatibleCount} 项禁用",
            colors.danger,
            colors.dangerContainer,
            colors.danger,
        )
        pkg.degradedCount > 0 -> CompatPillStyle(
            "${pkg.degradedCount} 项降级",
            colors.warning,
            colors.warningContainer,
            colors.warning,
        )
        pkg.scannedAtMs > 0L -> CompatPillStyle(
            "兼容",
            colors.primary,
            colors.primaryContainer,
            colors.primary,
        )
        else -> CompatPillStyle("待扫描", colors.inkSecondary, colors.well, null)
    }
}

internal data class CompatPillStyle(
    val label: String,
    val fg: Color,
    val bg: Color,
    val dot: Color?,
)

@Composable
internal fun unitStatePillStyle(state: HookAvailabilityState): CompatPillStyle {
    val colors = WearBridgeTheme.colors
    return when (state) {
        HookAvailabilityState.AVAILABLE -> CompatPillStyle("兼容", colors.primary, colors.primaryContainer, colors.primary)
        HookAvailabilityState.DEGRADED -> CompatPillStyle("部分降级", colors.warning, colors.warningContainer, colors.warning)
        HookAvailabilityState.INCOMPATIBLE_STATIC -> CompatPillStyle("已自动禁用", colors.danger, colors.dangerContainer, colors.danger)
        HookAvailabilityState.RUNTIME_FAILED -> CompatPillStyle("异常熔断", colors.danger, colors.dangerContainer, colors.danger)
        HookAvailabilityState.USER_DISABLED -> CompatPillStyle("已关闭", colors.inkTertiary, colors.well, null)
        HookAvailabilityState.PENDING_SCAN -> CompatPillStyle("待扫描", colors.inkSecondary, colors.well, null)
        HookAvailabilityState.NOT_INSTALLED -> CompatPillStyle("未安装", colors.inkTertiary, colors.well, null)
    }
}
