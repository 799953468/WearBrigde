package com.alfred.wearbridge.core.compat

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Central catalog of declarative [FeatureSpec] and [HookUnitSpec] definitions for WearBridge.
 *
 * Phase 2 populates the shared SupportApi safety guard plus all 4 Tier-1 high-fragility R8/lambda
 * hook families (`WatchCameraControllerHook`, `SHealthRegionHook`, `ShmRegionHook`,
 * `SamsungPayGearHook`).
 */
object WearBridgeHookCatalog {

    // ---- Synthetic composite config switch key ----
    const val SWITCH_WEARABLE_OR_CAMERA = "wearable_device_unlock|camera_controller_enabled"

    // ---- Canonical Phase 2 Unit IDs ----
    const val UNIT_PLUGIN_GUARD_SUPPORT_API = "plugin.wearable.guard_support_api"
    const val UNIT_PLUGIN_CAMERA_CONTROLLER = "plugin.camera.controller"

    const val UNIT_SHEALTH_CHINA_ACCOUNT = "shealth.region.china_account"
    const val UNIT_SHEALTH_GMS_TRANSPORT = "shealth.region.gms_transport"
    const val UNIT_SHEALTH_FLAVOR_UTIL = "shealth.region.flavor_util"
    const val UNIT_SHEALTH_CSC_REPO = "shealth.region.csc_repo"
    const val UNIT_SHEALTH_HEALTH_CONNECT = "shealth.region.health_connect"

    const val UNIT_SHM_CORE = "shm.region.core"
    const val UNIT_SHM_AGE_GATE = "shm.region.age_gate"
    const val UNIT_SHM_SYNC_RETRY = "shm.region.sync_retry"

    const val UNIT_SPAY_DEVICE_UNLOCK = "spay.device_unlock"
    const val UNIT_SPAY_UPDATE_BYPASS = "spay.update_bypass"
    const val UNIT_SPAY_ACCOUNT_FIX = "spay.account_fix"

    // ---- Lightweight Anchor Probe Unit IDs (eliminate units.isEmpty() false positives) ----
    const val UNIT_MI_HEALTH_ANCHOR = "mi_health.probe.anchor"
    const val UNIT_DESKCLOCK_ANCHOR = "deskclock.probe.addition_provider"
    const val UNIT_BLUETOOTH_ANCHOR = "bluetooth.probe.adapter_service"

    // ---- Canonical Phase 2 Feature IDs ----
    const val FEATURE_WEARABLE_DEVICE_UNLOCK = "wearable_device_unlock"
    const val FEATURE_CAMERA_CONTROLLER = "camera_controller"
    const val FEATURE_SHEALTH_REGION_UNLOCK = "shealth_region_unlock"
    const val FEATURE_SHEALTH_ADVANCED_UNLOCK = "shealth_advanced_unlock"
    const val FEATURE_SHM_REGION_UNLOCK = "shm_region_unlock"
    const val FEATURE_SHM_AGE_GATE_UNLOCK = "shm_age_gate_unlock"
    const val FEATURE_SPAY_UPDATE_BYPASS = "spay_update_bypass"
    const val FEATURE_SPAY_ACCOUNT_FIX = "spay_account_fix"

    private val PLUGIN_SET: Set<String> = PackageNames.PLUGIN_PACKAGES.toSet()
    private val BLUETOOTH_SET: Set<String> = PackageNames.BLUETOOTH_PACKAGES.toSet()

    private const val MI_HEALTH_DATA_PROVIDER = "com.xiaomi.fitness.dataprovider.DataContentProvider"
    private const val DESKCLOCK_ADDITION_PROVIDER = "com.android.deskclock.addition.AdditionProvider"
    private const val BLUETOOTH_ADAPTER_SERVICE = "com.android.bluetooth.btservice.AdapterService"

    // ---- Target class constants ----
    private const val SUPPORT_API = "com.samsung.android.companionapps.cameracontroller.event.SupportApi"
    private const val CAM_ENABLE_SENDER =
        "com.samsung.android.companionapps.cameracontroller.interfaceconnection.CamCtrlEnableSender"
    private const val CAM_SERVICE_CONN =
        "com.samsung.android.companionapps.cameracontroller.datalayer.ServiceConnection"
    private const val CAM_NODE_MANAGER =
        "com.samsung.android.companionapps.cameracontroller.datalayer.NodeManager"
    private const val CAM_COMPANION =
        "com.samsung.android.companionapps.cameracontroller.CameraControllerCompanion"
    private const val CAM_PROVIDER_IMPL =
        "com.samsung.android.companionapps.cameracontroller.connections.ProviderServiceImpl"

    private const val SHEALTH_WEAR_LISTENER =
        "com.samsung.android.app.shealth.wearable.service.WearOsListenerService"
    private const val SHEALTH_FLAVOR_UTIL =
        "com.samsung.android.sdk.healthdata.privileged.util.FlavorUtil"
    private const val SHEALTH_CSC_CHINA_REPO =
        "com.samsung.android.rubin.sdk.common.condition.CscChinaRepository"
    private const val SHEALTH_HC_RECEIVER =
        "com.samsung.android.app.shealth.hsp.DataChangeReceiver"

