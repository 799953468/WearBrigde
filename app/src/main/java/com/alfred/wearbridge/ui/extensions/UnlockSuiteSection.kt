package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.compat.compatStatePillColors
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/**
 * Unified Samsung Ecosystem Unlock suite (Segment 0: "生态解锁").
 * Organizes all 9 unlock switches into 3 clean, aligned Miuix cards:
 * 1. 三星穿戴与手表插件 (3 switches + clean management rows)
 * 2. 三星健康与健康监测器 (4 switches + quiet medical caption)
 * 3. 三星智能卡 (2 switches + 5.x Root DB repair aligned on the same left axis)
 */
@Composable
fun UnlockSuiteSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        WearableUnlockSection(
            state = state,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
        HealthUnlockSection(
            state = state,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
        SpayUnlockSection(
            state = state,
            onAction = onAction,
            onInspectCompatPackage = onInspectCompatPackage,
        )
    }
}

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
    val canRoot = state.canRunRoot

    val pluginPkg = state.environment.report.pluginPackage
    val pluginCompat = state.hookCompat.packageSummary(pluginPkg)
    val shortPkgName = pluginPkg.substringAfterLast('.')
    val pluginVersionMeta = buildString {
        append(shortPkgName.ifBlank { pluginPkg })
        val ver = pluginCompat?.versionName?.takeIf { pluginCompat.installed && it.isNotBlank() }
        if (ver != null) {
            append(" v")
            append(ver)
        }
    }
    val pluginCompatPill = pluginCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "三星穿戴与手表插件",
            badgeText = pluginCompatPill?.label,
            badgeContentColor = pluginCompatPill?.fg ?: colors.primary,
            badgeContainerColor = pluginCompatPill?.bg ?: colors.primaryContainer,
            trailing = if (pluginCompatPill == null) {
                {
                    Text(
                        text = pluginVersionMeta,
                        style = type.caption,
                        color = colors.inkTertiary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                null
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "手表端厂商伪装",
                summary = "向手表标识为三星手机，隐藏非三星限制提示",
                checked = config.watchVendorSpoof,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_WATCH_VENDOR_SPOOF,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(watchVendorSpoof = enabled) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "穿戴设备功能解锁",
                summary = "开启手表端钱包与智能卡功能入口",
                checked = config.wearableDeviceUnlock,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(wearableDeviceUnlock = enabled) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "穿戴商店地区解锁",
                summary = "访问全球表盘与穿戴应用商店内容",
                checked = config.wearableRegionUnlock,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_WEARABLE_REGION_UNLOCK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(wearableRegionUnlock = enabled) })
                },
            )
            if (state.isRootGranted) {
                CardDivider()
                BridgeActionRow(
                    title = "重启手表插件",
                    summary = "切换上述解锁项后重启插件立即生效",
                    summaryMaxLines = 1,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
            }
            CardDivider()
            BridgeActionRow(
                title = "打开 Galaxy Wearable",
                summary = null,
                onClick = { onAction(AppUiAction.OpenWearable) },
            )
        }
    }
}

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

    val shealthCompat = state.hookCompat.packageSummary(PackageNames.SHEALTH)
    val shmCompat = state.hookCompat.packageSummary(PackageNames.SHM)
    val healthAlertCount = (shealthCompat?.autoDisabledCount ?: 0) + (shmCompat?.autoDisabledCount ?: 0)

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "三星健康与健康监测器",
            badgeText = if (healthAlertCount > 0) "$healthAlertCount 项禁用" else null,
            badgeContentColor = colors.onDangerContainer,
            badgeContainerColor = colors.dangerContainer,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "心电图与血压地区解锁",
                summary = "解除健康监测器（SHM）地区校验限制",
                checked = config.shmRegionUnlock,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SHM_REGION_UNLOCK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(shmRegionUnlock = enabled) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "解除 22 岁年龄限制",
                summary = "允许未满 22 岁账号开启血压与心电图引导",
                checked = config.unlockShmAgeGate,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_UNLOCK_SHM_AGE_GATE,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleUnlockShmAgeGate(enabled))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "三星健康地区解锁",
                summary = "忽略中国区账号限制并隐藏功能受限提示",
                checked = config.shealthRegionUnlock,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(shealthRegionUnlock = enabled) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "三星健康进阶功能",
                summary = "开启睡眠指导+、心脏健康与 Health Connect",
                checked = config.unlockSHealthAdvanced,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleUnlockSHealthAdvanced(enabled))
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "心电图与血压数据仅供参考，不可替代专业医疗诊断。",
            style = type.caption,
            color = colors.inkTertiary,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
    }
}

@Composable
fun SpayUnlockSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val config = state.config
    val rootOk = state.isRootGranted
    val canRoot = state.canRunRoot
    var showRepairConfirm by remember { mutableStateOf(false) }

    val spayCompat = state.hookCompat.packageSummary(PackageNames.SPAY_GEAR)
    val spayAlertPill = spayCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "三星智能卡",
            badgeText = spayAlertPill?.label,
            badgeContentColor = spayAlertPill?.fg ?: colors.onDangerContainer,
            badgeContainerColor = spayAlertPill?.bg ?: colors.dangerContainer,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "跳过强制更新检测",
                summary = "避免启动与开卡时弹窗要求升级新版本",
                checked = config.spayUpdateCheckDisabled,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(spayUpdateCheckDisabled = enabled) })
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "修复国行账号登录",
                summary = "解决认证域名缺失及缓存账号转圈问题",
                checked = config.spaySkipAccountCheck,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(spaySkipAccountCheck = enabled) })
                },
            )
            CardDivider()
            BridgeActionRow(
                title = "修复 5.x 数据库闪退",
                summary = if (rootOk) {
                    "补建缺失数据表并保留已有卡片"
                } else {
                    "需要 Root 权限"
                },
                summaryMaxLines = 1,
                enabled = canRoot,
                onClick = { showRepairConfirm = true },
            )
        }
    }

    ConfirmDialog(
        show = showRepairConfirm,
        title = "修复三星智能卡数据库？",
        summary = "将停止三星智能卡进程并为 spay.db 补建 inbox_message 表，修复降级或覆盖安装 5.x 后的启动闪退。已有卡片与账号数据会被保留。",
        confirmText = "开始修复",
        onConfirm = {
            showRepairConfirm = false
            onAction(AppUiAction.RepairSpayDatabase)
        },
        onDismiss = { showRepairConfirm = false },
    )
}
