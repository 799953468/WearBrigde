package com.alfred.wearbridge.ui.compat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.data.compat.FeatureCompatUiSummary
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * Compatibility-aware wrapper around Miuix [SwitchPreference].
 *
 * - When the mapped feature is [HookAvailabilityState.AVAILABLE] (or not yet registered in Phase 1),
 *   renders identically to standard [SwitchPreference] with zero visual clutter.
 * - When [HookAvailabilityState.DEGRADED], keeps the switch interactive and appends a compact
 *   amber "部分降级" indicator with 1-tap inspection.
 * - When [HookAvailabilityState.INCOMPATIBLE_STATIC] or [HookAvailabilityState.RUNTIME_FAILED],
 *   disables the switch WITHOUT mutating the user's saved `SyncConfig` preference, shows the
 *   exact reason (`已自动禁用：<应用名> <版本号> 缺少 <原因>（原偏好已保留）` or `异常熔断`),
 *   and allows tapping to open [ApkCompatDetailSheet] for diagnostics/recovery.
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
        SwitchPreference(
            title = title,
            summary = summary,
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
        isRuntimeFailed -> "运行异常已自动熔断：$rawReason · 点按下方查看详情或重置（原偏好已保留）"
        isIncompatible -> "已自动禁用：$pkgLabel$versionStr 缺少 $rawReason（原偏好已保留）"
        else -> "$summary · 部分降级：$rawReason"
    }
    val switchEnabled = enabled && !isIncompatible && !isRuntimeFailed

    Column(modifier = modifier.fillMaxWidth()) {
        SwitchPreference(
            title = title,
            summary = effectiveSummary,
            checked = checked,
            enabled = switchEnabled,
            onCheckedChange = onCheckedChange,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (targetPkg != null && onInspectPackage != null) {
                        Modifier.clickable { onInspectPackage(targetPkg) }
                    } else {
                        Modifier
                    },
                )
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    isRuntimeFailed -> MicroBadge(
                        text = "异常熔断",
                        contentColor = colors.danger,
                        containerColor = colors.dangerContainer,
                    )
                    isIncompatible -> MicroBadge(
                        text = "已自动禁用",
                        contentColor = colors.danger,
                        containerColor = colors.dangerContainer,
                    )
                    isDegraded -> MicroBadge(
                        text = "部分降级",
                        contentColor = colors.warning,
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
                )
            }
        }
    }
}
