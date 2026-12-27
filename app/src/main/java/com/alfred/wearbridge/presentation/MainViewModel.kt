package com.alfred.wearbridge.presentation

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkPushStatus
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.VoiceRecorderPathPolicy
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.apk.WatchApkStageResult
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.CompatDiagnosticEnv
import com.alfred.wearbridge.data.compat.DiagnosticDumpBuilder
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.compat.PackageScanOutcome
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.data.config.RemoteConfigPublisher
import io.github.libxposed.service.XposedService
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.keepalive.KeepAliveConfig
import com.alfred.wearbridge.data.shell.ShellResult
import com.alfred.wearbridge.data.telemetry.DailySyncBucket
import com.alfred.wearbridge.data.telemetry.SyncStatsAggregator
import com.alfred.wearbridge.data.telemetry.SyncStatus
import com.alfred.wearbridge.data.update.ApkVerificationResult
import com.alfred.wearbridge.data.update.UpdateChannel
import com.alfred.wearbridge.data.update.UpdateCheckResult
import com.alfred.wearbridge.data.update.UpdateDownloadResult
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.data.update.VersionComparator
import com.alfred.wearbridge.data.update.WatchPluginApkVerification
import com.alfred.wearbridge.data.update.WatchPluginUpdateCheckResult
import com.alfred.wearbridge.data.update.WatchPluginUpdateRepository
import com.alfred.wearbridge.data.update.WatchPluginVersionSource
import com.alfred.wearbridge.data.wifi.WifiSyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unidirectional ViewModel for WearBridge.
 *
 * Exposes a single [uiState] stream, a single [effects] stream for Snackbars/Intents/Clipboard,
 * and a single [onAction] intent entry point. Contains zero `Toast` calls.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext: Application
        get() = getApplication()

    private val container = WearBridgeApp.from(app)
    private val configRepository = container.configRepository
    private val eventLogStore = container.eventLogStore
    private val syncStatusStore = container.syncStatusStore
    private val watchTelemetryStore = container.watchTelemetryStore
    private val watchTelemetryNotifier = container.watchTelemetryNotifier
    private val watchExternalPublishers = container.watchExternalPublishers
    private val wearingMuteController = container.wearingMuteController
    private val wifiSyncRepository = container.wifiSyncRepository
    private val watchApkRepository = container.watchApkRepository
    private val watchPluginRepository = container.watchPluginRepository
    private val environmentRepository = container.environmentRepository
    private val healthBridgeRepository = container.healthBridgeRepository
    private val healthSyncScheduler = container.healthSyncScheduler
    private val keepAliveRepository = container.keepAliveRepository
    private val keepAliveScheduler = container.keepAliveScheduler
    private val updateRepository = container.updateRepository.apply {
        bindPreferences(app)
    }
    private val updateDownloader = container.updateDownloader
    private val updateInstaller = container.updateInstaller
    private val watchPluginUpdateRepository = container.watchPluginUpdateRepository
    private val watchPluginUpdateDownloader = container.watchPluginUpdateDownloader
    private val systemGateway = container.systemGateway
    private val compatRepository = container.compatRepository
    private val compatScanOrchestrator = container.compatScanOrchestrator

    private val _environment = MutableStateFlow(EnvironmentState())
    private val _healthBridge = MutableStateFlow(healthBridgeRepository.cachedAutoSyncState())
    private val _keepAlive = MutableStateFlow(keepAliveRepository.cachedState())
    private val _wifiSyncing = MutableStateFlow(false)
    private val _stagedWatchApk = MutableStateFlow<StagedWatchApk?>(null)
    private val _stagingWatchApk = MutableStateFlow(false)
    private val _watchPluginUpdate = MutableStateFlow(
        watchPluginUpdateRepository.knownVersion().let { known ->
            WatchPluginUpdateState(
                installedVersion = known.version,
                versionSource = known.source,
            )
        },
    )
    private val _update = MutableStateFlow(
        UpdateState(channel = updateRepository.currentChannel()),
    )
    private val _busyTask = MutableStateFlow<String?>(null)
    private val _failureDialog = MutableStateFlow<TaskFailure?>(null)
    private val _adaptationState = MutableStateFlow<AppAdaptationUiState?>(null)
    private val _selectedAdaptationAppId = MutableStateFlow<String?>(null)
    private var adaptationEvalJob: Job? = null
    private var keepAliveRefreshJob: Job? = null
    private var settingsLaunchJob: Job? = null
    private var watchApkTimeoutJob: Job? = null
    private var watchPluginCheckJob: Job? = null
    private var watchPluginInstallJob: Job? = null
    private var watchPluginDownloadCancelFlag: AtomicBoolean = AtomicBoolean(false)
    private var activeWatchPluginPush: ActiveWatchPluginPush? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var updateDownloadCancelFlag: AtomicBoolean = AtomicBoolean(false)
    private var pendingInstallAfterPermission: Boolean = false

    private data class ActiveWatchPluginPush(
        val tag: String,
        val version: String,
        val startedAtMs: Long,
    )

    private val _effects = MutableSharedFlow<AppUiEffect>(extraBufferCapacity = 16)
    val effects: SharedFlow<AppUiEffect> = _effects.asSharedFlow()

    private data class PersistedSnapshot(
        val onboarded: Boolean,
        val themeMode: ThemeMode,
        val config: SyncConfig,
        val syncStatus: SyncStatus,
        val dailyBuckets: Map<LocalDate, DailySyncBucket>,
    )

    private data class EphemeralSnapshot(
        val environment: EnvironmentState,
        val healthBridge: HealthBridgeState,
        val update: UpdateState,
        val busyTask: String?,
        val failureDialog: TaskFailure?,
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

    private val persistedFlow = combine(
        configRepository.onboarded,
        configRepository.themeMode,
        configRepository.syncConfig,
        syncStatusStore.status,
        syncStatusStore.dailyBuckets,
    ) { onboarded, themeMode, config, status, buckets ->
        PersistedSnapshot(onboarded, themeMode, config, status, buckets)
    }

    private val ephemeralFlow = combine(
        _environment,
        _healthBridge,
        _update,
        _busyTask,
        _failureDialog,
    ) { environment, healthBridge, update, busyTask, failureDialog ->
        EphemeralSnapshot(environment, healthBridge, update, busyTask, failureDialog)
    }

    private val keepAliveFlow = combine(
        _keepAlive,
        keepAliveRepository.config,
    ) { keepAlive, keepAliveConfig ->
        keepAlive.copy(config = keepAliveConfig)
    }

    private val watchApkFlow = combine(
        watchApkRepository.transferMode,
        _stagedWatchApk,
        _stagingWatchApk,
        watchApkRepository.status,
    ) { mode, stagedApk, isStaging, status ->
        status.toUiState(
            transferMode = mode,
            stagedApk = stagedApk,
            isStaging = isStaging,
        )
    }

    private val wifiSyncFlow = combine(
        wifiSyncRepository.status,
        _wifiSyncing,
    ) { wifiStatus, wifiSyncing ->
        wifiStatus.toUiState(isSyncing = wifiSyncing)
    }

    private val platformAdaptationFlow = combine(
        container.deviceCapabilities,
        _adaptationState,
        _selectedAdaptationAppId,
    ) { capabilities, adaptationState, selectedAppId ->
        Triple(capabilities, adaptationState, selectedAppId)
    }

    private val watchPluginCombinedFlow = combine(
        watchPluginRepository.state,
        _watchPluginUpdate,
        platformAdaptationFlow,
    ) { plugin, pluginUpdate, platformTriple ->
        Triple(plugin, pluginUpdate, platformTriple)
    }

    private val companionFlow = combine(
        watchTelemetryStore.state,
        wifiSyncFlow,
        watchApkFlow,
        compatRepository.state,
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
        keepAliveFlow,
        companionFlow,
    ) { persisted, ephemeral, events, keepAlive, companion ->
        AppUiState(
            onboarded = persisted.onboarded,
            themeMode = persisted.themeMode,
            environment = ephemeral.environment,
            config = persisted.config,
            syncStatus = persisted.syncStatus,
            weeklyTrend = SyncStatsAggregator.buildWeeklyTrend(persisted.dailyBuckets),
            events = events,
            healthBridge = ephemeral.healthBridge,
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
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppUiState(
            onboarded = configRepository.onboarded.value,
            themeMode = configRepository.themeMode.value,
            config = configRepository.syncConfig.value,
            syncStatus = syncStatusStore.status.value,
            weeklyTrend = SyncStatsAggregator.buildWeeklyTrend(syncStatusStore.dailyBuckets.value),
            events = eventLogStore.events.value,
            healthBridge = _healthBridge.value,
            keepAlive = _keepAlive.value,
            watchTelemetry = watchTelemetryStore.state.value,
            watchPlugin = watchPluginRepository.state.value,
            watchPluginUpdate = _watchPluginUpdate.value,
            wifiSync = wifiSyncRepository.status.value.toUiState(isSyncing = false),
            watchApkInstall = watchApkRepository.status.value.toUiState(
                transferMode = watchApkRepository.currentTransferMode(),
                stagedApk = null,
                isStaging = false,
            ),
            hookCompat = compatRepository.state.value,
            deviceCapabilities = container.deviceCapabilities.value,
            adaptationState = _adaptationState.value,
            selectedAdaptationAppId = _selectedAdaptationAppId.value,
            update = _update.value,
        ),
    )

    init {
        maybeAutoCheckUpdate()
        observeWatchPluginVersion()
        observeWatchPluginPushStatus()
        observeAdaptationTriggers()
        refreshAdaptationState()
        val cachedTelemetry = watchTelemetryStore.current()
        if (cachedTelemetry.hasBatteryLevel || cachedTelemetry.updatedAtMs > 0L) {
            watchExternalPublishers.publish(
                state = cachedTelemetry,
                config = configRepository.currentSyncConfig(),
            )
        }
    }

    fun onAction(action: AppUiAction) {
        when (action) {
            AppUiAction.RefreshEnvironment -> refreshEnvironment()
            AppUiAction.CompleteOnboarding -> configRepository.setOnboarded(true)
            is AppUiAction.SetThemeMode -> configRepository.setThemeMode(action.mode)
            is AppUiAction.UpdateConfig -> updateSyncConfig(action.transform)
            is AppUiAction.FixCheckItem -> fixCheckItem(action.item)

            AppUiAction.FixAllWithRoot -> runRootAction(
                title = "一键授权",
                successMessage = "已授予勿扰权限并加入电池白名单",
            ) { systemGateway.fixAllWithRoot() }

            AppUiAction.GrantDndAccess -> runRootAction(
                title = "授予勿扰权限",
                successMessage = "已授予本应用与手表插件勿扰权限",
            ) { systemGateway.grantDndAccess() }

            AppUiAction.ApplyBatteryWhitelist -> runRootAction(
                title = "加入电池白名单",
                successMessage = "已加入电池白名单并允许后台运行",
            ) { systemGateway.applyBatteryWhitelist() }

            AppUiAction.RestartPlugin -> runRootAction(
                title = "重启手表插件",
                successMessage = "插件已停止，正在打开 Galaxy Wearable 重新拉起",
                onSuccess = {
                    emitIntent("未安装 Galaxy Wearable") { ctx -> systemGateway.openWearable(ctx) }
                },
            ) { systemGateway.stopPlugin() }

            AppUiAction.OpenWatchFirmwareUpdate -> runRootAction(
                title = "打开固件更新",
                successMessage = "已打开手表固件更新页",
            ) { systemGateway.openWatchSoftwareUpdate() }

            AppUiAction.OpenLsposedManager -> runRootAction(
                title = "打开 LSPosed 管理器",
                successMessage = "已打开 LSPosed 管理器",
            ) { systemGateway.openLsposedManager() }

            AppUiAction.RepairSpayDatabase -> runRootAction(
                title = "初始化三星智能卡数据库",
                successMessage = "已初始化，重新打开三星智能卡即可",
            ) { systemGateway.initGearDatabase() }

            AppUiAction.OpenDndSettings -> emitIntent("无法打开系统勿扰权限设置") { ctx ->
                systemGateway.openDndAccessSettings(ctx)
            }

            AppUiAction.RequestBatteryWhitelistApp -> emitIntent("无法打开电池优化设置") { ctx ->
                systemGateway.requestIgnoreBatteryOptimizations(ctx)
            }

            is AppUiAction.OpenBatteryConfig -> launchSettingsPreferRoot(
                hasRootRoute = systemGateway.hasRootBatteryConfigRoute(action.packageName, action.label),
                fallbackMessage = "无法打开应用省电设置",
                rootLauncher = { systemGateway.openBatteryConfigViaRoot(action.packageName, action.label) },
            ) { ctx ->
                systemGateway.openBatteryConfig(ctx, action.packageName, action.label)
            }

            AppUiAction.OpenAutostart -> launchSettingsPreferRoot(
                hasRootRoute = systemGateway.hasRootAutostartRoute(),
                fallbackMessage = "无法打开后台与自启动设置",
                rootLauncher = { systemGateway.openAutostartViaRoot() },
            ) { ctx ->
                systemGateway.openAutostart(ctx)
            }

            AppUiAction.OpenAssociateStart -> launchSettingsPreferRoot(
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
            is AppUiAction.ToggleWatchBatteryTelemetry -> {
                updateSyncConfig { it.copy(watchBatteryTelemetry = action.enabled) }
                if (!action.enabled) {
                    watchTelemetryNotifier.cancelChargingOngoing()
                    watchTelemetryNotifier.cancelFullChargeAlert()
                }
                watchExternalPublishers.publish(
                    state = watchTelemetryStore.current(),
                    config = configRepository.currentSyncConfig(),
                    forceBluetooth = true,
                    forceDeviceCenter = true,
                )
            }

            is AppUiAction.ToggleWatchFullChargeAlert -> {
                updateSyncConfig { it.copy(watchFullChargeAlert = action.enabled) }
                if (!action.enabled) {
                    watchTelemetryNotifier.cancelFullChargeAlert()
                }
            }

            is AppUiAction.SetWatchFullChargeThreshold -> {
                val clamped = action.threshold.coerceIn(
                    SyncConfig.MIN_WATCH_FULL_CHARGE_THRESHOLD,
                    SyncConfig.MAX_WATCH_FULL_CHARGE_THRESHOLD,
                )
                updateSyncConfig { it.copy(watchFullChargeThreshold = clamped) }
            }

            is AppUiAction.ToggleWatchDisconnectAlert -> {
                updateSyncConfig { it.copy(watchDisconnectAlert = action.enabled) }
                if (!action.enabled) {
                    watchTelemetryNotifier.cancelDisconnectAlert()
                }
            }

            is AppUiAction.ToggleWatchBluetoothBatteryBroadcast -> {
                updateSyncConfig { it.copy(watchBluetoothBatteryBroadcast = action.enabled) }
                watchExternalPublishers.publish(
                    state = watchTelemetryStore.current(),
                    config = configRepository.currentSyncConfig(),
                    forceBluetooth = true,
                )
            }

            is AppUiAction.ToggleWatchDeviceCenterBridge -> {
                updateSyncConfig { it.copy(watchDeviceCenterBridge = action.enabled) }
                watchExternalPublishers.publish(
                    state = watchTelemetryStore.current(),
                    config = configRepository.currentSyncConfig(),
                    forceDeviceCenter = true,
                )
            }

            is AppUiAction.ToggleTheaterModeSync -> {
                updateSyncConfig { it.copy(theaterModeSync = action.enabled) }
            }

            is AppUiAction.ToggleWearingAutoMute -> {
                updateSyncConfig { it.copy(wearingAutoMutePhone = action.enabled) }
                if (!action.enabled) {
                    wearingMuteController.forceRestoreIfMuted()
                }
            }

            // Root Wi-Fi password sync
            is AppUiAction.ToggleWifiConfigSync -> {
                updateSyncConfig { it.copy(wifiConfigSyncEnabled = action.enabled) }
            }

            AppUiAction.TriggerWifiSync -> runWifiSyncNow()

            // Clock, calendar & companion ecosystem tools
            is AppUiAction.ToggleTimerSync -> {
                updateSyncConfig { it.copy(timerSyncEnabled = action.enabled) }
            }

            is AppUiAction.ToggleWorldClockSync -> {
                updateSyncConfig { it.copy(worldClockSyncEnabled = action.enabled) }
            }

            is AppUiAction.ToggleCalendarEnhance -> {
                updateSyncConfig { it.copy(calendarEnhanceEnabled = action.enabled) }
            }

            is AppUiAction.ToggleVoiceRecorderEnhance -> {
                updateSyncConfig { it.copy(voiceRecorderEnhanceEnabled = action.enabled) }
            }

            is AppUiAction.ToggleVoiceRecorderMiImport -> {
                val effective = container.effectiveConfig()
                updateSyncConfig { current ->
                    if (action.enabled &&
                        !effective.hasRomRecorderPreset &&
                        current.voiceRecorderExportDir.isBlank()
                    ) {
                        current.copy(
                            voiceRecorderMiImport = true,
                            voiceRecorderExportDir = effective.defaultVoiceRecorderExportDir,
                        )
                    } else {
                        current.copy(voiceRecorderMiImport = action.enabled)
                    }
                }
            }

            is AppUiAction.SetVoiceRecorderExportDir -> {
                val trimmed = action.dir.trim()
                if (trimmed.isEmpty()) {
                    updateSyncConfig { it.copy(voiceRecorderExportDir = "") }
                    emitMessage("已恢复默认录音归档目录")
                } else {
                    val error = VoiceRecorderPathPolicy.validateCustomTargetDir(trimmed)
                    if (error != null) {
                        emitMessage("目录无效：$error", isError = true)
                    } else {
                        val normalized = VoiceRecorderPathPolicy.normalizeCustomTargetDir(trimmed)
                        updateSyncConfig { it.copy(voiceRecorderExportDir = normalized) }
                        emitMessage("录音归档目录已更新")
                    }
                }
            }

            is AppUiAction.ToggleCameraController -> {
                updateSyncConfig { it.copy(cameraControllerEnabled = action.enabled) }
                notifyWatchCameraOobeSync()
            }

            // Watch APK install push
            is AppUiAction.SelectWatchApk -> selectWatchApk(action.uri)
            AppUiAction.ClearSelectedWatchApk -> clearSelectedWatchApk()
            is AppUiAction.SetWatchApkTransferMode -> watchApkRepository.setTransferMode(action.mode)
            AppUiAction.PushSelectedWatchApk -> pushSelectedWatchApk()

            // Extended unlock suite toggles
            is AppUiAction.ToggleUnlockShmAgeGate -> {
                updateSyncConfig { it.copy(unlockShmAgeGate = action.enabled) }
            }

            is AppUiAction.ToggleUnlockSHealthAdvanced -> {
                updateSyncConfig { it.copy(unlockSHealthAdvanced = action.enabled) }
            }

            AppUiAction.RefreshKeepAliveStatus -> refreshKeepAliveStatus()
            is AppUiAction.UpdateKeepAliveConfig -> updateKeepAliveConfig(action.transform)
            AppUiAction.ApplyKeepAliveNow -> runKeepAliveApply(trigger = "manual")
            AppUiAction.RestoreKeepAliveDefaults -> runKeepAliveRestoreDefaults()

            AppUiAction.RefreshHealthSummary -> refreshHealthSummary()
            AppUiAction.RunHealthSyncNow -> runHealthSyncNow()
            AppUiAction.RequestHealthDump -> runHealthDump()
            AppUiAction.PushToMiHealth -> runHealthPush()

            AppUiAction.RefreshAllCompatAndEnvironment -> refreshAllCompatAndEnvironment()
            is AppUiAction.InspectSupportedApp -> {
                _selectedAdaptationAppId.value = action.appId
            }
            AppUiAction.DismissSupportedAppDetail -> {
                _selectedAdaptationAppId.value = null
            }
            is AppUiAction.ScanAllCompat -> runCompatScanAll(force = action.force)
            is AppUiAction.ScanPackageCompat -> runCompatScanPackage(action.packageName, force = action.force)
            is AppUiAction.ResetUnitCircuitBreaker -> resetUnitCircuitBreaker(action.packageName, action.unitId)
            is AppUiAction.SetUnitOverride -> setUnitOverride(action.packageName, action.unitId, action.override)
            is AppUiAction.RequestLspScope -> requestLspScope(action.packageName)
            is AppUiAction.RestartTargetPackage -> restartTargetPackage(action.packageName)
            is AppUiAction.ExportCompatDiagnostics -> exportCompatDiagnostics(action.packageName)
            is AppUiAction.CopyCompatDiagnosticsSummary -> copyCompatDiagnosticsSummary(action.packageName)

            AppUiAction.SyncAlarmsNow -> {
                if (!configRepository.currentSyncConfig().alarmSync) {
                    emitMessage("请先开启「闹钟同步」开关", isError = true)
                } else {
                    val sent = BridgeEmitter.requestAlarmSyncNow(appContext)
                    emitMessage(
                        if (sent) "已向手表插件发送全量闹钟同步请求" else "发送闹钟同步请求失败",
                        isError = !sent,
                    )
                }
            }

            is AppUiAction.SimulateWatchSleep -> {
                BridgeEmitter.sendSleepState(appContext, action.sleeping)
                emitMessage(
                    if (action.sleeping) "已发送模拟睡眠信号（备用链路）" else "已发送模拟醒来信号（备用链路）",
                )
            }

            AppUiAction.RefreshWatchPlugin -> watchPluginRepository.refreshConnection()
            is AppUiAction.RunWatchPluginCommand -> {
                val error = watchPluginRepository.sendCommand(action.command, action.args)
                if (error != null) emitMessage(error, isError = true)
            }
            is AppUiAction.SilentInstallWatchApk -> {
                val error = watchPluginRepository.silentInstallApk(
                    uri = action.uri,
                    downgrade = action.downgrade,
                    grantAll = action.grantAll,
                )
                if (error != null) emitMessage(error, isError = true)
            }
            AppUiAction.ClearWatchPluginResult -> watchPluginRepository.clearLastResult()
            is AppUiAction.CheckWatchPluginUpdate -> checkWatchPluginUpdate(manual = action.manual)
            is AppUiAction.InstallWatchPluginUpdate -> installWatchPluginUpdate(
                forceRedownload = action.forceRedownload,
            )
            AppUiAction.CancelWatchPluginDownload -> cancelWatchPluginDownload()

            AppUiAction.ClearEventLogs -> {
                eventLogStore.clear()
                emitMessage("已清空应用日志")
            }

            AppUiAction.ClearSyncStats -> {
                syncStatusStore.clearRecords()
                emitMessage("已重置同步统计")
            }

            is AppUiAction.CopyText -> {
                _effects.tryEmit(AppUiEffect.CopyToClipboard(action.label, action.text))
            }

            is AppUiAction.CheckUpdate -> checkUpdate(manual = action.manual)
            is AppUiAction.SetUpdateChannel -> setUpdateChannel(action.channel)
            is AppUiAction.DownloadUpdate -> downloadUpdate(forceRedownload = action.forceRedownload)
            AppUiAction.CancelUpdateDownload -> cancelUpdateDownload()
            AppUiAction.InstallDownloadedUpdate -> installDownloadedUpdate()
            AppUiAction.DismissUpdateBanner -> _update.update { it.copy(dismissedBanner = true) }
            AppUiAction.DismissFailureDialog -> _failureDialog.value = null
        }
    }

    private fun fixCheckItem(item: CheckItem) {
        when (item) {
            CheckItem.ROOT -> refreshEnvironment()
            CheckItem.MODULE -> runRootAction(
                title = "打开 LSPosed",
                successMessage = "请启用模块并勾选作用域，然后重启手机",
            ) { systemGateway.openLsposedManager() }

            CheckItem.PLUGIN -> emitIntent("无法打开应用商店") { ctx ->
                systemGateway.openStore(ctx, PackageNames.WEARABLE)
            }

            CheckItem.DND_PLUGIN -> runRootAction(
                title = "授予插件勿扰权限",
                successMessage = "已授予勿扰权限",
            ) { systemGateway.grantDndAccess() }

            CheckItem.DND_APP -> emitIntent("无法打开系统勿扰权限设置") { ctx ->
                systemGateway.openDndAccessSettings(ctx)
            }

            CheckItem.BATTERY_PLUGIN -> runRootAction(
                title = "加入电池白名单",
                successMessage = "已加入电池白名单",
            ) { systemGateway.applyBatteryWhitelist() }

            CheckItem.BATTERY_APP -> emitIntent("无法打开电池优化设置") { ctx ->
                systemGateway.requestIgnoreBatteryOptimizations(ctx)
            }
        }
    }

    private fun updateSyncConfig(transform: (SyncConfig) -> SyncConfig) {
        configRepository.updateConfig(transform)
        RemoteConfigPublisher.pushNow()
        healthSyncScheduler.syncPeriodicSchedule(container.effectiveConfig())
    }

    private fun notifyWatchCameraOobeSync() {
        for (pkg in PackageNames.PLUGIN_PACKAGES) {
            try {
                appContext.sendBroadcast(
                    Intent(MediaBridgeContract.ACTION_CAMERA_STATE_PUSH).apply {
                        setPackage(pkg)
                        putExtra(MediaBridgeContract.EXTRA_COMMAND, MediaBridgeContract.EVT_ENABLE_WATCH_APP)
                        putExtra(MediaBridgeContract.EXTRA_TIMESTAMP, System.currentTimeMillis())
                    },
                )
            } catch (_: Throwable) {
            }
        }
    }

    private fun runWifiSyncNow() {
        if (_wifiSyncing.value) return
        if (!configRepository.currentSyncConfig().wifiConfigSyncEnabled) {
            emitMessage("请先开启「Wi-Fi 密码同步」开关", isError = true)
            return
        }
        _wifiSyncing.value = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                wifiSyncRepository.syncSavedNetworksToWatch(force = true)
            }
            _wifiSyncing.value = false
            emitMessage(result.message, isError = !result.ok)
        }
    }

    private fun selectWatchApk(uri: Uri) {
        if (_stagingWatchApk.value || watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            return
        }
        _stagingWatchApk.value = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                watchApkRepository.stageApkFromUri(uri)
            }
            _stagingWatchApk.value = false
            when (result) {
                is WatchApkStageResult.Ready -> {
                    _stagedWatchApk.value = result.apk
                    emitMessage("已解析安装包：${result.apk.labelOrPackage}")
                }
                is WatchApkStageResult.Invalid -> {
                    emitMessage(result.reason, isError = true)
                }
            }
        }
    }

    private fun clearSelectedWatchApk() {
        if (_stagingWatchApk.value) return
        _stagedWatchApk.value = null
        watchApkTimeoutJob?.cancel()
        watchApkTimeoutJob = null
        viewModelScope.launch(Dispatchers.IO) {
            watchApkRepository.clearStagedCache()
        }
        if (watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            watchApkRepository.recordPluginResult(
                stage = WatchApkPushStage.IDLE,
                success = null,
                transport = WatchApkTransport.UNKNOWN,
                appName = null,
                packageName = null,
                fileName = null,
                detail = "已取消等待，可重新选择并推送",
            )
        }
    }

    private fun pushSelectedWatchApk() {
        val staged = _stagedWatchApk.value
        if (staged == null) {
            emitMessage("请先选择一个本地 .apk 安装包", isError = true)
            return
        }
        if (_stagingWatchApk.value || watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            return
        }
        val mode = watchApkRepository.currentTransferMode()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                watchApkRepository.pushStagedApk(staged = staged, mode = mode)
            }
            emitMessage(result.message, isError = !result.ok)
            if (result.ok) {
                scheduleWatchApkTimeout(staged)
            }
        }
    }

    private fun scheduleWatchApkTimeout(staged: StagedWatchApk) {
        watchApkTimeoutJob?.cancel()
        val pushId = watchApkRepository.currentPushId()
        val dispatchedAt = watchApkRepository.currentStatus().lastAtMs
        watchApkTimeoutJob = viewModelScope.launch {
            delay(WATCH_APK_ACK_TIMEOUT_MS)
            val afterAck = watchApkRepository.currentStatus()
            val samePushAfterAck = pushId == null || watchApkRepository.currentPushId() == pushId
            if (afterAck.stage == WatchApkPushStage.SENDING &&
                samePushAfterAck &&
                afterAck.lastAtMs >= dispatchedAt &&
                !watchApkRepository.hasActivePluginClaim(pushId)
            ) {
                val msg = watchApkRepository.buildAckTimeoutMessage(pushId)
                watchApkRepository.recordPluginResult(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = afterAck.lastTransport,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    detail = msg,
                    pushId = pushId,
                )
                emitMessage(msg, isError = true)
                return@launch
            }

            delay(WATCH_APK_TIMEOUT_MS - WATCH_APK_ACK_TIMEOUT_MS)
            val current = watchApkRepository.currentStatus()
            val samePush = pushId == null || watchApkRepository.currentPushId() == pushId
            if (current.stage == WatchApkPushStage.SENDING && samePush && current.lastAtMs >= dispatchedAt) {
                val msg = "等待手表插件传输回传超时：请确认手表在线且在附近后重试"
                watchApkRepository.recordPluginResult(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = current.lastTransport,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    detail = msg,
                    pushId = pushId,
                )
                emitMessage(msg, isError = true)
            }
        }
    }

    private fun refreshEnvironment() {
        syncUpdateInstallPermissionOnResume()
        if (_environment.value.isChecking) return
        _environment.update { it.copy(isChecking = true) }
        viewModelScope.launch {
            val report = withContext(Dispatchers.IO) {
                container.refreshDeviceCapabilities()
                environmentRepository.collect()
            }
            _environment.value = EnvironmentState(report = report, isChecking = false)
            compatScanOrchestrator.refreshLspScope()
            compatScanOrchestrator.launchStaleSweep(force = false)
            refreshAdaptationState()
            if (report[CheckItem.ROOT] == true) {
                refreshKeepAliveStatus()
            } else {
                keepAliveRefreshJob?.cancel()
                keepAliveRefreshJob = null
                _keepAlive.update { it.copy(isLoading = false, hasChecked = true, targets = emptyList()) }
            }
        }
    }

    private fun refreshAllCompatAndEnvironment() {
        refreshEnvironment()
        runCompatScanAll(force = true)
    }

    private fun observeAdaptationTriggers() {
        viewModelScope.launch {
            combine(
                container.deviceCapabilities,
                container.packageMutationTick,
                compatRepository.state,
                configRepository.syncConfig,
                watchPluginRepository.state,
            ) { _, _, _, _, _ -> Unit }.collect {
                refreshAdaptationState()
            }
        }
        viewModelScope.launch {
            combine(
                _watchPluginUpdate,
                _environment,
            ) { _, _ -> Unit }.collect {
                refreshAdaptationState()
            }
        }
    }

    private fun refreshAdaptationState() {
        adaptationEvalJob?.cancel()
        adaptationEvalJob = viewModelScope.launch {
            val evaluated = withContext(Dispatchers.IO) {
                val caps = container.deviceCapabilities.value
                val watchPlugin = watchPluginRepository.state.value
                val watchUpdate = _watchPluginUpdate.value
                val watchVersion = watchPlugin.appVersion.takeIf { it.isNotBlank() }
                    ?: watchUpdate.installedVersion
                val moduleActive = _environment.value.report[CheckItem.MODULE] == true ||
                    ModuleStatus.isActive()
                compatRepository.evaluateAdaptations(
                    capabilities = caps,
                    watchPluginInstalledVersion = watchVersion,
                    watchPluginConnected = watchPlugin.connected,
                    watchPluginLatestVersion = watchUpdate.latestRelease?.version,
                    activeConfig = configRepository.currentSyncConfig(),
                    moduleActive = moduleActive,
                    watchPluginProtocolVersion = if (watchPlugin.connected) 2 else 0,
                    watchPluginCertVerified = watchPlugin.securityError == null,
                    watchPluginSecurityError = watchPlugin.securityError,
                )
            }
            _adaptationState.value = evaluated
        }
    }

    private fun refreshKeepAliveStatus() {
        keepAliveRefreshJob?.cancel()
        _keepAlive.update { it.copy(isLoading = true) }
        keepAliveRefreshJob = viewModelScope.launch {
            val next = withContext(Dispatchers.IO) { keepAliveRepository.inspectStatus() }
            _keepAlive.value = next
        }
    }

    private fun updateKeepAliveConfig(transform: (KeepAliveConfig) -> KeepAliveConfig) {
        val prev = keepAliveRepository.currentConfig()
        val next = keepAliveRepository.updateConfig(transform)
        keepAliveScheduler.syncSchedule(next)

        when {
            !prev.enabled && next.enabled -> {
                if (_environment.value.report[CheckItem.ROOT] == true) {
                    runKeepAliveApply(trigger = "enable")
                } else {
                    emitMessage("已开启 Root 进程保活，授予 Root 权限后将自动加固")
                }
            }

            prev.enabled && !next.enabled -> {
                emitMessage("已停用 Root 进程保活定时守护")
            }

            prev.includeExtendedApps != next.includeExtendedApps &&
                _environment.value.report[CheckItem.ROOT] == true -> {
                refreshKeepAliveStatus()
            }
        }
    }

    private fun runKeepAliveApply(trigger: String) {
        if (_busyTask.value != null) return
        val title = "Root 进程保活"
        _busyTask.value = title
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                keepAliveRepository.applyKeepAlive(trigger = trigger)
            }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure(title, result.detail)
            }
            if (_environment.value.isChecking) {
                refreshKeepAliveStatus()
            } else {
                refreshEnvironment()
            }
        }
    }

    private fun runKeepAliveRestoreDefaults() {
        if (_busyTask.value != null) return
        val title = "恢复系统默认策略"
        _busyTask.value = title
        viewModelScope.launch {
            keepAliveScheduler.cancelAll()
            val result = withContext(Dispatchers.IO) {
                keepAliveRepository.restoreDefaults()
            }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure(title, result.detail)
            }
            if (_environment.value.isChecking) {
                refreshKeepAliveStatus()
            } else {
                refreshEnvironment()
            }
        }
    }

    private fun refreshHealthSummary() {
        if (_healthBridge.value.isLoadingSummary) return
        _healthBridge.update { it.copy(isLoadingSummary = true) }
        viewModelScope.launch {
            val summary = withContext(Dispatchers.IO) { healthBridgeRepository.loadSummary() }
            _healthBridge.value = summary
        }
    }

    private fun runHealthSyncNow() {
        if (_busyTask.value != null) return
        _busyTask.value = "静默同步健康数据..."
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                healthBridgeRepository.runSilentSync(
                    trigger = "manual_silent",
                    skipDump = false,
                )
            }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure("静默同步健康数据", result.detail)
            }
            refreshHealthSummary()
        }
    }

    private fun runHealthDump() {
        if (_busyTask.value != null) return
        val title = "导出手表健康数据"
        _busyTask.value = title
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { healthBridgeRepository.requestDump(fullDump = true) }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure(title, result.detail)
            }
            refreshHealthSummary()
        }
    }

    private fun runHealthPush() {
        if (_busyTask.value != null) return
        val title = "写入小米运动健康"
        _busyTask.value = title
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { healthBridgeRepository.pushToMiHealth() }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure(title, result.detail)
            }
            refreshHealthSummary()
        }
    }

    private fun runRootAction(
        title: String,
        successMessage: String = "$title：完成",
        onSuccess: () -> Unit = {},
        operation: () -> ShellResult,
    ) {
        if (_busyTask.value != null) return
        _busyTask.value = title
        viewModelScope.launch {
            val out = withContext(Dispatchers.IO) { operation() }
            _busyTask.value = null
            if (out.ok) {
                emitMessage(successMessage)
                onSuccess()
            } else {
                _failureDialog.value = TaskFailure(title, out.text.ifBlank { "exit=${out.code}" })
            }
            refreshEnvironment()
        }
    }

    private fun maybeAutoCheckUpdate() {
        if (!updateRepository.shouldAutoCheck()) return
        checkUpdate(manual = false)
    }

    private fun setUpdateChannel(channel: UpdateChannel) {
        if (_update.value.channel == channel) return
        updateRepository.setChannel(channel)
        updateCheckJob?.cancel()
        updateCheckJob = null
        cancelUpdateDownload(silent = true)
        _update.value = UpdateState(
            channel = channel,
            isChecking = false,
            available = null,
            statusMessage = null,
            dismissedBanner = false,
            download = UpdateDownloadState.Idle,
        )
        checkUpdate(manual = true, channel = channel)
        if (_watchPluginUpdate.value.hasChecked) {
            checkWatchPluginUpdate(manual = false, channel = channel)
        }
    }

    private fun checkUpdate(
        manual: Boolean,
        channel: UpdateChannel = _update.value.channel,
    ) {
        if (_update.value.isChecking && updateCheckJob?.isActive == true) return
        _update.update {
            it.copy(
                channel = channel,
                isChecking = true,
                statusMessage = if (manual) "正在检查${channel.label}更新…" else it.statusMessage,
            )
        }
        updateCheckJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { updateRepository.check(channel = channel) }
            // Ignore stale result if the user switched channels while the request was in flight.
            if (_update.value.channel != channel) return@launch
            updateRepository.markChecked()
            when (result) {
                is UpdateCheckResult.Available -> {
                    val info = result.info
                    val currentDownload = _update.value.download
                    val nextDownload = when {
                        currentDownload is UpdateDownloadState.Downloading && currentDownload.tag == info.tag ->
                            currentDownload

                        else -> {
                            if (currentDownload is UpdateDownloadState.Downloading) {
                                cancelUpdateDownload(silent = true)
                            }
                            withContext(Dispatchers.IO) { resolveCachedDownloadState(info) }
                        }
                    }
                    _update.value = UpdateState(
                        channel = channel,
                        isChecking = false,
                        available = info,
                        statusMessage = null,
                        dismissedBanner = false,
                        download = nextDownload,
                    )
                    if (manual) {
                        val badge = if (info.isPrerelease) "测试版 " else ""
                        emitMessage("发现新版本 ${badge}${info.tag}")
                    }
                }

                UpdateCheckResult.UpToDate -> {
                    cancelUpdateDownload(silent = true)
                    _update.update {
                        it.copy(
                            channel = channel,
                            isChecking = false,
                            available = null,
                            statusMessage = "${channel.label}已是最新版本",
                            download = UpdateDownloadState.Idle,
                        )
                    }
                    if (manual) emitMessage("${channel.label}已是最新版本 ${BuildConfig.VERSION_NAME}")
                }

                is UpdateCheckResult.Failed -> {
                    val statusText = "检查失败：${result.message}"
                    _update.update {
                        it.copy(
                            channel = channel,
                            isChecking = false,
                            statusMessage = statusText,
                        )
                    }
                    if (manual) emitMessage(statusText, isError = true)
                }
            }
        }
    }

    private fun resolveCachedDownloadState(info: UpdateInfo): UpdateDownloadState {
        val cached = updateDownloader.findCachedApk(info) ?: return UpdateDownloadState.Idle
        return when (updateInstaller.verifyApk(cached)) {
            is ApkVerificationResult.Valid -> UpdateDownloadState.ReadyToInstall(
                tag = info.tag,
                filePath = cached.absolutePath,
                fileSizeBytes = cached.length(),
                needsInstallPermission = !updateInstaller.canRequestPackageInstalls(),
            )

            is ApkVerificationResult.Invalid -> {
                cached.delete()
                UpdateDownloadState.Idle
            }
        }
    }

    private fun downloadUpdate(forceRedownload: Boolean) {
        val info = _update.value.available ?: return
        val currentDownload = _update.value.download
        if (!forceRedownload &&
            currentDownload is UpdateDownloadState.Downloading &&
            currentDownload.tag == info.tag &&
            updateDownloadJob?.isActive == true
        ) {
            return
        }

        cancelUpdateDownload(silent = true)
        pendingInstallAfterPermission = false

        val cancelFlag = AtomicBoolean(false)
        updateDownloadCancelFlag = cancelFlag
        _update.update {
            it.copy(
                download = UpdateDownloadState.Downloading(
                    tag = info.tag,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSizeBytes ?: -1L,
                    bytesPerSecond = 0L,
                ),
            )
        }

        updateDownloadJob = viewModelScope.launch {
            if (forceRedownload) {
                withContext(Dispatchers.IO) { updateDownloader.clearApkForTag(info.tag) }
            } else {
                val cachedState = withContext(Dispatchers.IO) { resolveCachedDownloadState(info) }
                if (cachedState is UpdateDownloadState.ReadyToInstall) {
                    if (_update.value.available?.tag == info.tag) {
                        _update.update { it.copy(download = cachedState) }
                        launchInstallOrRequestPermission(File(cachedState.filePath), info.tag)
                    }
                    return@launch
                }
            }

            val result = withContext(Dispatchers.IO) {
                updateDownloader.download(
                    info = info,
                    isCancelled = { cancelFlag.get() || !isActive },
                    onProgress = { downloaded, total, bytesPerSecond ->
                        if (!cancelFlag.get()) {
                            _update.update { state ->
                                if (state.available?.tag != info.tag) return@update state
                                state.copy(
                                    download = UpdateDownloadState.Downloading(
                                        tag = info.tag,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        bytesPerSecond = bytesPerSecond,
                                    ),
                                )
                            }
                        }
                    },
                )
            }

            if (_update.value.available?.tag != info.tag) return@launch

            when (result) {
                is UpdateDownloadResult.Success -> {
                    val verification = withContext(Dispatchers.IO) {
                        updateInstaller.verifyApk(result.file)
                    }
                    when (verification) {
                        is ApkVerificationResult.Valid -> {
                            val canInstall = updateInstaller.canRequestPackageInstalls()
                            _update.update {
                                it.copy(
                                    download = UpdateDownloadState.ReadyToInstall(
                                        tag = info.tag,
                                        filePath = result.file.absolutePath,
                                        fileSizeBytes = result.fileSizeBytes,
                                        needsInstallPermission = !canInstall,
                                    ),
                                )
                            }
                            launchInstallOrRequestPermission(result.file, info.tag)
                        }

                        is ApkVerificationResult.Invalid -> {
                            withContext(Dispatchers.IO) { result.file.delete() }
                            _update.update {
                                it.copy(download = UpdateDownloadState.Failed(info.tag, verification.reason))
                            }
                            emitMessage(verification.reason, isError = true)
                        }
                    }
                }

                UpdateDownloadResult.Cancelled -> {
                    _update.update { state ->
                        if (state.download is UpdateDownloadState.Downloading) {
                            state.copy(download = UpdateDownloadState.Idle)
                        } else {
                            state
                        }
                    }
                }

                is UpdateDownloadResult.Failed -> {
                    _update.update {
                        it.copy(download = UpdateDownloadState.Failed(info.tag, result.message))
                    }
                    emitMessage("下载失败：${result.message}", isError = true)
                }
            }
        }
    }

    private fun cancelUpdateDownload(silent: Boolean = false) {
        updateDownloadCancelFlag.set(true)
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        pendingInstallAfterPermission = false
        val wasDownloading = _update.value.download is UpdateDownloadState.Downloading
        if (wasDownloading) {
            _update.update { it.copy(download = UpdateDownloadState.Idle) }
            if (!silent) emitMessage("已取消下载更新")
        }
    }

    private fun installDownloadedUpdate() {
        val ready = _update.value.download as? UpdateDownloadState.ReadyToInstall ?: return
        val file = File(ready.filePath)
        if (!file.isFile) {
            _update.update {
                it.copy(download = UpdateDownloadState.Failed(ready.tag, "安装包已被清理，请重新下载"))
            }
            emitMessage("安装包不存在，请重新下载", isError = true)
            return
        }
        launchInstallOrRequestPermission(file, ready.tag)
    }

    private fun launchInstallOrRequestPermission(file: File, tag: String) {
        if (!updateInstaller.canRequestPackageInstalls()) {
            pendingInstallAfterPermission = true
            _update.update { state ->
                val cur = state.download
                if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == tag) {
                    state.copy(download = cur.copy(needsInstallPermission = true))
                } else {
                    state
                }
            }
            emitMessage("请允许 WearBridge 安装未知应用，授权后返回即可安装")
            emitIntent("无法打开「安装未知应用」权限设置") { ctx ->
                updateInstaller.openUnknownSourcesSettings(ctx)
            }
            return
        }
        pendingInstallAfterPermission = false
        _update.update { state ->
            val cur = state.download
            if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == tag && cur.needsInstallPermission) {
                state.copy(download = cur.copy(needsInstallPermission = false))
            } else {
                state
            }
        }
        emitIntent("无法拉起系统安装器") { ctx ->
            updateInstaller.launchInstaller(ctx, file)
        }
    }

    private fun syncUpdateInstallPermissionOnResume() {
        val ready = _update.value.download as? UpdateDownloadState.ReadyToInstall ?: return
        val canInstall = updateInstaller.canRequestPackageInstalls()
        if (ready.needsInstallPermission != !canInstall) {
            _update.update { state ->
                val cur = state.download
                if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == ready.tag) {
                    state.copy(download = cur.copy(needsInstallPermission = !canInstall))
                } else {
                    state
                }
            }
        }
        if (pendingInstallAfterPermission) {
            pendingInstallAfterPermission = false
            if (canInstall) {
                val file = File(ready.filePath)
                if (file.isFile) {
                    emitIntent("无法拉起系统安装器") { ctx ->
                        updateInstaller.launchInstaller(ctx, file)
                    }
                }
            }
        }
    }

    private fun runCompatScanAll(force: Boolean) {
        viewModelScope.launch {
            val outcomes = withContext(Dispatchers.IO) {
                compatScanOrchestrator.refreshLspScope()
                compatScanOrchestrator.scanStalePackages(force = force)
            }
            val scanned = outcomes.values.count { it is PackageScanOutcome.Scanned }
            val upToDate = outcomes.values.count { it is PackageScanOutcome.UpToDate }
            val failed = outcomes.values.count { it is PackageScanOutcome.Failed }
            val msg = when {
                failed > 0 -> "兼容性扫描完成：更新 $scanned 项，缓存命中 $upToDate 项，$failed 项失败"
                scanned > 0 -> "兼容性扫描完成：已扫描 $scanned 个目标应用"
                upToDate > 0 -> "全部 $upToDate 个已安装应用缓存均为最新"
                else -> "未检测到已安装的作用域目标应用"
            }
            emitMessage(msg, isError = failed > 0)
        }
    }

    private fun runCompatScanPackage(packageName: String, force: Boolean) {
        val label = TargetPackageLabels.displayName(packageName)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                compatScanOrchestrator.scanPackage(packageName, force = force)
            }
            when (outcome) {
                is PackageScanOutcome.Scanned -> emitMessage("已重新扫描 $label")
                is PackageScanOutcome.UpToDate -> emitMessage("$label 缓存已是最新")
                PackageScanOutcome.NotInstalled -> emitMessage("$label 未安装", isError = true)
                is PackageScanOutcome.Failed -> emitMessage("扫描 $label 失败：${outcome.error}", isError = true)
            }
        }
    }

    private fun resetUnitCircuitBreaker(packageName: String, unitId: String) {
        viewModelScope.launch {
            val nextGen = withContext(Dispatchers.IO) {
                compatRepository.resetCircuitBreaker(packageName, unitId)
            }
            emitMessage("已重置 $unitId 熔断状态（代次 #$nextGen），重启目标应用后重新生效")
        }
    }

    private fun setUnitOverride(packageName: String, unitId: String, override: UnitOverride?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                compatRepository.setUnitOverride(packageName, unitId, override)
            }
            val desc = when (override) {
                UnitOverride.FORCE_DISABLE -> "已强制禁用 $unitId"
                UnitOverride.FORCE_ENABLE -> "已为 $unitId 开启安全探测覆盖"
                null -> "已恢复 $unitId 自动兼容性策略"
            }
            emitMessage("$desc，重启目标应用后生效")
        }
    }

    private fun requestLspScope(packageName: String) {
        val label = TargetPackageLabels.displayName(packageName)
        val service = RemoteConfigPublisher.currentService()
        if (service == null) {
            emitMessage("LSPosed 服务未绑定，请打开 LSPosed 管理器手动勾选 $label", isError = true)
            return
        }
        try {
            service.requestScope(
                listOf(packageName),
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: List<String>) {
                        viewModelScope.launch(Dispatchers.IO) {
                            compatScanOrchestrator.refreshLspScope()
                        }
                        emitMessage("已将 $label 加入 LSPosed 作用域，重启目标应用生效")
                    }

                    override fun onScopeRequestFailed(message: String) {
                        val detail = message.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
                        emitMessage("请求 $label 作用域未通过$detail", isError = true)
                    }
                },
            )
        } catch (t: Throwable) {
            emitMessage("无法请求作用域：${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    private fun restartTargetPackage(packageName: String) {
        val label = TargetPackageLabels.displayName(packageName)
        runRootAction(
            title = "重启 $label",
            successMessage = "已停止 $label，下次拉起时将重新加载 Hook",
        ) { systemGateway.stopPackage(packageName) }
    }

    private fun buildDiagnosticEnv(): CompatDiagnosticEnv = CompatDiagnosticEnv(
        moduleVersionName = BuildConfig.VERSION_NAME,
        moduleVersionCode = BuildConfig.VERSION_CODE,
        xposedApiVersion = ModuleStatus.apiVersion(),
        androidSdkInt = Build.VERSION.SDK_INT,
        deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})",
        specRevision = WearBridgeHookCatalog.specRevision,
        romProfile = container.deviceCapabilities.value.profile,
    )

    private fun exportCompatDiagnostics(packageName: String?) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bundle = DiagnosticDumpBuilder.build(
                        env = buildDiagnosticEnv(),
                        state = compatRepository.state.value,
                        manifests = compatRepository.allManifests(),
                        filterPackageName = packageName,
                        adaptationState = _adaptationState.value,
                    )
                    val file = DiagnosticDumpBuilder.writeToCache(appContext.cacheDir, bundle)
                    val uri = FileProvider.getUriForFile(
                        appContext,
                        "${BuildConfig.APPLICATION_ID}.fileprovider",
                        file,
                    )
                    uri to bundle.fileName
                }
            }
            result.onSuccess { (uri, fileName) ->
                _effects.tryEmit(
                    AppUiEffect.ShareFile(
                        uri = uri,
                        mimeType = "application/json",
                        title = "导出诊断报告 ($fileName)",
                    ),
                )
            }.onFailure { err ->
                emitMessage("导出诊断报告失败：${err.message ?: err.javaClass.simpleName}", isError = true)
            }
        }
    }

    private fun copyCompatDiagnosticsSummary(packageName: String?) {
        viewModelScope.launch {
            val bundle = withContext(Dispatchers.IO) {
                DiagnosticDumpBuilder.build(
                    env = buildDiagnosticEnv(),
                    state = compatRepository.state.value,
                    manifests = compatRepository.allManifests(),
                    filterPackageName = packageName,
                    adaptationState = _adaptationState.value,
                )
            }
            val label = packageName?.let { "${TargetPackageLabels.displayName(it)} 诊断摘要" } ?: "兼容性诊断摘要"
            _effects.tryEmit(AppUiEffect.CopyToClipboard(label = label, text = bundle.markdownSummary))
        }
    }

    private fun observeWatchPluginVersion() {
        viewModelScope.launch {
            watchPluginRepository.state.collect { pluginState ->
                val reported = VersionComparator.normalizeVersion(pluginState.appVersion)
                if (reported.isEmpty()) return@collect
                watchPluginUpdateRepository.recordLiveWatchVersion(reported)
                _watchPluginUpdate.update { current ->
                    val latest = current.latestRelease
                    val hasUpdate = latest == null || VersionComparator.isNewer(latest.version, reported)
                    val statusMessage = if (latest != null) {
                        formatWatchPluginUpdateStatus(
                            latest = latest,
                            installedVersion = reported,
                            hasUpdate = hasUpdate,
                        )
                    } else {
                        current.statusMessage
                    }
                    current.copy(
                        installedVersion = reported,
                        versionSource = WatchPluginVersionSource.LIVE_WATCH,
                        hasUpdate = latest != null && hasUpdate,
                        statusMessage = statusMessage,
                    )
                }
            }
        }
    }

    private fun observeWatchPluginPushStatus() {
        viewModelScope.launch {
            watchApkRepository.status.collect { status ->
                val activePush = activeWatchPluginPush ?: return@collect
                if (status.lastAtMs > 0L && status.lastAtMs < activePush.startedAtMs) {
                    return@collect
                }
                when (status.stage) {
                    WatchApkPushStage.SENDING -> {
                        _watchPluginUpdate.update { current ->
                            current.copy(
                                installPhase = WatchPluginInstallPhase.Pushing(
                                    tag = activePush.tag,
                                    transport = status.lastTransport,
                                    detail = status.lastMessage.ifBlank { "正在向手表推送手表插件 ${activePush.tag}…" },
                                ),
                            )
                        }
                    }

                    WatchApkPushStage.SENT -> {
                        if (status.lastSuccess == true) {
                            activeWatchPluginPush = null
                            watchPluginUpdateRepository.recordPushedVersion(activePush.version)
                            val known = watchPluginUpdateRepository.knownVersion()
                            val detail = status.lastMessage.ifBlank {
                                "手表插件 ${activePush.tag} 已推送至手表，请在手表屏幕点击「安装」确认"
                            }
                            _watchPluginUpdate.update { current ->
                                val latest = current.latestRelease
                                val hasUpdate = latest != null && (
                                    known.version == null ||
                                        VersionComparator.isNewer(latest.version, known.version)
                                    )
                                current.copy(
                                    installedVersion = known.version,
                                    versionSource = known.source,
                                    hasUpdate = hasUpdate,
                                    statusMessage = if (latest != null) {
                                        formatWatchPluginUpdateStatus(
                                            latest = latest,
                                            installedVersion = known.version,
                                            hasUpdate = hasUpdate,
                                        )
                                    } else {
                                        current.statusMessage
                                    },
                                    installPhase = WatchPluginInstallPhase.Pushed(
                                        tag = activePush.tag,
                                        detail = detail,
                                        pushedAtMs = status.lastAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                                    ),
                                )
                            }
                            emitMessage(detail)
                        }
                    }

                    WatchApkPushStage.FAILED -> {
                        activeWatchPluginPush = null
                        val reason = status.lastMessage.ifBlank { "推送手表插件到手表失败" }
                        _watchPluginUpdate.update { current ->
                            current.copy(
                                installPhase = WatchPluginInstallPhase.Failed(
                                    tag = activePush.tag,
                                    message = reason,
                                    canRetryPushOnly = true,
                                ),
                            )
                        }
                    }

                    WatchApkPushStage.IDLE -> {
                        activeWatchPluginPush = null
                        _watchPluginUpdate.update { current ->
                            if (current.installPhase is WatchPluginInstallPhase.Pushing) {
                                current.copy(installPhase = WatchPluginInstallPhase.Idle)
                            } else {
                                current
                            }
                        }
                    }

                    WatchApkPushStage.STAGING -> Unit
                }
            }
        }
    }

    private fun checkWatchPluginUpdate(
        manual: Boolean,
        channel: UpdateChannel = _update.value.channel,
    ) {
        if (_watchPluginUpdate.value.isChecking && watchPluginCheckJob?.isActive == true) return
        _watchPluginUpdate.update {
            it.copy(
                isChecking = true,
                statusMessage = if (manual) "正在检测手表插件更新…" else it.statusMessage,
            )
        }
        watchPluginCheckJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                watchPluginUpdateRepository.check(channel = channel)
            }
            watchPluginUpdateRepository.markChecked()
            when (result) {
                is WatchPluginUpdateCheckResult.Resolved -> {
                    val latest = result.latest
                    val currentPhase = _watchPluginUpdate.value.installPhase
                    val nextPhase = when {
                        currentPhase is WatchPluginInstallPhase.Downloading && currentPhase.tag == latest.tag ->
                            currentPhase

                        currentPhase is WatchPluginInstallPhase.Pushing && currentPhase.tag == latest.tag ->
                            currentPhase

                        currentPhase is WatchPluginInstallPhase.Pushed && currentPhase.tag == latest.tag ->
                            currentPhase

                        else -> withContext(Dispatchers.IO) {
                            resolveCachedWatchPluginPhase(latest)
                        }
                    }
                    val statusText = formatWatchPluginUpdateStatus(
                        latest = latest,
                        installedVersion = result.installedVersion,
                        hasUpdate = result.hasUpdate,
                    )
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            installedVersion = result.installedVersion,
                            versionSource = result.versionSource,
                            latestRelease = latest,
                            hasUpdate = result.hasUpdate,
                            usedPrereleaseFallback = result.usedPrereleaseFallback,
                            statusMessage = statusText,
                            installPhase = nextPhase,
                        )
                    }
                    if (manual) emitMessage(statusText)
                }

                WatchPluginUpdateCheckResult.NoReleaseFound -> {
                    val msg = "手表插件仓库暂无已发布版本"
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            latestRelease = null,
                            hasUpdate = false,
                            usedPrereleaseFallback = false,
                            statusMessage = msg,
                        )
                    }
                    if (manual) emitMessage(msg)
                }

                is WatchPluginUpdateCheckResult.Failed -> {
                    val msg = "手表插件检测失败：${result.message}"
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            statusMessage = msg,
                        )
                    }
                    if (manual) emitMessage(msg, isError = true)
                }
            }
        }
    }

    private fun resolveCachedWatchPluginPhase(info: UpdateInfo): WatchPluginInstallPhase {
        val cached = watchPluginUpdateDownloader.findCachedApk(info) ?: return WatchPluginInstallPhase.Idle
        return when (WatchPluginUpdateRepository.verifyDownloadedApk(cached, info)) {
            WatchPluginApkVerification.Valid -> WatchPluginInstallPhase.ReadyToPush(
                tag = info.tag,
                filePath = cached.absolutePath,
                fileSizeBytes = cached.length(),
            )

            is WatchPluginApkVerification.Invalid -> {
                cached.delete()
                WatchPluginInstallPhase.Idle
            }
        }
    }

    private fun installWatchPluginUpdate(forceRedownload: Boolean) {
        if (watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            emitMessage("当前正在向手表推送安装包，请等待完成", isError = true)
            return
        }
        val currentPhase = _watchPluginUpdate.value.installPhase
        if (!forceRedownload &&
            (currentPhase is WatchPluginInstallPhase.Downloading ||
                currentPhase is WatchPluginInstallPhase.Verifying ||
                currentPhase is WatchPluginInstallPhase.Pushing) &&
            watchPluginInstallJob?.isActive == true
        ) {
            return
        }

        cancelWatchPluginDownload(silent = true)
        val cancelFlag = AtomicBoolean(false)
        watchPluginDownloadCancelFlag = cancelFlag

        watchPluginInstallJob = viewModelScope.launch {
            val info = _watchPluginUpdate.value.latestRelease ?: run {
                _watchPluginUpdate.update {
                    it.copy(isChecking = true, statusMessage = "正在获取手表插件最新版本…")
                }
                val checked = withContext(Dispatchers.IO) {
                    watchPluginUpdateRepository.check(channel = _update.value.channel)
                }
                watchPluginUpdateRepository.markChecked()
                when (checked) {
                    is WatchPluginUpdateCheckResult.Resolved -> {
                        val statusText = formatWatchPluginUpdateStatus(
                            latest = checked.latest,
                            installedVersion = checked.installedVersion,
                            hasUpdate = checked.hasUpdate,
                        )
                        _watchPluginUpdate.update {
                            it.copy(
                                isChecking = false,
                                hasChecked = true,
                                installedVersion = checked.installedVersion,
                                versionSource = checked.versionSource,
                                latestRelease = checked.latest,
                                hasUpdate = checked.hasUpdate,
                                usedPrereleaseFallback = checked.usedPrereleaseFallback,
                                statusMessage = statusText,
                            )
                        }
                        checked.latest
                    }

                    WatchPluginUpdateCheckResult.NoReleaseFound -> {
                        val msg = "手表插件仓库暂无可安装版本"
                        _watchPluginUpdate.update {
                            it.copy(isChecking = false, hasChecked = true, statusMessage = msg)
                        }
                        emitMessage(msg, isError = true)
                        return@launch
                    }

                    is WatchPluginUpdateCheckResult.Failed -> {
                        val msg = "获取手表插件版本失败：${checked.message}"
                        _watchPluginUpdate.update {
                            it.copy(isChecking = false, hasChecked = true, statusMessage = msg)
                        }
                        emitMessage(msg, isError = true)
                        return@launch
                    }
                }
            }

            if (forceRedownload) {
                withContext(Dispatchers.IO) { watchPluginUpdateDownloader.clearApkForTag(info.tag) }
            } else {
                val cached = withContext(Dispatchers.IO) {
                    watchPluginUpdateDownloader.findCachedApk(info)?.takeIf { file ->
                        WatchPluginUpdateRepository.verifyDownloadedApk(file, info) is WatchPluginApkVerification.Valid
                    }
                }
                if (cached != null) {
                    stageAndPushWatchPlugin(cached, info)
                    return@launch
                }
            }

            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Downloading(
                        tag = info.tag,
                        downloadedBytes = 0L,
                        totalBytes = info.apkSizeBytes ?: -1L,
                        bytesPerSecond = 0L,
                    ),
                )
            }

            val downloadResult = withContext(Dispatchers.IO) {
                watchPluginUpdateDownloader.download(
                    info = info,
                    isCancelled = { cancelFlag.get() || !isActive },
                    onProgress = { downloaded, total, bytesPerSecond ->
                        if (!cancelFlag.get()) {
                            _watchPluginUpdate.update { state ->
                                state.copy(
                                    installPhase = WatchPluginInstallPhase.Downloading(
                                        tag = info.tag,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        bytesPerSecond = bytesPerSecond,
                                    ),
                                )
                            }
                        }
                    },
                )
            }

            when (downloadResult) {
                is UpdateDownloadResult.Success -> {
                    _watchPluginUpdate.update {
                        it.copy(installPhase = WatchPluginInstallPhase.Verifying(info.tag))
                    }
                    val verification = withContext(Dispatchers.IO) {
                        WatchPluginUpdateRepository.verifyDownloadedApk(downloadResult.file, info)
                    }
                    when (verification) {
                        WatchPluginApkVerification.Valid -> {
                            stageAndPushWatchPlugin(downloadResult.file, info)
                        }

                        is WatchPluginApkVerification.Invalid -> {
                            withContext(Dispatchers.IO) { downloadResult.file.delete() }
                            _watchPluginUpdate.update {
                                it.copy(
                                    installPhase = WatchPluginInstallPhase.Failed(
                                        tag = info.tag,
                                        message = verification.reason,
                                    ),
                                )
                            }
                            emitMessage(verification.reason, isError = true)
                        }
                    }
                }

                UpdateDownloadResult.Cancelled -> {
                    _watchPluginUpdate.update { state ->
                        if (state.installPhase is WatchPluginInstallPhase.Downloading) {
                            state.copy(installPhase = WatchPluginInstallPhase.Idle)
                        } else {
                            state
                        }
                    }
                }

                is UpdateDownloadResult.Failed -> {
                    _watchPluginUpdate.update {
                        it.copy(
                            installPhase = WatchPluginInstallPhase.Failed(
                                tag = info.tag,
                                message = downloadResult.message,
                            ),
                        )
                    }
                    emitMessage("手表插件下载失败：${downloadResult.message}", isError = true)
                }
            }
        }
    }

    private suspend fun stageAndPushWatchPlugin(apkFile: File, info: UpdateInfo) {
        val preferredName = info.apkFileName?.takeIf { it.isNotBlank() }
            ?: UpdateDownloader.apkFileNameForTag(
                tag = info.tag,
                filePrefix = UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX,
            )
        val stageResult = withContext(Dispatchers.IO) {
            watchApkRepository.stageApkFromFile(apkFile, preferredFileName = preferredName)
        }
        val staged = when (stageResult) {
            is WatchApkStageResult.Ready -> stageResult.apk
            is WatchApkStageResult.Invalid -> {
                _watchPluginUpdate.update {
                    it.copy(
                        installPhase = WatchPluginInstallPhase.Failed(
                            tag = info.tag,
                            message = stageResult.reason,
                        ),
                    )
                }
                emitMessage(stageResult.reason, isError = true)
                return
            }
        }

        if (staged.packageName != PackageNames.MODULE) {
            val reason = "手表插件应用标识不匹配（${staged.packageName}）"
            withContext(Dispatchers.IO) { apkFile.delete() }
            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Failed(
                        tag = info.tag,
                        message = reason,
                    ),
                )
            }
            emitMessage(reason, isError = true)
            return
        }

        val mode = watchApkRepository.currentTransferMode()
        val pushStartedAt = System.currentTimeMillis()
        activeWatchPluginPush = ActiveWatchPluginPush(
            tag = info.tag,
            version = info.version,
            startedAtMs = pushStartedAt,
        )
        _watchPluginUpdate.update {
            it.copy(
                installPhase = WatchPluginInstallPhase.Pushing(
                    tag = info.tag,
                    transport = if (mode.preferWifiDirect) {
                        WatchApkTransport.WIFI_DIRECT
                    } else {
                        WatchApkTransport.BLUETOOTH
                    },
                    detail = "正在向手表插件下发 ${info.tag}…",
                ),
            )
        }

        val pushResult = withContext(Dispatchers.IO) {
            watchApkRepository.pushStagedApk(staged = staged, mode = mode)
        }
        emitMessage(pushResult.message, isError = !pushResult.ok)
        if (pushResult.ok) {
            scheduleWatchApkTimeout(staged)
        } else {
            activeWatchPluginPush = null
            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Failed(
                        tag = info.tag,
                        message = pushResult.message,
                        canRetryPushOnly = true,
                    ),
                )
            }
        }
    }

    private fun cancelWatchPluginDownload(silent: Boolean = false) {
        watchPluginDownloadCancelFlag.set(true)
        watchPluginInstallJob?.cancel()
        watchPluginInstallJob = null
        val wasDownloading = _watchPluginUpdate.value.installPhase is WatchPluginInstallPhase.Downloading
        if (wasDownloading) {
            _watchPluginUpdate.update { it.copy(installPhase = WatchPluginInstallPhase.Idle) }
            if (!silent) emitMessage("已取消下载手表插件")
        }
    }

    private fun formatWatchPluginUpdateStatus(
        latest: UpdateInfo,
        installedVersion: String?,
        hasUpdate: Boolean,
    ): String = when {
        installedVersion == null -> {
            val badge = if (latest.isPrerelease) "测试版 " else ""
            "最新版本 ${badge}${latest.tag}，可直接下载并安装到手表"
        }

        hasUpdate -> {
            val badge = if (latest.isPrerelease) "测试版 " else ""
            "发现手表插件更新 ${badge}${latest.tag}（当前 v$installedVersion）"
        }

        else -> "手表插件已是最新版本（v$installedVersion）"
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        _effects.tryEmit(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    private fun emitIntent(fallbackMessage: String, launcher: (Context) -> Boolean) {
        _effects.tryEmit(AppUiEffect.LaunchIntent(action = launcher, fallbackMessage = fallbackMessage))
    }

    private fun launchSettingsPreferRoot(
        hasRootRoute: Boolean,
        fallbackMessage: String,
        rootLauncher: () -> Boolean,
        intentLauncher: (Context) -> Boolean,
    ) {
        val rootGranted = _environment.value.report[CheckItem.ROOT] == true
        if (rootGranted && hasRootRoute) {
            if (settingsLaunchJob?.isActive == true) return
            settingsLaunchJob = viewModelScope.launch(Dispatchers.IO) {
                val opened = try {
                    rootLauncher()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                if (!opened && isActive) {
                    emitIntent(fallbackMessage, intentLauncher)
                }
            }
        } else {
            emitIntent(fallbackMessage, intentLauncher)
        }
    }

    private fun WifiSyncStatus.toUiState(isSyncing: Boolean): WifiSyncUiState = WifiSyncUiState(
        isSyncing = isSyncing,
        lastResultText = lastMessage.takeIf { it.isNotBlank() },
        lastSyncedCount = lastNetworkCount,
        lastSyncedAt = lastSyncAtMs,
        lastSuccess = lastSuccess,
    )

    private fun WatchApkPushStatus.toUiState(
        transferMode: WatchApkTransferMode,
        stagedApk: StagedWatchApk?,
        isStaging: Boolean,
    ): WatchApkInstallUiState = WatchApkInstallUiState(
        transferMode = transferMode,
        stagedApk = stagedApk,
        isStaging = isStaging,
        stage = stage,
        lastResultText = lastMessage.takeIf { it.isNotBlank() },
        lastTransport = lastTransport,
        lastAtMs = lastAtMs,
        lastSuccess = lastSuccess,
    )

    companion object {
        private const val WATCH_APK_ACK_TIMEOUT_MS = 10_000L
        private const val WATCH_APK_TIMEOUT_MS = 120_000L
    }
}
