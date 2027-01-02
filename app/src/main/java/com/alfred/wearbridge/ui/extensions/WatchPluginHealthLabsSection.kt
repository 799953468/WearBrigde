package com.alfred.wearbridge.ui.extensions

import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilitySnapshot
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme

/**
 * Accordion 1: 健康监测与实验室解锁 (SHM + Watch SHealth Labs/Components/Routines + Apnea).
 */
@Composable
internal fun WatchPluginHealthLabsSection(
    capability: WatchPluginCapabilitySnapshot,
    onOpenSHealthComponentsSheet: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val canSend = capability.canRunPrivileged
    val restrictionBadge = capability.privilegedRestrictionBadge
    val (badgeFg, badgeBg) = toolkitRestrictionBadgeColors(capability.support)

    CollapsibleSectionCard(
        title = "健康监测与实验室解锁",
        subtitle = "心电图、血压、呼吸暂停、健康实验室、隐藏组件与日常程序",
        icon = WearBridgeIcons.HeartPulse,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        badgeText = restrictionBadge,
        badgeContentColor = badgeFg,
        badgeContainerColor = badgeBg,
        initiallyExpanded = false,
    ) {
        ToolkitSubBlock(
            title = "三星健康监测器 (SHM)",
            restrictionBadge = restrictionBadge,
        ) {
            ToolkitCommandChip(
                text = "SHM 状态",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.SHM_TOOLKIT, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "SHM 全家桶解锁",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "一键解锁 SHM 全套功能？",
                            summary = "同时解锁睡眠呼吸暂停、IHRN、BP/ECG 与年龄限制，并补授所需传感器权限。",
                            confirmText = "全套解锁",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "unlock_all"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁睡眠呼吸暂停",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁睡眠呼吸暂停？",
                            summary = "将在手表端使用 SHM 原生密钥写入 VERSION_1_AND_2 并补授血氧/传感器权限。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.UNLOCK_SLEEP_APNEA,
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁 IHRN 心律",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁 IHRN 不规则心律？",
                            summary = "写入手表端 IHRN 启用标记并补授后台传感器权限。",
                            confirmText = "解锁 IHRN",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "unlock_ihrn"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁 BP / ECG",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁手表端 BP / ECG？",
                            summary = "写入手表端血压与心电图服务可用及条款标记，并补授传感器权限。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "unlock_bp_ecg"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "启用心电图磁贴",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SHM_TOOLKIT,
                        watchPluginArgsObj("action" to "enable_ecg_tile", "enabled" to true),
                    )
                },
            )
            ToolkitCommandChip(
                text = "血压校准续期",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "续期血压 28 天校准？",
                            summary = "将手表端上次血压校准时间戳刷新为当前时间（需已完成过首次血压计校准）。",
                            confirmText = "立即续期",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "renew_bp_cal"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "免血压计种子校准",
                enabled = canSend,
                caution = true,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "写入免血压计首次种子校准？",
                            summary = "将在无上臂式血压计的情况下向手表 SHM 写入 120/80 基准校准种子并开启测量入口，仅用于趋势体验参考，不可作为医疗诊断依据。",
                            confirmText = "确认写入种子",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "renew_bp_cal", "force" to true),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解除 22 岁限制",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解除手表端 22 岁限制？",
                            summary = "将在手表 SHM 档案中写入合规出生年份并放行年龄校验。",
                            confirmText = "解除限制",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = watchPluginArgsObj("action" to "bypass_age"),
                        ),
                    )
                },
            )
        }

        CardDivider()

        ToolkitSubBlock(
            title = "Watch9 旗舰健康功能直达",
            subtitle = "自动启用对应磁贴与页面并在手表屏幕直接拉起测量",
            restrictionBadge = restrictionBadge,
        ) {
            listOf(
                "抗氧化指数" to "antioxidant",
                "血管负荷" to "vascular_load",
                "AGEs 糖基化" to "ages",
                "跑步教练" to "running_coach",
                "情绪与正念" to "mood",
                "睡眠指导+" to "sleep_coaching",
                "药物追踪" to "medication",
                "身体成分 (BIA)" to "body_comp",
            ).forEach { (label, featureKey) ->
                ToolkitCommandChip(
                    text = label,
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SHEALTH_LABS,
                            watchPluginArgsObj("action" to "launch_feature", "feature" to featureKey),
                        )
                    },
                )
            }
        }

        CardDivider()

        ToolkitSubBlock(
            title = "手表端三星健康实验室",
            subtitle = "抗氧化 · 血管负荷 · 睡眠肤温",
            restrictionBadge = restrictionBadge,
        ) {
            ToolkitCommandChip(
                text = "检查配置",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.SHEALTH_LABS, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "解锁实验室功能",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁手表三星健康实验室？",
                            summary = "将备份原配置并开启抗氧化指数、血管负荷、睡眠/经期肤温开关（需硬件支持）。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = watchPluginArgsObj("action" to "unlock_labs"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁（含血压趋势）",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "含血压趋势一起解锁？",
                            summary = "注意：三星健康中「血压趋势」与「血管负荷」存在互斥逻辑，请按需选择。",
                            confirmText = "继续解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = watchPluginArgsObj("action" to "unlock_labs", "includeBpTrend" to true),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "恢复默认配置",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.SHEALTH_LABS, watchPluginArgsObj("action" to "restore_labs")) },
            )
        }

        CardDivider()

        ToolkitSubBlock(
            title = "三星健康隐藏组件与日常程序",
            subtitle = "药物追踪 · 铁人三项 · GPX 路线 · 冥想 · Together · 日常程序卡片",
            restrictionBadge = restrictionBadge,
        ) {
            ToolkitCommandChip(
                text = "一键全套解锁",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "一键全套解锁三星健康与日常程序？",
                            summary = "将同时解锁手表端三星健康实验室开关、5 组国行隐藏组件（药物追踪、铁人三项、GPX 路线、正念冥想、Together）以及 3 个模式与日常程序卡片。",
                            confirmText = "全套解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = watchPluginArgsObj("action" to "unlock_all"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁隐藏组件",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁三星健康全部推荐隐藏组件？",
                            summary = "启用药物追踪、多项目/铁人三项、GPX 运动路线、正念冥想与 Together 挑战（默认不含与血管负荷互斥的血压趋势卡片）。",
                            confirmText = "立即解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = watchPluginArgsObj("action" to "unlock_components", "groups" to "all"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "按需选择组件…",
                enabled = canSend,
                onClick = onOpenSHealthComponentsSheet,
            )
            ToolkitCommandChip(
                text = "恢复组件禁用",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "恢复禁用三星健康隐藏组件？",
                            summary = "将全部 6 组三星健康隐藏组件恢复为禁用状态。",
                            confirmText = "恢复禁用",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = watchPluginArgsObj("action" to "restore_components", "groups" to "all"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "解锁日常程序卡片",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SHEALTH_LABS,
                        watchPluginArgsObj("action" to "unlock_routines"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原日常程序卡片",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SHEALTH_LABS,
                        watchPluginArgsObj("action" to "restore_routines"),
                    )
                },
            )
        }
    }
}
