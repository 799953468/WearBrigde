package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

/**
 * Environment readiness summary, DND/battery keep-alive actions,
 * and Galaxy Watch + LSPosed framework utilities.
 */
@Composable
fun EnvironmentToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    val rootHint = if (rootOk) null else "需要 Root 权限"

    val dndReady = report.dndOk
    val batteryOkCount = listOf(CheckItem.BATTERY_APP, CheckItem.BATTERY_PLUGIN)
        .count { report[it] == true }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Readiness Strip Card
        SurfaceCard(
            contentPadding = PaddingValues(16.dp),
            borderColor = if (report.allOk) {
                colors.bridgeActive.copy(alpha = 0.35f)
            } else {
                colors.cardBorder
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "运行环境与权限",
                        style = type.cardTitle,
                        color = colors.inkPrimary,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when {
                            !state.isChecked -> "正在检查系统权限与模块状态…"
                            report.allOk -> "全部 ${report.totalCount} 项检查通过，同步链路最佳"
                            report.requiredOk -> "核心功能已就绪，仍有 ${report.totalCount - report.readyCount} 项推荐优化"
                            else -> "有必需权限或模块未就绪，请进入向导排查"
                        },
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }
                if (state.isChecked) {
                    StatusPill(
                        text = "${report.readyCount}/${report.totalCount}",
                        contentColor = when {
                            report.allOk -> colors.bridgeActive
                            report.requiredOk -> colors.primary
                            else -> colors.warning
                        },
                        containerColor = when {
                            report.allOk -> colors.bridgeActiveContainer
                            report.requiredOk -> colors.primaryContainer
                            else -> colors.warningContainer
                        },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip(
                    text = "权限向导",
                    prominent = !report.requiredOk,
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
        }

        // Keep-Alive & DND Permissions
        Column {
            SectionHeader(
                title = "权限与后台保活",
                badgeText = if (dndReady && batteryOkCount == 2) "已优化" else null,
                badgeContentColor = colors.bridgeActive,
                badgeContainerColor = colors.bridgeActiveContainer,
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
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "系统勿扰权限设置",
                    summary = "无 Root 时可在此手动授予本应用勿扰权限",
                    onClick = { onAction(AppUiAction.OpenDndSettings) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "一键加入电池白名单",
                    summary = rootHint ?: if (batteryOkCount == 2) {
                        "本应用与插件已在 Doze 白名单（可再次应用活跃分组）"
                    } else {
                        "Doze 白名单 + 活跃待机分组 + 允许后台运行（Root）"
                    },
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.ApplyBatteryWhitelist) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "本应用省电策略",
                    summary = "在 HyperOS / MIUI 中选择「无限制」",
                    onClick = {
                        onAction(AppUiAction.OpenBatteryConfig(PackageNames.MODULE, "WearBridge"))
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "手表插件省电策略",
                    summary = "插件无桌面图标，从此入口直接进入设置",
                    onClick = {
                        onAction(
                            AppUiAction.OpenBatteryConfig(
                                report.pluginPackage,
                                "Galaxy Wearable 插件",
                            ),
                        )
                    },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "自启动管理",
                    summary = "允许后台自启动以降低 HyperOS / MIUI 冻结延迟",
                    onClick = { onAction(AppUiAction.OpenAutostart) },
                )
            }
        }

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
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "重启手表插件",
                    summary = rootHint ?: "停止插件并打开 Galaxy Wearable 重新拉起，让 Hook 重新加载（Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "打开 Galaxy Wearable",
                    summary = "查看手表连接状态或手动拉起插件",
                    onClick = { onAction(AppUiAction.OpenWearable) },
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), 0.5.dp, colors.divider)
                ArrowPreference(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint ?: "查看模块激活状态、作用域与框架日志（Root）",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.OpenLsposedManager) },
                )
            }
        }
    }
}
