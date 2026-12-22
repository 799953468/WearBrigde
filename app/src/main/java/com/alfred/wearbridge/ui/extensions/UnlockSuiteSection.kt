package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info

/**
 * Unified Samsung Ecosystem Unlock suite (Segment 0: "生态解锁").
 * Merges all 9 unlock switches into 3 grouped Miuix cards on one flat page:
 * 1. Galaxy Wearable & Watch Plugin (3 switches + single-line plugin strip)
 * 2. Samsung Health & Samsung Health Monitor (4 switches + medical disclaimer)
 * 3. Samsung Pay Gear / Smart Card (2 switches + 5.x Root DB repair)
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

/**
 * Group 1: Galaxy Wearable & Watch Plugin unlocks (3 switches + single-line plugin package/version strip
 * with deduplicated `重启插件` and `Wearable` quick actions).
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
    val canRoot = state.canRunRoot

    val wearableCount = listOf(
        config.watchVendorSpoof,
        config.wearableDeviceUnlock,
        config.wearableRegionUnlock,
    ).count { it }
    val pluginPkg = state.environment.report.pluginPackage
    val pluginCompat = state.hookCompat.packageSummary(pluginPkg)
    val shortPkgName = pluginPkg.substringAfterLast('.')
    val pluginStripLabel = buildString {
        append(shortPkgName.ifBlank { pluginPkg })
        val ver = pluginCompat?.versionName?.takeIf { pluginCompat.installed && it.isNotBlank() }
        if (ver != null) {
            append(" · v")
            append(ver)
        }
    }
    val pluginCompatPill = pluginCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    val badgeFg = when {
        pluginCompatPill != null -> pluginCompatPill.fg
        wearableCount == 3 -> colors.onSuccessContainer
        wearableCount > 0 -> colors.onPrimaryContainer
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        pluginCompatPill != null -> pluginCompatPill.bg
        wearableCount == 3 -> colors.successContainer
        wearableCount > 0 -> colors.primaryContainer
        else -> colors.well
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Galaxy Wearable 与手表插件",
            badgeText = pluginCompatPill?.label ?: "$wearableCount/3 已解锁",
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            // Single-line plugin package/version strip with deduplicated quick actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.well.copy(alpha = if (colors.isDark) 0.72f else 0.70f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = pluginStripLabel,
                    modifier = Modifier.weight(1f),
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                StripInlineAction(
                    text = "重启插件",
                    textColor = colors.primary,
                    enabled = canRoot,
                    onClick = { onAction(AppUiAction.RestartPlugin) },
                )
                StripInlineAction(
                    text = "Wearable",
                    textColor = colors.inkPrimary,
                    enabled = true,
                    onClick = { onAction(AppUiAction.OpenWearable) },
                )
            }
            CardDivider(inset = 0.dp)
            CompatAwareSwitchPreference(
                title = "手表端厂商伪装",
                summary = "向手表插件声明三星宿主特征，启用跨生态协议；重启手表插件后生效",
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
                title = "三星智能穿戴设备解锁",
                summary = "解除非三星手机配对新型号 Galaxy Watch 拦截，并解锁手表端钱包与智能卡入口",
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
                title = "三星智能穿戴地区解锁",
                summary = "解除跨区手表插件与表盘商店区域限制，按全球机型拉取表盘与商店内容",
                checked = config.wearableRegionUnlock,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_WEARABLE_REGION_UNLOCK,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.UpdateConfig { it.copy(wearableRegionUnlock = enabled) })
                },
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "以上开关修改后，点按上方「重启插件」即可立即生效。",
            style = type.caption,
            color = colors.inkTertiary,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/**
 * Group 2: Samsung Health & Samsung Health Monitor (SHM) unlocks (4 switches + quiet medical disclaimer).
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
    val healthAlertCount = (shealthCompat?.autoDisabledCount ?: 0) + (shmCompat?.autoDisabledCount ?: 0)

    val badgeFg = when {
        healthAlertCount > 0 -> colors.onDangerContainer
        healthUnlockCount == 4 -> colors.onSuccessContainer
        healthUnlockCount > 0 -> colors.onPrimaryContainer
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        healthAlertCount > 0 -> colors.dangerContainer
        healthUnlockCount == 4 -> colors.successContainer
        healthUnlockCount > 0 -> colors.primaryContainer
        else -> colors.well
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "三星健康与健康监测器 (SHM)",
            badgeText = if (healthAlertCount > 0) "$healthAlertCount 项禁用" else "$healthUnlockCount/4 已解锁",
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "SHM 地区解锁 (ECG / 血压)",
                summary = "解除非三星手机与地区限制，启用心电图与血压监测；重新打开 SHM 后生效",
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
                title = "SHM 22 岁年龄限制解除",
                summary = "默认关闭；按需解除心电图与血压 22 岁年龄校验，重新打开 SHM 后生效",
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
                title = "三星健康中国区解锁",
                summary = "忽略国行三星账号地区限制并隐藏功能受限提示；重启三星健康后生效",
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
                title = "三星健康进阶解锁",
                summary = "开放 FlavorUtil、睡眠指导+、心脏健康与 Health Connect 进阶能力；重启三星健康后生效",
                checked = config.unlockSHealthAdvanced,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleUnlockSHealthAdvanced(enabled))
                },
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
            ) {
                TonalWell(
                    cornerRadius = WearBridgeTokens.WellRadius,
                    containerColor = colors.well,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Info,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(15.dp),
                            tint = colors.inkTertiary,
                        )
                        Text(
                            text = "ECG 与血压结果仅供健康参考，在未获地区监管批准时使用存在合规与准确性风险，不可替代专业医疗诊断。",
                            style = type.caption,
                            color = colors.inkSecondary,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Group 3: Samsung Pay / Smart Card (Gear) unlocks (2 switches + 5.x Root DB repair action row).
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
    val spayAlertPill = spayCompat?.takeIf { it.installed && it.autoDisabledCount > 0 }?.let {
        compatStatePillColors(it)
    }

    val badgeFg = when {
        spayAlertPill != null -> spayAlertPill.fg
        spayCount == 2 -> colors.onSuccessContainer
        spayCount > 0 -> colors.onPrimaryContainer
        else -> colors.inkTertiary
    }
    val badgeBg = when {
        spayAlertPill != null -> spayAlertPill.bg
        spayCount == 2 -> colors.successContainer
        spayCount > 0 -> colors.primaryContainer
        else -> colors.well
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = "三星智能卡 (Samsung Pay Gear)",
            badgeText = spayAlertPill?.label ?: "$spayCount/2 已解锁",
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "去除智能卡更新检测",
                summary = "跳过启动与开通时的强制版本检测，避免旧版卡在网络错误",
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
                title = "修复账号登录与令牌刷新",
                summary = "修复非三星手机国行认证域名缺失，以及已缓存账号时无回调导致的转圈问题",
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
                title = "5.x 数据库一键修复 (Root)",
                summary = if (rootOk) {
                    "补建缺失的 inbox_message 表，修复 8.x 降级或覆盖 5.x 闪退，保留现有卡片与账号"
                } else {
                    "需要 Root 权限以初始化三星智能卡 spay.db"
                },
                enabled = canRoot,
                leadingIcon = WearBridgeIcons.HookShieldScan,
                leadingIconTint = if (rootOk) colors.primary else colors.inkTertiary,
                leadingIconContainer = if (rootOk) colors.primaryContainer else colors.well,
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

@Composable
private fun StripInlineAction(
    text: String,
    textColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val type = WearBridgeTheme.typography
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(WearBridgeTokens.ChipShape)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = type.chip.copy(fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
