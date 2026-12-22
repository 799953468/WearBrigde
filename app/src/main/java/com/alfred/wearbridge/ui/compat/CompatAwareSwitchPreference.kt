package com.alfred.wearbridge.ui.compat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.data.compat.FeatureCompatUiSummary
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/**
 * Compatibility-aware wrapper around [BridgeSwitchRow].
 *
 * - Always renders a readable 1-2 line [summary] (`showSummary = true` by default).
 * - When [HookAvailabilityState.DEGRADED], keeps the switch interactive and appends an amber badge
 *   with 1-tap inspection.
 * - When [HookAvailabilityState.INCOMPATIBLE_STATIC] or [HookAvailabilityState.RUNTIME_FAILED],
 *   disables the switch WITHOUT mutating the user's saved `SyncConfig`, shows the exact reason,
 *   and allows tapping to open [ApkCompatDetailSheet] for diagnostics and recovery.
 */
@Composable
fun CompatAwareSwitchPreference(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    hookCompat: HookCompatUiState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showSummary: Boolean = true,
    configSwitchKey: String? = null,
    featureId: String? = null,
    onInspectPackage: ((String) -> Unit)? = null,
) {
    val feature: FeatureCompatUiSummary? = when {
        featureId != null -> hookCompat.features[featureId]
        configSwitchKey != null -> hookCompat.featureForSwitchKey(configSwitchKey)
        else -> null
    }
    val state = feature?.summary?.state

    val isDegraded = state == HookAvailabilityState.DEGRADED
    val isIncompatible = state == HookAvailabilityState.INCOMPATIBLE_STATIC
    val isRuntimeFailed = state == HookAvailabilityState.RUNTIME_FAILED

    if (!isDegraded && !isIncompatible && !isRuntimeFailed) {
        BridgeSwitchRow(
            title = title,
            summary = summary,
            showSummary = showSummary,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
        )
        return
    }

    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val failingSlice = feature.summary.slices.firstOrNull { slice ->
        slice.state == HookAvailabilityState.RUNTIME_FAILED ||
            slice.state == HookAvailabilityState.INCOMPATIBLE_STATIC ||
            slice.state == HookAvailabilityState.DEGRADED
    }
    val targetPkg = failingSlice?.packageName
    val pkgSummary = targetPkg?.let { hookCompat.packageSummary(it) }
    val pkgLabel = targetPkg?.let { TargetPackageLabels.displayName(it) } ?: "目标应用"
    val versionStr = pkgSummary?.versionName?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
    val unitItem = failingSlice?.let { s ->
        pkgSummary?.units?.firstOrNull { it.unitId == s.unitId }
    }
    val rawReason = unitItem?.summaryReason
        ?: feature.summary.reasonDetails.firstOrNull()
        ?: "关键符号"

    val effectiveSummary = when {
        isRuntimeFailed -> "运行异常已熔断：$rawReason"
        isIncompatible -> "已自动禁用：$pkgLabel$versionStr 缺少 $rawReason"
        else -> "部分降级：$rawReason"
    }
    val switchEnabled = enabled && !isIncompatible && !isRuntimeFailed

    Column(modifier = modifier.fillMaxWidth()) {
        BridgeSwitchRow(
            title = title,
            summary = effectiveSummary,
            showSummary = true,
            checked = checked,
            enabled = switchEnabled,
            onCheckedChange = onCheckedChange,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WearBridgeTokens.MinTouchTarget)
                .then(
                    if (targetPkg != null && onInspectPackage != null) {
                        Modifier.clickable { onInspectPackage(targetPkg) }
                    } else {
                        Modifier
                    },
                )
                .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    isRuntimeFailed -> MicroBadge(
                        text = "异常熔断",
                        contentColor = colors.onDangerContainer,
                        containerColor = colors.dangerContainer,
                    )

                    isIncompatible -> MicroBadge(
                        text = "已自动禁用",
                        contentColor = colors.onDangerContainer,
                        containerColor = colors.dangerContainer,
                    )

                    isDegraded -> MicroBadge(
                        text = "部分降级",
                        contentColor = colors.onWarningContainer,
                        containerColor = colors.warningContainer,
                    )
                }
                if (targetPkg != null) {
                    MicroBadge(
                        text = "$pkgLabel$versionStr",
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                }
            }
            if (targetPkg != null && onInspectPackage != null) {
                Text(
                    text = if (isRuntimeFailed) "查看详情 / 重置" else "查看详情",
                    style = type.chip,
                    color = if (isRuntimeFailed || isIncompatible) colors.danger else colors.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
