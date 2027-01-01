package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/**
 * Accordion 4: 模式直控、参数调优与 CSC 伪装 (Modes + Tweaks + Diag + CSC).
 */
@Composable
internal fun WatchPluginModesTweaksSection(
    canSend: Boolean,
    onOpenDpiDialog: () -> Unit,
    onOpenGestureDialog: () -> Unit,
    onOpenPermDialog: () -> Unit,
    onExportWatchLogsZip: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors

    CollapsibleSectionCard(
        title = "模式直控与系统调优",
        subtitle = "模式开关、显示参数调优、日志诊断与地区伪装",
        icon = WearBridgeIcons.WatchTerminal,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        initiallyExpanded = false,
    ) {
        // Sub-block A: Watch Mode Direct Control with compact dual-action rows
        ToolkitStructuredBlock(
            title = "手表模式直控",
            headerAction = {
                ToolkitCommandChip(
                    text = "读取模式",
                    enabled = canSend,
                    onClick = { onDispatch(WatchPluginCommand.MODE_CONTROL, watchPluginArgsObj("action" to "status")) },
                )
            },
        ) {
            DualCommandControlRow(
                title = "睡眠模式",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "bedtime", "value" to "on"),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "bedtime", "value" to "off"),
                    )
                },
            )
            DualCommandControlRow(
                title = "影院模式",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "theater", "value" to "on"),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "theater", "value" to "off"),
                    )
                },
            )
            DualCommandControlRow(
                title = "勿扰模式",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "dnd", "value" to "priority"),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "dnd", "value" to "off"),
                    )
                },
            )
            DualCommandControlRow(
                title = "省电模式",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "battery_saver", "value" to "on"),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "battery_saver", "value" to "off"),
                    )
                },
            )
            DualCommandControlRow(
                title = "水中锁定",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "water_lock", "value" to "on"),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.MODE_CONTROL,
                        watchPluginArgsObj("action" to "water_lock", "value" to "off"),
                    )
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "飞行模式",
                    modifier = Modifier.weight(1f),
                    style = WearBridgeTheme.typography.label.copy(fontWeight = FontWeight.Medium),
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                ToolkitCommandChip(
                    text = "开启飞行模式",
                    enabled = canSend,
                    caution = true,
                    onClick = {
                        onAskConfirm(
                            PendingCommandConfirm(
                                title = "开启手表飞行模式？",
                                summary = "开启飞行模式后会立即断开蓝牙与无线连接，需在手表端手动关闭恢复。",
                                confirmText = "确认开启",
                                command = WatchPluginCommand.MODE_CONTROL,
                                args = watchPluginArgsObj("action" to "airplane", "value" to "on"),
                            ),
                        )
                    },
                )
            }
        }

        CardDivider()

        // Sub-block B: System Tweaks with segmented presets + dual-action rows + custom dialogs
        ToolkitStructuredBlock(
            title = "系统参数调优",
            headerAction = {
                ToolkitCommandChip(
                    text = "读取参数",
                    enabled = canSend,
                    onClick = { onDispatch(WatchPluginCommand.SYSTEM_TWEAKS, watchPluginArgsObj("action" to "status")) },
                )
            },
        ) {
            PresetActionRow(
                title = "动画倍率",
                enabled = canSend,
                options = listOf(
                    "0x" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "anim", "scale" to "0"),
                        )
                    },
                    "0.5x" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "anim", "scale" to "0.5"),
                        )
                    },
                    "1.0x" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "anim", "scale" to "1.0"),
                        )
                    },
                ),
            )
            PresetActionRow(
                title = "息屏超时",
                enabled = canSend,
                options = listOf(
                    "15秒" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "timeout", "ms" to 15_000),
                        )
                    },
                    "2分" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "timeout", "ms" to 120_000),
                        )
                    },
                    "5分" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "timeout", "ms" to 300_000),
                        )
                    },
                ),
            )
            DualCommandControlRow(
                title = "无线 ADB",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "adb", "enabled" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "adb", "enabled" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "离腕静音",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "wrist", "muteOffBody" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "wrist", "muteOffBody" to false),
                    )
                },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                ToolkitCommandChip(
                    text = "调整 DPI",
                    enabled = canSend,
                    onClick = onOpenDpiDialog,
                )
                ToolkitCommandChip(
                    text = "助手 / 手势绑定",
                    enabled = canSend,
                    onClick = onOpenGestureDialog,
                )
            }
        }

        CardDivider()

        // Sub-block C: Diagnostics & Permission Grant
        ToolkitSubBlock(
            title = "免电脑诊断与权限工具",
        ) {
            ToolkitCommandChip(
                text = "收集手机 + 手表日志 (ZIP)",
                enabled = canSend,
                onClick = onExportWatchLogsZip,
            )
            ToolkitCommandChip(
                text = "系统快照",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.DIAGNOSTICS, watchPluginArgsObj("action" to "snapshot")) },
            )
            ToolkitCommandChip(
                text = "抓取 Logcat (150 行)",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.DIAGNOSTICS,
                        watchPluginArgsObj("action" to "logcat", "lines" to 150),
                    )
                },
            )
            ToolkitCommandChip(
                text = "三星健康配置清单",
                enabled = canSend,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.DIAGNOSTICS,
                        watchPluginArgsObj("action" to "prefs_list", "pkg" to "com.samsung.android.wear.shealth"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "授予权限 / 通知监听",
                enabled = canSend,
                onClick = onOpenPermDialog,
            )
        }

        CardDivider()

        // Sub-block D: GMS CN unlock (soft zygote restart + Chimera rebuild)
        ToolkitSubBlock(
            title = "GMS 国行解锁（软重启）",
            subtitle = "去除国行特性、切换 checkin 域并自动重建 Chimera 模块缓存（不动蓝牙配对）",
        ) {
            ToolkitCommandChip(
                text = "查看 GMS 状态",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.GMS_UNLOCK, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "解锁 GMS（软重启）",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁国行 GMS 限制？",
                            summary = "将绑定清空两个特性 XML、切换 gms.checkin.sw_domain、设置全球版开关为 1，并在软重启 zygote 前自动清理 Chimera 旧缓存（不动 node.db 蓝牙配对）。若特性已解仅缺 Chimera 模块，则会直接免软重启重建。",
                            confirmText = "立即解锁",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "apply"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "重建 Chimera 缓存",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "仅重建 GMS Chimera 模块缓存？",
                            summary = "适用于已去除 wear_le 特性但 SmartDevice 模块未展开的情况。仅移走 current_config.fb 并重启 GMS（不软重启 zygote、不清理蓝牙配对），约 5~15 秒生效。",
                            confirmText = "立即重建",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "rebuild_chimera"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原国行（软重启）",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原国行 GMS 特性？",
                            summary = "将卸载两个特性 XML 的绑定挂载、恢复 checkin 域与原始全球版开关，并在软重启 zygote 前清理 Chimera 缓存以还原国行模块集。",
                            confirmText = "立即还原",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "restore"),
                        ),
                    )
                },
            )
        }

        CardDivider()

        // Sub-block E: Runtime CSC Spoof (Experimental)
        ToolkitSubBlock(
            title = "运行时 CSC 地区伪装（实验性）",
            subtitle = "仅改内存，重启手表自动复原",
        ) {
            ToolkitCommandChip(
                text = "查看当前 CSC",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.CSC_SPOOF, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "新加坡 XSP/SG",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为新加坡 (XSP/SG)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码并重启手表健康应用，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = watchPluginArgsObj(
                                "action" to "spoof",
                                "salesCode" to "XSP",
                                "countryIso" to "SG",
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "美版 XAA/US",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为美版 (XAA/US)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = watchPluginArgsObj(
                                "action" to "spoof",
                                "salesCode" to "XAA",
                                "countryIso" to "US",
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "韩版 KOO/KR",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为韩版 (KOO/KR)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = watchPluginArgsObj(
                                "action" to "spoof",
                                "salesCode" to "KOO",
                                "countryIso" to "KR",
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原出厂 CSC",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.CSC_SPOOF, watchPluginArgsObj("action" to "restore")) },
            )
        }
    }
}