    private const val SHM_PKG = PackageNames.SHM
    private const val SHM_UTIL_PKG = "$SHM_PKG.util"
    private const val SHM_SSDK_VENDOR = "com.samsung.android.sdk.SsdkVendorCheck"

    private const val SPAY_COMMON_UTILS = "com.samsung.android.samsungpay.gear.common.SpayCommonUtils"
    private const val SPAY_VALIDITY = "com.samsung.android.sdk.samsungpay.v2.SpayValidity"
    private const val SPAY_UPDATE_MGR =
        "com.samsung.android.samsungpay.gear.common.update.SpayUpdateManager"
    private const val SPAY_RESULTS_LISTENER = "$SPAY_UPDATE_MGR\$ResultsListener"
    private const val SPAY_BASE_NOTICE =
        "com.samsung.android.samsungpay.gear.common.update.AppVersionTableFetcher\$Notice"
    private const val SPAY_NOTICE = "$SPAY_UPDATE_MGR\$Notice"
    private const val SPAY_SA_UTILS =
        "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountUtils"
    private const val SPAY_SA_MANAGER =
        "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountManager"
    private const val SPAY_SA_NON_SEC =
        "com.samsung.android.samsungpay.gear.common.samsungaccount.SamsungAccountManagerNonSec"
    private const val SPAY_SA_PREF =
        "com.samsung.android.samsungpay.gear.preference.SamsungAccountPref"
    private const val SPAY_COUNTRY_ISO =
        "com.samsung.android.samsungpay.gear.common.util.CountryISOSelector"

    val registry: HookSpecRegistry = buildRegistry()

    /** Deterministic 8-hex revision of [registry], embedded in `fastKey` as `r=$specRevision`. */
    val specRevision: String
        get() = registry.specRevision

    /**
     * Resolves whether a unit's [configSwitchKey] is currently enabled in [config].
     * A `null` switch key indicates an always-on or on-demand unit (e.g. `WatchApkInstallHook`).
     */
    fun isSwitchEnabled(configSwitchKey: String?, config: SyncConfig): Boolean = when (configSwitchKey) {
        null -> true
        SWITCH_WEARABLE_OR_CAMERA -> config.wearableDeviceUnlock || config.cameraControllerEnabled
        SyncConfig.KEY_SYNC_ENABLED -> config.syncEnabled
        SyncConfig.KEY_SLEEP_TO_DND -> config.syncEnabled && config.sleepToDnd
        SyncConfig.KEY_WATCH_DND_TO_DND -> config.syncEnabled && config.watchDndToDnd
        SyncConfig.KEY_PHONE_DND_TO_WATCH -> config.syncEnabled && config.phoneDndToWatch
        SyncConfig.KEY_MI_HEALTH_SYNC -> config.miHealthSync
        SyncConfig.KEY_SHM_REGION_UNLOCK -> config.shmRegionUnlock
        SyncConfig.KEY_SHEALTH_REGION_UNLOCK -> config.shealthRegionUnlock
        SyncConfig.KEY_WATCH_VENDOR_SPOOF -> config.watchVendorSpoof
        SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK -> config.wearableDeviceUnlock
        SyncConfig.KEY_WEARABLE_REGION_UNLOCK -> config.wearableRegionUnlock
        SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED -> config.spayUpdateCheckDisabled
        SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK -> config.spaySkipAccountCheck
        SyncConfig.KEY_HEALTH_AUTO_SYNC -> config.miHealthSync && config.healthAutoSync
        SyncConfig.KEY_ALARM_SYNC -> config.alarmSync
        SyncConfig.KEY_ALARM_ALERT_SYNC -> config.alarmSync && config.alarmAlertSync
        SyncConfig.KEY_ALARM_WATCH_CONTROL -> config.alarmSync && config.alarmWatchControl
        SyncConfig.KEY_UNLOCK_SHM_AGE_GATE -> config.shmRegionUnlock && config.unlockShmAgeGate
        SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED -> config.shealthRegionUnlock && config.unlockSHealthAdvanced
        SyncConfig.KEY_WATCH_BATTERY_TELEMETRY -> config.watchBatteryTelemetry
        SyncConfig.KEY_WATCH_FULL_CHARGE_ALERT -> config.watchFullChargeAlert
        SyncConfig.KEY_WATCH_DISCONNECT_ALERT -> config.watchDisconnectAlert
        SyncConfig.KEY_WATCH_BT_BATTERY_BROADCAST -> config.watchBluetoothBatteryBroadcast
        SyncConfig.KEY_WATCH_DEVICE_CENTER_BRIDGE -> config.watchDeviceCenterBridge
        SyncConfig.KEY_THEATER_MODE_SYNC -> config.theaterModeSync
        SyncConfig.KEY_WEARING_AUTO_MUTE_PHONE -> config.wearingAutoMutePhone
        SyncConfig.KEY_WIFI_CONFIG_SYNC_ENABLED -> config.wifiConfigSyncEnabled
        SyncConfig.KEY_TIMER_SYNC_ENABLED -> config.timerSyncEnabled
        SyncConfig.KEY_WORLD_CLOCK_SYNC_ENABLED -> config.worldClockSyncEnabled
        SyncConfig.KEY_CALENDAR_ENHANCE_ENABLED -> config.calendarEnhanceEnabled
        SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED -> config.voiceRecorderEnhanceEnabled
        SyncConfig.KEY_VOICE_RECORDER_MI_IMPORT -> config.voiceRecorderMiImport
        SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED -> config.cameraControllerEnabled
        else -> true
    }

