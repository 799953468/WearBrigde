package com.alfred.wearbridge.ui.extensions

import androidx.compose.runtime.Composable
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilitySnapshot
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme

/**
 * Accordion 3: 系统保护与应用管理 (OTA + Native Apps + Data Layer APK/Pkg).
 */
@Composable
internal fun WatchPluginSystemAppsSection(
    capability: WatchPluginCapabilitySnapshot,
    silentApkUploading: Boolean,
    silentApkUploadProgress: Float?,
    onPickSilentApk: () -> Unit,
    onOpenPackageDialog: () -> Unit,
    onDispatch: (WatchPluginCommand, String) -> Unit,
    onAskConfirm: (PendingCommandConfirm) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val canRunNonRoot = capability.canRunNonRoot
    val canSend = capability.canRunPrivileged
    val privBadge = capability.privilegedRestrictionBadge
    val sectionBadge = if (privBadge != null) "仅装包可用" else null
    val (badgeFg, badgeBg) = toolkitRestrictionBadgeColors(capability.support)

    CollapsibleSectionCard(
        title = "系统保护与应用管理",
        subtitle = "OTA 更新保护、预装应用管理与静默安装",
        icon = WearBridgeIcons.PackageInstall,
        iconTint = colors.primary,
        iconContainer = colors.primaryContainer,
        badgeText = sectionBadge,
        badgeContentColor = badgeFg,
        badgeContainerColor = badgeBg,
        initiallyExpanded = false,
    ) {
        ToolkitSubBlock(
            title = "OTA 更新保护",
            restrictionBadge = privBadge,
        ) {
            ToolkitCommandChip(
                text = "检查状态",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.FOTA_GUARD, watchPluginArgsObj("action" to "status")) },
            )
            ToolkitCommandChip(
                text = "一键冻结 OTA",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "冻结手表 OTA 系统更新？",
                            summary = "将冻结 wssyncmldm、SOAgent 与向导 FOTA 组件，重启后保持生效，随时可一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.FOTA_GUARD,
                            args = watchPluginArgsObj("action" to "freeze"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "恢复 OTA",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.FOTA_GUARD, watchPluginArgsObj("action" to "restore")) },
            )
        }

        CardDivider()

        ToolkitStructuredBlock(
            title = "原生隐藏应用解锁",
            subtitle = "启用或恢复被禁用的相机控制器、人像表盘、生活助手、原生短信与 YouTube Music 磁贴",
            restrictionBadge = privBadge,
            headerAction = {
                ToolkitCommandChip(
                    text = "检查状态",
                    enabled = canSend,
                    onClick = { onDispatch(WatchPluginCommand.NATIVE_APPS, watchPluginArgsObj("action" to "status")) },
                )
            },
        ) {
            listOf(
                "相机控制器" to "camera",
                "人像表盘" to "portrait",
                "三星生活助手" to "assistant",
                "三星原生短信" to "messaging",
                "YouTube Music 磁贴" to "ytmusic",
            ).forEach { (label, targetKey) ->
                DualCommandControlRow(
                    title = label,
                    enabled = canSend,
                    onEnable = {
                        onDispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            watchPluginArgsObj("action" to "enable", "target" to targetKey),
                        )
                    },
                    onDisable = {
                        onDispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            watchPluginArgsObj("action" to "disable", "target" to targetKey),
                        )
                    },
                )
            }
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                    com.alfred.wearbridge.ui.theme.WearBridgeTokens.ChipSpacing,
                ),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                    com.alfred.wearbridge.ui.theme.WearBridgeTokens.ChipSpacing,
                ),
            ) {
                ToolkitCommandChip(
                    text = "一键全部启用",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            watchPluginArgsObj("action" to "enable_all"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "一键恢复禁用",
                    enabled = canSend,
                    onClick = {
                        onDispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            watchPluginArgsObj("action" to "disable", "target" to "all"),
                        )
                    },
                )
            }
        }

        CardDivider()

        ToolkitSubBlock(
            title = "直连安装与应用精简",
            subtitle = "支持 .apk / .apkm / .apks / .xapk，优先局域网/蓝牙直连安装",
            restrictionBadge = if (privBadge != null) "仅装包可用" else null,
        ) {
            ToolkitCommandChip(
                text = if (silentApkUploading) {
                    val pct = silentApkUploadProgress?.let { "${(it * 100).toInt()}%" } ?: "…"
                    "传输中 $pct"
                } else {
                    "选安装包安装"
                },
                enabled = canRunNonRoot,
                onClick = onPickSilentApk,
            )
            ToolkitCommandChip(
                text = "应用清单",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.PACKAGE_MANAGE, watchPluginArgsObj("action" to "list")) },
            )
            ToolkitCommandChip(
                text = "一键安全精简",
                enabled = canSend,
                onClick = {
                    onAskConfirm(
                        PendingCommandConfirm(
                            title = "执行安全精简？",
                            summary = "将冻结诊断遥测 (DiagMon/DQAgent)、自检工具与 Bixby 语音唤醒以省电，可随时一键恢复。",
                            confirmText = "开始精简",
                            command = WatchPluginCommand.PACKAGE_MANAGE,
                            args = watchPluginArgsObj("action" to "debloat_safe"),
                        ),
                    )
                },
            )
            ToolkitCommandChip(
                text = "恢复精简项",
                enabled = canSend,
                onClick = { onDispatch(WatchPluginCommand.PACKAGE_MANAGE, watchPluginArgsObj("action" to "restore_safe")) },
            )
            ToolkitCommandChip(
                text = "管理指定包名",
                enabled = canSend,
                onClick = onOpenPackageDialog,
            )
        }
    }
}
