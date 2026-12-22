package com.alfred.wearbridge.ui.system

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.IconBadge
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.ScopeInfoSheet
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text

/** Secondary console pages under the System & Guardian ("系统与守护") tab. */
enum class SystemModule(val title: String) {
    ENVIRONMENT("运行环境与兼容"),
    KEEP_ALIVE("进程保活与防冻结"),
    WATCH_TELEMETRY("手表遥测与系统集成"),
    WIFI_SYNC("Wi-Fi 密码同步"),
    APPEARANCE("外观与主题"),
    ABOUT_UPDATE("关于与更新"),
}

/**
 * System & Guardian ("系统与守护") screen:
 * - Level 1 (`activeModule == null`): native HyperOS setting flow with 2-column quick console cards,
 *   Watch Telemetry entry + inlined Root Wi-Fi sync, inlined 4-mode Theme Picker, and inlined About/Update.
 * - Level 2 (`activeModule != null`): 3 deep consoles (`ENVIRONMENT`, `KEEP_ALIVE`, `WATCH_TELEMETRY`).
 */
@Composable
fun SystemScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
    activeModule: SystemModule? = null,
    onOpenModule: (SystemModule) -> Unit = {},
) {
    var showScopeSheet by remember { mutableStateOf(false) }

    // Lazily load Root process keep-alive status when viewing System Home or entering Keep-Alive console
    LaunchedEffect(activeModule, state.isRootGranted) {
        if ((activeModule == null || activeModule == SystemModule.KEEP_ALIVE) &&
            state.isRootGranted &&
            !state.keepAlive.hasChecked &&
            !state.keepAlive.isLoading
        ) {
            onAction(AppUiAction.RefreshKeepAliveStatus)
        }
    }

    AnimatedContent(
        targetState = activeModule,
        transitionSpec = {
            if (targetState != null && initialState == null) {
                (slideInHorizontally(initialOffsetX = { it / 5 }) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = { -it / 10 }) + fadeOut())
            } else if (targetState == null && initialState != null) {
                (slideInHorizontally(initialOffsetX = { -it / 10 }) + fadeIn()) togetherWith
                    (slideOutHorizontally(targetOffsetX = { it / 5 }) + fadeOut())
            } else {
                fadeIn() togetherWith fadeOut()
            }
        },
        label = "system_module_nav",
    ) { module ->
        if (module == null) {
            SystemHomeFlow(
                state = state,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                onAction = onAction,
                onOpenModule = onOpenModule,
                onOpenReleaseNotes = onOpenReleaseNotes,
                onOpenScopeSheet = { showScopeSheet = true },
            )
        } else {
            SystemModuleDetailPage(
                module = module,
                state = state,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
                onOpenReleaseNotes = onOpenReleaseNotes,
                onInspectCompatPackage = onInspectCompatPackage,
                onOpenScopeSheet = { showScopeSheet = true },
            )
        }
    }

    ScopeInfoSheet(
        show = showScopeSheet,
        hookCompat = state.hookCompat,
        onCopyPackage = { label, pkg ->
            onAction(AppUiAction.CopyText(label, pkg))
        },
        onDismiss = { showScopeSheet = false },
    )
}

