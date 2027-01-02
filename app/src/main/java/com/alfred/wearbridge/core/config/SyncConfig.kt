package com.alfred.wearbridge.core.config

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities

/** DND level to use on the phone while the watch is asleep. */
enum class DndLevel(val filter: Int, val label: String) {
    PRIORITY(NotificationManager.INTERRUPTION_FILTER_PRIORITY, "仅限优先打扰"),
    ALARMS(NotificationManager.INTERRUPTION_FILTER_ALARMS, "仅限闹钟"),
    NONE(NotificationManager.INTERRUPTION_FILTER_NONE, "完全静音"),
    ;

    companion object {
        fun fromName(name: String?): DndLevel? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/**
 * Feature switches shared between the companion app and hooked processes via libxposed remote
 * preferences (`PREFS_NAME = "config"`).
 *
 * All 18 legacy preference keys are preserved verbatim for seamless upgrade compatibility.
 */
data class SyncConfig(
    /** Master switch. When off, no automatic DND switching happens on either side. */
    val syncEnabled: Boolean = true,
    /** Watch sleep mode -> phone DND. */
    val sleepToDnd: Boolean = true,
    /** Watch manual DND toggle -> phone DND. */
    val watchDndToDnd: Boolean = true,
    /** Phone DND -> watch (turning from off to on requires restarting the watch plugin). */
    val phoneDndToWatch: Boolean = true,
    val dndLevel: DndLevel = DndLevel.PRIORITY,
    /** Debounce delay before turning phone DND off after watch wakes. */
    val offDelayMs: Long = 1500L,
    /** Only turn off DND that this module enabled and the user did not modify. */
    val onlyRestoreOwn: Boolean = true,
    /** How long to ignore reverse sync caused by this module's own DND change. 0 disables filtering. */
    val suppressWindowMs: Long = 10_000L,
    /** Report sync events to the module app for display. */
    val reportEvents: Boolean = true,
    /** Show a Toast when DND is switched automatically. */
    val syncToast: Boolean = false,
    /** Export Samsung Health data and write it to Mi Health. */
    val miHealthSync: Boolean = true,
    /** Export Samsung Health data and write it directly to Android Health Connect. */
    val healthConnectSync: Boolean = false,
    /** Unlock Samsung Health Monitor region restrictions. */
    val shmRegionUnlock: Boolean = true,
    /** Bypass China-account restrictions in Samsung Health. */
    val shealthRegionUnlock: Boolean = true,
    /** Report the phone vendor as Samsung to the watch. */
    val watchVendorSpoof: Boolean = true,
    /** Report the phone as a Samsung device to Galaxy Wearable and Samsung Pay Gear. */
    val wearableDeviceUnlock: Boolean = true,
    /** Make Galaxy Wearable treat the phone as a non-China model. */
    val wearableRegionUnlock: Boolean = true,
    /** Skip Samsung Pay Gear update checks. */
    val spayUpdateCheckDisabled: Boolean = true,
    /** Skip Samsung Pay Gear account-token step during provisioning. */
    val spaySkipAccountCheck: Boolean = true,
    /** Automatically push Samsung Health dumps to Mi Health in the background. */
    val healthAutoSync: Boolean = true,
    /** Periodic fallback health sync interval in minutes (0 = event-driven only). */
    val healthSyncIntervalMin: Int = 60,
    /** Sync Xiaomi DeskClock alarms with Galaxy Watch native Alarm app. */
    val alarmSync: Boolean = true,
    /** Push phone alarm ringing alerts to the watch and allow watch dismiss/snooze. */
    val alarmAlertSync: Boolean = true,
    /** Allow toggling, editing time, and deleting phone alarms from the watch. */
    val alarmWatchControl: Boolean = true,
    /** Opt-in bypass of Samsung Health Monitor 22-year age check. */
    val unlockShmAgeGate: Boolean = false,
    /** Unlock Samsung Health FlavorUtil and next-gen capability gates. */
    val unlockSHealthAdvanced: Boolean = true,
    /** Collect live watch battery, charging, PSM, and connection telemetry. */
    val watchBatteryTelemetry: Boolean = true,
    /** Notify the phone when the watch finishes charging (threshold or protected full). */
    val watchFullChargeAlert: Boolean = true,
    /** Battery percentage threshold (80-100) for full-charge alerts. */
    val watchFullChargeThreshold: Int = 95,
    /** Notify the phone immediately when Bluetooth connection to the watch drops. */
    val watchDisconnectAlert: Boolean = true,
    /** Announce watch battery level and charging metadata to Android system Bluetooth (`com.android.bluetooth`). */
    val watchBluetoothBatteryBroadcast: Boolean = true,
    /** Publish watch card & live battery to HyperOS Converged Device Control Center (`com.milink.service.device` via `com.mi.health`). */
    val watchDeviceCenterBridge: Boolean = true,
    /** Sync watch theater mode toggle to phone DND / silence. */
    val theaterModeSync: Boolean = true,
    /** Mute phone notification volume while watch is worn and phone screen is off. */
    val wearingAutoMutePhone: Boolean = false,
    /** Enable Root-driven Wi-Fi password sync to Galaxy Watch. */
    val wifiConfigSyncEnabled: Boolean = true,
    /** Sync Xiaomi DeskClock timers with Galaxy Watch native Timer app. */
    val timerSyncEnabled: Boolean = true,
    /** Sync Xiaomi DeskClock world clock cities with Galaxy Watch World Clock. */
    val worldClockSyncEnabled: Boolean = true,
    /** Unlock Samsung calendar enhancement features (China holidays, incremental & cross-profile sync). */
    val calendarEnhanceEnabled: Boolean = true,
    /** Unlock Wi-Fi Direct high-speed transfer for Watch Voice Recorder and suppress VoiceNote update prompt. */
    val voiceRecorderEnhanceEnabled: Boolean = true,
    /** Automatically import received Watch recordings into the configured recorder archive directory. */
    val voiceRecorderMiImport: Boolean = true,
    /** Optional custom archive directory under `/sdcard/...` (blank = ROM default preset). */
    val voiceRecorderExportDir: String = "",
    /** Opt-in Watch Camera Controller Tier A bridge for Xiaomi Camera. */
    val cameraControllerEnabled: Boolean = false,
) {
    /** True when at least one watch -> phone channel is enabled. */
    val anyWatchToPhone: Boolean
        get() = sleepToDnd || watchDndToDnd

    /** Count of currently enabled unlock/extension switches (out of 7). */
    val enabledUnlockCount: Int
        get() = listOf(
            shmRegionUnlock,
            shealthRegionUnlock,
            watchVendorSpoof,
            wearableDeviceUnlock,
            wearableRegionUnlock,
            spayUpdateCheckDisabled,
            spaySkipAccountCheck,
        ).count { it }

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor = editor
        .putBoolean(KEY_SYNC_ENABLED, syncEnabled)
        .putBoolean(KEY_SLEEP_TO_DND, sleepToDnd)
        .putBoolean(KEY_WATCH_DND_TO_DND, watchDndToDnd)
        .putBoolean(KEY_PHONE_DND_TO_WATCH, phoneDndToWatch)
        .putString(KEY_DND_LEVEL, dndLevel.name)
        .putLong(KEY_OFF_DELAY_MS, offDelayMs.coerceIn(MIN_OFF_DELAY_MS, MAX_OFF_DELAY_MS))
        .putBoolean(KEY_ONLY_RESTORE_OWN, onlyRestoreOwn)
        .putLong(
            KEY_SUPPRESS_WINDOW_MS,
            suppressWindowMs.coerceIn(MIN_SUPPRESS_WINDOW_MS, MAX_SUPPRESS_WINDOW_MS),
        )
        .putBoolean(KEY_REPORT_EVENTS, reportEvents)
        .putBoolean(KEY_SYNC_TOAST, syncToast)
        .putBoolean(KEY_MI_HEALTH_SYNC, miHealthSync)
        .putBoolean(KEY_HEALTH_CONNECT_SYNC, healthConnectSync)
        .putBoolean(KEY_SHM_REGION_UNLOCK, shmRegionUnlock)
        .putBoolean(KEY_SHEALTH_REGION_UNLOCK, shealthRegionUnlock)
        .putBoolean(KEY_WATCH_VENDOR_SPOOF, watchVendorSpoof)
        .putBoolean(KEY_WEARABLE_DEVICE_UNLOCK, wearableDeviceUnlock)
        .putBoolean(KEY_WEARABLE_REGION_UNLOCK, wearableRegionUnlock)
        .putBoolean(KEY_SPAY_UPDATE_CHECK_DISABLED, spayUpdateCheckDisabled)
        .putBoolean(KEY_SPAY_SKIP_ACCOUNT_CHECK, spaySkipAccountCheck)
        .putBoolean(KEY_HEALTH_AUTO_SYNC, healthAutoSync)
        .putInt(
            KEY_HEALTH_SYNC_INTERVAL_MIN,
            healthSyncIntervalMin.coerceIn(MIN_HEALTH_SYNC_INTERVAL_MIN, MAX_HEALTH_SYNC_INTERVAL_MIN),
        )
        .putBoolean(KEY_ALARM_SYNC, alarmSync)
        .putBoolean(KEY_ALARM_ALERT_SYNC, alarmAlertSync)
        .putBoolean(KEY_ALARM_WATCH_CONTROL, alarmWatchControl)
        .putBoolean(KEY_UNLOCK_SHM_AGE_GATE, unlockShmAgeGate)
        .putBoolean(KEY_UNLOCK_SHEALTH_ADVANCED, unlockSHealthAdvanced)
        .putBoolean(KEY_WATCH_BATTERY_TELEMETRY, watchBatteryTelemetry)
        .putBoolean(KEY_WATCH_FULL_CHARGE_ALERT, watchFullChargeAlert)
        .putInt(
            KEY_WATCH_FULL_CHARGE_THRESHOLD,
            watchFullChargeThreshold.coerceIn(
                MIN_WATCH_FULL_CHARGE_THRESHOLD,
                MAX_WATCH_FULL_CHARGE_THRESHOLD,
            ),
        )
        .putBoolean(KEY_WATCH_DISCONNECT_ALERT, watchDisconnectAlert)
        .putBoolean(KEY_WATCH_BT_BATTERY_BROADCAST, watchBluetoothBatteryBroadcast)
        .putBoolean(KEY_WATCH_DEVICE_CENTER_BRIDGE, watchDeviceCenterBridge)
        .putBoolean(KEY_THEATER_MODE_SYNC, theaterModeSync)
        .putBoolean(KEY_WEARING_AUTO_MUTE_PHONE, wearingAutoMutePhone)
        .putBoolean(KEY_WIFI_CONFIG_SYNC_ENABLED, wifiConfigSyncEnabled)
        .putBoolean(KEY_TIMER_SYNC_ENABLED, timerSyncEnabled)
        .putBoolean(KEY_WORLD_CLOCK_SYNC_ENABLED, worldClockSyncEnabled)
        .putBoolean(KEY_CALENDAR_ENHANCE_ENABLED, calendarEnhanceEnabled)
        .putBoolean(KEY_VOICE_RECORDER_ENHANCE_ENABLED, voiceRecorderEnhanceEnabled)
        .putBoolean(KEY_VOICE_RECORDER_MI_IMPORT, voiceRecorderMiImport)
        .putString(KEY_VOICE_RECORDER_EXPORT_DIR, voiceRecorderExportDir.trim())
        .putBoolean(KEY_CAMERA_CONTROLLER_ENABLED, cameraControllerEnabled)

    companion object {
        const val PREFS_NAME = "config"

        const val KEY_SYNC_ENABLED = "sync_enabled"
        const val KEY_SLEEP_TO_DND = "sleep_to_dnd"
        const val KEY_WATCH_DND_TO_DND = "watch_dnd_to_dnd"
        const val KEY_PHONE_DND_TO_WATCH = "phone_dnd_to_watch"
        const val KEY_DND_LEVEL = "dnd_level"
        const val KEY_OFF_DELAY_MS = "off_delay_ms"
        const val KEY_ONLY_RESTORE_OWN = "only_restore_own"
        const val KEY_SUPPRESS_WINDOW_MS = "suppress_window_ms"
        const val KEY_REPORT_EVENTS = "report_events"
        const val KEY_SYNC_TOAST = "sync_toast"
        const val KEY_MI_HEALTH_SYNC = "mi_health_sync"
        const val KEY_HEALTH_CONNECT_SYNC = "health_connect_sync"
        const val KEY_SHM_REGION_UNLOCK = "shm_region_unlock"
        const val KEY_SHEALTH_REGION_UNLOCK = "shealth_region_unlock"
        const val KEY_WATCH_VENDOR_SPOOF = "watch_vendor_spoof"
        const val KEY_WEARABLE_DEVICE_UNLOCK = "wearable_device_unlock"
        const val KEY_WEARABLE_REGION_UNLOCK = "wearable_region_unlock"
        const val KEY_SPAY_UPDATE_CHECK_DISABLED = "spay_update_check_disabled"
        const val KEY_SPAY_SKIP_ACCOUNT_CHECK = "spay_skip_account_check"
        const val KEY_HEALTH_AUTO_SYNC = "health_auto_sync"
        const val KEY_HEALTH_SYNC_INTERVAL_MIN = "health_sync_interval_min"
        const val KEY_ALARM_SYNC = "alarm_sync"
        const val KEY_ALARM_ALERT_SYNC = "alarm_alert_sync"
        const val KEY_ALARM_WATCH_CONTROL = "alarm_watch_control"
        const val KEY_UNLOCK_SHM_AGE_GATE = "unlock_shm_age_gate"
        const val KEY_UNLOCK_SHEALTH_ADVANCED = "unlock_shealth_advanced"
        const val KEY_WATCH_BATTERY_TELEMETRY = "watch_battery_telemetry"
        const val KEY_WATCH_FULL_CHARGE_ALERT = "watch_full_charge_alert"
        const val KEY_WATCH_FULL_CHARGE_THRESHOLD = "watch_full_charge_threshold"
        const val KEY_WATCH_DISCONNECT_ALERT = "watch_disconnect_alert"
        const val KEY_WATCH_BT_BATTERY_BROADCAST = "watch_bt_battery_broadcast"
        const val KEY_WATCH_DEVICE_CENTER_BRIDGE = "watch_device_center_bridge"
        const val KEY_THEATER_MODE_SYNC = "theater_mode_sync"
        const val KEY_WEARING_AUTO_MUTE_PHONE = "wearing_auto_mute_phone"
        const val KEY_WIFI_CONFIG_SYNC_ENABLED = "wifi_config_sync_enabled"
        const val KEY_TIMER_SYNC_ENABLED = "timer_sync_enabled"
        const val KEY_WORLD_CLOCK_SYNC_ENABLED = "world_clock_sync_enabled"
        const val KEY_CALENDAR_ENHANCE_ENABLED = "calendar_enhance_enabled"
        const val KEY_VOICE_RECORDER_ENHANCE_ENABLED = "voice_recorder_enhance_enabled"
        const val KEY_VOICE_RECORDER_MI_IMPORT = "voice_recorder_mi_import"
        const val KEY_VOICE_RECORDER_EXPORT_DIR = "voice_recorder_export_dir"
        const val KEY_CAMERA_CONTROLLER_ENABLED = "camera_controller_enabled"

        const val KEY_SUPPRESS_UNTIL = "suppress_until"
        const val KEY_CONFIG_SCHEMA_VERSION = "config_schema_version"
        const val CURRENT_CONFIG_SCHEMA_VERSION = 2

        const val MIN_OFF_DELAY_MS = 0L
        const val MAX_OFF_DELAY_MS = 60_000L
        const val MIN_SUPPRESS_WINDOW_MS = 0L
        const val MAX_SUPPRESS_WINDOW_MS = 120_000L
        const val MIN_HEALTH_SYNC_INTERVAL_MIN = 0
        const val MAX_HEALTH_SYNC_INTERVAL_MIN = 720
        const val MIN_WATCH_FULL_CHARGE_THRESHOLD = 80
        const val MAX_WATCH_FULL_CHARGE_THRESHOLD = 100

        const val TOTAL_UNLOCK_SWITCHES = 7

        val OFF_DELAY_CHOICES = longArrayOf(0L, 1500L, 3000L, 5000L, 10_000L)
        val SUPPRESS_WINDOW_CHOICES = longArrayOf(0L, 3_000L, 5_000L, 10_000L, 30_000L)
        val WATCH_FULL_CHARGE_THRESHOLD_CHOICES = intArrayOf(85, 90, 95, 100)
        val HEALTH_SYNC_INTERVAL_CHOICES: List<Pair<Int, String>> = listOf(
            0 to "仅事件触发",
            30 to "30 分钟",
            60 to "1 小时",
            120 to "2 小时",
            360 to "6 小时",
        )

        private val DEFAULT = SyncConfig()

        /**
         * Returns capability-aware default switches for a fresh installation.
         *
         * Universal features stay enabled on every non-Samsung Android 14+ device, while
         * Xiaomi/HyperOS-bound or optional-host features default to `false` when the host
         * capability is absent (while preserving full-on defaults on Xiaomi/HyperOS devices).
         */
        fun defaultsFor(capabilities: DeviceCapabilities): SyncConfig {
            val miHealthReady = capabilities.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH)
            val alarmReady = capabilities.isAvailable(CapabilityId.CLOCK_ALARM_BRIDGE)
            val timerReady = capabilities.isAvailable(CapabilityId.CLOCK_TIMER_BRIDGE)
            val worldClockReady = capabilities.isAvailable(CapabilityId.CLOCK_WORLDCLOCK_BRIDGE)
            val deviceCenterReady = capabilities.isAvailable(CapabilityId.HYPEROS_DEVICE_CENTER)
            val genericRecorderProvider = capabilities.providerOf(CapabilityId.RECORDER_EXPORT_GENERIC)
            val romRecorderReady = capabilities.isAvailable(CapabilityId.RECORDER_EXPORT_MIUI) ||
                genericRecorderProvider == DeviceCapabilities.PROVIDER_COLOROS_RECORDER ||
                genericRecorderProvider == DeviceCapabilities.PROVIDER_FLYME_RECORDER ||
                genericRecorderProvider == DeviceCapabilities.PROVIDER_VIVO_RECORDER
            val btBatteryReady = capabilities.isAvailable(CapabilityId.BT_BATTERY_BROADCAST)
            return DEFAULT.copy(
                miHealthSync = miHealthReady,
                healthAutoSync = miHealthReady,
                alarmSync = alarmReady,
                timerSyncEnabled = timerReady,
                worldClockSyncEnabled = worldClockReady,
                watchDeviceCenterBridge = deviceCenterReady,
                voiceRecorderMiImport = romRecorderReady,
                watchBluetoothBatteryBroadcast = btBatteryReady,
            )
        }

        fun sharedPrefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun from(prefs: SharedPreferences): SyncConfig = SyncConfig(
            syncEnabled = prefs.getBoolean(KEY_SYNC_ENABLED, DEFAULT.syncEnabled),
            sleepToDnd = prefs.getBoolean(KEY_SLEEP_TO_DND, DEFAULT.sleepToDnd),
            watchDndToDnd = prefs.getBoolean(KEY_WATCH_DND_TO_DND, DEFAULT.watchDndToDnd),
            phoneDndToWatch = prefs.getBoolean(KEY_PHONE_DND_TO_WATCH, DEFAULT.phoneDndToWatch),
            dndLevel = DndLevel.fromName(prefs.getString(KEY_DND_LEVEL, null)) ?: DEFAULT.dndLevel,
            offDelayMs = prefs.getLong(KEY_OFF_DELAY_MS, DEFAULT.offDelayMs)
                .coerceIn(MIN_OFF_DELAY_MS, MAX_OFF_DELAY_MS),
            onlyRestoreOwn = prefs.getBoolean(KEY_ONLY_RESTORE_OWN, DEFAULT.onlyRestoreOwn),
            suppressWindowMs = prefs.getLong(KEY_SUPPRESS_WINDOW_MS, DEFAULT.suppressWindowMs)
                .coerceIn(MIN_SUPPRESS_WINDOW_MS, MAX_SUPPRESS_WINDOW_MS),
            reportEvents = prefs.getBoolean(KEY_REPORT_EVENTS, DEFAULT.reportEvents),
            syncToast = prefs.getBoolean(KEY_SYNC_TOAST, DEFAULT.syncToast),
            miHealthSync = prefs.getBoolean(KEY_MI_HEALTH_SYNC, DEFAULT.miHealthSync),
            healthConnectSync = prefs.getBoolean(KEY_HEALTH_CONNECT_SYNC, DEFAULT.healthConnectSync),
            shmRegionUnlock = prefs.getBoolean(KEY_SHM_REGION_UNLOCK, DEFAULT.shmRegionUnlock),
            shealthRegionUnlock = prefs.getBoolean(
                KEY_SHEALTH_REGION_UNLOCK,
                DEFAULT.shealthRegionUnlock,
            ),
            watchVendorSpoof = prefs.getBoolean(KEY_WATCH_VENDOR_SPOOF, DEFAULT.watchVendorSpoof),
            wearableDeviceUnlock = prefs.getBoolean(
                KEY_WEARABLE_DEVICE_UNLOCK,
                DEFAULT.wearableDeviceUnlock,
            ),
            wearableRegionUnlock = prefs.getBoolean(
                KEY_WEARABLE_REGION_UNLOCK,
                DEFAULT.wearableRegionUnlock,
            ),
            spayUpdateCheckDisabled = prefs.getBoolean(
                KEY_SPAY_UPDATE_CHECK_DISABLED,
                DEFAULT.spayUpdateCheckDisabled,
            ),
            spaySkipAccountCheck = prefs.getBoolean(
                KEY_SPAY_SKIP_ACCOUNT_CHECK,
                DEFAULT.spaySkipAccountCheck,
            ),
            healthAutoSync = prefs.getBoolean(KEY_HEALTH_AUTO_SYNC, DEFAULT.healthAutoSync),
            healthSyncIntervalMin = prefs.getInt(
                KEY_HEALTH_SYNC_INTERVAL_MIN,
                DEFAULT.healthSyncIntervalMin,
            ).coerceIn(MIN_HEALTH_SYNC_INTERVAL_MIN, MAX_HEALTH_SYNC_INTERVAL_MIN),
            alarmSync = prefs.getBoolean(KEY_ALARM_SYNC, DEFAULT.alarmSync),
            alarmAlertSync = prefs.getBoolean(KEY_ALARM_ALERT_SYNC, DEFAULT.alarmAlertSync),
            alarmWatchControl = prefs.getBoolean(KEY_ALARM_WATCH_CONTROL, DEFAULT.alarmWatchControl),
            unlockShmAgeGate = prefs.getBoolean(KEY_UNLOCK_SHM_AGE_GATE, DEFAULT.unlockShmAgeGate),
            unlockSHealthAdvanced = prefs.getBoolean(
                KEY_UNLOCK_SHEALTH_ADVANCED,
                DEFAULT.unlockSHealthAdvanced,
            ),
            watchBatteryTelemetry = prefs.getBoolean(
                KEY_WATCH_BATTERY_TELEMETRY,
                DEFAULT.watchBatteryTelemetry,
            ),
            watchFullChargeAlert = prefs.getBoolean(
                KEY_WATCH_FULL_CHARGE_ALERT,
                DEFAULT.watchFullChargeAlert,
            ),
            watchFullChargeThreshold = prefs.getInt(
                KEY_WATCH_FULL_CHARGE_THRESHOLD,
                DEFAULT.watchFullChargeThreshold,
            ).coerceIn(MIN_WATCH_FULL_CHARGE_THRESHOLD, MAX_WATCH_FULL_CHARGE_THRESHOLD),
            watchDisconnectAlert = prefs.getBoolean(
                KEY_WATCH_DISCONNECT_ALERT,
                DEFAULT.watchDisconnectAlert,
            ),
            watchBluetoothBatteryBroadcast = prefs.getBoolean(
                KEY_WATCH_BT_BATTERY_BROADCAST,
                DEFAULT.watchBluetoothBatteryBroadcast,
            ),
            watchDeviceCenterBridge = prefs.getBoolean(
                KEY_WATCH_DEVICE_CENTER_BRIDGE,
                DEFAULT.watchDeviceCenterBridge,
            ),
            theaterModeSync = prefs.getBoolean(KEY_THEATER_MODE_SYNC, DEFAULT.theaterModeSync),
            wearingAutoMutePhone = prefs.getBoolean(
                KEY_WEARING_AUTO_MUTE_PHONE,
                DEFAULT.wearingAutoMutePhone,
            ),
            wifiConfigSyncEnabled = prefs.getBoolean(
                KEY_WIFI_CONFIG_SYNC_ENABLED,
                DEFAULT.wifiConfigSyncEnabled,
            ),
            timerSyncEnabled = prefs.getBoolean(KEY_TIMER_SYNC_ENABLED, DEFAULT.timerSyncEnabled),
            worldClockSyncEnabled = prefs.getBoolean(
                KEY_WORLD_CLOCK_SYNC_ENABLED,
                DEFAULT.worldClockSyncEnabled,
            ),
            calendarEnhanceEnabled = prefs.getBoolean(
                KEY_CALENDAR_ENHANCE_ENABLED,
                DEFAULT.calendarEnhanceEnabled,
            ),
            voiceRecorderEnhanceEnabled = prefs.getBoolean(
                KEY_VOICE_RECORDER_ENHANCE_ENABLED,
                DEFAULT.voiceRecorderEnhanceEnabled,
            ),
            voiceRecorderMiImport = prefs.getBoolean(
                KEY_VOICE_RECORDER_MI_IMPORT,
                DEFAULT.voiceRecorderMiImport,
            ),
            voiceRecorderExportDir = prefs.getString(
                KEY_VOICE_RECORDER_EXPORT_DIR,
                DEFAULT.voiceRecorderExportDir,
            )?.trim().orEmpty(),
            cameraControllerEnabled = prefs.getBoolean(
                KEY_CAMERA_CONTROLLER_ENABLED,
                DEFAULT.cameraControllerEnabled,
            ),
        )
    }
}
