package com.alfred.wearbridge.presentation

import android.app.Application
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.VoiceRecorderPathPolicy
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthConnectMapper
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.ipc.BridgeEmitter
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.config.RemoteConfigPublisher
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.keepalive.KeepAliveConfig
import com.alfred.wearbridge.data.keepalive.KeepAliveState
import com.alfred.wearbridge.data.shell.ShellResult
import com.alfred.wearbridge.data.wifi.WifiSyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages environment checks, Root system operations, settings navigation,
 * Health Bridge actions, Keep-Alive actions, Wi-Fi sync, telemetry/recorder/camera toggles,
 * and shared busy/failure-dialog UI state.
 */
internal class SystemOpsController(
    private val appContext: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val emitEffect: (AppUiEffect) -> Unit,
    private val onResumeEnvironmentRefresh: () -> Unit,
) {
    var onEnvironmentRefreshed: () -> Unit = {}
    private val configRepository = container.configRepository
    private val watchTelemetryStore = container.watchTelemetryStore
    private val watchTelemetryNotifier = container.watchTelemetryNotifier
    private val watchExternalPublishers = container.watchExternalPublishers
    private val wearingMuteController = container.wearingMuteController
    private val wifiSyncRepository = container.wifiSyncRepository
    private val environmentRepository = container.environmentRepository
    private val healthBridgeRepository = container.healthBridgeRepository
    private val healthSyncScheduler = container.healthSyncScheduler
    private val keepAliveRepository = container.keepAliveRepository
    private val keepAliveScheduler = container.keepAliveScheduler
    private val systemGateway = container.systemGateway
    private val compatScanOrchestrator = container.compatScanOrchestrator

    private val _environment = MutableStateFlow(EnvironmentState())
    val environment: StateFlow<EnvironmentState> = _environment.asStateFlow()

    private val _healthBridge = MutableStateFlow(healthBridgeRepository.cachedAutoSyncState())
    val healthBridge: StateFlow<HealthBridgeState> = _healthBridge.asStateFlow()

    private val _keepAlive = MutableStateFlow(keepAliveRepository.cachedState())
    val keepAliveFlow: Flow<KeepAliveState> = combine(
        _keepAlive,
        keepAliveRepository.config,
    ) { keepAlive, keepAliveConfig ->
        keepAlive.copy(config = keepAliveConfig)
    }
    val initialKeepAlive: KeepAliveState
        get() = _keepAlive.value

    private val _wifiSyncing = MutableStateFlow(false)
    val wifiSyncFlow: Flow<WifiSyncUiState> = combine(
        wifiSyncRepository.status,
        _wifiSyncing,
    ) { wifiStatus, wifiSyncing ->
        wifiStatus.toUiState(isSyncing = wifiSyncing)
    }
    val initialWifiSync: WifiSyncUiState
        get() = wifiSyncRepository.status.value.toUiState(isSyncing = false)

    private val _busyTask = MutableStateFlow<String?>(null)
    val busyTask: StateFlow<String?> = _busyTask.asStateFlow()

    private val _failureDialog = MutableStateFlow<TaskFailure?>(null)
    val failureDialog: StateFlow<TaskFailure?> = _failureDialog.asStateFlow()

    private var keepAliveRefreshJob: Job? = null
    private var settingsLaunchJob: Job? = null

    fun dismissFailureDialog() {
        _failureDialog.value = null
    }

    fun updateSyncConfig(transform: (SyncConfig) -> SyncConfig) {
        configRepository.updateConfig(transform)
        RemoteConfigPublisher.pushNow()
        healthSyncScheduler.syncPeriodicSchedule(container.effectiveConfig())
    }

    fun refreshEnvironment() {
        onResumeEnvironmentRefresh()
        if (_environment.value.isChecking) return
        _environment.update { it.copy(isChecking = true) }
        scope.launch {
            val report = withContext(Dispatchers.IO) {
                container.refreshDeviceCapabilities()
                environmentRepository.collect()
            }
            _environment.value = EnvironmentState(report = report, isChecking = false)
            compatScanOrchestrator.refreshLspScope()
            compatScanOrchestrator.launchStaleSweep(force = false)
            onEnvironmentRefreshed()
            if (report[CheckItem.ROOT] == true) {
                refreshKeepAliveStatus()
            } else {
                keepAliveRefreshJob?.cancel()
                keepAliveRefreshJob = null
                _keepAlive.update { it.copy(isLoading = false, hasChecked = true, targets = emptyList()) }
            }
        }
    }

    fun fixCheckItem(item: CheckItem) {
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

    fun runRootAction(
        title: String,
        successMessage: String = "$title：完成",
        onSuccess: () -> Unit = {},
        operation: () -> ShellResult,
    ) {
        if (_busyTask.value != null) return
        _busyTask.value = title
        scope.launch {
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

    fun launchSettingsPreferRoot(
        hasRootRoute: Boolean,
        fallbackMessage: String,
        rootLauncher: () -> Boolean,
        intentLauncher: (Context) -> Boolean,
    ) {
        val rootGranted = _environment.value.report[CheckItem.ROOT] == true
        if (rootGranted && hasRootRoute) {
            if (settingsLaunchJob?.isActive == true) return
            settingsLaunchJob = scope.launch(Dispatchers.IO) {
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

    fun toggleWatchBatteryTelemetry(enabled: Boolean) {
        updateSyncConfig { it.copy(watchBatteryTelemetry = enabled) }
        if (!enabled) {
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

    fun toggleWatchFullChargeAlert(enabled: Boolean) {
        updateSyncConfig { it.copy(watchFullChargeAlert = enabled) }
        if (!enabled) {
            watchTelemetryNotifier.cancelFullChargeAlert()
        }
    }

    fun setWatchFullChargeThreshold(threshold: Int) {
        val clamped = threshold.coerceIn(
            SyncConfig.MIN_WATCH_FULL_CHARGE_THRESHOLD,
            SyncConfig.MAX_WATCH_FULL_CHARGE_THRESHOLD,
        )
        updateSyncConfig { it.copy(watchFullChargeThreshold = clamped) }
    }

    fun toggleWatchDisconnectAlert(enabled: Boolean) {
        updateSyncConfig { it.copy(watchDisconnectAlert = enabled) }
        if (!enabled) {
            watchTelemetryNotifier.cancelDisconnectAlert()
        }
    }

    fun toggleWatchBluetoothBatteryBroadcast(enabled: Boolean) {
        updateSyncConfig { it.copy(watchBluetoothBatteryBroadcast = enabled) }
        watchExternalPublishers.publish(
            state = watchTelemetryStore.current(),
            config = configRepository.currentSyncConfig(),
            forceBluetooth = true,
        )
    }

    fun toggleWatchDeviceCenterBridge(enabled: Boolean) {
        updateSyncConfig { it.copy(watchDeviceCenterBridge = enabled) }
        watchExternalPublishers.publish(
            state = watchTelemetryStore.current(),
            config = configRepository.currentSyncConfig(),
            forceDeviceCenter = true,
        )
    }

    fun toggleWearingAutoMute(enabled: Boolean) {
        updateSyncConfig { it.copy(wearingAutoMutePhone = enabled) }
        if (!enabled) {
            wearingMuteController.forceRestoreIfMuted()
        }
    }

    fun toggleVoiceRecorderMiImport(enabled: Boolean) {
        val effective = container.effectiveConfig()
        updateSyncConfig { current ->
            if (enabled &&
                !effective.hasRomRecorderPreset &&
                current.voiceRecorderExportDir.isBlank()
            ) {
                current.copy(
                    voiceRecorderMiImport = true,
                    voiceRecorderExportDir = effective.defaultVoiceRecorderExportDir,
                )
            } else {
                current.copy(voiceRecorderMiImport = enabled)
            }
        }
    }

    fun setVoiceRecorderExportDir(dir: String) {
        val trimmed = dir.trim()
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

    fun toggleCameraController(enabled: Boolean) {
        updateSyncConfig { it.copy(cameraControllerEnabled = enabled) }
        notifyWatchCameraOobeSync()
    }

    fun syncAlarmsNow() {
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

    fun simulateWatchSleep(sleeping: Boolean) {
        BridgeEmitter.sendSleepState(appContext, sleeping)
        emitMessage(
            if (sleeping) "已发送模拟睡眠信号（备用链路）" else "已发送模拟醒来信号（备用链路）",
        )
    }

    fun runWifiSyncNow() {
        if (_wifiSyncing.value) return
        if (!configRepository.currentSyncConfig().wifiConfigSyncEnabled) {
            emitMessage("请先开启「Wi-Fi 密码同步」开关", isError = true)
            return
        }
        _wifiSyncing.value = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                wifiSyncRepository.syncSavedNetworksToWatch(force = true)
            }
            _wifiSyncing.value = false
            emitMessage(result.message, isError = !result.ok)
        }
    }

    fun refreshKeepAliveStatus() {
        keepAliveRefreshJob?.cancel()
        _keepAlive.update { it.copy(isLoading = true) }
        keepAliveRefreshJob = scope.launch {
            val next = withContext(Dispatchers.IO) { keepAliveRepository.inspectStatus() }
            _keepAlive.value = next
        }
    }

    fun updateKeepAliveConfig(transform: (KeepAliveConfig) -> KeepAliveConfig) {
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

    fun runKeepAliveApply(trigger: String) {
        if (_busyTask.value != null) return
        val title = "Root 进程保活"
        _busyTask.value = title
        scope.launch {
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

    fun runKeepAliveRestoreDefaults() {
        if (_busyTask.value != null) return
        val title = "恢复系统默认策略"
        _busyTask.value = title
        scope.launch {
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

    fun refreshHealthSummary() {
        if (_healthBridge.value.isLoadingSummary) return
        _healthBridge.update { it.copy(isLoadingSummary = true) }
        scope.launch {
            val summary = withContext(Dispatchers.IO) { healthBridgeRepository.loadSummary() }
            _healthBridge.value = summary
        }
    }

    fun runHealthSyncNow() {
        if (_busyTask.value != null) return
        _busyTask.value = "静默同步健康数据..."
        scope.launch {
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

    fun runHealthDump() {
        if (_busyTask.value != null) return
        val title = "导出手表健康数据"
        _busyTask.value = title
        scope.launch {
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

    fun runHealthPush() {
        if (_busyTask.value != null) return
        val title = "写入小米运动健康"
        _busyTask.value = title
        scope.launch {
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

    fun toggleHealthConnectSync(enabled: Boolean) {
        updateSyncConfig { it.copy(healthConnectSync = enabled) }
        if (enabled) {
            scope.launch {
                val status = withContext(Dispatchers.IO) { container.healthConnectSink.inspectStatus() }
                _healthBridge.update { current ->
                    current.copy(
                        healthConnectAvailable = status.isSdkAvailable,
                        healthConnectGrantedCount = status.grantedCount,
                        healthConnectTotalPermissions = status.totalPermissions,
                        lastHealthConnectResult = status.lastSyncSummary,
                        lastHealthConnectOk = status.lastSyncOk,
                        lastHealthConnectAt = status.lastSyncAtMs,
                    )
                }
                if (status.isSdkAvailable && !status.hasAnyWritePermission) {
                    requestHealthConnectPermissions()
                }
            }
        }
    }

    fun requestHealthConnectPermissions() {
        emitEffect(
            AppUiEffect.RequestHealthConnectPermissions(
                permissions = HealthConnectMapper.ALL_WRITE_PERMISSIONS,
            ),
        )
    }

    fun onHealthConnectPermissionsResult(granted: Set<String>) {
        val total = HealthConnectMapper.ALL_WRITE_PERMISSIONS.size
        val grantedCount = granted.count { it in HealthConnectMapper.ALL_WRITE_PERMISSIONS }
        _healthBridge.update { current ->
            current.copy(
                healthConnectAvailable = true,
                healthConnectGrantedCount = grantedCount,
                healthConnectTotalPermissions = total,
            )
        }
        if (grantedCount > 0) {
            emitMessage("已授予 Health Connect $grantedCount/$total 项写入权限")
        } else {
            emitMessage("尚未授予 Health Connect 写入权限", isError = true)
        }
        refreshHealthSummary()
    }

    fun runHealthConnectPush() {
        if (_busyTask.value != null) {
            return
        }
        val title = "写入 Health Connect"
        _busyTask.value = title
        scope.launch {
            val result = withContext(Dispatchers.IO) { healthBridgeRepository.pushToHealthConnect() }
            _busyTask.value = null
            if (result.ok) {
                emitMessage(result.summary)
            } else {
                _failureDialog.value = TaskFailure(title, result.detail)
            }
            refreshHealthSummary()
        }
    }

    private fun notifyWatchCameraOobeSync() {
        for (pkg in PackageNames.PLUGIN_PACKAGES) {
            try {
                container.cameraBridgeController.pushStateToPlugin(
                    pluginPackage = pkg,
                    command = MediaBridgeContract.EVT_ENABLE_WATCH_APP,
                    value = System.currentTimeMillis().toString(),
                )
            } catch (_: Throwable) {
                try {
                    BridgeBroadcasts.send(
                        appContext,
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
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    private fun emitIntent(fallbackMessage: String, launcher: (Context) -> Boolean) {
        emitEffect(AppUiEffect.LaunchIntent(action = launcher, fallbackMessage = fallbackMessage))
    }

    private fun WifiSyncStatus.toUiState(isSyncing: Boolean): WifiSyncUiState = WifiSyncUiState(
        isSyncing = isSyncing,
        lastResultText = lastMessage.takeIf { it.isNotBlank() },
        lastSyncedCount = lastNetworkCount,
        lastSyncedAt = lastSyncAtMs,
        lastSuccess = lastSuccess,
    )
}
