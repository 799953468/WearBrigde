package com.alfred.wearbridge.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.dnd.WearingMuteController
import com.alfred.wearbridge.data.apk.WatchApkRepository
import com.alfred.wearbridge.data.camera.CameraBridgeController
import com.alfred.wearbridge.data.compat.AndroidTargetPackageCatalog
import com.alfred.wearbridge.data.compat.ApkScannerEngine
import com.alfred.wearbridge.data.compat.CompatRemoteStore
import com.alfred.wearbridge.data.compat.CompatRepository
import com.alfred.wearbridge.data.compat.CompatScanOrchestrator
import com.alfred.wearbridge.data.compat.CompatScanScheduler
import com.alfred.wearbridge.data.compat.DefaultApkAccessProvider
import com.alfred.wearbridge.data.compat.DexKitQueryEngine
import com.alfred.wearbridge.data.compat.PackageChangeReceiver
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.config.RemoteConfigPublisher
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
import com.alfred.wearbridge.data.update.WatchPluginUpdateRepository
import com.alfred.wearbridge.data.watchlink.WatchPluginRepository
import com.alfred.wearbridge.data.wifi.WifiSyncRepository
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.io.File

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
    val targetPackageCatalog: AndroidTargetPackageCatalog = AndroidTargetPackageCatalog(appContext)
    val compatRemoteStore: CompatRemoteStore = CompatRemoteStore.create(appContext)
    val compatRepository: CompatRepository = CompatRepository(
        remoteStore = compatRemoteStore,
        packageCatalog = targetPackageCatalog,
        registryProvider = { WearBridgeHookCatalog.registry },
        configProvider = { configRepository.currentSyncConfig() },
    )
    private val compatApkAccessProvider: DefaultApkAccessProvider = DefaultApkAccessProvider(
        stagingRootDir = File(appContext.cacheDir, "compat_scan"),
        appUid = appContext.applicationInfo.uid,
        shell = shell,
    )
    private val compatScannerEngine: ApkScannerEngine = ApkScannerEngine(
        registry = WearBridgeHookCatalog.registry,
        dexQueryEngine = DexKitQueryEngine(),
        apkAccessProvider = compatApkAccessProvider,
        moduleVersionCode = BuildConfig.VERSION_CODE,
        androidSdkInt = Build.VERSION.SDK_INT,
    )
    val compatScanScheduler: CompatScanScheduler = CompatScanScheduler(appContext)
    val compatScanOrchestrator: CompatScanOrchestrator = CompatScanOrchestrator(
        repository = compatRepository,
        scannerEngine = compatScannerEngine,
        packageCatalog = targetPackageCatalog,
        apkAccessProvider = compatApkAccessProvider,
        moduleVersionCode = BuildConfig.VERSION_CODE,
        androidSdkInt = Build.VERSION.SDK_INT,
        registryProvider = { WearBridgeHookCatalog.registry },
    )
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
        compatRepository = compatRepository,
        compatScanOrchestrator = compatScanOrchestrator,
        compatScanScheduler = compatScanScheduler,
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
    val watchPluginUpdateRepository: WatchPluginUpdateRepository = WatchPluginUpdateRepository(appContext)
    val watchPluginUpdateDownloader: UpdateDownloader = UpdateDownloader(
        context = appContext,
        dirName = UpdateDownloader.WATCH_PLUGIN_UPDATES_DIR_NAME,
        filePrefix = UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX,
    )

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
            compatRepository.refreshState(SyncConfig.from(prefs))
        }

    private val packageChangeReceiver = PackageChangeReceiver(
        onScanPackage = { pkg -> compatScanOrchestrator.launchScanPackage(pkg, force = false) },
        onRemovePackage = { pkg -> compatRepository.recordPackageRemoved(pkg) },
    )

    private val compatServiceObserver = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            compatScanOrchestrator.onXposedServiceBound(service)
        }

        override fun onServiceDied(service: XposedService) {
            compatScanOrchestrator.onXposedServiceDied()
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
            appContext.registerReceiver(
                packageChangeReceiver,
                PackageChangeReceiver.intentFilter(),
                Context.RECEIVER_EXPORTED,
            )
        } catch (_: Throwable) {
        }
        try {
            SyncConfig.sharedPrefs(appContext)
                .registerOnSharedPreferenceChangeListener(wearingMuteConfigListener)
        } catch (_: Throwable) {
        }
        RemoteConfigPublisher.addServiceObserver(compatServiceObserver)
        compatScanScheduler.ensurePeriodicSweep()
        compatScanOrchestrator.launchStaleSweep(force = false)
    }
}