@Composable
private fun SystemHomeFlow(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenModule: (SystemModule) -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onOpenScopeSheet: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val report = state.environment.report
    val compatFaults = state.hookCompat.totalRuntimeFailedUnits + state.hookCompat.totalAutoDisabledUnits
    val envStatusText = when {
        compatFaults > 0 -> "$compatFaults 项异常"
        !state.isChecked -> "检查中"
        report.allOk -> "${report.readyCount}/${report.totalCount} 就绪"
        else -> "${report.readyCount}/${report.totalCount}"
    }
    val envAccent = when {
        compatFaults > 0 -> colors.danger
        !state.isChecked -> colors.primary
        report.allOk -> colors.success
        report.requiredOk -> colors.primary
        else -> colors.warning
    }
    val envContainer = when {
        compatFaults > 0 -> colors.dangerContainer
        !state.isChecked -> colors.primaryContainer
        report.allOk -> colors.successContainer
        report.requiredOk -> colors.primaryContainer
        else -> colors.warningContainer
    }
    val envBadgeFg = when {
        compatFaults > 0 -> colors.onDangerContainer
        !state.isChecked -> colors.onPrimaryContainer
        report.allOk -> colors.onSuccessContainer
        report.requiredOk -> colors.onPrimaryContainer
        else -> colors.onWarningContainer
    }
    val envSummary = when {
        compatFaults > 0 -> "检测到 $compatFaults 项 Hook 兼容异常"
        else -> "11 包 Hook 扫描 · 固件 · LSPosed"
    }

    val ka = state.keepAlive
    val kaActive = state.isRootGranted && ka.config.enabled
    val kaStatusText = when {
        !state.isRootGranted -> "需 Root"
        ka.frozenCount > 0 -> "${ka.frozenCount} 冻结"
        kaActive && ka.totalCount > 0 -> "守护 ${ka.runningCount}/${ka.totalCount}"
        kaActive -> "守护中"
        else -> "未开启"
    }
    val kaAccent = when {
        !state.isRootGranted || ka.frozenCount > 0 -> colors.warning
        kaActive -> colors.success
        else -> colors.inkTertiary
    }
    val kaContainer = when {
        !state.isRootGranted || ka.frozenCount > 0 -> colors.warningContainer
        kaActive -> colors.successContainer
        else -> colors.well
    }
    val kaBadgeFg = when {
        !state.isRootGranted || ka.frozenCount > 0 -> colors.onWarningContainer
        kaActive -> colors.onSuccessContainer
        else -> colors.inkSecondary
    }
    val kaSummary = when {
        !state.isRootGranted -> "需 Root 开启防杀与防冻结"
        ka.frozenCount > 0 -> "检测到目标进程被冻结"
        else -> "OOM\u00A0-700 防杀 · 防冻结巡检"
    }

    val config = state.config
    val telemetry = state.watchTelemetry
    val telemetryLowBattery = telemetry.hasBatteryLevel && telemetry.batteryLevel <= 15 && !telemetry.isCharging
    val telemetrySummary = when {
        telemetry.isDisconnected -> "手表蓝牙已断开 · 点按查看遥测与提醒设置"
        telemetry.hasBatteryLevel && telemetry.isCharging ->
            "充电中 ${telemetry.batteryLevel}% · 焦点通知超级岛 · 融合设备中心"
        else -> "焦点通知超级岛 · 蓝牙电量公告 · 融合设备中心"
    }
    val telemetryBadgeText = when {
        telemetry.isDisconnected -> "已断开"
        telemetry.hasBatteryLevel -> "${telemetry.batteryLevel}%"
        config.watchBatteryTelemetry -> "已启用"
        else -> "已关闭"
    }
    val telemetryBadgeFg = when {
        telemetry.isDisconnected || telemetryLowBattery -> colors.onDangerContainer
        telemetry.hasBatteryLevel && telemetry.isPsm -> colors.onWarningContainer
        telemetry.hasBatteryLevel || config.watchBatteryTelemetry -> colors.onSuccessContainer
        else -> colors.inkSecondary
    }
    val telemetryBadgeBg = when {
        telemetry.isDisconnected || telemetryLowBattery -> colors.dangerContainer
        telemetry.hasBatteryLevel && telemetry.isPsm -> colors.warningContainer
        telemetry.hasBatteryLevel || config.watchBatteryTelemetry -> colors.successContainer
        else -> colors.well
    }
    val telemetryIconTint = when {
        telemetry.isDisconnected || telemetryLowBattery -> colors.danger
        telemetry.hasBatteryLevel && telemetry.isPsm -> colors.warning
        telemetry.hasBatteryLevel || config.watchBatteryTelemetry -> colors.success
        else -> colors.inkTertiary
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = state.environment.isChecking,
        onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
    ) {
        // Top 2-column quick console cards
        item(key = "system_console_tiles") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                QuickConsoleCard(
                    title = "运行环境与兼容",
                    summary = envSummary,
                    statusText = envStatusText,
                    icon = WearBridgeIcons.HookShieldScan,
                    iconTint = envAccent,
                    iconContainer = envContainer,
                    badgeFg = envBadgeFg,
                    badgeBg = envContainer,
                    borderAlert = compatFaults > 0,
                    onClick = { onOpenModule(SystemModule.ENVIRONMENT) },
                    modifier = Modifier.weight(1f),
                )
                QuickConsoleCard(
                    title = "Root 进程保活",
                    summary = kaSummary,
                    statusText = kaStatusText,
                    icon = WearBridgeIcons.ProcessGuard,
                    iconTint = kaAccent,
                    iconContainer = kaContainer,
                    badgeFg = kaBadgeFg,
                    badgeBg = kaContainer,
                    borderAlert = ka.frozenCount > 0,
                    onClick = { onOpenModule(SystemModule.KEEP_ALIVE) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Watch connection & system integration (Watch Telemetry entry + inlined Root Wi-Fi Sync)
        item(key = "group_watch_integration") {
            Column {
                Spacer(Modifier.height(4.dp))
                SectionHeader(title = "手表连接与系统集成")
                Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
                SurfaceCard {
                    BridgeActionRow(
                        title = "手表电量与状态遥测",
                        summary = telemetrySummary,
                        leadingIcon = WearBridgeIcons.BatteryBolt,
                        leadingIconTint = telemetryIconTint,
                        leadingIconContainer = telemetryBadgeBg,
                        endActions = {
                            StatusPill(
                                text = telemetryBadgeText,
                                contentColor = telemetryBadgeFg,
                                containerColor = telemetryBadgeBg,
                            )
                        },
                        onClick = { onOpenModule(SystemModule.WATCH_TELEMETRY) },
                    )
                    CardDivider()
                    WifiSyncInlineBlock(
                        state = state,
                        onAction = onAction,
                    )
                }
            }
        }

        // Inlined 4-mode Appearance & Theme swatch card
        item(key = "group_appearance_inline") {
            Column {
                Spacer(Modifier.height(4.dp))
                ThemePickerCard(
                    selected = state.themeMode,
                    onSelect = { mode -> onAction(AppUiAction.SetThemeMode(mode)) },
                )
            }
        }

        // Inlined About & Update card
        item(key = "group_about_update_inline") {
            Column {
                Spacer(Modifier.height(4.dp))
                AboutUpdateCard(
                    state = state,
                    onAction = onAction,
                    onOpenReleaseNotes = onOpenReleaseNotes,
                    onOpenScopeSheet = onOpenScopeSheet,
                )
            }
        }
    }
}

@Composable
private fun QuickConsoleCard(
    title: String,
    summary: String,
    statusText: String,
    icon: ImageVector,
    iconTint: Color,
    iconContainer: Color,
    badgeFg: Color,
    badgeBg: Color,
    borderAlert: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.TileRadius,
        borderColor = if (borderAlert) {
            iconTint.copy(alpha = if (colors.isDark) 0.36f else 0.28f)
        } else {
            Color.Transparent
        },
        contentPadding = PaddingValues(14.dp),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconBadge(
                icon = icon,
                contentColor = iconTint,
                containerColor = iconContainer,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.weight(1f))
            StatusPill(
                text = statusText,
                contentColor = badgeFg,
                containerColor = badgeBg,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            style = type.tileTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = summary,
            style = type.caption,
            color = colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SystemModuleDetailPage(
    module: SystemModule,
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onInspectCompatPackage: (String) -> Unit,
    onOpenScopeSheet: () -> Unit,
) {
    val isRefreshing = when (module) {
        SystemModule.ENVIRONMENT -> state.environment.isChecking
        SystemModule.KEEP_ALIVE -> state.keepAlive.isLoading
        else -> false
    }
    val onRefresh: (() -> Unit)? = when (module) {
        SystemModule.ENVIRONMENT -> {
            { onAction(AppUiAction.RefreshEnvironment) }
        }

        SystemModule.KEEP_ALIVE -> if (state.isRootGranted) {
            { onAction(AppUiAction.RefreshKeepAliveStatus) }
        } else {
            null
        }

        else -> null
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
    ) {
        item(key = "system_module_${module.name}") {
            when (module) {
                SystemModule.ENVIRONMENT -> EnvironmentToolsSection(
                    state = state,
                    onAction = onAction,
                    onOpenSetup = onOpenSetup,
                    onInspectCompatPackage = onInspectCompatPackage,
                )

                SystemModule.KEEP_ALIVE -> KeepAliveCard(
                    state = state,
                    onAction = onAction,
                )

                SystemModule.WATCH_TELEMETRY -> WatchTelemetryCard(
                    state = state,
                    onAction = onAction,
                )

                SystemModule.WIFI_SYNC -> WifiSyncCard(
                    state = state,
                    onAction = onAction,
                )

                SystemModule.APPEARANCE -> ThemePickerCard(
                    selected = state.themeMode,
                    onSelect = { mode -> onAction(AppUiAction.SetThemeMode(mode)) },
                )

                SystemModule.ABOUT_UPDATE -> AboutUpdateCard(
                    state = state,
                    onAction = onAction,
                    onOpenReleaseNotes = onOpenReleaseNotes,
                    onOpenScopeSheet = onOpenScopeSheet,
                )
            }
        }
    }
}
