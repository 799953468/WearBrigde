package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.compat.compatStatePillColors
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.PillarHeaderCard
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Unlock

/**
 * Secondary page content for Galaxy Wearable & Watch Plugin unlocks (3 switches + restart helpers).
 */
@Composable
fun WearableUnlockSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot

    val wearableCount = listOf(
        config.watchVendorSpoof,
        config.wearableDeviceUnlock,
        config.wearableRegionUnlock,
    ).count { it }
    val pluginPkg = state.environment.report.pluginPackage
    val pluginCompat = state.hookCompat.packageSummary(pluginPkg)
    val pluginSubtitle = buildString {
        append(pluginPkg)
        pluginCompat?.versionName?.takeIf { pluginCompat.installed }?.let { append(" v$it") }
    }
    val pluginCompatPill = pluginCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        PillarHeaderCard(
            title = "穿戴与插件解锁",
            subtitle = "",
            icon = MiuixIcons.Unlock,
            accentColor = if (wearableCount > 0) colors.primary else colors.inkTertiary,
            accentContainer = if (wearableCount > 0) colors.primaryContainer else colors.well,
            badgeText = pluginCompatPill?.label ?: "$wearableCount/3 已解锁",
            badgeContentColor = pluginCompatPill?.fg ?: if (wearableCount > 0) colors.primary else colors.inkTertiary,
            badgeContainerColor = pluginCompatPill?.bg ?: if (wearableCount > 0) colors.primaryContainer else colors.well,
            badgeDotColor = if (wearableCount > 0) colors.primary else null,
            borderActive = wearableCount > 0,
            footer = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ActionChip(
                        text = "重启插件",
                        icon = MiuixIcons.Refresh,
                        prominent = rootOk,
                        enabled = canRoot,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.RestartPlugin) },
                    )
                    ActionChip(
                        text = "打开 Wearable",
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.OpenWearable) },
                    )
                }
            },
        )

        Column {
            SectionHeader(
                title = "解锁项",
                subtitle = pluginSubtitle,
                badgeText = pluginCompatPill?.label ?: "$wearableCount/3",
                badgeContentColor = pluginCompatPill?.fg ?: if (wearableCount > 0) colors.primary else colors.inkTertiary,
                badgeContainerColor = pluginCompatPill?.bg ?: if (wearableCount > 0) colors.primaryContainer else colors.well,
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                CompatAwareSwitchPreference(
                    title = "手表端厂商伪装",
                    summary = "向手表报告为三星手机，避免手表端提示需要三星设备",
                    checked = config.watchVendorSpoof,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_WATCH_VENDOR_SPOOF,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(watchVendorSpoof = v) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "三星智能穿戴设备解锁",
                    summary = "按三星手机逻辑运行，并解锁手表端钱包与智能卡入口",
                    checked = config.wearableDeviceUnlock,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(wearableDeviceUnlock = v) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "三星智能穿戴地区解锁",
                    summary = "按非中国机型处理，表盘与商店走全球内容",
                    checked = config.wearableRegionUnlock,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_WEARABLE_REGION_UNLOCK,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(wearableRegionUnlock = v) })
                    },
                )
                CardDivider()
                BridgeActionRow(
                    title = "重启手表插件并拉起 Wearable",
                    summary = if (rootOk) "让厂商伪装与穿戴解锁立即生效（Root）" else "需要 Root 权限",
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "厂商伪装与穿戴解锁开关会在重启手表插件后生效。",
                style = type.caption,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/**
 * Secondary page content for Samsung Health & Samsung Health Monitor unlocks (4 switches).
 */
@Composable
fun HealthUnlockSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config

    val healthUnlockCount = listOf(
        config.shmRegionUnlock,
        config.unlockShmAgeGate,
        config.shealthRegionUnlock,
        config.unlockSHealthAdvanced,
    ).count { it }
    val shealthCompat = state.hookCompat.packageSummary(PackageNames.SHEALTH)
    val shmCompat = state.hookCompat.packageSummary(PackageNames.SHM)
    val healthSubtitle = buildString {
        append(PackageNames.SHEALTH)
        shealthCompat?.versionName?.takeIf { shealthCompat.installed }?.let { append(" v$it") }
        append(" / ")
        append(PackageNames.SHM)
        shmCompat?.versionName?.takeIf { shmCompat.installed }?.let { append(" v$it") }
    }
    val healthAlertCount = (shealthCompat?.autoDisabledCount ?: 0) + (shmCompat?.autoDisabledCount ?: 0)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            SectionHeader(
                title = "三星健康与健康监测器",
                subtitle = healthSubtitle,
                badgeText = if (healthAlertCount > 0) "$healthAlertCount 项禁用" else "$healthUnlockCount/4",
                badgeContentColor = if (healthAlertCount > 0) colors.danger else if (healthUnlockCount > 0) colors.primary else colors.inkTertiary,
                badgeContainerColor = if (healthAlertCount > 0) colors.dangerContainer else if (healthUnlockCount > 0) colors.primaryContainer else colors.well,
            )
            Spacer(Modifier.height(4.dp))
            SurfaceCard {
                CompatAwareSwitchPreference(
                    title = "三星健康监测器地区解锁",
                    summary = "绕过地区限制，让 ECG / 血压监测可用；重新打开 SHM 后生效",
                    checked = config.shmRegionUnlock,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_SHM_REGION_UNLOCK,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(shmRegionUnlock = v) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "SHM 年龄限制解除（22 岁，可选）",
                    summary = "按需跳过健康监测器 22 岁年龄校验，重新打开 SHM 后生效",
                    checked = config.unlockShmAgeGate,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_UNLOCK_SHM_AGE_GATE,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.ToggleUnlockShmAgeGate(v))
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "三星健康地区解锁",
                    summary = "忽略中国区三星账号限制并隐藏功能受限提示；重启三星健康后生效",
                    checked = config.shealthRegionUnlock,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.UpdateConfig { it.copy(shealthRegionUnlock = v) })
                    },
                )
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "三星健康进阶解锁",
                    summary = "解锁 FlavorUtil、睡眠指导+、心脏健康与 Health Connect 进阶能力；重启三星健康后生效",
                    checked = config.unlockSHealthAdvanced,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { v ->
                        onAction(AppUiAction.ToggleUnlockSHealthAdvanced(v))
                    },
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = "开关修改后将在对应目标应用下次启动时生效。",
                style = type.caption,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        InlineCallout(
            text = "ECG / 血压属于医疗参考功能，在未获地区监管批准时使用存在合规与准确性风险。",
            tone = CalloutTone.INFO,
            icon = MiuixIcons.Info,
        )
    }
}

