package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.EnvironmentReadinessHeroCard
import com.alfred.wearbridge.ui.compat.HookCompatOverviewCard
import com.alfred.wearbridge.ui.compat.SupportedAppMatrixSection
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Unified Environment & Software Adaptation workbench:
 * - Top device profile & readiness KPI hero card ([EnvironmentReadinessHeroCard])
 * - 3-group software adaptation range & installed version comparison matrix ([SupportedAppMatrixSection])
 * - Galaxy Watch + LSPosed framework utilities and DND permission controls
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
    val rootHint = if (rootOk) null else "需要 Root"
    val dndReady = report.dndOk
    val adaptation = state.adaptationState

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        EnvironmentReadinessHeroCard(
            state = state,
            onAction = onAction,
            onOpenSetup = onOpenSetup,
        )

        if (adaptation != null) {
            SupportedAppMatrixSection(
                adaptation = adaptation,
                hookCompat = state.hookCompat,
                isModuleActive = state.isModuleActive,
                onAction = onAction,
                onInspectApp = { appId -> onAction(AppUiAction.InspectSupportedApp(appId)) },
            )
        } else {
            HookCompatOverviewCard(
                compat = state.hookCompat,
                isModuleActive = state.isModuleActive,
                onAction = onAction,
                onInspectPackage = onInspectCompatPackage,
            )
        }

        Column {
            SectionHeader(
                title = "统一日志收集与导出",
                subtitle = "手机 + 手表一键打包 (ZIP)",
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                val watchReady = state.watchPlugin.connected &&
                    !state.watchPlugin.executing &&
                    !state.watchPlugin.silentApkUploading &&
                    state.watchPlugin.securityError == null
                BridgeActionRow(
                    title = "一键收集全部日志并导出 (ZIP)",
                    summary = if (watchReady) {
                        "已连接手表插件 · 将统一收集手机与手表完整诊断日志并合并为单个 ZIP（自动脱敏）"
                    } else {
                        "收集手机完整日志、LSPosed 日志与兼容诊断；若手表插件已打开将自动一并回传打包"
                    },
                    summaryMaxLines = 2,
                    enabled = state.busyTask == null,
                    onClick = { onAction(AppUiAction.ExportAllLogsZip) },
                )
            }
        }

        Column {
            SectionHeader(
                title = "手表与框架工具",
                subtitle = report.pluginVersion?.let { "插件 $it" },
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                BridgeActionRow(
                    title = "检查手表固件更新",
                    summary = rootHint,
                    summaryMaxLines = 1,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenWatchFirmwareUpdate) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "重启手表插件",
                    summary = rootHint,
                    summaryMaxLines = 1,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "打开 Galaxy Wearable",
                    summary = null,
                    onClick = { onAction(AppUiAction.OpenWearable) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint,
                    summaryMaxLines = 1,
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
                    summary = rootHint,
                    summaryMaxLines = 1,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.GrantDndAccess) },
                )
                CardDivider()
                BridgeActionRow(
                    title = "系统勿扰权限设置",
                    summary = null,
                    onClick = { onAction(AppUiAction.OpenDndSettings) },
                )
            }
        }
    }
}
