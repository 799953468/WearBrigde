package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilitySnapshot
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Accordion 4: 省电优化与电池保护 (Battery Health/Charge Limit/Bypass + Power Optimize).
 */
@Composable
internal fun WatchPluginPowerControlSection(
    capability: WatchPluginCapabilitySnapshot,
    onOpenBgSuppressDialog: () -> Unit,
    onOpenChargeLimitDialog: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val canSend = capability.canRunPrivileged
    val restrictionBadge = capability.privilegedRestrictionBadge
    val (badgeFg, badgeBg) = toolkitRestrictionBadgeColors(capability.support)

    CollapsibleSectionCard(
        title = "省电优化与电池保护",
        subtitle = "电池健康、充电上限/旁路供电、耗电诊断与后台压制",
        icon = WearBridgeIcons.BatteryBolt,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        badgeText = restrictionBadge,
        badgeContentColor = badgeFg,
        badgeContainerColor = badgeBg,
        initiallyExpanded = false,
    ) {
        ToolkitStructuredBlock(
            title = "电池健康与充电保护",
            subtitle = "读取循环与健康度 (ASOC)、自定义上限与无线底座旁路直供（重启自动恢复）",
            restrictionBadge = restrictionBadge,
            headerAction = {
                ToolkitCommandChip(
                    text = "电池体检",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "status"),
                        )
                    },
                )
            },
        ) {
            PresetActionRow(
                title = "充电上限",
                enabled = canSend,
                options = listOf(
                    "80%" to {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "charge_limit", "percent" to 80),
                        )
                    },
                    "85%" to {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "charge_limit", "percent" to 85),
                        )
                    },
                    "90%" to {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "charge_limit", "percent" to 90),
                        )
                    },
                    "100%" to {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "charge_limit", "reset" to true),
                        )
                    },
                ),
            )
            DualCommandControlRow(
                title = "旁路直供",
                enabled = canSend,
                onEnable = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "开启无线底座旁路直供？",
                            summary = "将切换内核充电模式为 CHARGING_OFF (test_mode=1)：保持无线充电座 5V 输出直供手表系统 (VSYS) 并断开电芯充电通路，不充不掉电、减少发热（需电量低于 100%，关闭或冷重启自动恢复）。",
                            confirmText = "立即开启",
                            command = WatchPluginCommand.BATTERY_CTRL,
                            args = watchPluginArgsObj("action" to "bypass_charging", "enabled" to true),
                        ),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.BATTERY_CTRL,
                        watchPluginArgsObj("action" to "bypass_charging", "enabled" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "床头台钟 + 旁路联动",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.BATTERY_CTRL,
                        watchPluginArgsObj("action" to "dock_clock", "enabled" to true, "linkBypass" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.BATTERY_CTRL,
                        watchPluginArgsObj("action" to "dock_clock", "enabled" to false, "linkBypass" to true),
                    )
                },
            )
            DualCommandControlRow(
                title = "长期存放模式",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.BATTERY_CTRL,
                        watchPluginArgsObj("action" to "store_mode", "enabled" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.BATTERY_CTRL,
                        watchPluginArgsObj("action" to "store_mode", "enabled" to false),
                    )
                },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                ToolkitCommandChip(
                    text = "深度电池与无线充体检",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "health_detail"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "自定义上限 (60~100%)",
                    enabled = canSend,
                    onClick = onOpenChargeLimitDialog,
                )
                ToolkitCommandChip(
                    text = "还原电池策略",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.BATTERY_CTRL,
                            watchPluginArgsObj("action" to "restore"),
                        )
                    },
                )
            }
        }

        CardDivider()

        ToolkitSubBlock(
            title = "耗电体检与一键省电",
            subtitle = "健康与传感器组件自动豁免",
            restrictionBadge = restrictionBadge,
        ) {
            ToolkitCommandChip(
                text = "耗电体检",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.POWER_OPTIMIZE, watchPluginArgsObj("action" to "audit")) },
            )
            ToolkitCommandChip(
                text = "一键无痛省电",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行一键无痛省电？",
                            summary = "关闭 Wi-Fi/BLE 常驻扫描与位置自动时区，启用 15 秒缓存进程冻结器，冻结 L1 遥测/画像并温和压制冗余跨设备后台（重启保留，可随时还原）。",
                            confirmText = "立即生效",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "apply_safe"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "深度省电 + Doze",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行深度省电与 Doze 调优？",
                            summary = "在无痛省电基础上：将夜间 Deep Doze 维护间隔从 28 分钟拉长至 1~3 小时（健康与传感器监测应用自动豁免），冻结 Bixby 语音套件并精简非核心系统白名单，可随时一键还原。",
                            confirmText = "深度优化",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "apply_deep", "includeBixby" to true),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "深度省电 + 15秒息屏",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行深度省电并缩短息屏为 15 秒？",
                            summary = "在深度省电与 Doze 调优基础上，同步将亮屏超时缩短至 15 秒以最大化续航，随时可还原。",
                            confirmText = "立即应用",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj(
                                "action" to "apply_deep",
                                "includeBixby" to true,
                                "shortTimeout" to true,
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "仅调优 Doze/冻结器",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.POWER_OPTIMIZE,
                        watchPluginArgsObj("action" to "tune_doze", "mode" to "optimize"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原 Doze/扫描",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.POWER_OPTIMIZE,
                        watchPluginArgsObj("action" to "tune_doze", "mode" to "reset"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "一键全部还原",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原全部省电与后台改动？",
                            summary = "将恢复所有分级精简包、解除预设与应用后台限制，并重置 Doze 参数、射频扫描与系统白名单。",
                            confirmText = "全部还原",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "restore_all"),
                        ),
                    )
                },
            )
        }

        CardDivider()

        ToolkitSubBlock(
            title = "后台压制与分级精简",
            restrictionBadge = restrictionBadge,
        ) {
            ToolkitCommandChip(
                text = "压制第三方后台",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "批量压制非核心应用后台？",
                            summary = "将非核心第三方应用的待机分桶设为 restricted 并禁止后台唤醒与 WakeLock；自动跳过三星健康、SHM、Health Services、跌倒检测、所有声明体征/健康传感器权限的应用及闹钟/支付/WearBridge。",
                            confirmText = "开始压制",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "suppress_third_party"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "指定包压制 / 解除",
                enabled = canSend,
                onClick = onOpenBgSuppressDialog,
            )
            ToolkitCommandChip(
                text = "冻 L1 遥测广告",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "冻结 L1 遥测与广告组件？",
                            summary = "冻结 DiagMon、DQAgent、SelfDiagnostics、Runestone 行为画像及 Android 广告/联邦学习组件。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "debloat_tier", "tier" to "l1", "mode" to "freeze"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "冻 Bixby 语音",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "冻结 Bixby 语音套件？",
                            summary = "冻结 Bixby 主体、语音唤醒与智能语音服务并清除抬腕助手绑定，释放约 110 MB 内存。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "debloat_tier", "tier" to "bixby", "mode" to "freeze"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "冻 L2 跨设备协同",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "冻结 L2 跨设备协同组件？",
                            summary = "冻结非三星手机基本无用的 MCFDS、MDEC、SCloud、SmartThings、Buds 控制器与眼镜扩展，可随时一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "debloat_tier", "tier" to "l2", "mode" to "freeze"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "冻 SMT 语音合成",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "冻结三星语音合成 (SMT)？",
                            summary = "不使用手表朗读/语音播报时可冻结，可释放约 160 MB 常驻内存；需要时可一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = watchPluginArgsObj("action" to "debloat_tier", "tier" to "tts", "mode" to "freeze"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "恢复精简包",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.POWER_OPTIMIZE,
                        watchPluginArgsObj("action" to "debloat_tier", "tier" to "all", "mode" to "restore"),
                    )
                },
            )
        }
    }
}
