package com.alfred.wearbridge.presentation

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.diagnostics.PhoneLogSnapshot
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.telemetry.DailySyncStat
import com.alfred.wearbridge.data.telemetry.SyncStatsAggregator
import com.alfred.wearbridge.data.telemetry.SyncStatus
import com.alfred.wearbridge.tile.WatchStatusTileService
import com.alfred.wearbridge.ui.remote.WatchRemoteControlActivity
import com.alfred.wearbridge.widget.WatchTelemetryWidgetProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Unidirectional ViewModel coordinator for WearBridge.
 *
 * Delegates domain workflows to [SystemOpsController], [WatchPluginController],
 * [UpdateFlowController], and [CompatController], exposing a single [uiState] stream,
 * a single [effects] stream for Snackbars/Intents/Clipboard/ShareFile, and [onAction].
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val container = WearBridgeApp.from(app)
    private val configRepository = container.configRepository
    private val eventLogStore = container.eventLogStore
    private val syncStatusStore = container.syncStatusStore
    private val watchTelemetryStore = container.watchTelemetryStore
    private val watchExternalPublishers = container.watchExternalPublishers
    private val systemGateway = container.systemGateway

    private val _effects = MutableSharedFlow<AppUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<AppUiEffect> = _effects.asSharedFlow()

    private fun emitEffect(effect: AppUiEffect) {
        _effects.tryEmit(effect)
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    private fun emitIntent(fallbackMessage: String, launcher: (Context) -> Boolean) {
        emitEffect(AppUiEffect.LaunchIntent(action = launcher, fallbackMessage = fallbackMessage))
    }

    private val watchPluginController = WatchPluginController(
        container = container,
        scope = viewModelScope,
        emitEffect = ::emitEffect,
    )

    private val updateFlowController = UpdateFlowController(
        container = container,
        scope = viewModelScope,
        emitEffect = ::emitEffect,
        onWatchApkPushed = watchPluginController::scheduleWatchApkTimeout,
    )

    private val systemOpsController = SystemOpsController(
        appContext = app,
        container = container,
        scope = viewModelScope,
        emitEffect = ::emitEffect,
        onResumeEnvironmentRefresh = updateFlowController::syncInstallPermissionOnResume,
    )

    private val compatController = CompatController(
        appContext = app,
        container = container,
        scope = viewModelScope,
        environmentState = systemOpsController.environment,
        watchPluginUpdateState = updateFlowController.watchPluginUpdateState,
        emitEffect = ::emitEffect,
        runRootAction = systemOpsController::runRootAction,
    )

    private val logExportController = LogExportController(
        appContext = app,
        container = container,
        scope = viewModelScope,
        emitEffect = ::emitEffect,
        snapshotProvider = {
            PhoneLogSnapshot(
                checkReport = systemOpsController.environment.value.report,
                capabilities = container.deviceCapabilities.value,
                config = configRepository.currentSyncConfig(),
                syncStatus = syncStatusStore.status.value,
                watchTelemetry = watchTelemetryStore.current(),
                keepAlive = systemOpsController.initialKeepAlive,
                healthBridge = systemOpsController.healthBridge.value,
                wifiSync = container.wifiSyncRepository.currentStatus(),
                watchApkStatus = container.watchApkRepository.currentStatus(),
                watchPlugin = watchPluginController.watchPluginState.value,
                events = eventLogStore.events.value,
                adaptationState = compatController.adaptationState.value,
            )
        },
    )

    private data class PersistedSnapshot(
        val onboarded: Boolean,
        val themeMode: ThemeMode,
        val config: SyncConfig,
        val syncStatus: SyncStatus,
        val weeklyTrend: List<DailySyncStat>,
    )

    private data class EphemeralSnapshot(
        val environment: EnvironmentState,
        val healthBridge: HealthBridgeState,
        val healthCategories: List<HealthCategoryItem>,
        val update: UpdateState,
        val busyTask: String?,
        val failureDialog: TaskFailure?,
        val readyLogExport: LogExportReadyState?,
    )

    private data class CompanionSnapshot(
        val watchTelemetry: WatchTelemetryState,
        val wifiSync: WifiSyncUiState,
        val watchApkInstall: WatchApkInstallUiState,
        val hookCompat: HookCompatUiState,
        val watchPlugin: WatchPluginUiState,
        val watchPluginUpdate: WatchPluginUpdateState,
        val deviceCapabilities: DeviceCapabilities,
        val adaptationState: AppAdaptationUiState?,
        val selectedAdaptationAppId: String?,
    )

    private val weeklyTrendFlow = syncStatusStore.dailyBuckets
        .map(SyncStatsAggregator::buildWeeklyTrend)

    private val healthCategoriesFlow = systemOpsController.healthBridge
        .map { it.queueCounts }
        .distinctUntilChanged()
        .map(::buildHealthCategories)

    private val healthFlow = combine(
        systemOpsController.healthBridge,
        healthCategoriesFlow,
    ) { healthBridge, healthCategories ->
        healthBridge to healthCategories
    }

    private val persistedFlow = combine(
        configRepository.onboarded,
        configRepository.themeMode,
        configRepository.syncConfig,
        syncStatusStore.status,
        weeklyTrendFlow,
    ) { onboarded, themeMode, config, status, weeklyTrend ->
        PersistedSnapshot(onboarded, themeMode, config, status, weeklyTrend)
    }

    private val overlayFlow = combine(
        systemOpsController.busyTask,
        logExportController.busyTask,
        systemOpsController.failureDialog,
        logExportController.readyLogExport,
    ) { opsBusy, exportBusy, failureDialog, readyExport ->
        Triple(opsBusy ?: exportBusy, failureDialog, readyExport)
    }

    private val ephemeralFlow = combine(
        systemOpsController.environment,
        healthFlow,
        updateFlowController.updateState,
        overlayFlow,
    ) { environment, (healthBridge, healthCategories), update, (busyTask, failureDialog, readyLogExport) ->
        EphemeralSnapshot(
            environment = environment,
            healthBridge = healthBridge,
            healthCategories = healthCategories,
            update = update,
            busyTask = busyTask,
            failureDialog = failureDialog,
            readyLogExport = readyLogExport,
        )
    }

    private val platformAdaptationFlow = combine(
        container.deviceCapabilities,
        compatController.adaptationState,
        compatController.selectedAdaptationAppId,
    ) { capabilities, adaptationState, selectedAppId ->
        Triple(capabilities, adaptationState, selectedAppId)
    }

    private val watchPluginCombinedFlow = combine(
        watchPluginController.watchPluginState,
        updateFlowController.watchPluginUpdateState,
        platformAdaptationFlow,
    ) { plugin, pluginUpdate, platformTriple ->
        Triple(plugin, pluginUpdate, platformTriple)
    }

    private val companionFlow = combine(
        watchTelemetryStore.state,
        systemOpsController.wifiSyncFlow,
        watchPluginController.watchApkInstallFlow,
        compatController.hookCompatState,
        watchPluginCombinedFlow,
    ) { watchTelemetry, wifiSync, watchApkInstall, hookCompat, (watchPlugin, watchPluginUpdate, platformTriple) ->
        val (deviceCapabilities, adaptationState, selectedAppId) = platformTriple
        CompanionSnapshot(
            watchTelemetry = watchTelemetry,
            wifiSync = wifiSync,
            watchApkInstall = watchApkInstall,
            hookCompat = hookCompat,
            watchPlugin = watchPlugin,
            watchPluginUpdate = watchPluginUpdate,
            deviceCapabilities = deviceCapabilities,
            adaptationState = adaptationState,
            selectedAdaptationAppId = selectedAppId,
        )
    }

    val uiState: StateFlow<AppUiState> = combine(
        persistedFlow,
        ephemeralFlow,
        eventLogStore.events,
        systemOpsController.keepAliveFlow,
        companionFlow,
    ) { persisted, ephemeral, events, keepAlive, companion ->
        AppUiState(
            onboarded = persisted.onboarded,
            themeMode = persisted.themeMode,
            environment = ephemeral.environment,
            config = persisted.config,
            syncStatus = persisted.syncStatus,
            weeklyTrend = persisted.weeklyTrend,
            events = events,
            healthBridge = ephemeral.healthBridge,
            healthCategories = ephemeral.healthCategories,
            keepAlive = keepAlive,
            watchTelemetry = companion.watchTelemetry,
            watchPlugin = companion.watchPlugin,
            watchPluginUpdate = companion.watchPluginUpdate,
            wifiSync = companion.wifiSync,
            watchApkInstall = companion.watchApkInstall,
            hookCompat = companion.hookCompat,
            deviceCapabilities = companion.deviceCapabilities,
            adaptationState = companion.adaptationState,
            selectedAdaptationAppId = companion.selectedAdaptationAppId,
            update = ephemeral.update,
            busyTask = ephemeral.busyTask,
            failureDialog = ephemeral.failureDialog,
            readyLogExport = ephemeral.readyLogExport,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = run {
            val initialHealth = systemOpsController.healthBridge.value
            AppUiState(
                onboarded = configRepository.onboarded.value,
                themeMode = configRepository.themeMode.value,
                config = configRepository.syncConfig.value,
                syncStatus = syncStatusStore.status.value,
                weeklyTrend = SyncStatsAggregator.buildWeeklyTrend(syncStatusStore.dailyBuckets.value),
                events = eventLogStore.events.value,
                healthBridge = initialHealth,
                healthCategories = buildHealthCategories(initialHealth.queueCounts),
                keepAlive = systemOpsController.initialKeepAlive,
                watchTelemetry = watchTelemetryStore.state.value,
                watchPlugin = watchPluginController.watchPluginState.value,
                watchPluginUpdate = updateFlowController.watchPluginUpdateState.value,
                wifiSync = systemOpsController.initialWifiSync,
                watchApkInstall = watchPluginController.initialWatchApkInstallState(),
                hookCompat = compatController.hookCompatState.value,
                deviceCapabilities = container.deviceCapabilities.value,
                adaptationState = compatController.adaptationState.value,
                selectedAdaptationAppId = compatController.selectedAdaptationAppId.value,
                update = updateFlowController.updateState.value,
            )
        },
    )

    init {
        systemOpsController.onEnvironmentRefreshed = compatController::refreshAdaptationState
        val cachedTelemetry = watchTelemetryStore.current()
        if (cachedTelemetry.hasBatteryLevel || cachedTelemetry.updatedAtMs > 0L) {
            watchExternalPublishers.publish(
                state = cachedTelemetry,
                config = configRepository.currentSyncConfig(),
            )
        }
    }

    override fun onCleared() {
        updateFlowController.cancelAllDownloads()
        super.onCleared()
    }

    fun onAction(action: AppUiAction) {
        when (action) {
            AppUiAction.RefreshEnvironment -> systemOpsController.refreshEnvironment()
            AppUiAction.CompleteOnboarding -> configRepository.setOnboarded(true)
            is AppUiAction.SetThemeMode -> configRepository.setThemeMode(action.mode)
            is AppUiAction.UpdateConfig -> systemOpsController.updateSyncConfig(action.transform)
            is AppUiAction.FixCheckItem -> systemOpsController.fixCheckItem(action.item)

            AppUiAction.FixAllWithRoot -> systemOpsController.runRootAction(
                title = "一键授权",
                successMessage = "已授予勿扰权限并加入电池白名单",
            ) { systemGateway.fixAllWithRoot() }

            AppUiAction.GrantDndAccess -> systemOpsController.runRootAction(
                title = "授予勿扰权限",
                successMessage = "已授予本应用与手表插件勿扰权限",
            ) { systemGateway.grantDndAccess() }

            AppUiAction.ApplyBatteryWhitelist -> systemOpsController.runRootAction(
                title = "加入电池白名单",
                successMessage = "已加入电池白名单并允许后台运行",
            ) { systemGateway.applyBatteryWhitelist() }

            AppUiAction.RestartPlugin -> systemOpsController.runRootAction(
                title = "重启手表插件",
                successMessage = "插件已停止，正在打开 Galaxy Wearable 重新拉起",
                onSuccess = {
                    emitIntent("未安装 Galaxy Wearable") { ctx -> systemGateway.openWearable(ctx) }
                },
            ) { systemGateway.stopPlugin() }

            AppUiAction.OpenWatchFirmwareUpdate -> systemOpsController.runRootAction(
                title = "打开固件更新",
                successMessage = "已打开手表固件更新页",
            ) { systemGateway.openWatchSoftwareUpdate() }

            AppUiAction.OpenLsposedManager -> systemOpsController.runRootAction(
                title = "打开 LSPosed 管理器",
                successMessage = "已打开 LSPosed 管理器",
            ) { systemGateway.openLsposedManager() }

            AppUiAction.RepairSpayDatabase -> systemOpsController.runRootAction(
                title = "初始化三星智能卡数据库",
                successMessage = "已初始化，重新打开三星智能卡即可",
            ) { systemGateway.initGearDatabase() }

            AppUiAction.OpenDndSettings -> emitIntent("无法打开系统勿扰权限设置") { ctx ->
                systemGateway.openDndAccessSettings(ctx)
            }

            AppUiAction.RequestBatteryWhitelistApp -> emitIntent("无法打开电池优化设置") { ctx ->
                systemGateway.requestIgnoreBatteryOptimizations(ctx)
            }

            is AppUiAction.OpenBatteryConfig -> systemOpsController.launchSettingsPreferRoot(
                hasRootRoute = systemGateway.hasRootBatteryConfigRoute(action.packageName, action.label),
                fallbackMessage = "无法打开应用省电设置",
                rootLauncher = { systemGateway.openBatteryConfigViaRoot(action.packageName, action.label) },
            ) { ctx ->
                systemGateway.openBatteryConfig(ctx, action.packageName, action.label)
            }

            AppUiAction.OpenAutostart -> systemOpsController.launchSettingsPreferRoot(
                hasRootRoute = systemGateway.hasRootAutostartRoute(),
                fallbackMessage = "无法打开后台与自启动设置",
                rootLauncher = { systemGateway.openAutostartViaRoot() },
            ) { ctx ->
                systemGateway.openAutostart(ctx)
            }

            AppUiAction.OpenAssociateStart -> systemOpsController.launchSettingsPreferRoot(
                hasRootRoute = systemGateway.hasRootAssociateStartRoute(),
                fallbackMessage = "无法打开关联启动设置",
                rootLauncher = { systemGateway.openAssociateStartViaRoot() },
            ) { ctx ->
                systemGateway.openAssociateStart(ctx)
            }

            AppUiAction.OpenWearable -> emitIntent("未安装 Galaxy Wearable") { ctx ->
                systemGateway.openWearable(ctx)
            }

            is AppUiAction.OpenStore -> emitIntent("无法打开应用商店") { ctx ->
                systemGateway.openStore(ctx, action.packageName)
            }

            is AppUiAction.OpenAppInfo -> emitIntent("无法打开应用详情") { ctx ->
                systemGateway.openAppDetails(ctx, action.packageName)
            }

            is AppUiAction.OpenUrl -> emitIntent("没有可用的浏览器") { ctx ->
                systemGateway.openUrl(ctx, action.url)
            }

            // Watch telemetry, modes & auto-mute toggles
            is AppUiAction.ToggleWatchBatteryTelemetry -> systemOpsController.toggleWatchBatteryTelemetry(action.enabled)
            is AppUiAction.ToggleWatchFullChargeAlert -> systemOpsController.toggleWatchFullChargeAlert(action.enabled)
            is AppUiAction.SetWatchFullChargeThreshold -> systemOpsController.setWatchFullChargeThreshold(action.threshold)
            is AppUiAction.ToggleWatchDisconnectAlert -> systemOpsController.toggleWatchDisconnectAlert(action.enabled)
            is AppUiAction.ToggleWatchBluetoothBatteryBroadcast ->
                systemOpsController.toggleWatchBluetoothBatteryBroadcast(action.enabled)
            is AppUiAction.ToggleWatchDeviceCenterBridge ->
                systemOpsController.toggleWatchDeviceCenterBridge(action.enabled)
            AppUiAction.PinWatchWidget -> emitIntent(
                "当前桌面不支持应用内一键固定，请在桌面长按添加「WearBridge 手表电量」小部件",
            ) { ctx ->
                WatchTelemetryWidgetProvider.requestPin(ctx)
            }
            AppUiAction.RequestAddQuickTile -> emitIntent(
                "请在下拉状态栏编辑页手动添加「Galaxy Watch」快捷磁贴",
            ) { ctx ->
                WatchStatusTileService.requestAddTile(ctx)
            }
            is AppUiAction.ToggleTheaterModeSync ->
                systemOpsController.updateSyncConfig { it.copy(theaterModeSync = action.enabled) }
            is AppUiAction.ToggleWearingAutoMute -> systemOpsController.toggleWearingAutoMute(action.enabled)

            // Root Wi-Fi password sync
            is AppUiAction.ToggleWifiConfigSync ->
                systemOpsController.updateSyncConfig { it.copy(wifiConfigSyncEnabled = action.enabled) }
            AppUiAction.TriggerWifiSync -> systemOpsController.runWifiSyncNow()

            // Clock, calendar & companion ecosystem tools
            is AppUiAction.ToggleTimerSync ->
                systemOpsController.updateSyncConfig { it.copy(timerSyncEnabled = action.enabled) }
            is AppUiAction.ToggleWorldClockSync ->
                systemOpsController.updateSyncConfig { it.copy(worldClockSyncEnabled = action.enabled) }
            is AppUiAction.ToggleCalendarEnhance ->
                systemOpsController.updateSyncConfig { it.copy(calendarEnhanceEnabled = action.enabled) }
            is AppUiAction.ToggleVoiceRecorderEnhance ->
                systemOpsController.updateSyncConfig { it.copy(voiceRecorderEnhanceEnabled = action.enabled) }
            is AppUiAction.ToggleVoiceRecorderMiImport -> systemOpsController.toggleVoiceRecorderMiImport(action.enabled)
            is AppUiAction.SetVoiceRecorderExportDir -> systemOpsController.setVoiceRecorderExportDir(action.dir)
            is AppUiAction.ToggleCameraController -> systemOpsController.toggleCameraController(action.enabled)

            // Watch APK install push
            is AppUiAction.SelectWatchApk -> watchPluginController.selectWatchApk(action.uri)
            AppUiAction.ClearSelectedWatchApk -> watchPluginController.clearSelectedWatchApk()
            is AppUiAction.SetWatchApkTransferMode -> watchPluginController.setWatchApkTransferMode(action.mode)
            AppUiAction.PushSelectedWatchApk -> watchPluginController.pushSelectedWatchApk()

            // Extended unlock suite toggles
            is AppUiAction.ToggleUnlockShmAgeGate ->
                systemOpsController.updateSyncConfig { it.copy(unlockShmAgeGate = action.enabled) }
            is AppUiAction.ToggleUnlockSHealthAdvanced ->
                systemOpsController.updateSyncConfig { it.copy(unlockSHealthAdvanced = action.enabled) }

            // Root process keep-alive
            AppUiAction.RefreshKeepAliveStatus -> systemOpsController.refreshKeepAliveStatus()
            is AppUiAction.UpdateKeepAliveConfig -> systemOpsController.updateKeepAliveConfig(action.transform)
            AppUiAction.ApplyKeepAliveNow -> systemOpsController.runKeepAliveApply(trigger = "manual")
            AppUiAction.RestoreKeepAliveDefaults -> systemOpsController.runKeepAliveRestoreDefaults()

            // Health bridge
            AppUiAction.RefreshHealthSummary -> systemOpsController.refreshHealthSummary()
            AppUiAction.RunHealthSyncNow -> systemOpsController.runHealthSyncNow()
            AppUiAction.RequestHealthDump -> systemOpsController.runHealthDump()
            AppUiAction.PushToMiHealth -> systemOpsController.runHealthPush()
            is AppUiAction.ToggleHealthConnectSync -> systemOpsController.toggleHealthConnectSync(action.enabled)
            AppUiAction.RequestHealthConnectPermissions -> systemOpsController.requestHealthConnectPermissions()
            is AppUiAction.OnHealthConnectPermissionsResult ->
                systemOpsController.onHealthConnectPermissionsResult(action.granted)
            AppUiAction.PushToHealthConnect -> systemOpsController.runHealthConnectPush()

            // Hook compatibility & adaptation
            AppUiAction.RefreshAllCompatAndEnvironment -> {
                systemOpsController.refreshEnvironment()
                compatController.runCompatScanAll(force = true)
            }
            is AppUiAction.InspectSupportedApp -> compatController.inspectSupportedApp(action.appId)
            AppUiAction.DismissSupportedAppDetail -> compatController.dismissSupportedAppDetail()
            is AppUiAction.ScanAllCompat -> compatController.runCompatScanAll(force = action.force)
            is AppUiAction.ScanPackageCompat -> compatController.runCompatScanPackage(action.packageName, force = action.force)
            is AppUiAction.ResetUnitCircuitBreaker ->
                compatController.resetUnitCircuitBreaker(action.packageName, action.unitId)
            is AppUiAction.SetUnitOverride ->
                compatController.setUnitOverride(action.packageName, action.unitId, action.override)
            is AppUiAction.RequestLspScope -> compatController.requestLspScope(action.packageName)
            is AppUiAction.RestartTargetPackage -> compatController.restartTargetPackage(action.packageName)
            is AppUiAction.ExportCompatDiagnostics -> compatController.exportCompatDiagnostics(action.packageName)
            is AppUiAction.CopyCompatDiagnosticsSummary ->
                compatController.copyCompatDiagnosticsSummary(action.packageName)

            // Unified Phone + Watch log ZIP collection and export
            AppUiAction.ExportAllLogsZip -> logExportController.exportAllLogsZip()
            AppUiAction.ShareReadyLogExport -> logExportController.shareReadyLogExport()
            is AppUiAction.SaveReadyLogExportToUri -> logExportController.saveReadyLogExportToUri(action.uri)
            AppUiAction.DismissReadyLogExport -> logExportController.dismissReadyLogExport()

            // Debug, telemetry, clipboard & dialogs
            AppUiAction.SyncAlarmsNow -> systemOpsController.syncAlarmsNow()
            is AppUiAction.SimulateWatchSleep -> systemOpsController.simulateWatchSleep(action.sleeping)

            // Watch plugin (Wear OS Data Layer)
            AppUiAction.RefreshWatchPlugin -> watchPluginController.refreshWatchPlugin()
            AppUiAction.OpenWatchRemoteControl -> {
                val err = container.watchRemoteControlManager.checkAvailabilityError()
                if (err != null) {
                    emitMessage(err, isError = true)
                } else {
                    emitIntent("无法打开手机远程控屏页面") { ctx ->
                        runCatching {
                            ctx.startActivity(
                                WatchRemoteControlActivity.createIntent(ctx).apply {
                                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                },
                            )
                            true
                        }.getOrDefault(false)
                    }
                }
            }
            is AppUiAction.RunWatchPluginCommand ->
                watchPluginController.runWatchPluginCommand(action.command, action.args)
            is AppUiAction.SilentInstallWatchApk -> watchPluginController.silentInstallWatchApk(
                uri = action.uri,
                downgrade = action.downgrade,
                grantAll = action.grantAll,
            )
            AppUiAction.ClearWatchPluginResult -> watchPluginController.clearWatchPluginResult()
            is AppUiAction.CheckWatchPluginUpdate -> updateFlowController.checkWatchPluginUpdate(manual = action.manual)
            is AppUiAction.InstallWatchPluginUpdate -> updateFlowController.installWatchPluginUpdate(
                forceRedownload = action.forceRedownload,
            )
            AppUiAction.CancelWatchPluginDownload -> updateFlowController.cancelWatchPluginDownload()

            AppUiAction.ClearEventLogs -> {
                eventLogStore.clear()
                emitMessage("已清空应用日志")
            }

            AppUiAction.ClearSyncStats -> {
                syncStatusStore.clearRecords()
                emitMessage("已重置同步统计")
            }

            is AppUiAction.CopyText -> {
                emitEffect(AppUiEffect.CopyToClipboard(action.label, action.text))
            }

            is AppUiAction.CheckUpdate -> updateFlowController.checkUpdate(manual = action.manual)
            is AppUiAction.SetUpdateChannel -> updateFlowController.setUpdateChannel(action.channel)
            is AppUiAction.DownloadUpdate -> updateFlowController.downloadUpdate(forceRedownload = action.forceRedownload)
            AppUiAction.CancelUpdateDownload -> updateFlowController.cancelUpdateDownload()
            AppUiAction.InstallDownloadedUpdate -> updateFlowController.installDownloadedUpdate()
            AppUiAction.DismissUpdateBanner -> updateFlowController.dismissUpdateBanner()
            AppUiAction.DismissFailureDialog -> systemOpsController.dismissFailureDialog()
        }
    }
}