/**
 * Secondary page content for Samsung Pay / Smart Card (Gear) unlocks & database repair.
 */
@Composable
fun SpayUnlockSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val config = state.config
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    var showRepairConfirm by remember { mutableStateOf(false) }

    val spayCount = listOf(
        config.spayUpdateCheckDisabled,
        config.spaySkipAccountCheck,
    ).count { it }
    val spayCompat = state.hookCompat.packageSummary(PackageNames.SPAY_GEAR)
    val spaySubtitle = buildString {
        append(PackageNames.SPAY_GEAR)
        spayCompat?.versionName?.takeIf { spayCompat.installed }?.let { append(" v$it") }
    }
    val spayAlertPill = spayCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "三星智能卡 (Samsung Pay Gear)",
            subtitle = spaySubtitle,
            badgeText = spayAlertPill?.label ?: "$spayCount/2",
            badgeContentColor = spayAlertPill?.fg ?: if (spayCount > 0) colors.primary else colors.inkTertiary,
            badgeContainerColor = spayAlertPill?.bg ?: if (spayCount > 0) colors.primaryContainer else colors.well,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "去除智能卡更新检测",
                summary = "跳过启动与开通时的强制版本检测，避免旧版卡在网络错误",
                checked = config.spayUpdateCheckDisabled,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { v ->
                    onAction(AppUiAction.UpdateConfig { it.copy(spayUpdateCheckDisabled = v) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "修复智能卡账号登录与令牌刷新",
                summary = "修复非三星手机国行认证域名缺失，以及已缓存账号时无回调导致的转圈问题",
                checked = config.spaySkipAccountCheck,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { v ->
                    onAction(AppUiAction.UpdateConfig { it.copy(spaySkipAccountCheck = v) })
                },
            )
            CardDivider()
            BridgeActionRow(
                title = "初始化智能卡数据库（修复 5.x 闪退）",
                summary = if (rootOk) {
                    "补建缺失的 inbox_message 表，保留现有卡片与账号（Root）"
                } else {
                    "需要 Root 权限"
                },
                enabled = canRoot,
                onClick = { showRepairConfirm = true },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "功能解锁开关会在三星智能卡下次启动时生效。",
            style = type.caption,
            color = colors.inkTertiary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }

    ConfirmDialog(
        show = showRepairConfirm,
        title = "初始化三星智能卡数据库？",
        summary = "会先停止三星智能卡进程，并为其 spay.db 补建 inbox_message 表，修复 8.x 降级或覆盖安装 5.x 后的启动闪退。原有卡片和账号数据会被保留。",
        confirmText = "开始修复",
        onConfirm = {
            showRepairConfirm = false
            onAction(AppUiAction.RepairSpayDatabase)
        },
        onDismiss = { showRepairConfirm = false },
    )
}
