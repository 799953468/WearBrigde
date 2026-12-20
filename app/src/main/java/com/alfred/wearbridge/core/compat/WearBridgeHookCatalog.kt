package com.alfred.wearbridge.core.compat

import com.alfred.wearbridge.core.config.SyncConfig

/**
 * Central catalog of declarative [FeatureSpec] and [HookUnitSpec] definitions for WearBridge.
 *
 * Phase 1 ships an empty validated [registry] so legacy non-migrated hooks continue running
 * unchanged while the scanner, remote store, and managed hook orchestrator come online.
 * Phases 2-4 populate [registry] incrementally by migrating hook modules in waves.
 */
object WearBridgeHookCatalog {

    val registry: HookSpecRegistry = HookSpecRegistry.EMPTY

    /** Deterministic 8-hex revision of [registry], embedded in `fastKey` as `r=$specRevision`. */
    val specRevision: String
        get() = registry.specRevision

    /**
     * Resolves whether a unit's [configSwitchKey] is currently enabled in [config].
     * A `null` switch key indicates an always-on or on-demand unit (e.g. `WatchApkInstallHook`).
     */
    fun isSwitchEnabled(configSwitchKey: String?, config: SyncConfig): Boolean = when (configSwitchKey) {
        null -> true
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
}
