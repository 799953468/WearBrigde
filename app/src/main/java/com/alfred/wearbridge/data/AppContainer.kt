package com.alfred.wearbridge.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.dnd.WearingMuteController
import com.alfred.wearbridge.data.apk.WatchApkRepository
import com.alfred.wearbridge.data.camera.CameraBridgeController
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.environment.EnvironmentRepository
import com.alfred.wearbridge.data.health.HealthBridgeRepository
import com.alfred.wearbridge.data.health.HealthSyncScheduler
import com.alfred.wearbridge.data.keepalive.KeepAliveRepository
import com.alfred.wearbridge.data.keepalive.KeepAliveScheduler
import com.alfred.wearbridge.data.recorder.VoiceRecorderBridge
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.SystemGateway
import com.alfred.wearbridge.data.telemetry.BridgeEventProcessor
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.alfred.wearbridge.data.telemetry.SyncStatusStore
import com.alfred.wearbridge.data.telemetry.WatchExternalPublishers
import com.alfred.wearbridge.data.telemetry.WatchTelemetryNotifier
import com.alfred.wearbridge.data.telemetry.WatchTelemetryStore
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInstaller
import com.alfred.wearbridge.data.update.UpdateRepository
import com.alfred.wearbridge.data.watchlink.WatchPluginRepository
import com.alfred.wearbridge.data.wifi.WifiSyncRepository

/**
 * Lightweight manual dependency container owned by `WearBridgeApp`.
 *
 * Keeps all companion-app repositories and gateways as singletons without reflection or DI codegen.
 */
class AppContainer(
    context: Context,
    val shell: ShellExecutor = RootShell,
) {
    private val appContext = context.applicationContext

    val systemGateway: SystemGateway = SystemGateway(appContext, shell)
    val configRepository: ConfigRepository = ConfigRepository(appContext)
    val eventLogStore: EventLogStore = EventLogStore(appContext)
    val syncStatusStore: SyncStatusStore = SyncStatusStore(appContext)
    val watchTelemetryStore: WatchTelemetryStore = WatchTelemetryStore(appContext)
    val watchTelemetryNotifier: WatchTelemetryNotifier = WatchTelemetryNotifier(appContext)
    val watchExternalPublishers: WatchExternalPublishers = WatchExternalPublishers(appContext, shell)
    val wearingMuteController: WearingMuteController = WearingMuteController(appContext)
    val wifiSyncRepository: WifiSyncRepository = WifiSyncRepository(
        context = appContext,
        shell = shell,
        eventLogStore = eventLogStore,
    )
    val watchApkRepository: WatchApkRepository = WatchApkRepository(
        context = appContext,
        eventLogStore = eventLogStore,
    )
    val cameraBridgeController: CameraBridgeController = CameraBridgeController(appContext, shell)
    val voiceRecorderBridge: VoiceRecorderBridge = VoiceRecorderBridge(appContext, shell)
    val healthSyncScheduler: HealthSyncScheduler = HealthSyncScheduler(appContext)
    val bridgeEventProcessor: BridgeEventProcessor = BridgeEventProcessor(
        configRepository = configRepository,
        syncStatusStore = syncStatusStore,
        eventLogStore = eventLogStore,
        healthSyncScheduler = healthSyncScheduler,
        watchTelemetryStore = watchTelemetryStore,
        watchTelemetryNotifier = watchTelemetryNotifier,
        watchExternalPublishers = watchExternalPublishers,
        wearingMuteController = wearingMuteController,
        wifiSyncRepository = wifiSyncRepository,
        watchApkRepository = watchApkRepository,
        cameraBridgeController = cameraBridgeController,
        voiceRecorderBridge = voiceRecorderBridge,
    )
    val environmentRepository: EnvironmentRepository = EnvironmentRepository(
        context = appContext,
        gateway = systemGateway,
    )
    val healthBridgeRepository: HealthBridgeRepository = HealthBridgeRepository(
        context = appContext,
        shell = shell,
        configRepository = configRepository,
        eventLogStore = eventLogStore,
    )
    val keepAliveRepository: KeepAliveRepository = KeepAliveRepository(
        context = appContext,
        shell = shell,
        eventLogStore = eventLogStore,
    )
    val keepAliveScheduler: KeepAliveScheduler = KeepAliveScheduler(appContext)
    val watchPluginRepository: WatchPluginRepository = WatchPluginRepository(
        context = appContext,
        eventLogStore = eventLogStore,
    )
    val updateRepository: UpdateRepository = UpdateRepository(configRepository)
    val updateDownloader: UpdateDownloader = UpdateDownloader(appContext)
    val updateInstaller: UpdateInstaller = UpdateInstaller(appContext)

    // Strong references prevent listener GC.
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> bridgeEventProcessor.onScreenInteractiveChanged(screenOn = true)
                Intent.ACTION_SCREEN_OFF -> bridgeEventProcessor.onScreenInteractiveChanged(screenOn = false)
            }
        }
    }

    private val wearingMuteConfigListener =
        SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
            if (key == SyncConfig.KEY_WEARING_AUTO_MUTE_PHONE &&
                !prefs.getBoolean(SyncConfig.KEY_WEARING_AUTO_MUTE_PHONE, false)
            ) {
                wearingMuteController.forceRestoreIfMuted()
            }
        }

    init {
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            appContext.registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } catch (_: Throwable) {
        }
        try {
            SyncConfig.sharedPrefs(appContext)
                .registerOnSharedPreferenceChangeListener(wearingMuteConfigListener)
        } catch (_: Throwable) {
        }
    }
}
