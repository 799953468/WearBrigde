package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.HookCompatOverviewCard
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Environment readiness summary, 11-package Hook Compatibility diagnostic matrix,
 * Galaxy Watch + LSPosed framework utilities, and DND permissions console.
 */
@Composable
fun EnvironmentToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val report = state.environment.report
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"
    val dndReady = report.dndOk

    val compatFaultCount = state.hookCompat.totalRuntimeFailedUnits + state.hookCompat.totalAutoDisabledUnits
    val unscopedCount = state.hookCompat.packages.values.count { it.installed && it.inLspScope == false }

    val readinessAccent = when {
        compatFaultCount > 0 -> colors.danger
        !state.isChecked -> colors.primary
        report.allOk && unscopedCount == 0 -> colors.success
        report.requiredOk -> colors.primary
        else -> colors.warning
    }
    val readinessContainer = when {
        compatFaultCount > 0 -> colors.dangerContainer
        !state.isChecked -> colors.primaryContainer
        report.allOk && unscopedCount == 0 -> colors.successContainer
        report.requiredOk -> colors.primaryContainer
        else -> colors.warningContainer
    }
    val readinessBadgeFg = when {
        compatFaultCount > 0 -> colors.onDangerContainer
        !state.isChecked -> colors.onPrimaryContainer
        report.allOk && unscopedCount == 0 -> colors.onSuccessContainer
        report.requiredOk -> colors.onPrimaryContainer
        else -> colors.onWarningContainer
    }

    val headerTitle = if (state.isChecked) {
        "环境检查 ${report.readyCount}/${report.totalCount} 已通过"
    } else {
        "正在检查运行环境…"
    }

    val headerSubtitle = buildString {
        if (!state.isChecked) {
            append("正在检测系统权限、手表插件与 LSPosed 模块状态…")
        } else if (compatFaultCount > 0 || unscopedCount > 0) {
            val parts = ArrayList<String>(2)
            if (compatFaultCount > 0) {
                parts.add("$compatFaultCount 项 Hook 兼容异常")
            }
            if (unscopedCount > 0) {
                parts.add("$unscopedCount 项扩展作用域待勾选")
            }
            append(parts.joinToString(" · "))
        } else if (report.allOk) {
            append("全部 ${report.totalCount} 项检查通过，全功能套件运行最佳")
        } else if (report.requiredOk) {
            append("核心功能已就绪，仍有 ${report.totalCount - report.readyCount} 项推荐优化")
        } else {
            append("有必需权限或模块未就绪，请进入权限向导排查")
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        PillarHeaderCard(
            title = headerTitle,
            subtitle = headerSubtitle,
            icon = WearBridgeIcons.HookShieldScan,
            accentColor = readinessAccent,
            accentContainer = readinessContainer,
            badgeText = if (state.isChecked) {
                if (compatFaultCount > 0) "$compatFaultCount 项异常" else "${report.readyCount}/${report.totalCount}"
            } else {
                null
            },
            badgeContentColor = readinessBadgeFg,
            badgeContainerColor = readinessContainer,
            badgeDotColor = if (state.isChecked) readinessAccent else null,
            borderActive = compatFaultCount > 0 || (state.isChecked && !report.requiredOk),
            footer = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (rootOk && !report.allOk) {
                        ActionChip(
                            text = "Root 一键修复",
                            prominent = true,
                            enabled = canRoot,
                            accentColor = colors.primary,
                            onClick = { onAction(AppUiAction.FixAllWithRoot) },
                        )
                    }
                    ActionChip(
                        text = "权限向导",
                        prominent = !report.requiredOk && !rootOk,
                        accentColor = if (!report.requiredOk) colors.warning else colors.primary,
                        onClick = onOpenSetup,
                    )
                }
            },
        )

        HookCompatOverviewCard(
            compat = state.hookCompat,
            isModuleActive = state.isModuleActive,
            onAction = onAction,
            onInspectPackage = onInspectCompatPackage,
        )

        Column {
            SectionHeader(
                title = "手表与框架工具",
                subtitle = report.pluginVersion?.let { "当前手表插件版本 $it" }
                    ?: "未检测到 Galaxy Wearable 手表插件",
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeActionRow(
                    title = "检查手表固件更新",
                    summary = rootHint ?: "直接唤起插件内置的手表固件检查页（需 Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenWatchFirmwareUpdate) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "重启手表插件",
                    summary = rootHint ?: "停止插件并打开 Galaxy Wearable 重新拉起，让 Hook 重新加载（需 Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "打开 Galaxy Wearable",
                    summary = "查看手表连接状态或手动拉起手表插件",
                    onClick = { onAction(AppUiAction.OpenWearable) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint ?: "查看模块激活状态、作用域与框架日志（需 Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenLsposedManager) },
                )
            }
        }

        Column {
            SectionHeader(
                title = "勿扰与基础权限",
                badgeText = when {
                    dndReady -> "已授予"
                    state.isChecked -> "待授予"
                    else -> null
                },
                badgeContentColor = if (dndReady) colors.onSuccessContainer else colors.onWarningContainer,
                badgeContainerColor = if (dndReady) colors.successContainer else colors.warningContainer,
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeActionRow(
                    title = "授予勿扰权限\u00A0(Root)",
                    summary = rootHint ?: if (report[CheckItem.DND_PLUGIN] == true && report[CheckItem.DND_APP] == true) {
                        "本应用与手表插件均已授予（点按可重新授予）"
                    } else {
                        "同时给本应用与手表插件授予勿扰访问权限（需 Root）"
                    },
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.GrantDndAccess) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "系统勿扰权限设置",
                    summary = "无 Root 时可在此手动授予本应用勿扰访问权限",
                    onClick = { onAction(AppUiAction.OpenDndSettings) },
                )
            }
        }
    }
}
