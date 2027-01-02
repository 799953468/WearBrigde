package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import android.os.Process
import android.util.Log
import android.widget.Toast
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.contract.AutomationActions
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.contract.TriState
import com.alfred.wearbridge.core.dnd.DndApplyResult
import com.alfred.wearbridge.core.dnd.DndController
import com.alfred.wearbridge.core.dnd.WearingMuteController
import com.alfred.wearbridge.core.dnd.WearingMuteResult
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.telemetry.WatchBatterySample
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.data.apk.WatchApkRepository
import com.alfred.wearbridge.data.camera.CameraBridgeController
import com.alfred.wearbridge.data.camera.CameraCommandCallResult
import com.alfred.wearbridge.data.compat.CompatReportValidator
import com.alfred.wearbridge.data.compat.CompatRepository
import com.alfred.wearbridge.data.compat.CompatScanOrchestrator
import com.alfred.wearbridge.data.compat.CompatScanScheduler
import com.alfred.wearbridge.data.compat.IncomingCompatReport
import com.alfred.wearbridge.data.compat.TargetPackageLabels
import com.alfred.wearbridge.data.compat.ValidatedCompatReport
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.health.HealthSyncScheduler
import com.alfred.wearbridge.data.recorder.VoiceRecorderBridge
import com.alfred.wearbridge.data.wifi.WifiSyncRepository
import com.alfred.wearbridge.tile.WatchStatusTileService
import com.alfred.wearbridge.widget.WatchTelemetryWidgetProvider

/**
 * Processes explicit IPC broadcasts received by `BridgeReceiver` from hooked processes or debug
 * simulations, and emits standard implicit automation broadcasts for Tasker/MacroDroid/etc.
 */
