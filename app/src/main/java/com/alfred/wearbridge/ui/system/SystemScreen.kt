package com.alfred.wearbridge.ui.system

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ModuleNavigationRow
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.ScopeInfoSheet
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Background
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Refresh
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Update

/** Secondary module pages under the System & Settings ("系统") tab. */
enum class SystemModule(val title: String) {
    ENVIRONMENT("运行环境与权限"),
    KEEP_ALIVE("进程保活与防冻结"),
    WATCH_TELEMETRY("手表电量与状态遥测"),
    WIFI_SYNC("Wi-Fi 密码同步"),
    APPEARANCE("外观与主题"),
    ABOUT_UPDATE("关于与更新"),
}

/**
 * System & Guardian ("系统") two-level screen:
 * - Level 1 (`activeModule == null`): grouped module directory
 * - Level 2 (`activeModule != null`): focused module detail page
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

    // Lazily load Root process keep-alive status when entering the Keep-Alive page
    LaunchedEffect(activeModule, state.isRootGranted) {
        if (activeModule == SystemModule.KEEP_ALIVE &&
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
            SystemModulesHub(
                state = state,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                onAction = onAction,
                onOpenModule = onOpenModule,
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
private fun SystemModulesHub(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenModule: (SystemModule) -> Unit,
) {
    val report = state.environment.report
    val compatDisabled = state.hookCompat.totalAutoDisabledUnits
    val envSummary = when {
        compatDisabled > 0 -> "检测到 $compatDisabled 项 Hook 兼容异常"
        !state.isChecked -> "正在检查系统权限、手表插件与模块状态"
        report.allOk -> "全部 ${report.totalCount} 项检查通过"
        report.requiredOk -> "核心就绪，还有 ${report.totalCount - report.readyCount} 项推荐优化"
        else -> "必需权限或模块未就绪，点按排查"
    }
    val envStatus = when {
        compatDisabled > 0 -> "$compatDisabled 项禁用"
        state.isChecked -> "${report.readyCount}/${report.totalCount}"
        else -> "检查中"
    }

    val ka = state.keepAlive
    val kaActive = state.isRootGranted && ka.config.enabled
    val kaSummary = when {
        !state.isRootGranted -> "需要 Root 权限开启防杀、防冻结与无头拉起"
        ka.frozenCount > 0 -> "检测到 ${ka.frozenCount} 个目标被冻结"
        kaActive && ka.totalCount > 0 -> "核心存活 ${ka.coreRunningCount}/${ka.coreTargets.size} / OOM 加固 ${ka.oomProtectedCount} 项"
        kaActive -> "Doze 白名单 / 活跃分组 / OOM 加固"
        else -> "进程防杀、定时巡检与省电策略"
    }
    val kaStatus = when {
        !state.isRootGranted -> "需 Root"
        ka.frozenCount > 0 -> "存在冻结"
        kaActive && ka.totalCount > 0 -> "守护 ${ka.runningCount}/${ka.totalCount}"
        kaActive -> "守护中"
        else -> "未开启"
    }

    val config = state.config
    val telemetry = state.watchTelemetry
    val telemetrySummary = when {
        telemetry.isDisconnected -> "手表蓝牙已断开"
        telemetry.hasBatteryLevel && telemetry.isCharging -> "充电中 ${telemetry.batteryLevel}% / 蓝牙公告与焦点通知"
        telemetry.hasBatteryLevel -> "当前电量 ${telemetry.batteryLevel}% / 蓝牙公告与融合设备中心"
        else -> "实时电量、蓝牙公告、融合设备中心与断连防丢"
    }
    val telemetryStatus = when {
        telemetry.isDisconnected -> "已断开"
        telemetry.hasBatteryLevel -> "${telemetry.batteryLevel}%"
        config.watchBatteryTelemetry -> "已启用"
        else -> "已关闭"
    }
    val telemetryLowBattery = telemetry.hasBatteryLevel && telemetry.batteryLevel <= 15 && !telemetry.isCharging

    val wifi = state.wifiSync
    val wifiSummary = when {
        !state.isRootGranted -> "需要 Root 读取本机已保存的个人 Wi-Fi 配置"
        wifi.lastSuccess == true && wifi.lastSyncedCount > 0 -> "已同步 ${wifi.lastSyncedCount} 组 Wi-Fi 到手表"
        wifi.lastSuccess == false -> "最近同步失败，点按重试"
        else -> "读取本机个人 Wi-Fi 配置并推送到手表"
    }
    val wifiStatus = when {
        wifi.isSyncing -> "同步中"
        wifi.lastSuccess == false -> "同步失败"
        config.wifiConfigSyncEnabled -> "已开启"
        else -> "已关闭"
    }

    val availableUpdate = state.update.available
    val aboutSummary = if (availableUpdate != null) {
        "发现新版本 ${availableUpdate.tag}，支持应用内直接下载"
    } else {
        "v${BuildConfig.VERSION_NAME} / 更新通道与 LSPosed 作用域"
    }
    val aboutStatus = if (availableUpdate != null) {
        "有更新"
    } else {
        "v${BuildConfig.VERSION_NAME}"
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = state.environment.isChecking,
        onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
    ) {
        item(key = "group_env_guardian") {
            Column {
                SectionHeader(title = "环境与守护")
                Spacer(Modifier.height(4.dp))
                SurfaceCard {
                    ModuleNavigationRow(
                        title = SystemModule.ENVIRONMENT.title,
                        summary = envSummary,
                        icon = if (report.allOk && compatDisabled == 0) MiuixIcons.Ok else MiuixIcons.Settings,
                        statusText = envStatus,
                        active = state.isChecked && report.requiredOk && compatDisabled == 0,
                        warning = state.isChecked && !report.requiredOk && compatDisabled == 0,
                        danger = compatDisabled > 0,
                        onClick = { onOpenModule(SystemModule.ENVIRONMENT) },
                    )
                    CardDivider()
                    ModuleNavigationRow(
                        title = SystemModule.KEEP_ALIVE.title,
                        summary = kaSummary,
                        icon = MiuixIcons.Background,
                        statusText = kaStatus,
                        active = kaActive && ka.frozenCount == 0,
                        warning = !state.isRootGranted || ka.frozenCount > 0,
                        onClick = { onOpenModule(SystemModule.KEEP_ALIVE) },
                    )
                }
            }
        }

        item(key = "group_watch_system") {
            Column {
                SectionHeader(title = "手表状态与连接")
                Spacer(Modifier.height(4.dp))
                SurfaceCard {
                    ModuleNavigationRow(
                        title = SystemModule.WATCH_TELEMETRY.title,
                        summary = telemetrySummary,
                        icon = MiuixIcons.Link,
                        statusText = telemetryStatus,
                        active = config.watchBatteryTelemetry && !telemetry.isDisconnected && !telemetryLowBattery,
                        warning = telemetry.isDisconnected,
                        danger = telemetryLowBattery,
                        onClick = { onOpenModule(SystemModule.WATCH_TELEMETRY) },
                    )
                    CardDivider()
                    ModuleNavigationRow(
                        title = SystemModule.WIFI_SYNC.title,
                        summary = wifiSummary,
                        icon = MiuixIcons.Refresh,
                        statusText = wifiStatus,
                        active = (config.wifiConfigSyncEnabled || wifi.isSyncing) && wifi.lastSuccess != false,
                        danger = wifi.lastSuccess == false,
                        onClick = { onOpenModule(SystemModule.WIFI_SYNC) },
                    )
                }
            }
        }

        item(key = "group_app_settings") {
            Column {
                SectionHeader(title = "应用设置")
                Spacer(Modifier.height(4.dp))
                SurfaceCard {
                    ModuleNavigationRow(
                        title = SystemModule.APPEARANCE.title,
                        summary = "浅色、深色、跟随系统与壁纸莫奈取色",
                        icon = MiuixIcons.Layers,
                        statusText = state.themeMode.label,
                        active = true,
                        onClick = { onOpenModule(SystemModule.APPEARANCE) },
                    )
                    CardDivider()
                    ModuleNavigationRow(
                        title = SystemModule.ABOUT_UPDATE.title,
                        summary = aboutSummary,
                        icon = if (availableUpdate != null) MiuixIcons.Update else MiuixIcons.Info,
                        statusText = aboutStatus,
                        active = availableUpdate != null && !availableUpdate.isPrerelease,
                        warning = availableUpdate?.isPrerelease == true,
                        onClick = { onOpenModule(SystemModule.ABOUT_UPDATE) },
                    )
                }
            }
        }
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
