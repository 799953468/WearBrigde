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
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilitySnapshot
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/**
 * Accordion 5: 模式直控、按键音频与系统调优 (Modes + Tweaks + Keys/Roles/Gestures + BT HD Audio + Diag).
 */
@Composable
internal fun WatchPluginModesTweaksSection(
    capability: WatchPluginCapabilitySnapshot,
    remoteControlReady: Boolean,
    onOpenRemoteControl: () -> Unit,
    onPushPhoneClipboardNow: () -> Unit,
    onOpenClipboardDialog: () -> Unit,
    onOpenDpiDialog: () -> Unit,
    onOpenGestureDialog: () -> Unit,
    onOpenHomeKeysSheet: () -> Unit,
    onOpenAssistantRoleSheet: () -> Unit,
    onOpenBtAudioSheet: () -> Unit,
    onOpenPermDialog: () -> Unit,
    onOpenLogcatDialog: () -> Unit,
    onExportWatchLogsZip: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val canRunNonRoot = capability.canRunNonRoot
    val canSend = capability.canRunPrivileged
    val canRunAzl2 = capability.canRunAzl2
    val privBadge = capability.privilegedRestrictionBadge
    val azl2Badge = capability.azl2RestrictionBadge
    val sectionBadge = when (capability.support) {
        WatchTargetSupport.SUPPORTED_AZJ3 -> "部分可用"
        WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA,
        WatchTargetSupport.UNSUPPORTED_DEVICE,
        -> "仅日志可用"

        else -> null
    }
    val (badgeFg, badgeBg) = toolkitRestrictionBadgeColors(capability.support)

    CollapsibleSectionCard(
        title = "模式直控、按键与音频调优",
        subtitle = "模式开关、屏幕触控震感、跌倒警报、剪贴板找表与蓝牙高清音频",
        icon = WearBridgeIcons.WatchTerminal,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        badgeText = sectionBadge,
        badgeContentColor = badgeFg,
        badgeContainerColor = badgeBg,
        initiallyExpanded = false,
    ) {
        // Sub-block 0: Zero-Root Quick Cross-Device Utilities (Clipboard & Ring Watch)
        ToolkitSubBlock(
            title = "跨端剪贴板与强响铃找表",
            subtitle = "免进控屏一键推送手机剪贴板或最大音量震动找手表（任意连接可用）",
        ) {
            ToolkitCommandChip(
                text = "一键推手机剪贴板",
                enabled = canRunNonRoot,
                onClick = onPushPhoneClipboardNow,
            )
            ToolkitCommandChip(
                text = "剪贴板读写…",
                enabled = canRunNonRoot,
                onClick = onOpenClipboardDialog,
            )
            ToolkitCommandChip(
                text = "强响铃找手表 (15秒)",
                enabled = canRunNonRoot,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "ring_watch", "mode" to "start", "durationSec" to 15),
                    )
                },
            )
            ToolkitCommandChip(
                text = "停止找表响铃",
                enabled = canRunNonRoot,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "ring_watch", "mode" to "stop"),
                    )
                },
            )
        }

        CardDivider()

        // Sub-block A: Watch Mode Direct Control with compact dual-action rows
        ToolkitStructuredBlock(
            title = "手表模式直控",
            restrictionBadge = privBadge,
            headerAction = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ToolkitCommandChip(
                        text = "远程控屏",
                        enabled = remoteControlReady,
                        onClick = onOpenRemoteControl,
                    )
                    ToolkitCommandChip(
                        text = "读取模式",
                        enabled = canSend,
                        onClick = { onDispatch(WatchPluginCommand.MODE_CONTROL, watchPluginArgsObj("action" to "status")) },
                    )
                }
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
                    text = "开启飞行",
                    enabled = canSend,
                    caution = true,
                    onClick = {
                        onAskConfirm(
                            PendingCommandConfirm(
                                title = "开启手表飞行模式？",
                                summary = "开启飞行模式后会立即断开蓝牙连接（若未保持同局域网 Wi-Fi，需在手表端手动关闭恢复）。",
                                confirmText = "确认开启",
                                command = WatchPluginCommand.MODE_CONTROL,
                                args = watchPluginArgsObj("action" to "airplane", "value" to "on"),
                            ),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "关闭飞行",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.MODE_CONTROL,
                            watchPluginArgsObj("action" to "airplane", "value" to "off"),
                        )
                    },
                )
            }
        }

        CardDivider()

        // Sub-block B: System Tweaks with segmented presets + dual-action rows + custom dialogs
        ToolkitStructuredBlock(
            title = "系统参数调优",
            restrictionBadge = privBadge,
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
            DualCommandControlRow(
                title = "离腕不锁屏（关腕检）",
                enabled = canSend,
                onEnable = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "关闭手表腕部检测（离腕不锁屏）？",
                            summary = "关闭腕部检测后取下手表或隔袖佩戴不会自动锁屏，适合桌面调试/冬季厚衣；注意关闭期间 NFC 移动支付可能要求重新开启锁屏保护，随时可恢复。",
                            confirmText = "确认关闭腕检",
                            command = WatchPluginCommand.SYSTEM_TWEAKS,
                            args = watchPluginArgsObj("action" to "wrist", "wristDisabled" to true),
                        ),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "wrist", "wristDisabled" to false),
                    )
                },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                ToolkitCommandChip(
                    text = "查看无线 ADB 地址",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "adb_info"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "调整 DPI",
                    enabled = canSend,
                    onClick = onOpenDpiDialog,
                )
                ToolkitCommandChip(
                    text = "抬腕 / 手势启动",
                    enabled = canSend,
                    onClick = onOpenGestureDialog,
                )
            }
        }

        CardDivider()

        // Sub-block B2: Watch9 Display, Touch TSP & 12-Channel Haptics Tuning
        ToolkitStructuredBlock(
            title = "屏幕峰值、触控 TSP 与震感调校",
            subtitle = "3000 nits 阳光峰值、手套/湿手触控、虚拟表圈与 12 通道震感预设",
            restrictionBadge = privBadge,
            headerAction = {
                ToolkitCommandChip(
                    text = "硬件状态",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "display_plus"),
                        )
                    },
                )
            },
        ) {
            DualCommandControlRow(
                title = "3000 nits 阳光峰值",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "hbmBoost" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "hbmBoost" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "整点报时",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "hourlyChime" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "hourlyChime" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "充电底座常亮",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "dockAmbient" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "display_plus", "dockAmbient" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "手套高灵敏触控",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "gloveMode" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "gloveMode" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "湿手触控优化",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "wetTouch" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "wetTouch" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "虚拟表圈与震感",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "touchBezel" to true, "bezelVib" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "touch_plus", "touchBezel" to false, "bezelVib" to false),
                    )
                },
            )
            PresetActionRow(
                title = "震感预设",
                enabled = canSend,
                options = listOf(
                    "清脆" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "haptics_tune", "preset" to "crisp"),
                        )
                    },
                    "强力" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "haptics_tune", "preset" to "strong"),
                        )
                    },
                    "静音" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "haptics_tune", "preset" to "quiet"),
                        )
                    },
                    "默认" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "haptics_tune", "preset" to "default"),
                        )
                    },
                ),
            )
        }

        CardDivider()

        // Sub-block B3: Safety SOS, High-Sensitivity Fall Detection & Siren
        ToolkitStructuredBlock(
            title = "安全守护、跌倒检测与警报器",
            subtitle = "高灵敏度跌倒检测、高分贝紧急警报器与 SOS 连按策略",
            restrictionBadge = privBadge,
            headerAction = {
                ToolkitCommandChip(
                    text = "安全状态",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos"),
                        )
                    },
                )
            },
        ) {
            DualCommandControlRow(
                title = "跌倒检测",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "safety_sos", "fallDetection" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "safety_sos", "fallDetection" to false),
                    )
                },
            )
            PresetActionRow(
                title = "跌倒灵敏度",
                enabled = canSend,
                options = listOf(
                    "标准" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos", "fallDetection" to true, "fallSensitivity" to 3),
                        )
                    },
                    "高敏" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos", "fallDetection" to true, "fallSensitivity" to 4),
                        )
                    },
                    "最高" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos", "fallDetection" to true, "fallSensitivity" to 5),
                        )
                    },
                ),
            )
            DualCommandControlRow(
                title = "高分贝求救警报器",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "safety_sos", "sirenKey" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "safety_sos", "sirenKey" to false),
                    )
                },
            )
            PresetActionRow(
                title = "SOS 触发按键",
                enabled = canSend,
                options = listOf(
                    "连按 5 次" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos", "sosPressCount" to 5),
                        )
                    },
                    "连按 3 次" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "safety_sos", "sosPressCount" to 3),
                        )
                    },
                ),
            )
        }

        CardDivider()

        // Sub-block C: Physical Keys, Default Roles & Quick Gestures
        ToolkitStructuredBlock(
            title = "按键映射、默认角色与快捷手势",
            subtitle = "Home 键长按/双击、默认语音助手、NFC 钱包与捏合/甩腕手势",
            restrictionBadge = privBadge,
            headerAction = {
                ToolkitCommandChip(
                    text = "查看手势",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "quick_gestures"),
                        )
                    },
                )
            },
        ) {
            PresetActionRow(
                title = "默认 NFC 钱包",
                enabled = canSend,
                options = listOf(
                    "状态" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "wallet_role", "target" to "status"),
                        )
                    },
                    "三星" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "wallet_role", "target" to "samsung_pay"),
                        )
                    },
                    "Google" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "wallet_role", "target" to "google_wallet"),
                        )
                    },
                ),
            )
            PresetActionRow(
                title = "默认语音助手",
                enabled = canSend,
                options = listOf(
                    "状态" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "assistant_role", "target" to "status"),
                        )
                    },
                    "Gemini" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj(
                                "action" to "assistant_role",
                                "target" to "gemini",
                                "bindLongPress" to true,
                            ),
                        )
                    },
                    "Bixby" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj(
                                "action" to "assistant_role",
                                "target" to "bixby",
                                "bindLongPress" to true,
                            ),
                        )
                    },
                ),
            )
            DualCommandControlRow(
                title = "双指捏合",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "quickAction" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "quickAction" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "手势接听",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "answerCall" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "answerCall" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "甩腕消通知",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "dismissAlert" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "dismissAlert" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "表盘次动作",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "watchfaceSecondAction" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "watchfaceSecondAction" to false),
                    )
                },
            )
            DualCommandControlRow(
                title = "无障碍手势",
                enabled = canSend,
                onEnable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "a11yGesture" to true),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "quick_gestures", "a11yGesture" to false),
                    )
                },
            )
            PresetActionRow(
                title = "捏合媒体动作",
                enabled = canSend,
                options = listOf(
                    "播放/暂停" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "quick_gestures", "mediaAction" to "pause_play"),
                        )
                    },
                    "下一首" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "quick_gestures", "mediaAction" to "next_track"),
                        )
                    },
                ),
            )
            PresetActionRow(
                title = "捏合闹钟动作",
                enabled = canSend,
                options = listOf(
                    "关闭闹钟" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "quick_gestures", "alarmAction" to "dismiss"),
                        )
                    },
                    "贪睡稍后" to {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "quick_gestures", "alarmAction" to "snooze"),
                        )
                    },
                ),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                ToolkitCommandChip(
                    text = "实体按键映射…",
                    enabled = canSend,
                    onClick = onOpenHomeKeysSheet,
                )
                ToolkitCommandChip(
                    text = "高级助手接管…",
                    enabled = canSend,
                    onClick = onOpenAssistantRoleSheet,
                )
                ToolkitCommandChip(
                    text = "还原按键映射",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.SYSTEM_TWEAKS,
                            watchPluginArgsObj("action" to "home_keys", "restore" to true),
                        )
                    },
                )
            }
        }

        CardDivider()

        // Sub-block D: Bluetooth HD Audio Tuning (AZL2)
        ToolkitStructuredBlock(
            title = "蓝牙高清音频调优（仅 AZL2）",
            subtitle = "放开 LDAC / aptX HD / aptX / LHDC v5 与多设备上限（开关蓝牙后生效）",
            restrictionBadge = azl2Badge,
            headerAction = {
                ToolkitCommandChip(
                    text = "音频状态",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.BT_AUDIO_TUNE,
                            watchPluginArgsObj("action" to "status"),
                        )
                    },
                )
            },
        ) {
            PresetActionRow(
                title = "并发音频设备",
                enabled = canRunAzl2,
                options = listOf(
                    "1 台" to {
                        onDispatch(
                            WatchPluginCommand.BT_AUDIO_TUNE,
                            watchPluginArgsObj("action" to "set_max_devices", "count" to 1),
                        )
                    },
                    "2 台" to {
                        onDispatch(
                            WatchPluginCommand.BT_AUDIO_TUNE,
                            watchPluginArgsObj("action" to "set_max_devices", "count" to 2),
                        )
                    },
                    "3 台" to {
                        onDispatch(
                            WatchPluginCommand.BT_AUDIO_TUNE,
                            watchPluginArgsObj("action" to "set_max_devices", "count" to 3),
                        )
                    },
                    "5 台" to {
                        onDispatch(
                            WatchPluginCommand.BT_AUDIO_TUNE,
                            watchPluginArgsObj("action" to "set_max_devices", "count" to 5),
                        )
                    },
                ),
            )
            DualCommandControlRow(
                title = "LE Audio（实验）",
                enabled = canRunAzl2,
                onEnable = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "开启实验性 LE Audio？",
                            summary = "将写入 BAP/CSIP/VCP/MCP/CCP 属性。注意固件未启用 LE Audio 硬件卸载，属软解实验项，开关一次蓝牙后生效。",
                            confirmText = "确认开启",
                            command = WatchPluginCommand.BT_AUDIO_TUNE,
                            args = watchPluginArgsObj("action" to "le_audio", "enabled" to true, "restartBt" to false),
                        ),
                    )
                },
                onDisable = {
                    onDispatch(
                        WatchPluginCommand.BT_AUDIO_TUNE,
                        watchPluginArgsObj("action" to "le_audio", "enabled" to false, "restartBt" to false),
                    )
                },
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                ToolkitCommandChip(
                    text = "解锁 LDAC / aptX HD",
                    enabled = canRunAzl2,
                    onClick = {
                        onAskConfirm(
                            PendingCommandConfirm(
                                title = "一键解锁蓝牙高清音频编码？",
                                summary = "将通过 init 上下文属性放开 LDAC、aptX HD 与 aptX，并将最大并发音频设备设为 2；默认不主动重启蓝牙，在手表开关一次蓝牙后生效。",
                                confirmText = "立即解锁",
                                command = WatchPluginCommand.BT_AUDIO_TUNE,
                                args = watchPluginArgsObj(
                                    "action" to "enable_hd",
                                    "ldac" to true,
                                    "aptxHd" to true,
                                    "aptx" to true,
                                    "lhdcv5" to false,
                                    "maxDevices" to 2,
                                    "restartBt" to false,
                                ),
                            ),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "自定义编码与选项…",
                    enabled = canRunAzl2,
                    onClick = onOpenBtAudioSheet,
                )
                ToolkitCommandChip(
                    text = "还原出厂音频",
                    enabled = canRunAzl2,
                    onClick = {
                        onAskConfirm(
                            PendingCommandConfirm(
                                title = "还原出厂蓝牙音频参数？",
                                summary = "将所有高清编码优先级、并发设备数与 LE Audio 属性恢复为出厂默认值。",
                                confirmText = "立即还原",
                                command = WatchPluginCommand.BT_AUDIO_TUNE,
                                args = watchPluginArgsObj("action" to "restore", "restartBt" to false),
                            ),
                        )
                    },
                )
            }
        }

        CardDivider()

        // Sub-block E: Diagnostics & Permission Grant
        ToolkitSubBlock(
            title = "免电脑诊断与权限工具",
            restrictionBadge = if (privBadge != null) "仅日志可用" else null,
        ) {
            ToolkitCommandChip(
                text = "收集手机 + 手表日志 (ZIP)",
                enabled = canRunNonRoot,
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
                text = "过滤抓取 Logcat…",
                enabled = canSend,
                onClick = onOpenLogcatDialog,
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
    }
}