class BridgeEventProcessor(
    private val configRepository: ConfigRepository,
    private val syncStatusStore: SyncStatusStore,
    private val eventLogStore: EventLogStore,
    private val healthSyncScheduler: HealthSyncScheduler? = null,
    private val watchTelemetryStore: WatchTelemetryStore? = null,
    private val watchTelemetryNotifier: WatchTelemetryNotifier? = null,
    private val watchExternalPublishers: WatchExternalPublishers? = null,
    private val wearingMuteController: WearingMuteController? = null,
    private val wifiSyncRepository: WifiSyncRepository? = null,
    private val watchApkRepository: WatchApkRepository? = null,
    private val cameraBridgeController: CameraBridgeController? = null,
    private val voiceRecorderBridge: VoiceRecorderBridge? = null,
    private val compatRepository: CompatRepository? = null,
    private val compatScanOrchestrator: CompatScanOrchestrator? = null,
    private val compatScanScheduler: CompatScanScheduler? = null,
    private val capabilitiesProvider: (() -> DeviceCapabilities)? = null,
) {

    fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BridgeActions.SLEEP_CHANGED -> onFallbackSleepChanged(context, intent)
            BridgeActions.EVENT -> onHookEvent(context, intent)
            HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> onHealthDumpReady(intent)
            BridgeActions.WATCH_TELEMETRY -> onWatchTelemetry(context, intent)
            BridgeActions.WATCH_DISCONNECT_ALERT -> onWatchDisconnectAlert(context, intent)
            BridgeActions.WATCH_WEARING_CHANGED -> onWatchWearingChanged(context, intent)
            BridgeActions.WATCH_THEATER_MODE -> onWatchTheaterMode(context, intent)
            BridgeActions.WIFI_SYNC_RESULT -> onWifiSyncResult(intent)
            BridgeActions.WATCH_APK_INSTALL_RESULT -> onWatchApkInstallResult(intent)
            MediaBridgeContract.ACTION_CAMERA_COMMAND -> onCameraCommand(intent)
            MediaBridgeContract.ACTION_RECORDER_FILE_RECEIVED -> onRecorderFileReceived(intent)
            Intent.ACTION_SCREEN_ON -> onScreenInteractiveChanged(screenOn = true)
            Intent.ACTION_SCREEN_OFF -> onScreenInteractiveChanged(screenOn = false)
        }
    }

    /** Schedules an asynchronous background push to the active health sink when auto-sync is effectively enabled. */
    fun onHealthDumpReady(intent: Intent) {
        val config = configRepository.currentSyncConfig()
        val effectiveAutoSync = capabilitiesProvider?.invoke()?.let { caps ->
            EffectiveConfig(config, caps).healthAutoSync
        } ?: (config.miHealthSync && config.healthAutoSync)
        if (!effectiveAutoSync) return
        val dumpedAt = intent.getStringExtra(HealthBridgeContract.EXTRA_DUMPED_AT)
        healthSyncScheduler?.scheduleHandoff(dumpedAt)
    }

    /**
     * Validates and processes an explicit `ACTION_HOOK_COMPAT_REPORT` broadcast from a hooked
     * process (install summary, runtime circuit-breaker fault, or cold-boot cache miss).
     */
    fun onHookCompatReport(context: Context, incoming: IncomingCompatReport) {
        val pm = context.applicationContext.packageManager
        val validated = CompatReportValidator.validate(
            incoming = incoming,
            selfUid = Process.myUid(),
            resolvePackageUid = { pkg ->
                try {
                    pm.getPackageUid(pkg, 0)
                } catch (_: Throwable) {
                    null
                }
            },
            resolveCurrentFastKey = { pkg ->
                compatScanOrchestrator?.computeCurrentFastKey(pkg)
            },
        )

        when (validated) {
            is ValidatedCompatReport.Rejected -> {
                Log.w(PackageNames.LOG_TAG, "Rejected compat report: ${validated.reason}")
            }

            is ValidatedCompatReport.InstallSummary -> {
                compatRepository?.recordInstallSummary(
                    packageName = validated.packageName,
                    processName = validated.processName,
                    fastKey = validated.fastKey,
                    timestampMs = validated.timestampMs,
                    payload = validated.payload,
                )
            }

            is ValidatedCompatReport.RuntimeFault -> {
                compatRepository?.recordRuntimeFault(
                    packageName = validated.packageName,
                    processName = validated.processName,
                    fastKey = validated.fastKey,
                    timestampMs = validated.timestampMs,
                    payload = validated.payload,
                )
                if (validated.payload.tripped && configRepository.currentSyncConfig().reportEvents) {
                    val pkgLabel = TargetPackageLabels.displayName(validated.packageName)
                    eventLogStore.add(
                        message = "$pkgLabel Hook 单元 ${validated.payload.unitId} 运行异常已自动熔断（${validated.payload.errorClass.substringAfterLast('.')}）",
                        direction = SyncDirection.SYSTEM,
                        time = validated.timestampMs,
                    )
                }
            }

            is ValidatedCompatReport.CacheMiss -> {
                compatScanScheduler?.schedulePackageScan(validated.packageName, force = false)
                    ?: compatScanOrchestrator?.launchScanPackage(validated.packageName, force = false)
            }
        }
    }

    /** Re-evaluates wearing-state notification auto-mute when phone screen turns on or off. */
    fun onScreenInteractiveChanged(screenOn: Boolean) {
        val controller = wearingMuteController ?: return
        val config = configRepository.currentSyncConfig()
        val telemetry = watchTelemetryStore?.current() ?: WatchTelemetryState()
        val result = controller.evaluateAndApply(
            config = config,
            isWearing = telemetry.isWearing,
            isConnected = !telemetry.isDisconnected,
            screenOnOverride = screenOn,
        )
        logWearingMuteTransition(result, config.reportEvents)
    }

    /** Fallback DND path when the watch plugin lacks notification policy access (or debug sim). */
    private fun onFallbackSleepChanged(context: Context, intent: Intent) {
        if (!intent.hasExtra(BridgeActions.EXTRA_SLEEPING)) return
        val sleeping = intent.getBooleanExtra(BridgeActions.EXTRA_SLEEPING, false)
        val config = configRepository.currentSyncConfig()
        if (!config.syncEnabled) return

        val result = DndController.apply(context, sleeping, config)
        syncStatusStore.updateFallback(sleeping, result)

        val message = when (result) {
            DndApplyResult.TURNED_ON -> "备用链路：已开启手机勿扰（${config.dndLevel.label}）"
            DndApplyResult.TURNED_OFF -> "备用链路：已关闭手机勿扰"
            DndApplyResult.UNCHANGED -> "备用链路：勿扰状态无需改变"
            DndApplyResult.NO_ACCESS -> "备用链路：本应用没有勿扰权限，无法切换"
        }
        if (config.reportEvents) {
            eventLogStore.add(
                message = message,
                direction = SyncDirection.WATCH_TO_PHONE,
                kind = StatusKind.WATCH_TO_PHONE,
            )
        }
        if (config.syncToast && result != DndApplyResult.UNCHANGED) {
            showSyncToast(context, message)
        }
        emitAutomation(context, AutomationActions.SLEEP_STATE_CHANGED, "sleep_state") {
            putExtra(AutomationActions.EXTRA_ENABLED, sleeping)
        }
    }

    private fun onHookEvent(context: Context, intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val kind = StatusKind.fromName(intent.getStringExtra(BridgeActions.EXTRA_KIND))
        if (kind != null) {
            syncStatusStore.updateFromHook(
                kind = kind,
                time = time,
                version = intent.getStringExtra(BridgeActions.EXTRA_VERSION),
                bedtime = intent.getIntExtra(BridgeActions.EXTRA_BEDTIME, TriState.UNKNOWN),
                watchDnd = intent.getIntExtra(BridgeActions.EXTRA_WATCH_DND, TriState.UNKNOWN),
                sleeping = intent.getBooleanExtra(BridgeActions.EXTRA_SLEEPING, false),
                result = intent.getStringExtra(BridgeActions.EXTRA_RESULT),
                viaApp = intent.getBooleanExtra(BridgeActions.EXTRA_VIA_APP, false),
            )
        }
        if (kind == StatusKind.WATCH_TO_PHONE && intent.hasExtra(BridgeActions.EXTRA_SLEEPING)) {
            emitAutomation(context, AutomationActions.SLEEP_STATE_CHANGED, "sleep_state", time) {
                putExtra(
                    AutomationActions.EXTRA_ENABLED,
                    intent.getBooleanExtra(BridgeActions.EXTRA_SLEEPING, false),
                )
            }
        }
        val message = intent.getStringExtra(BridgeActions.EXTRA_MESSAGE) ?: return
        val config = configRepository.currentSyncConfig()
        if (config.reportEvents) {
            eventLogStore.add(
                message = message,
                direction = SyncDirection.fromStatusKind(kind),
                kind = kind,
                time = time,
            )
        }
        if (config.syncToast && (kind == StatusKind.WATCH_TO_PHONE || kind == StatusKind.PHONE_TO_WATCH)) {
            showSyncToast(context, message)
        }
    }

    private fun onWatchTelemetry(context: Context, intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val config = configRepository.currentSyncConfig()
        val store = watchTelemetryStore ?: return

        val sample = WatchBatterySample(
            batteryLevel = intent.getIntExtra(BridgeActions.EXTRA_BATTERY_LEVEL, -1),
            chargingState = WatchChargingState.fromSamsung(
                intent.getIntExtra(BridgeActions.EXTRA_CHARGING_STATE, -1),
            ),
            remainingTimeMs = intent.getIntExtra(BridgeActions.EXTRA_REMAINING_TIME_MS, -1),
            remainingTimeInPsmMs = intent.getIntExtra(BridgeActions.EXTRA_REMAINING_TIME_PSM_MS, -1),
            isPsm = if (intent.hasExtra(BridgeActions.EXTRA_IS_PSM)) {
                intent.getBooleanExtra(BridgeActions.EXTRA_IS_PSM, false)
            } else {
                null
            },
            isProtectedFully = intent.getBooleanExtra(BridgeActions.EXTRA_IS_PROTECTED_FULL, false),
            connectionType = WatchConnectionType.fromSamsung(
                intent.getIntExtra(BridgeActions.EXTRA_CONNECTION_TYPE, -1),
            ),
            deviceId = intent.getStringExtra(BridgeActions.EXTRA_DEVICE_ID),
            deviceName = intent.getStringExtra(BridgeActions.EXTRA_DEVICE_NAME),
            nodeId = intent.getStringExtra(BridgeActions.EXTRA_NODE_ID),
        )

        val transition = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = store.current(),
            sample = sample,
            config = config,
            nowMs = time,
        )
        store.save(transition.nextState)
        watchTelemetryNotifier?.applyTransition(transition)
        watchExternalPublishers?.publish(transition.nextState, config)
        refreshExternalWatchSurfaces(context)

        // Never leave the phone muted when the watch disconnects.
        if (transition.nextState.isDisconnected) {
            val muteResult = wearingMuteController?.forceRestoreIfMuted()
            if (muteResult != null) {
                logWearingMuteTransition(muteResult, config.reportEvents, time)
            }
        }

        if (transition.triggerFullChargeAlert) {
            val (title, _) = WatchTelemetryPolicy.buildFullChargeCopy(transition.nextState)
            if (config.reportEvents) {
                eventLogStore.add(
                    message = title,
                    direction = SyncDirection.WATCH_TO_PHONE,
                    time = time,
                )
            }
            emitAutomation(context, AutomationActions.WATCH_BATTERY_FULL, "battery_full", time) {
                putExtra(AutomationActions.EXTRA_BATTERY_LEVEL, transition.nextState.batteryLevel)
                putExtra(AutomationActions.EXTRA_PROTECTED_FULL, transition.nextState.isProtectedFully)
            }
        }

        if (transition.triggerDisconnectAlert) {
            if (config.reportEvents) {
                eventLogStore.add(
                    message = "手表连接已断开，已发送断连提醒",
                    direction = SyncDirection.WATCH_TO_PHONE,
                    time = time,
                )
            }
        }

        when (val conn = transition.connectionChangedTo) {
            WatchConnectionType.DISCONNECTED -> {
                emitAutomation(context, AutomationActions.WATCH_DISCONNECTED, "disconnected", time) {
                    putExtra(AutomationActions.EXTRA_CONNECTION_TYPE, conn.name)
                }
            }
            WatchConnectionType.BLUETOOTH, WatchConnectionType.CLOUD -> {
                if (config.reportEvents) {
                    eventLogStore.add(
                        message = "手表已重新连接（${conn.label}）",
                        direction = SyncDirection.SYSTEM,
                        time = time,
                    )
                }
                emitAutomation(context, AutomationActions.WATCH_CONNECTED, "connected", time) {
                    putExtra(AutomationActions.EXTRA_CONNECTION_TYPE, conn.name)
                }
            }
            WatchConnectionType.UNKNOWN, null -> Unit
        }

        transition.psmChangedTo?.let { psmOn ->
            emitAutomation(context, AutomationActions.WATCH_PSM_CHANGED, "psm_changed", time) {
                putExtra(AutomationActions.EXTRA_ENABLED, psmOn)
            }
        }
    }

    private fun onWatchDisconnectAlert(context: Context, intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val config = configRepository.currentSyncConfig()
        val store = watchTelemetryStore ?: return

        val transition = WatchTelemetryPolicy.evaluateExplicitDisconnectAlert(
            previous = store.current(),
            config = config,
            nowMs = time,
        )
        store.save(transition.nextState)
        watchTelemetryNotifier?.applyTransition(transition)
        watchExternalPublishers?.publish(transition.nextState, config)
        refreshExternalWatchSurfaces(context)

        wearingMuteController?.forceRestoreIfMuted()?.let { result ->
            logWearingMuteTransition(result, config.reportEvents, time)
        }

        if (transition.triggerDisconnectAlert && config.reportEvents) {
            eventLogStore.add(
                message = "收到手表断连告警，已提醒手机",
                direction = SyncDirection.WATCH_TO_PHONE,
                time = time,
            )
        }
        emitAutomation(context, AutomationActions.WATCH_DISCONNECTED, "disconnected", time) {
            putExtra(AutomationActions.EXTRA_CONNECTION_TYPE, WatchConnectionType.DISCONNECTED.name)
        }
    }

    private fun onWatchWearingChanged(context: Context, intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val config = configRepository.currentSyncConfig()
        val hasWearing = intent.hasExtra(BridgeActions.EXTRA_WEARING)
        val hasWristSetting = intent.hasExtra(BridgeActions.EXTRA_WRIST_DETECTION_ENABLED)
        val wearing = if (hasWearing) intent.getBooleanExtra(BridgeActions.EXTRA_WEARING, false) else null
        val wristEnabled = if (hasWristSetting) {
            intent.getBooleanExtra(BridgeActions.EXTRA_WRIST_DETECTION_ENABLED, false)
        } else {
            null
        }
        val nodeId = intent.getStringExtra(BridgeActions.EXTRA_NODE_ID)

        val updated = watchTelemetryStore?.updateWearing(
            isWearing = wearing,
            wristDetectionEnabled = wristEnabled,
            nodeId = nodeId,
            nowMs = time,
        ) ?: WatchTelemetryState(isWearing = wearing, wristDetectionEnabled = wristEnabled)
        refreshExternalWatchSurfaces(context)

        if (hasWearing && wearing != null) {
            val muteResult = wearingMuteController?.evaluateAndApply(
                config = config,
                isWearing = wearing,
                isConnected = !updated.isDisconnected,
            )
            if (muteResult != null) {
                logWearingMuteTransition(muteResult, config.reportEvents, time)
            }
            emitAutomation(context, AutomationActions.WEARING_STATE_CHANGED, "wearing_state", time) {
                putExtra(AutomationActions.EXTRA_ENABLED, wearing)
            }
        }
    }

    private fun onWatchTheaterMode(context: Context, intent: Intent) {
        if (!intent.hasExtra(BridgeActions.EXTRA_THEATER_MODE)) return
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val enabled = intent.getBooleanExtra(BridgeActions.EXTRA_THEATER_MODE, false)
        val config = configRepository.currentSyncConfig()

        watchTelemetryStore?.updateTheaterMode(enabled = enabled, nowMs = time)
        refreshExternalWatchSurfaces(context)

        val status = syncStatusStore.status.value
        val isWatchSleeping = status.watchBedtimeState == true
        val result = wearingMuteController?.applyTheaterMode(
            config = config,
            theaterModeOn = enabled,
            isWatchSleeping = isWatchSleeping,
        ) ?: DndApplyResult.UNCHANGED

        if (config.theaterModeSync && config.reportEvents) {
            val message = when (result) {
                DndApplyResult.TURNED_ON ->
                    "手表开启影院模式，已开启手机勿扰（${config.dndLevel.label}）"
                DndApplyResult.TURNED_OFF ->
                    "手表关闭影院模式，已恢复手机勿扰"
                DndApplyResult.NO_ACCESS ->
                    "手表${if (enabled) "开启" else "关闭"}影院模式，应用无勿扰权限，无法切换"
                DndApplyResult.UNCHANGED ->
                    "手表${if (enabled) "开启" else "关闭"}影院模式（勿扰状态保持不变）"
            }
            eventLogStore.add(
                message = message,
                direction = SyncDirection.WATCH_TO_PHONE,
                time = time,
            )
            if (config.syncToast && result != DndApplyResult.UNCHANGED) {
                showSyncToast(context, message)
            }
        }

        emitAutomation(context, AutomationActions.THEATER_MODE_CHANGED, "theater_mode", time) {
            putExtra(AutomationActions.EXTRA_ENABLED, enabled)
        }
    }

    private fun refreshExternalWatchSurfaces(context: Context) {
        WatchTelemetryWidgetProvider.requestUpdate(context)
        WatchStatusTileService.requestListeningUpdate(context)
    }

    private fun onWifiSyncResult(intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val success = intent.getBooleanExtra(BridgeActions.EXTRA_WIFI_SUCCESS, false)
        val count = intent.getIntExtra(BridgeActions.EXTRA_WIFI_NETWORK_COUNT, 0)
        val targetCount = intent.getIntExtra(BridgeActions.EXTRA_WIFI_TARGET_COUNT, 0)
        val detail = intent.getStringExtra(BridgeActions.EXTRA_MESSAGE)

        wifiSyncRepository?.recordPluginResult(
            success = success,
            networkCount = count,
            targetCount = targetCount,
            detail = detail,
            timeMs = time,
        )
        if (configRepository.currentSyncConfig().reportEvents && !detail.isNullOrBlank()) {
            eventLogStore.add(
                message = detail,
                direction = SyncDirection.PHONE_TO_WATCH,
                time = time,
            )
        }
    }

    private fun onWatchApkInstallResult(intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val stage = WatchApkPushStage.fromName(intent.getStringExtra(BridgeActions.EXTRA_APK_STAGE))
        val success = if (intent.hasExtra(BridgeActions.EXTRA_APK_SUCCESS)) {
            intent.getBooleanExtra(BridgeActions.EXTRA_APK_SUCCESS, false)
        } else {
            when (stage) {
                WatchApkPushStage.SENT -> true
                WatchApkPushStage.FAILED -> false
                else -> null
            }
        }
        val transport = WatchApkTransport.fromName(intent.getStringExtra(BridgeActions.EXTRA_APK_TRANSPORT))
        val appName = intent.getStringExtra(BridgeActions.EXTRA_APK_APP_NAME)
        val packageName = intent.getStringExtra(BridgeActions.EXTRA_APK_PACKAGE_NAME)
        val fileName = intent.getStringExtra(BridgeActions.EXTRA_APK_FILE_NAME)
        val detail = intent.getStringExtra(BridgeActions.EXTRA_MESSAGE)
        val sourcePlugin = intent.getStringExtra(BridgeActions.EXTRA_SOURCE)
        val pushId = intent.getStringExtra(BridgeActions.EXTRA_APK_PUSH_ID)

        val applied = watchApkRepository?.recordPluginResult(
            stage = stage,
            success = success,
            transport = transport,
            appName = appName,
            packageName = packageName,
            fileName = fileName,
            detail = detail,
            timeMs = time,
            sourcePlugin = sourcePlugin,
            pushId = pushId,
        ) ?: true
        val logMessage = watchApkRepository?.currentStatus()?.lastMessage?.takeIf { it.isNotBlank() } ?: detail
        if (applied &&
            configRepository.currentSyncConfig().reportEvents &&
            !logMessage.isNullOrBlank() &&
            (stage == WatchApkPushStage.SENT || stage == WatchApkPushStage.FAILED)
        ) {
            eventLogStore.add(
                message = logMessage,
                direction = SyncDirection.PHONE_TO_WATCH,
                time = time,
            )
        }
    }

    /** Routes an incoming Watch Camera Controller command from `BridgeReceiver` to [CameraBridgeController]. */
    fun onCameraCommand(intent: Intent) {
        val config = configRepository.currentSyncConfig()
        if (!config.cameraControllerEnabled) {
            return
        }
        val command = intent.getStringExtra(MediaBridgeContract.EXTRA_COMMAND)?.trim().orEmpty()
        if (command.isEmpty()) {
            return
        }
        val value = intent.getStringExtra(MediaBridgeContract.EXTRA_VALUE).orEmpty()
        val pluginPackage = intent.getStringExtra(MediaBridgeContract.EXTRA_PLUGIN_PACKAGE).orEmpty()
        val watchBtMac = intent.getStringExtra(MediaBridgeContract.EXTRA_WATCH_BT_MAC)
        val watchAppVersion = intent.getStringExtra(MediaBridgeContract.EXTRA_WATCH_APP_VERSION)
        val watchMirroringType = intent.getStringExtra(MediaBridgeContract.EXTRA_WATCH_MIRRORING_TYPE)

        if (config.reportEvents) {
            recordCameraCommandEvent(command, value)
        }
        cameraBridgeController?.handleCameraCommandAndAwait(
            command = command,
            value = value,
            pluginPackage = pluginPackage,
            watchBtMac = watchBtMac,
            watchAppVersion = watchAppVersion,
            watchMirroringType = watchMirroringType,
        )
    }

    /**
     * Routes an incoming Watch Camera Controller command from `BridgeCommandProvider` synchronous
     * Binder IPC and returns immediate watch state replies in the same call.
     */
    fun onCameraCommandFromProvider(
        command: String,
        value: String,
        pluginPackage: String,
        watchBtMac: String?,
        watchAppVersion: String? = null,
        watchMirroringType: String? = null,
        replyMessenger: Messenger? = null,
    ): CameraCommandCallResult {
        val config = configRepository.currentSyncConfig()
        if (!config.cameraControllerEnabled) {
            return CameraCommandCallResult(handled = true, replies = emptyList())
        }
        val cleanCmd = command.trim()
        if (cleanCmd.isEmpty()) {
            return CameraCommandCallResult(handled = false)
        }
        if (config.reportEvents) {
            recordCameraCommandEvent(cleanCmd, value)
        }
        val controller = cameraBridgeController ?: return CameraCommandCallResult(handled = false)
        return controller.handleCameraCommandForProvider(
            command = cleanCmd,
            value = value,
            pluginPackage = pluginPackage,
            watchBtMac = watchBtMac,
            watchAppVersion = watchAppVersion,
            watchMirroringType = watchMirroringType,
            replyMessenger = replyMessenger,
        )
    }

    /**
     * Routes an out-of-process notification from the `uid 2000` preview daemon indicating that
     * the phone camera app left the foreground and preview streaming has been stopped.
     */
    fun onCameraPreviewStoppedFromProvider(
        sessionGeneration: Long,
        pluginPackage: String?,
        reason: String,
    ): Boolean {
        val controller = cameraBridgeController ?: return false
        return controller.handlePreviewStoppedByBackground(
            sessionGeneration = sessionGeneration,
            pluginPackage = pluginPackage,
            reason = reason,
        )
    }

    private fun recordCameraCommandEvent(command: String, value: String) {
        val detail = if (value.isBlank()) {
            "手表相机指令：$command"
        } else {
            "手表相机指令：$command ($value)"
        }
        eventLogStore.add(
            message = detail,
            direction = SyncDirection.WATCH_TO_PHONE,
        )
    }

    /** Routes a received Watch Voice Recorder file notification to [VoiceRecorderBridge]. */
    fun onRecorderFileReceived(intent: Intent) {
        val config = configRepository.currentSyncConfig()
        val effective = capabilitiesProvider?.invoke()?.let { caps ->
            EffectiveConfig(config, caps)
        }
        val effectiveAutoArchive = effective?.voiceRecorderAutoArchive ?: config.voiceRecorderMiImport
        val targetDir = effective?.resolvedVoiceRecorderExportDir
            ?: config.voiceRecorderExportDir.trim().ifEmpty { MediaBridgeContract.DEFAULT_MI_SOUND_RECORDER_DIR }
        if (!config.voiceRecorderEnhanceEnabled && !effectiveAutoArchive) return
        val sourcePath = intent.getStringExtra(MediaBridgeContract.EXTRA_SOURCE_PATH)?.trim().orEmpty()
        val fileName = intent.getStringExtra(MediaBridgeContract.EXTRA_FILE_NAME)?.trim().orEmpty()
        if (sourcePath.isEmpty() || fileName.isEmpty()) return

        voiceRecorderBridge?.handleReceivedRecording(
            sourcePath = sourcePath,
            fileName = fileName,
            importToMi = effectiveAutoArchive,
            targetDirOverride = targetDir,
        )
        if (config.reportEvents) {
            val suffix = if (effectiveAutoArchive) "，已归档至 $targetDir" else ""
            eventLogStore.add(
                message = "收到手表录音：$fileName$suffix",
                direction = SyncDirection.WATCH_TO_PHONE,
            )
        }
    }

    private fun logWearingMuteTransition(
        result: WearingMuteResult,
        reportEvents: Boolean,
        time: Long = System.currentTimeMillis(),
    ) {
        if (!reportEvents) return
        val message = when (result) {
            WearingMuteResult.MUTED -> "佩戴手表且手机熄屏，已自动静音手机通知音"
            WearingMuteResult.RESTORED -> "已自动恢复手机通知音量"
            WearingMuteResult.UNCHANGED, WearingMuteResult.FAILED -> return
        }
        eventLogStore.add(
            message = message,
            direction = SyncDirection.WATCH_TO_PHONE,
            time = time,
        )
    }

    private fun emitAutomation(
        context: Context,
        specificAction: String,
        eventType: String,
        timeMs: Long = System.currentTimeMillis(),
        fill: Intent.() -> Unit = {},
    ) {
        try {
            val specific = Intent(specificAction).apply {
                putExtra(AutomationActions.EXTRA_EVENT_TYPE, eventType)
                putExtra(AutomationActions.EXTRA_TIMESTAMP, timeMs)
                fill()
            }
            context.applicationContext.sendBroadcast(specific)

            val generic = Intent(AutomationActions.WATCH_EVENT).apply {
                putExtra(AutomationActions.EXTRA_EVENT_TYPE, eventType)
                putExtra(AutomationActions.EXTRA_TIMESTAMP, timeMs)
                fill()
            }
            context.applicationContext.sendBroadcast(generic)
        } catch (_: Throwable) {
            // Automation broadcasts are best-effort; never crash event processing.
        }
    }

    private fun showSyncToast(context: Context, message: String) {
        val appContext = context.applicationContext
        val show = Runnable {
            try {
                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            } catch (_: Throwable) {
                // Background toast may fail on restricted contexts; ignore silently.
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            show.run()
        } else {
            try {
                Handler(Looper.getMainLooper()).post(show)
            } catch (_: Throwable) {
            }
        }
    }
}
