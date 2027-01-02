package com.alfred.wearbridge.ui.extensions

import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilitySnapshot
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchRestoreProfile
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme

/**
 * Accordion 2: 国行 GMS、OMC 与地区解锁 (Cold-Reboot Replay + GMS Pro + Components + NLP + OMC/Fonts/RRO + Runtime CSC).
 */
@Composable
internal fun WatchPluginRegionUnlockSection(
    capability: WatchPluginCapabilitySnapshot,
    restoreProfile: WatchRestoreProfile,
    onOpenRestoreProfileSheet: () -> Unit,
    onOpenGmsComponentsSheet: () -> Unit,
    onOpenOmcCscSheet: () -> Unit,
    onOpenOmcFontsSheet: () -> Unit,
    onOpenOmcOverlaysSheet: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val canRunAzl2 = capability.canRunAzl2
    val canRunPrivileged = capability.canRunPrivileged
    val azl2Badge = capability.azl2RestrictionBadge
    val privBadge = capability.privilegedRestrictionBadge
    val sectionBadge = when (capability.support) {
        WatchTargetSupport.SUPPORTED_AZJ3 -> "仅 CSC 可用"
        else -> privBadge
    }
    val (badgeFg, badgeBg) = toolkitRestrictionBadgeColors(capability.support)

    CollapsibleSectionCard(
        title = "国行 GMS、OMC 与地区解锁",
        subtitle = "冷重启一键重放、GMS Pro、OMC 特性、Google 钱包、字体与 RRO",
        icon = WearBridgeIcons.EcosystemHub,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        badgeText = sectionBadge,
        badgeContentColor = badgeFg,
        badgeContainerColor = badgeBg,
        initiallyExpanded = false,
    ) {
        // Sub-block 0: Cold-Reboot Smart Replay Profile (AZL2)
        ToolkitSubBlock(
            title = if (restoreProfile.autoRestoreOnConnect) {
                "冷重启一键重放（已开启连接自动检测）"
            } else {
                "冷重启一键重放（仅 AZL2）"
            },
            subtitle = restoreProfile.describeEnabledItems(),
            restrictionBadge = azl2Badge,
        ) {
            ToolkitCommandChip(
                text = "一键重放全部解锁",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行冷重启一键重放？",
                            summary = "将幂等检查并一次性重放已勾选的内存级解锁项（${restoreProfile.describeEnabledItems()}）；已生效项自动跳过，仅在挂载发生变更时合并执行单次软重启。",
                            confirmText = "立即重放",
                            command = WatchPluginCommand.SYSTEM_TWEAKS,
                            args = restoreProfile.toCommandArgsJson(),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "探测冷重启状态",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.SYSTEM_TWEAKS,
                        watchPluginArgsObj("action" to "profile_probe"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "配置重放清单…",
                enabled = true,
                onClick = onOpenRestoreProfileSheet,
            )
        }

        CardDivider()

        // Sub-block A: GMS CN Unlock & Pro Suite
        ToolkitSubBlock(
            title = "GMS 国行解锁与 Pro 套件（仅 AZL2）",
            subtitle = "去除国行特性、重建 Chimera 并联动 OMC/钱包/联系人同步（不动蓝牙配对）",
            restrictionBadge = azl2Badge,
        ) {
            ToolkitCommandChip(
                text = "查看 GMS 状态",
                enabled = canRunAzl2,
                onClick = { onDispatch(WatchPluginCommand.GMS_UNLOCK, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "解锁 GMS Pro（一站式）",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行 GMS Pro 一站式解锁？",
                            summary = "将在一次软重启中同步完成：去除国行特性、切换 checkin 域与伴侣区域、覆写 cscfeature.xml（去 DisableGoogle 并同步 CountryISO）、伪装运行时地区 (XSP/SG) 解锁手表设置中的 Google/密码/位置服务菜单、放行特权版 Google Wallet 与 7 套三星字体、启用 Wear 联系人同步 RRO，并自动清理 Chimera 旧缓存（若基础解锁已生效则直接补充解锁设置菜单并重启手表设置，不动 node.db 蓝牙配对）。",
                            confirmText = "立即解锁 Pro",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "apply_pro"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "基础解锁 GMS",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "解锁国行 GMS 限制？",
                            summary = "将绑定清空两个特性 XML、切换 gms.checkin.sw_domain、设置全球版与伴侣区域开关，并在软重启 zygote 前清理 Chimera 旧缓存（不动 node.db 蓝牙配对）。若特性已解仅缺 Chimera 模块，则会直接免软重启重建。",
                            confirmText = "立即解锁",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "apply"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "重建 Chimera 缓存",
                enabled = canRunAzl2,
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
                text = "同步伴侣区域开关",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.GMS_UNLOCK,
                        watchPluginArgsObj("action" to "sync_companion_region"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原国行（软重启）",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原国行 GMS 特性？",
                            summary = "将卸载特性与 OMC 绑定挂载、恢复 checkin 域、伴侣区域、百度定位与原始开关，并在软重启 zygote 前清理 Chimera 缓存以还原国行模块集。",
                            confirmText = "立即还原",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "restore"),
                        ),
                    )
                },
            )
        }

        CardDivider()

        // Sub-block B: GMS Extra Components & Network Location Provider (NLP)
        ToolkitSubBlock(
            title = "GMS 扩展组件与网络定位源 (NLP)",
            subtitle = "Watch Unlock · 数字车钥匙 · 查找设备 · Fast Pair · 百度/GMS 定位切换",
            restrictionBadge = azl2Badge,
        ) {
            ToolkitCommandChip(
                text = "扩展组件状态",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.GMS_UNLOCK,
                        watchPluginArgsObj("action" to "components_status"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "启用全部扩展组件",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "启用全部 GMS 扩展组件？",
                            summary = "将一次性启用国行默认禁用的 8 组 GMS 组件（Watch Unlock、数字车钥匙、快捷支付、查找设备、Fast Pair、云备份、位置共享、联系人同步）。",
                            confirmText = "全部启用",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "enable_components", "groups" to "all"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "按分组管理组件…",
                enabled = canRunAzl2,
                onClick = onOpenGmsComponentsSheet,
            )
            ToolkitCommandChip(
                text = "查看定位源 (NLP)",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.GMS_UNLOCK,
                        watchPluginArgsObj("action" to "nlp_status"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "切至 GMS 定位",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "切换网络定位至 Google GMS？",
                            summary = "将停用预装的百度定位 (com.baidu.map.location)，让 LocationManager 自动回落至 GMS NetworkLocationService（随时可切回）。",
                            confirmText = "切至 GMS",
                            command = WatchPluginCommand.GMS_UNLOCK,
                            args = watchPluginArgsObj("action" to "nlp_switch", "provider" to "gms"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "切回百度定位",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.GMS_UNLOCK,
                        watchPluginArgsObj("action" to "nlp_switch", "provider" to "baidu"),
                    )
                },
            )
        }

        CardDivider()

        // Sub-block C: OMC CSC / Skipped System APKs / Preloaded Fonts / Native Fabricated RRO
        ToolkitSubBlock(
            title = "OMC 特性、跳过包与原生 RRO（仅 AZL2）",
            subtitle = "仅内存绑定挂载，不改只读分区；冷重启自动还原",
            restrictionBadge = azl2Badge,
        ) {
            ToolkitCommandChip(
                text = "查看 OMC 状态",
                enabled = canRunAzl2,
                onClick = { onDispatch(WatchPluginCommand.OMC_UNLOCK, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "覆写 CSC 特性…",
                enabled = canRunAzl2,
                onClick = onOpenOmcCscSheet,
            )
            ToolkitCommandChip(
                text = "还原 CSC 特性",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原出厂 CSC 特性 XML？",
                            summary = "将卸载 cscfeature.xml 与 unique_text.xml 的绑定挂载，约 3 秒后软重启 zygote 生效。",
                            confirmText = "立即还原",
                            command = WatchPluginCommand.OMC_UNLOCK,
                            args = watchPluginArgsObj("action" to "restore_csc", "restart" to true),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "放行钱包 + 7 套字体",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "放行预装 Google 钱包与 7 套三星字体？",
                            summary = "将从 enforceskippingpackages.txt 中移除特权版 Google Wallet、SamsungWalletBridge 与 7 套预装三星官方字体，约 3 秒后软重启由 PackageManager 原生扫描激活。",
                            confirmText = "放行并软重启",
                            command = WatchPluginCommand.OMC_UNLOCK,
                            args = watchPluginArgsObj(
                                "action" to "unlock_skipped_apks",
                                "includeWallet" to true,
                                "includeFonts" to true,
                                "restart" to true,
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "仅放行 Google 钱包",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "仅放行预装特权版 Google Wallet？",
                            summary = "将从跳过名单中移除 PrebuiltTapAndPayWearable 与 SamsungWalletBridge，约 3 秒后软重启激活。",
                            confirmText = "放行并软重启",
                            command = WatchPluginCommand.OMC_UNLOCK,
                            args = watchPluginArgsObj(
                                "action" to "unlock_skipped_apks",
                                "includeWallet" to true,
                                "includeFonts" to false,
                                "restart" to true,
                            ),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "选择三星字体…",
                enabled = canRunAzl2,
                onClick = onOpenOmcFontsSheet,
            )
            ToolkitCommandChip(
                text = "还原跳过名单",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原国行跳过包名单？",
                            summary = "将卸载 enforceskippingpackages.txt 绑定挂载，约 3 秒后软重启生效。",
                            confirmText = "立即还原",
                            command = WatchPluginCommand.OMC_UNLOCK,
                            args = watchPluginArgsObj("action" to "restore_skipped_apks", "restart" to true),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "查看 RRO 状态",
                enabled = canRunAzl2,
                onClick = { onDispatch(WatchPluginCommand.OMC_UNLOCK, watchPluginArgsObj("action" to "overlays_status")) },
            )
            ToolkitCommandChip(
                text = "配置原生 RRO…",
                enabled = canRunAzl2,
                onClick = onOpenOmcOverlaysSheet,
            )
            ToolkitCommandChip(
                text = "禁用国行 CMIIT 层",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.OMC_UNLOCK,
                        watchPluginArgsObj("action" to "cmiit_overlay", "enabled" to false),
                    )
                },
            )
            ToolkitCommandChip(
                text = "恢复国行 CMIIT 层",
                enabled = canRunAzl2,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.OMC_UNLOCK,
                        watchPluginArgsObj("action" to "cmiit_overlay", "enabled" to true),
                    )
                },
            )
            ToolkitCommandChip(
                text = "一键还原全部 OMC",
                enabled = canRunAzl2,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "还原全部 OMC 与自建 RRO？",
                            summary = "将卸载全部 OMC 绑定挂载（CSC、unique_text、跳过包名单）并移除所有自建 fabricated RRO，约 3 秒后软重启 zygote 生效。",
                            confirmText = "全部还原",
                            command = WatchPluginCommand.OMC_UNLOCK,
                            args = watchPluginArgsObj("action" to "restore_all", "restart" to true),
                        ),
                    )
                },
            )
        }

        CardDivider()

        // Sub-block D: Runtime CSC Spoof & Watch Settings Menu Unlock (Experimental)
        ToolkitSubBlock(
            title = "运行时 CSC 与手表设置菜单解锁（实验性）",
            subtitle = "仅改内存 prop_area，解锁设置里 Google/密码/位置服务菜单并自动重启手表设置；冷重启复原",
            restrictionBadge = privBadge,
        ) {
            ToolkitCommandChip(
                text = "查看当前 CSC",
                enabled = canRunPrivileged,
                onClick = { onDispatch(WatchPluginCommand.CSC_SPOOF, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "新加坡 XSP/SG",
                enabled = canRunPrivileged,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为新加坡 (XSP/SG) 并解锁设置菜单？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，并自动重启手表「设置」与健康应用，使设置里的 Google、密码、Google 位置服务、抬腕选助手等菜单立即显示（非 CN 下三星钱包/三星应用商店会从设置的应用列表隐藏，App 本身正常；还原或重启手表自动复原）。",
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
                enabled = canRunPrivileged,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为美版 (XAA/US) 并解锁设置菜单？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，并自动重启手表「设置」与健康应用，使隐藏的 Google/密码/位置服务等设置菜单立即生效（还原或重启手表自动复原）。",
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
                enabled = canRunPrivileged,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "运行时伪装为韩版 (KOO/KR) 并解锁设置菜单？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，并自动重启手表「设置」与健康应用，使隐藏的国际版设置菜单立即生效（还原或重启手表自动复原）。",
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
                text = "重启手表设置",
                enabled = canRunPrivileged,
                onClick = {
                    onDispatch(
                        WatchPluginCommand.CSC_SPOOF,
                        watchPluginArgsObj("action" to "restart_settings"),
                    )
                },
            )
            ToolkitCommandChip(
                text = "还原出厂 CSC",
                enabled = canRunPrivileged,
                onClick = { onDispatch(WatchPluginCommand.CSC_SPOOF, watchPluginArgsObj("action" to "restore")) },
            )
        }
    }
}
