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
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.preference.ArrowPreference

/**
 * Environment readiness overview, Galaxy Watch + LSPosed framework utilities,
 * and DND / base permissions for System Segment 0 ("系统环境").
 */
@Composable
fun EnvironmentToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val report = state.environment.report
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"
    val dndReady = report.dndOk

    val readinessAccent = when {
        !state.isChecked -> colors.primary
        report.allOk -> colors.bridgeActive
        report.requiredOk -> colors.primary
        else -> colors.warning
    }
    val readinessContainer = when {
        !state.isChecked -> colors.primaryContainer
        report.allOk -> colors.bridgeActiveContainer
        report.requiredOk -> colors.primaryContainer
        else -> colors.warningContainer
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Readiness Pillar Header Card
        PillarHeaderCard(
            title = "运行环境与权限",
            subtitle = when {
                !state.isChecked -> "正在检查系统权限、手表插件与模块状态…"
                report.allOk -> "全部 ${report.totalCount} 项检查通过，全功能套件运行最佳"
                report.requiredOk -> "核心功能已就绪，仍有 ${report.totalCount - report.readyCount} 项推荐优化"
                else -> "有必需权限或模块未就绪，请进入权限向导排查"
            },
            icon = if (report.allOk) MiuixIcons.Ok else MiuixIcons.Settings,
            accentColor = readinessAccent,
            accentContainer = readinessContainer,
            badgeText = if (state.isChecked) "${report.readyCount}/${report.totalCount}" else null,
            badgeContentColor = readinessAccent,
            badgeContainerColor = readinessContainer,
            badgeDotColor = if (state.isChecked) readinessAccent else null,
            borderActive = report.allOk || (state.isChecked && !report.requiredOk),
            footer = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChip(
                        text = "权限向导",
                        prominent = !report.requiredOk,
                        accentColor = if (!report.requiredOk) colors.warning else colors.primary,
                        onClick = onOpenSetup,
                    )
                    if (rootOk && !report.allOk) {
                        ActionChip(
                            text = "Root 一键修复",
                            enabled = canRoot,
                            accentColor = colors.bridgeActive,
                            onClick = { onAction(AppUiAction.FixAllWithRoot) },
                        )
                    }
                }
            },
        )

        // Watch & Framework Utilities
        Column {
            SectionHeader(
                title = "手表与框架工具",
                subtitle = report.pluginVersion?.let { "当前手表插件版本 $it" }
                    ?: "未检测到 Galaxy Wearable 手表插件",
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                ArrowPreference(
                    title = "检查手表固件更新",
                    summary = rootHint ?: "直接唤起插件内置的手表固件检查页（Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenWatchFirmwareUpdate) },
                )
                CardDivider()
                ArrowPreference(
                    title = "重启手表插件",
                    summary = rootHint ?: "停止插件并打开 Galaxy Wearable 重新拉起，让 Hook 重新加载（Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
                CardDivider()
                ArrowPreference(
                    title = "打开 Galaxy Wearable",
                    summary = "查看手表连接状态或手动拉起插件",
                    onClick = { onAction(AppUiAction.OpenWearable) },
                )
                CardDivider()
                ArrowPreference(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint ?: "查看模块激活状态、作用域与框架日志（Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenLsposedManager) },
                )
            }
        }

        // DND & Base Permissions
        Column {
            SectionHeader(
                title = "勿扰与基础权限",
                badgeText = when {
                    dndReady -> "已授予"
                    state.isChecked -> "待授予"
                    else -> null
                },
                badgeContentColor = if (dndReady) colors.bridgeActive else colors.warning,
                badgeContainerColor = if (dndReady) colors.bridgeActiveContainer else colors.warningContainer,
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                ArrowPreference(
                    title = "授予勿扰权限",
                    summary = rootHint ?: if (report[CheckItem.DND_PLUGIN] == true && report[CheckItem.DND_APP] == true) {
                        "本应用与手表插件均已授予（点按可重新授予）"
                    } else {
                        "给本应用和手表插件授予勿扰权限（Root）"
                    },
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.GrantDndAccess) },
                )
                CardDivider()
                ArrowPreference(
                    title = "系统勿扰权限设置",
                    summary = "无 Root 时可在此手动授予本应用勿扰权限",
                    onClick = { onAction(AppUiAction.OpenDndSettings) },
                )
                CardDivider()
                ArrowPreference(
                    title = "通知使用权（实况通知桥接）",
                    summary = if (state.notificationListenerEnabled) {
                        "已授予，HyperOS 实况通知可实时桥接至手表 Now Bar"
                    } else {
                        "未授予，点按前往系统设置开启以启用澎湃 OS 实况通知桥接"
                    },
                    endActions = {
                        StatusPill(
                            text = if (state.notificationListenerEnabled) "已授予" else "去开启",
                            contentColor = if (state.notificationListenerEnabled) {
                                colors.bridgeActive
                            } else {
                                colors.warning
                            },
                            containerColor = if (state.notificationListenerEnabled) {
                                colors.bridgeActiveContainer
                            } else {
                                colors.warningContainer
                            },
                        )
                    },
                    onClick = { onAction(AppUiAction.OpenNotificationListenerSettings) },
                )
            }
        }
    }
}
