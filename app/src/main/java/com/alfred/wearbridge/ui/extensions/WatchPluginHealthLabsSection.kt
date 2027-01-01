package com.alfred.wearbridge.ui.extensions

import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme

/**
 * Accordion 1: 健康监测与实验室解锁 (SHM + Watch SHealth Labs + Apnea).
 */
@Composable
internal fun WatchPluginHealthLabsSection(
    canSend: Boolean,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors

    CollapsibleSectionCard(
        title = "健康监测与实验室解锁",
        subtitle = "心电图、血压、睡眠呼吸暂停与健康实验室",
        icon = WearBridgeIcons.HeartPulse,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        initiallyExpanded = false,
    ) {
        ToolkitSubBlock(
            title = "三星健康监测器 (SHM)",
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
            title = "手表端三星健康实验室",
            subtitle = "抗氧化 · 血管负荷 · 睡眠肤温",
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
    }
}
