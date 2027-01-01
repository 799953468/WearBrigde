package com.alfred.wearbridge.ui.compat

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.IconBadge
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Share

/**
 * Top readiness hero card for the unified "Environment & Software Adaptation" workbench.
 *
 * Displays:
 * - Current device ROM profile & Android version (Xiaomi Enhanced vs Universal Android mode)
 * - Base environment readiness progress bar
 * - Flat 3-column KPI strip (`基础环境`, `软件版本适配`, `Hook 与作用域`)
 * - Direct action bar (`重新检测全部`, `Root 一键修复`, `导出诊断`, `权限向导`)
 */
@Composable
fun EnvironmentReadinessHeroCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val adaptation = state.adaptationState
    val profile = state.deviceCapabilities.profile
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot

    val issueCount = state.visibleCompatIssueCount
    val isScanning = state.environment.isChecking || state.hookCompat.isScanningAny

    val accent = when {
        isScanning -> colors.primary
        issueCount > 0 -> colors.danger
        !state.isChecked -> colors.primary
        report.allOk -> colors.success
        report.requiredOk -> colors.primary
        else -> colors.warning
    }
    val badgeFg = when {
        isScanning -> colors.onPrimaryContainer
        issueCount > 0 -> colors.onDangerContainer
        !state.isChecked -> colors.onPrimaryContainer
        report.allOk -> colors.onSuccessContainer
        report.requiredOk -> colors.onPrimaryContainer
        else -> colors.onWarningContainer
    }
    val badgeBg = when {
        isScanning -> colors.primaryContainer
        issueCount > 0 -> colors.dangerContainer
        !state.isChecked -> colors.primaryContainer
        report.allOk -> colors.successContainer
        report.requiredOk -> colors.primaryContainer
        else -> colors.warningContainer
    }
    val badgeLabel = when {
        isScanning -> "检测中…"
        issueCount > 0 -> "$issueCount 项待处理"
        !state.isChecked -> "待检测"
        report.allOk -> "全部就绪"
        report.requiredOk -> "核心就绪"
        else -> "缺少必需项"
    }

    val progressTarget = if (report.totalCount > 0 && state.isChecked) {
        (report.readyCount.toFloat() / report.totalCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "env_hero_progress",
    )

    val deviceSubtitle = buildList {
        add(profile.displayLabel)
        val release = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() }
        if (release != null && !profile.displayLabel.contains("Android $release")) {
            add("Android $release")
        }
        add(if (profile.isXiaomiRom) "小米增强模式" else "通用适配模式")
    }.joinToString(" · ")

    val envKpiValue = if (state.isChecked) "${report.readyCount}/${report.totalCount}" else "检测中"
    val envKpiColor = when {
        !state.isChecked -> colors.inkSecondary
        !report.requiredOk -> colors.danger
        !report.allOk -> colors.warning
        else -> colors.onSuccessContainer
    }

    val adaptKpiValue = when {
        adaptation == null -> "评估中"
        adaptation.totalCount == 0 -> "--"
        else -> "${adaptation.readyCount}/${adaptation.totalCount} 适配"
    }
    val adaptKpiColor = when {
        adaptation == null -> colors.inkSecondary
        adaptation.missingRequiredCount > 0 -> colors.danger
        adaptation.issueCount > 0 -> colors.warning
        else -> colors.inkPrimary
    }

    val hookKpiValue = when {
        state.hookCompat.isScanningAny -> "扫描中"
        issueCount > 0 -> "$issueCount 项异常"
        !state.isModuleActive && state.isChecked -> "模块未激活"
        else -> "全部正常"
    }
    val hookKpiColor = when {
        state.hookCompat.isScanningAny -> colors.primary
        issueCount > 0 || (!state.isModuleActive && state.isChecked) -> colors.danger
        else -> colors.onSuccessContainer
    }

    val cardBorder = when {
        issueCount > 0 -> colors.danger.copy(alpha = if (colors.isDark) 0.34f else 0.24f)
        state.isChecked && !report.requiredOk -> colors.warning.copy(alpha = if (colors.isDark) 0.32f else 0.22f)
        else -> Color.Transparent
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.HeroRadius,
        borderColor = cardBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconBadge(
                    icon = WearBridgeIcons.HookShieldScan,
                    contentColor = accent,
                    containerColor = badgeBg,
                    size = 42.dp,
                    iconSize = 21.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "环境与软件适配",
                            modifier = Modifier.weight(1f, fill = false),
                            style = type.cardTitle,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        StatusPill(
                            text = badgeLabel,
                            contentColor = badgeFg,
                            containerColor = badgeBg,
                            dotColor = if (isScanning) null else accent,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = deviceSubtitle,
                        style = type.caption,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Readiness progress track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(WearBridgeTokens.PillShape)
                    .background(colors.well),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .fillMaxHeight()
                        .clip(WearBridgeTokens.PillShape)
                        .background(accent),
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = WearBridgeTokens.DividerThickness,
            color = colors.divider,
        )

        // Flat 3-column KPI strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReadinessKpiCell(
                label = "基础环境",
                value = envKpiValue,
                valueColor = envKpiColor,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(WearBridgeTokens.DividerThickness)
                    .fillMaxHeight()
                    .padding(vertical = 10.dp)
                    .background(colors.divider),
            )
            ReadinessKpiCell(
                label = "软件适配",
                value = adaptKpiValue,
                valueColor = adaptKpiColor,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .width(WearBridgeTokens.DividerThickness)
                    .fillMaxHeight()
                    .padding(vertical = 10.dp)
                    .background(colors.divider),
            )
            ReadinessKpiCell(
                label = "Hook 与作用域",
                value = hookKpiValue,
                valueColor = hookKpiColor,
                modifier = Modifier.weight(1f),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 16.dp),
            thickness = WearBridgeTokens.DividerThickness,
            color = colors.divider,
        )

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val needRootFix = rootOk && !report.allOk
            ActionChip(
                text = if (isScanning) "检测中…" else "重新检测全部",
                icon = MiuixIcons.Refresh,
                prominent = !needRootFix,
                enabled = !isScanning,
                accentColor = colors.primary,
                onClick = { onAction(AppUiAction.RefreshAllCompatAndEnvironment) },
            )
            if (needRootFix) {
                ActionChip(
                    text = "Root 一键修复",
                    prominent = true,
                    enabled = canRoot,
                    accentColor = colors.primary,
                    onClick = { onAction(AppUiAction.FixAllWithRoot) },
                )
            }
            ActionChip(
                text = "一键导出日志 ZIP",
                icon = MiuixIcons.Share,
                enabled = state.busyTask == null,
                accentColor = colors.primary,
                onClick = { onAction(AppUiAction.ExportAllLogsZip) },
            )
            ActionChip(
                text = "导出诊断",
                icon = MiuixIcons.Share,
                accentColor = colors.inkSecondary,
                onClick = { onAction(AppUiAction.ExportCompatDiagnostics(null)) },
            )
            ActionChip(
                text = "权限向导",
                accentColor = if (state.isChecked && !report.requiredOk) colors.warning else colors.inkSecondary,
                onClick = onOpenSetup,
            )
        }
    }
}

@Composable
private fun ReadinessKpiCell(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 11.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = valueColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