    private fun buildRegistry(): HookSpecRegistry {
        val units = listOf(
            buildSupportApiGuardUnit(),
            buildCameraControllerUnit(),
            buildSHealthChinaAccountUnit(),
            buildSHealthGmsTransportUnit(),
            buildSHealthFlavorUtilUnit(),
            buildSHealthCscRepoUnit(),
            buildSHealthHealthConnectUnit(),
            buildShmCoreUnit(),
            buildShmAgeGateUnit(),
            buildShmSyncRetryUnit(),
            buildSpayDeviceUnlockUnit(),
            buildSpayUpdateBypassUnit(),
            buildSpayAccountFixUnit(),
            buildMiHealthAnchorUnit(),
            buildDeskClockAnchorUnit(),
            buildBluetoothAnchorUnit(),
        )

        val features = listOf(
            FeatureSpec(
                featureId = FEATURE_WEARABLE_DEVICE_UNLOCK,
                displayName = "三星智能穿戴设备解锁",
                configSwitchKey = SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK,
                requirements = listOf(
                    FeatureUnitRequirement.PackageFamilyAnyInstalled(
                        unitIds = setOf(UNIT_PLUGIN_GUARD_SUPPORT_API),
                        packages = PLUGIN_SET,
                    ),
                    FeatureUnitRequirement.OptionalIfPackageUninstalled(
                        unitId = UNIT_SPAY_DEVICE_UNLOCK,
                        packageName = PackageNames.SPAY_GEAR,
                    ),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_CAMERA_CONTROLLER,
                displayName = "手表遥控相机",
                configSwitchKey = SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED,
                requirements = listOf(
                    FeatureUnitRequirement.PackageFamilyAnyInstalled(
                        unitIds = setOf(UNIT_PLUGIN_GUARD_SUPPORT_API, UNIT_PLUGIN_CAMERA_CONTROLLER),
                        packages = PLUGIN_SET,
                    ),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SHEALTH_REGION_UNLOCK,
                displayName = "三星健康地区解锁",
                configSwitchKey = SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHEALTH_CHINA_ACCOUNT, PackageNames.SHEALTH),
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHEALTH_GMS_TRANSPORT, PackageNames.SHEALTH),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SHEALTH_ADVANCED_UNLOCK,
                displayName = "三星健康进阶解锁",
                configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHEALTH_FLAVOR_UTIL, PackageNames.SHEALTH),
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHEALTH_CSC_REPO, PackageNames.SHEALTH),
                    // Health Connect gate degrades independently on 7.1.4+ without disabling FlavorUtil/CscRepo.
                    FeatureUnitRequirement.OptionalIfPackageUninstalled(UNIT_SHEALTH_HEALTH_CONNECT, PackageNames.SHEALTH),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SHM_REGION_UNLOCK,
                displayName = "三星健康监测器地区解锁",
                configSwitchKey = SyncConfig.KEY_SHM_REGION_UNLOCK,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHM_CORE, PackageNames.SHM),
                    FeatureUnitRequirement.OptionalIfPackageUninstalled(UNIT_SHM_SYNC_RETRY, PackageNames.SHM),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SHM_AGE_GATE_UNLOCK,
                displayName = "SHM 年龄限制解除",
                configSwitchKey = SyncConfig.KEY_UNLOCK_SHM_AGE_GATE,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SHM_AGE_GATE, PackageNames.SHM),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SPAY_UPDATE_BYPASS,
                displayName = "去除智能卡更新检测",
                configSwitchKey = SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SPAY_UPDATE_BYPASS, PackageNames.SPAY_GEAR),
                ),
            ),
            FeatureSpec(
                featureId = FEATURE_SPAY_ACCOUNT_FIX,
                displayName = "修复智能卡账号登录与令牌刷新",
                configSwitchKey = SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK,
                requirements = listOf(
                    FeatureUnitRequirement.RequiredOnPackage(UNIT_SPAY_ACCOUNT_FIX, PackageNames.SPAY_GEAR),
                ),
            ),
        )

        return HookSpecRegistry(features = features, units = units)
    }

    // ---- 1. Hoisted Shared Guard: SupportApi & Camera Foldable Crash Guards ----

    private fun buildSupportApiGuardUnit() = HookUnitSpec(
        unitId = UNIT_PLUGIN_GUARD_SUPPORT_API,
        featureId = FEATURE_WEARABLE_DEVICE_UNLOCK,
        targetPackages = PLUGIN_SET,
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.EARLY_PACKAGE_READY,
        requireFirstPackage = true,
        configSwitchKey = SWITCH_WEARABLE_OR_CAMERA,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "support_api_initialize",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.SAFETY_GUARD,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(SUPPORT_API, "initialize", "()V")),
                ),
            ),
            HookPointSpec(
                pointId = "provider_foldable_flip",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_PROVIDER_IMPL, "isFoldableTypeFlipDevice", "()Z"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "provider_foldable_fold",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_PROVIDER_IMPL, "isFoldableTypeFoldDevice", "()Z"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "service_conn_foldable_flip",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_SERVICE_CONN, "isFoldableTypeFlipDevice", "()Z"),
                    ),
                ),
            ),
        ),
    )

    // ---- 2. WatchCameraControllerHook ----

    private fun buildCameraControllerUnit() = HookUnitSpec(
        unitId = UNIT_PLUGIN_CAMERA_CONTROLLER,
        featureId = FEATURE_CAMERA_CONTROLLER,
        targetPackages = PLUGIN_SET,
        processScope = ProcessScope.MAIN_ONLY,
        installPhase = InstallPhase.EARLY_PACKAGE_READY,
        requireFirstPackage = true,
        configSwitchKey = SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        dependsOnUnits = setOf(UNIT_PLUGIN_GUARD_SUPPORT_API),
        points = listOf(
            HookPointSpec(
                pointId = "support_is_watch",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(SUPPORT_API, "isSupportWatch", "()Z")),
                ),
            ),
            HookPointSpec(
                pointId = "support_oneui_version",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(SUPPORT_API, "getOneUiVersion", "()I")),
                ),
            ),
            HookPointSpec(
                pointId = "support_is_samsung",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(SUPPORT_API, "isSamsungDevice", "()Z")),
                ),
            ),
            HookPointSpec(
                pointId = "sender_send_message",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_ENABLE_SENDER, "sendMessage", "(Landroid/content/Context;)V"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sender_lambda_disable",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = CAM_ENABLE_SENDER,
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = listOf("android.content.Context", "?"),
                        usingStrings = listOf(
                            MediaBridgeContract.PATH_CAMERA_CONTROLLER_OOBE,
                            MediaBridgeContract.OOBE_APP_DISABLE,
                        ),
                    ),
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_ENABLE_SENDER, "sendMessage\$lambda\$0", isStatic = true),
                    ),
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_ENABLE_SENDER, "sendMessage\$lambda\$3", isStatic = true),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 2),
                ),
            ),
            HookPointSpec(
                pointId = "sender_lambda_enable",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = CAM_ENABLE_SENDER,
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = listOf("android.content.Context", "?"),
                        usingStrings = listOf(MediaBridgeContract.PATH_CAMERA_CONTROLLER_OOBE),
                        invokedMethods = listOf("$SUPPORT_API#getOneUiVersion"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = CAM_ENABLE_SENDER,
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = listOf("android.content.Context", "?"),
                        usingStrings = listOf(
                            MediaBridgeContract.PATH_CAMERA_CONTROLLER_OOBE,
                            MediaBridgeContract.OOBE_ENABLE_ONE_UI_VERSION_STR,
                        ),
                    ),
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_ENABLE_SENDER, "sendMessage\$lambda\$1", isStatic = true),
                    ),
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_ENABLE_SENDER, "sendMessage\$lambda\$7", isStatic = true),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 2),
                ),
            ),
            HookPointSpec(
                pointId = "companion_initialize",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_COMPANION, "initialize", "(Landroid/content/Context;)V"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "service_conn_init",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(CAM_SERVICE_CONN, "initialization", "()V")),
                ),
            ),
            HookPointSpec(
                pointId = "service_conn_parse_msg",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(
                            CAM_SERVICE_CONN,
                            "parseReceivedMessageFromConsumer",
                            "(Ljava/lang/String;Ljava/lang/String;)V",
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = CAM_SERVICE_CONN,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = listOf("java.lang.String", "java.lang.String"),
                        usingStrings = listOf(
                            MediaBridgeContract.CMD_REQUEST_CAMERA_START,
                            MediaBridgeContract.CMD_NOTIFY_APP_LAUNCHED,
                        ),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.ParamCount(exact = 2),
                ),
            ),
            HookPointSpec(
                pointId = "node_manager_ctor",
                kind = MemberKind.CONSTRUCTOR,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(CAM_NODE_MANAGER, "<init>", "(Landroid/content/Context;)V"),
                    ),
                ),
            ),
        ),
    )

    // ---- 3. SHealthRegionHook (5 Independent Units) ----

    private fun buildSHealthChinaAccountUnit() = HookUnitSpec(
        unitId = UNIT_SHEALTH_CHINA_ACCOUNT,
        featureId = FEATURE_SHEALTH_REGION_UNLOCK,
        targetPackages = setOf(PackageNames.SHEALTH),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "china_account_predicate",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_004L,
                                maxVersionCode = 7_014_004L,
                                target = ExactSymbolTarget(
                                    owner = "wun",
                                    name = "t0",
                                    descriptor = "(Landroid/content/Context;)Z",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_003L,
                                maxVersionCode = 7_014_003L,
                                target = ExactSymbolTarget(
                                    owner = "l6i",
                                    name = "z",
                                    descriptor = "(Landroid/content/Context;)Z",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_010_038L,
                                maxVersionCode = 7_010_038L,
                                target = ExactSymbolTarget(
                                    owner = "wun",
                                    name = "t0",
                                    descriptor = "(Landroid/content/Context;)Z",
                                    isStatic = true,
                                ),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = listOf("android.content.Context"),
                        usingStrings = listOf("CN"),
                        invokedMethods = listOf(
                            "com.samsung.android.app.shealth.data.recoverable.RecoverableAccountOperationKt",
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = listOf("android.content.Context"),
                        usingStrings = listOf("CN", "mcc"),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 1),
                    MemberValidator.ReturnTypeIs("Z"),
                ),
            ),
        ),
    )

    private fun buildSHealthGmsTransportUnit() = HookUnitSpec(
        unitId = UNIT_SHEALTH_GMS_TRANSPORT,
        featureId = FEATURE_SHEALTH_REGION_UNLOCK,
        targetPackages = setOf(PackageNames.SHEALTH),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_SHEALTH_REGION_UNLOCK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "wear_os_listener_close",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SHEALTH_WEAR_LISTENER,
                        paramTypes = listOf(
                            "java.io.InputStream",
                            "com.google.android.gms.wearable.ChannelClient\$Channel",
                            "?",
                        ),
                    ),
                    ResolutionStrategy.RuntimeProbe(
                        probeId = "shealth_gms_helper_from_listener",
                        description = "Resolve GmsWearableHelper from WearOsListenerService param[2]",
                    ),
                ),
                postValidators = listOf(MemberValidator.ParamCount(exact = 3)),
            ),
        ),
    )

    private fun buildSHealthFlavorUtilUnit() = HookUnitSpec(
        unitId = UNIT_SHEALTH_FLAVOR_UTIL,
        featureId = FEATURE_SHEALTH_ADVANCED_UNLOCK,
        targetPackages = setOf(PackageNames.SHEALTH),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "flavor_is_china_apk",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SHEALTH_FLAVOR_UTIL, "isChinaApk", "()Z", isStatic = true),
                    ),
                ),
            ),
        ),
    )

    private fun buildSHealthCscRepoUnit() = HookUnitSpec(
        unitId = UNIT_SHEALTH_CSC_REPO,
        featureId = FEATURE_SHEALTH_ADVANCED_UNLOCK,
        targetPackages = setOf(PackageNames.SHEALTH),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "csc_is_china_device",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SHEALTH_CSC_CHINA_REPO, "isChinaDevice", "()Z", isStatic = false),
                    ),
                ),
            ),
        ),
    )

    private fun buildSHealthHealthConnectUnit() = HookUnitSpec(
        unitId = UNIT_SHEALTH_HEALTH_CONNECT,
        featureId = FEATURE_SHEALTH_ADVANCED_UNLOCK,
        targetPackages = setOf(PackageNames.SHEALTH),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_UNLOCK_SHEALTH_ADVANCED,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "base_flavor_gate",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_004L,
                                maxVersionCode = 7_014_004L,
                                target = ExactSymbolTarget(
                                    owner = "s080",
                                    name = "n0",
                                    descriptor = "()Z",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_003L,
                                maxVersionCode = 7_014_003L,
                                target = ExactSymbolTarget(
                                    owner = "oxp",
                                    name = "G",
                                    descriptor = "()Z",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_010_038L,
                                maxVersionCode = 7_010_038L,
                                target = ExactSymbolTarget(
                                    owner = "s080",
                                    name = "n0",
                                    descriptor = "()Z",
                                    isStatic = true,
                                ),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("china"),
                        callerMethods = listOf(SHEALTH_HC_RECEIVER),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.ReturnTypeIs("Z"),
                ),
            ),
            HookPointSpec(
                pointId = "health_connect_caller",
                kind = MemberKind.CLASS,
                role = PointRole.CALLER_ALLOWLIST,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.ALL_MATCHING,
                minMatches = 1,
                maxMatches = 6,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_004L,
                                maxVersionCode = 7_014_004L,
                                target = ExactSymbolTarget(owner = "cfe"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_004L,
                                maxVersionCode = 7_014_004L,
                                target = ExactSymbolTarget(owner = "gj7"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_004L,
                                maxVersionCode = 7_014_004L,
                                target = ExactSymbolTarget(owner = "x1"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_003L,
                                maxVersionCode = 7_014_003L,
                                target = ExactSymbolTarget(owner = "ode"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_014_003L,
                                maxVersionCode = 7_014_003L,
                                target = ExactSymbolTarget(owner = "qh7"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHEALTH,
                                minVersionCode = 7_010_038L,
                                maxVersionCode = 7_010_038L,
                                target = ExactSymbolTarget(owner = "cfe"),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        usingStrings = listOf("Hsp-DataSyncManager"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        usingStrings = listOf("SHEALTH#HealthConnect"),
                    ),
                ),
            ),
        ),
    )

    // ---- 4. ShmRegionHook (3 Independent Units) ----

    private fun buildShmCoreUnit() = HookUnitSpec(
        unitId = UNIT_SHM_CORE,
        featureId = FEATURE_SHM_REGION_UNLOCK,
        targetPackages = setOf(PackageNames.SHM),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = true,
        configSwitchKey = SyncConfig.KEY_SHM_REGION_UNLOCK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "supported_type_method",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        searchPackages = listOf(SHM_UTIL_PKG),
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = emptyList(),
                        returnTypeSuffix = "SupportedType",
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.HasEnumConstant("ALL_SUPPORT"),
                ),
            ),
            HookPointSpec(
                pointId = "saved_country",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = emptyList(),
                        usingStrings = listOf("shealth_monitor_base_app_setup_saved_sim_country"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "E", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "D", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.q", "h", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.q", "h", "()Ljava/lang/String;", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = emptyList(),
                        methodNameCandidates = listOf("E", "D", "h", "getSavedSimNetworkCountry"),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.ReturnTypeIs("Ljava/lang/String;"),
                ),
            ),
            HookPointSpec(
                pointId = "direct_sim_country",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = listOf("android.content.Context"),
                        invokedMethods = listOf("android.telephony.TelephonyManager#getNetworkCountryIso"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget(
                                    "$SHM_UTIL_PKG.o",
                                    "B",
                                    "(Landroid/content/Context;)Ljava/lang/String;",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget(
                                    "$SHM_UTIL_PKG.o",
                                    "A",
                                    "(Landroid/content/Context;)Ljava/lang/String;",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget(
                                    "$SHM_UTIL_PKG.q",
                                    "g",
                                    "(Landroid/content/Context;)Ljava/lang/String;",
                                    isStatic = true,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget(
                                    "$SHM_UTIL_PKG.q",
                                    "g",
                                    "(Landroid/content/Context;)Ljava/lang/String;",
                                    isStatic = true,
                                ),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = listOf("android.content.Context"),
                        methodNameCandidates = listOf("getNetworkCountryIso", "getSimNetworkCountry"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "direct_csc_country",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = emptyList(),
                        usingStrings = listOf("ro.csc.countryiso_code"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "p", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "o", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.q", "d", "()Ljava/lang/String;", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.q", "d", "()Ljava/lang/String;", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = emptyList(),
                        methodNameCandidates = listOf("getCscCountryIso", "getCountryIso"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "cancel_notification",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "void",
                        paramTypes = listOf("android.content.Context"),
                        methodNameCandidates = listOf("n0", "h0", "cancelNotification"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_method",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "void",
                        paramTypes = listOf("android.content.Context"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "contact_us_map",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = listOf("android.content.Context"),
                        usingStrings = listOf("countryCd"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("io.reactivex.internal.operators.observable.b", "k", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("s7.e", "C", isStatic = true),
                            ),
                        ),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 1),
                ),
            ),
            HookPointSpec(
                pointId = "control_manager_action",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = listOf(
                            "$SHM_UTIL_PKG.CommonConstants\$ACTION_TYPE",
                            "java.lang.Object",
                        ),
                        callerMethods = listOf("$SHM_PKG.ui.activity.MainActivity#onCreate"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget(
                                    "ra.b",
                                    "g",
                                    "(Lcom/samsung/android/shealthmonitor/util/CommonConstants\$ACTION_TYPE;Ljava/lang/Object;)V",
                                    isStatic = false,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget(
                                    "qa.b",
                                    "t0",
                                    "(Lcom/samsung/android/shealthmonitor/util/CommonConstants\$ACTION_TYPE;Ljava/lang/Object;)V",
                                    isStatic = false,
                                ),
                            ),
                        ),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(false),
                    MemberValidator.ParamCount(exact = 2),
                ),
            ),
            HookPointSpec(
                pointId = "vendor_check",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SHM_SSDK_VENDOR, "isSamsungDevice", "()Z", isStatic = true),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "launcher_on_create",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget("$SHM_PKG.ui.activity.MainActivity", "onCreate", "(Landroid/os/Bundle;)V"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "home_activity",
                kind = MemberKind.CLASS,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget("$SHM_PKG.home.ui.activity.SHealthMonitorMainActivity"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "bp_deeplink_activity",
                kind = MemberKind.CLASS,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget("$SHM_PKG.bp.ui.activity.SHealthMonitorDeepLinkActivity"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "root_check",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("AES/GCM/NoPadding", "test-keys", "/system/xbin/which"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("ol.a", "k", "()Z", isStatic = false),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("ll.a", "j", "()Z", isStatic = false),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("eg.a", "e", "()Z", isStatic = false),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("eg.a", "e", "()Z", isStatic = false),
                            ),
                        ),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(false),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.ReturnTypeIs("Z"),
                ),
            ),
            HookPointSpec(
                pointId = "ecg_onboarding",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("shealth_monitor_ecg_on_boarding_complete"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("gb.f", "e", "()Z", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("fb.f", "e", "()Z", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("v8.d", "e", "()Z", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("v8.d", "e", "()Z", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("ecg_onboarding"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "ecg_tnc",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_LEGACY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                minVersionCode = 1_504_004L,
                                maxVersionCode = 1_504_004L,
                                target = ExactSymbolTarget("gc.c", "e", "()Z", isStatic = false),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("d8.b", "d", "()Z"),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("d8.b", "d", "()Z"),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("shealth_monitor_ecg_tnc_complete"),
                    ),
                ),
            ),
        ),
    )

    private fun buildShmAgeGateUnit() = HookUnitSpec(
        unitId = UNIT_SHM_AGE_GATE,
        featureId = FEATURE_SHM_AGE_GATE_UNLOCK,
        targetPackages = setOf(PackageNames.SHM),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = true,
        configSwitchKey = SyncConfig.KEY_UNLOCK_SHM_AGE_GATE,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        dependsOnUnits = setOf(UNIT_SHM_CORE),
        points = listOf(
            HookPointSpec(
                pointId = "supported_type_anchor",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        searchPackages = listOf(SHM_UTIL_PKG),
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = emptyList(),
                        returnTypeSuffix = "SupportedType",
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.HasEnumConstant("ALL_SUPPORT"),
                ),
            ),
            HookPointSpec(
                pointId = "age_gate_method",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_anchor",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = listOf("int"),
                        invokedMethods = listOf("$SHM_PKG.data.DateOfBirth#isPastThanOrEqual"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "c0", "(I)Z", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("$SHM_UTIL_PKG.o", "X", "(I)Z", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_anchor",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = listOf("int"),
                        methodNameCandidates = listOf("c0", "X", "isUnderAge", "isAgeRestricted"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        anchorRef = "supported_type_anchor",
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = listOf("int"),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 1),
                    MemberValidator.ReturnTypeIs("Z"),
                ),
            ),
        ),
    )

    private fun buildShmSyncRetryUnit() = HookUnitSpec(
        unitId = UNIT_SHM_SYNC_RETRY,
        featureId = FEATURE_SHM_REGION_UNLOCK,
        targetPackages = setOf(PackageNames.SHM),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = true,
        configSwitchKey = SyncConfig.KEY_SHM_REGION_UNLOCK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "sync_all",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = emptyList(),
                        usingStrings = listOf("S HealthMonitor - HomeWearableHelper", "syncAll()"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = emptyList(),
                        usingStrings = listOf("syncAll"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.4.",
                                target = ExactSymbolTarget("ud.a", "c", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.5.2.",
                                target = ExactSymbolTarget("td.a", "c", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.4.",
                                target = ExactSymbolTarget("fb.a", "h", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SHM,
                                versionNamePrefix = "1.3.",
                                target = ExactSymbolTarget("fb.a", "h", isStatic = true),
                            ),
                        ),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                ),
            ),
        ),
    )

    // ---- 5. SamsungPayGearHook (3 Independent Units) ----

    private fun buildSpayDeviceUnlockUnit() = HookUnitSpec(
        unitId = UNIT_SPAY_DEVICE_UNLOCK,
        featureId = FEATURE_WEARABLE_DEVICE_UNLOCK,
        targetPackages = setOf(PackageNames.SPAY_GEAR),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_WEARABLE_DEVICE_UNLOCK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "spay_common_is_samsung",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "8.",
                                target = ExactSymbolTarget(SPAY_COMMON_UTILS, "s", "()Z", isStatic = true),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_COMMON_UTILS, "u", "()Z", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_COMMON_UTILS,
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        usingStrings = listOf("samsung"),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 0),
                    MemberValidator.ReturnTypeIs("Z"),
                ),
            ),
            HookPointSpec(
                pointId = "spay_validity_is_samsung",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SPAY_VALIDITY, "isSamsungDevice", "()Z"),
                    ),
                ),
            ),
        ),
    )

    private fun buildSpayUpdateBypassUnit() = HookUnitSpec(
        unitId = UNIT_SPAY_UPDATE_BYPASS,
        featureId = FEATURE_SPAY_UPDATE_BYPASS,
        targetPackages = setOf(PackageNames.SPAY_GEAR),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_SPAY_UPDATE_CHECK_DISABLED,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "update_get_available",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SPAY_UPDATE_MGR, "getAvailableUpdates", isStatic = true),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(true),
                    MemberValidator.ParamCount(exact = 2),
                ),
            ),
            HookPointSpec(
                pointId = "results_listener_on_success",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(SPAY_RESULTS_LISTENER, "onSuccess", isStatic = false),
                    ),
                ),
                postValidators = listOf(MemberValidator.ParamCount(exact = 3)),
            ),
            HookPointSpec(
                pointId = "base_notice_ctor",
                kind = MemberKind.CONSTRUCTOR,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(SPAY_BASE_NOTICE, "<init>", "()V")),
                ),
            ),
            HookPointSpec(
                pointId = "notice_ctor",
                kind = MemberKind.CONSTRUCTOR,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(
                            SPAY_NOTICE,
                            "<init>",
                            "(Lcom/samsung/android/samsungpay/gear/common/update/AppVersionTableFetcher\$Notice;)V",
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun buildSpayAccountFixUnit() = HookUnitSpec(
        unitId = UNIT_SPAY_ACCOUNT_FIX,
        featureId = FEATURE_SPAY_ACCOUNT_FIX,
        targetPackages = setOf(PackageNames.SPAY_GEAR),
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = SyncConfig.KEY_SPAY_SKIP_ACCOUNT_CHECK,
        configGatingMode = ConfigGatingMode.INSTALL_TIME,
        points = listOf(
            HookPointSpec(
                pointId = "sa_select_region",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(
                            SPAY_SA_UTILS,
                            "selectSamsungAccountTokenAndUserInfoRegion",
                            "()Ljava/lang/String;",
                        ),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_non_sec_request_token",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_SA_NON_SEC, "j", "()V", isStatic = false),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_NON_SEC,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = emptyList(),
                        usingStrings = listOf("requestSAAccessToken"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_NON_SEC,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = emptyList(),
                        usingNumbers = listOf(18L),
                    ),
                ),
                postValidators = listOf(
                    MemberValidator.StaticModifier(false),
                    MemberValidator.ParamCount(exact = 0),
                ),
            ),
            HookPointSpec(
                pointId = "sa_non_sec_has_account",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_SA_NON_SEC, "c", "()Z", isStatic = false),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_NON_SEC,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        returnType = "boolean",
                        paramTypes = emptyList(),
                        methodNameCandidates = listOf("c"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_non_sec_cached_id",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(
                                    SPAY_SA_NON_SEC,
                                    "b",
                                    "()Ljava/lang/String;",
                                    isStatic = false,
                                ),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_NON_SEC,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        returnType = "java.lang.String",
                        paramTypes = emptyList(),
                        usingStrings = listOf("samsung_account_email"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_non_sec_refresh",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_SA_NON_SEC, "o", "()V", isStatic = false),
                            ),
                        ),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_non_sec_notify",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(
                                    SPAY_SA_MANAGER,
                                    "n",
                                    "(IILandroid/os/Bundle;)V",
                                    isStatic = false,
                                ),
                            ),
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(
                                    SPAY_SA_NON_SEC,
                                    "n",
                                    "(IILandroid/os/Bundle;)V",
                                    isStatic = false,
                                ),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_MANAGER,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = listOf("int", "int", "android.os.Bundle"),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_NON_SEC,
                        modifierConstraint = ModifierConstraint.NON_STATIC_ONLY,
                        paramTypes = listOf("int", "int", "android.os.Bundle"),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_country_iso_selector",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_COUNTRY_ISO, "b", isStatic = true),
                            ),
                        ),
                    ),
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_COUNTRY_ISO,
                        modifierConstraint = ModifierConstraint.STATIC_ONLY,
                        paramTypes = emptyList(),
                    ),
                ),
            ),
            HookPointSpec(
                pointId = "sa_pref_read_token",
                kind = MemberKind.METHOD,
                role = PointRole.REFLECT_CALL,
                importance = PointImportance.OPTIONAL_CAPABILITY,
                allowInProcessFallback = false,
                cardinality = MatchCardinality.EXACT_ONE,
                strategies = listOf(
                    ResolutionStrategy.DexStructuralSignature(
                        ownerClassName = SPAY_SA_PREF,
                        usingStrings = listOf("samsung_account_refresh_token"),
                    ),
                    ResolutionStrategy.VersionProfiledMap(
                        profiles = listOf(
                            VersionProfileEntry(
                                packageName = PackageNames.SPAY_GEAR,
                                versionNamePrefix = "5.",
                                target = ExactSymbolTarget(SPAY_SA_PREF, "h", isStatic = false),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    // ---- 6. Lightweight Anchor Probes (Mi Health / Xiaomi DeskClock / System Bluetooth) ----

    private fun buildMiHealthAnchorUnit() = HookUnitSpec(
        unitId = UNIT_MI_HEALTH_ANCHOR,
        featureId = "health_bridge",
        targetPackages = setOf(PackageNames.MI_HEALTH),
        processScope = ProcessScope.EXACT_SUFFIX,
        processSuffix = ":device",
        installPhase = InstallPhase.AFTER_APP_CREATE,
        requireFirstPackage = false,
        configSwitchKey = null,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "mi_health_data_provider",
                kind = MemberKind.METHOD,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(
                            owner = MI_HEALTH_DATA_PROVIDER,
                            name = "call",
                            descriptor = "(Ljava/lang/String;Ljava/lang/String;Landroid/os/Bundle;)Landroid/os/Bundle;",
                            isStatic = false,
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun buildDeskClockAnchorUnit() = HookUnitSpec(
        unitId = UNIT_DESKCLOCK_ANCHOR,
        featureId = "alarm_sync",
        targetPackages = setOf(PackageNames.DESKCLOCK),
        processScope = ProcessScope.MAIN_ONLY,
        installPhase = InstallPhase.EARLY_PACKAGE_READY,
        requireFirstPackage = true,
        configSwitchKey = null,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            // Xiaomi DeskClock's AdditionProvider inherits ContentProvider.call(String, String, Bundle)
            // from the Android framework rather than overriding it directly in DEX (verified on v18.37.0),
            // and preinstalled system APKs may also be dexpreopt-stripped. Probe the Xiaomi-specific
            // AdditionProvider class directly and permit runtime reflection fallback when DEX is stripped.
            HookPointSpec(
                pointId = "deskclock_addition_provider",
                kind = MemberKind.CLASS,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(
                        ExactSymbolTarget(owner = DESKCLOCK_ADDITION_PROVIDER),
                    ),
                ),
            ),
        ),
    )

    private fun buildBluetoothAnchorUnit() = HookUnitSpec(
        unitId = UNIT_BLUETOOTH_ANCHOR,
        featureId = "watch_bt_battery_broadcast",
        targetPackages = BLUETOOTH_SET,
        processScope = ProcessScope.ALL_PROCESSES,
        installPhase = InstallPhase.EARLY_PACKAGE_READY,
        requireFirstPackage = true,
        configSwitchKey = null,
        configGatingMode = ConfigGatingMode.LIVE_PER_CALL,
        points = listOf(
            HookPointSpec(
                pointId = "bt_adapter_service",
                kind = MemberKind.CLASS,
                role = PointRole.HOOK_TARGET,
                importance = PointImportance.REQUIRED,
                allowInProcessFallback = true,
                strategies = listOf(
                    ResolutionStrategy.ExactSymbol(ExactSymbolTarget(owner = BLUETOOTH_ADAPTER_SERVICE)),
                    ResolutionStrategy.RuntimeProbe(
                        probeId = "bt_adapter_service_class",
                        description = "Verify AdapterService class presence in APEX/stripped Bluetooth host",
                    ),
                ),
            ),
        ),
    )
}
