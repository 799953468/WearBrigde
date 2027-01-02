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
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.dnd.WearingMuteController
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.data.apk.WatchApkRepository
import com.alfred.wearbridge.data.camera.CameraBridgeController
import com.alfred.wearbridge.data.compat.AdaptationCatalogRepository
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
import com.alfred.wearbridge.data.diagnostics.PhoneLogCollector
import com.alfred.wearbridge.data.environment.EnvironmentRepository
import com.alfred.wearbridge.data.health.HealthBridgeRepository
import com.alfred.wearbridge.data.health.HealthConnectSink
import com.alfred.wearbridge.data.health.HealthSyncScheduler
import com.alfred.wearbridge.data.keepalive.KeepAliveRepository
import com.alfred.wearbridge.data.keepalive.KeepAliveScheduler
import com.alfred.wearbridge.data.platform.DeviceCapabilityProbe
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
import com.alfred.wearbridge.data.watchlink.WatchRemoteControlManager
import com.alfred.wearbridge.data.wifi.WifiSyncRepository
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    // Probe host ROM & capabilities FIRST so ConfigRepository fresh-install defaults and
    // RemoteConfigPublisher snapshots always observe accurate host state.
    val deviceCapabilityProbe: DeviceCapabilityProbe = DeviceCapabilityProbe(appContext)
    val deviceCapabilities: StateFlow<DeviceCapabilities>
        get() = deviceCapabilityProbe.capabilities

    private val _packageMutationTick = MutableStateFlow(0L)
    val packageMutationTick: StateFlow<Long> = _packageMutationTick.asStateFlow()

    val systemGateway: SystemGateway = SystemGateway(
        appContext = appContext,
        shell = shell,
        profileProvider = { deviceCapabilityProbe.current().profile },
    )
    val configRepository: ConfigRepository = ConfigRepository(
        context = appContext,
        initialCapabilities = deviceCapabilityProbe.current(),
    )

    fun effectiveConfig(): EffectiveConfig = EffectiveConfig(
        raw = configRepository.currentSyncConfig(),
        capabilities = deviceCapabilityProbe.current(),
    )

    val eventLogStore: EventLogStore = EventLogStore(appContext)
    val syncStatusStore: SyncStatusStore = SyncStatusStore(appContext)
    val watchTelemetryStore: WatchTelemetryStore = WatchTelemetryStore(appContext)
    val watchTelemetryNotifier: WatchTelemetryNotifier = WatchTelemetryNotifier(
        context = appContext,
        profileProvider = { deviceCapabilityProbe.current().profile },
    )
    val watchExternalPublishers: WatchExternalPublishers = WatchExternalPublishers(
        context = appContext,
        shell = shell,
        capabilitiesProvider = { deviceCapabilityProbe.current() },
    )
    val wearingMuteController: WearingMuteController = WearingMuteController(appContext)
    val wifiSyncRepository: WifiSyncRepository = WifiSyncRepository(
        context = appContext,
        shell = shell,
        eventLogStore = eventLogStore,
    )
    val watchPluginRepository: WatchPluginRepository = WatchPluginRepository(
        context = appContext,
        eventLogStore = eventLogStore,
    )
    val watchRemoteControlManager: WatchRemoteControlManager = WatchRemoteControlManager(
        context = appContext,
        watchPluginRepository = watchPluginRepository,
        eventLogStore = eventLogStore,
    )
    val watchApkRepository: WatchApkRepository = WatchApkRepository(
        context = appContext,
        eventLogStore = eventLogStore,
        watchPluginApkPusher = { staged, callbacks ->
            watchPluginRepository.silentInstallApkFile(
                apkFile = File(staged.stagedFilePath),
                fileName = staged.stagedFileName,
                targetPackageName = staged.packageName,
                downgrade = true,
                grantAll = false,
                callbacks = callbacks,
            )
        },
        isWatchPluginChannelActive = { watchPluginRepository.isApkChannelReady },
    )
    val cameraBridgeController: CameraBridgeController = CameraBridgeController(
        context = appContext,
        shell = shell,
        capabilitiesProvider = { deviceCapabilityProbe.current() },
        onPreviewStatus = { statusMsg ->
            if (configRepository.currentSyncConfig().reportEvents) {
                eventLogStore.add(
                    message = statusMsg,
                    direction = SyncDirection.SYSTEM,
                )
            }
        },
    )
    val voiceRecorderBridge: VoiceRecorderBridge = VoiceRecorderBridge(
        context = appContext,
        shell = shell,
        capabilitiesProvider = { deviceCapabilityProbe.current() },
    )
    val healthSyncScheduler: HealthSyncScheduler = HealthSyncScheduler(
        context = appContext,
        capabilitiesProvider = { deviceCapabilityProbe.current() },
    )
    val targetPackageCatalog: AndroidTargetPackageCatalog = AndroidTargetPackageCatalog(appContext)
    val adaptationCatalogRepository: AdaptationCatalogRepository = AdaptationCatalogRepository.create(appContext)
    val compatRemoteStore: CompatRemoteStore = CompatRemoteStore.create(appContext)
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val compatRepository: CompatRepository = CompatRepository(
        remoteStore = compatRemoteStore,
        packageCatalog = targetPackageCatalog,
        registryProvider = { WearBridgeHookCatalog.registry },
        configProvider = { configRepository.currentSyncConfig() },
        adaptationCatalogRepository = adaptationCatalogRepository,
        deferInitialRebuild = true,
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
        variantProbesProvider = { pkg ->
            adaptationCatalogRepository.currentCatalog()
                .appsByPackage(pkg)
                .asSequence()
                .flatMap { it.variants.asSequence() }
                .flatMap { it.probes.asSequence() }
                .toList()
        },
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
    val phoneLogCollector: PhoneLogCollector = PhoneLogCollector(
        context = appContext,
        shell = shell,
        compatRepository = compatRepository,
        packageCatalog = targetPackageCatalog,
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
        capabilitiesProvider = { deviceCapabilityProbe.current() },
    )
    val environmentRepository: EnvironmentRepository = EnvironmentRepository(
        context = appContext,
        gateway = systemGateway,
    )
    val healthConnectSink: HealthConnectSink = HealthConnectSink(
        context = appContext,
        shell = shell,
    )
    val healthBridgeRepository: HealthBridgeRepository = HealthBridgeRepository(
        context = appContext,
        shell = shell,
        configRepository = configRepository,
        eventLogStore = eventLogStore,
        miHealthInstalledCheck = {
            deviceCapabilityProbe.current().isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH)
        },
        healthConnectSink = healthConnectSink,
        healthConnectEnabledCheck = {
            effectiveConfig().healthConnectSync
        },
    )
    val keepAliveRepository: KeepAliveRepository = KeepAliveRepository(
        context = appContext,
        shell = shell,
        eventLogStore = eventLogStore,
        capabilitiesProvider = { deviceCapabilityProbe.current() },
    )
    val keepAliveScheduler: KeepAliveScheduler = KeepAliveScheduler(appContext)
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
        onScanPackage = { pkg ->
            targetPackageCatalog.invalidate(pkg)
            compatScanOrchestrator.launchScanPackage(pkg, force = false)
        },
        onRemovePackage = { pkg ->
            targetPackageCatalog.invalidate(pkg)
            compatRepository.recordPackageRemoved(pkg)
        },
    )

    /** Re-probes host ROM capabilities, pushes updated `cap_*` keys to hooks, and reconciles schedulers. */
    fun refreshDeviceCapabilities(): DeviceCapabilities {
        targetPackageCatalog.invalidateAll()
        val next = deviceCapabilityProbe.refresh()
        RemoteConfigPublisher.pushNow()
        healthSyncScheduler.syncPeriodicSchedule(EffectiveConfig(configRepository.currentSyncConfig(), next))
        _packageMutationTick.value = _packageMutationTick.value + 1L
        return next
    }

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
        updateRepository.bindPreferences(appContext)
        packageChangeReceiver.onInspectedPackageChanged = { pkg ->
            targetPackageCatalog.invalidate(pkg)
            refreshDeviceCapabilities()
        }
        try {
            appContext.registerReceiver(
                packageChangeReceiver,
                PackageChangeReceiver.intentFilter(),
                Context.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: Throwable) {
        }
        try {
            SyncConfig.sharedPrefs(appContext)
                .registerOnSharedPreferenceChangeListener(wearingMuteConfigListener)
        } catch (_: Throwable) {
        }
        appScope.launch {
            compatRepository.refreshState(configRepository.currentSyncConfig())
        }
        RemoteConfigPublisher.setCapabilitySnapshotProvider { effectiveConfig().toCapabilitySnapshot() }
        RemoteConfigPublisher.addServiceObserver(compatServiceObserver)
        compatScanScheduler.ensurePeriodicSweep()
        compatScanOrchestrator.launchStaleSweep(force = false)
    }
}
