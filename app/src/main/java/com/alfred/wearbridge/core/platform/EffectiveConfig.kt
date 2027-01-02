package com.alfred.wearbridge.core.platform

import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.VoiceRecorderPathPolicy
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Orthogonal composition of persisted user preferences ([raw]) and detected host [capabilities].
 *
 * Companion schedulers, receivers, publishers, and remote hook snapshots gate execution on
 * [EffectiveConfig] rather than raw [SyncConfig] booleans, ensuring upgrading users keep their
 * saved preferences intact while unsupported or uninstalled OEM features never fire background
 * jobs, error logs, or false alerts.
 */
data class EffectiveConfig(
    val raw: SyncConfig,
    val capabilities: DeviceCapabilities,
) {
    val miHealthSync: Boolean
        get() = raw.miHealthSync && capabilities.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH)

    val healthConnectSync: Boolean
        get() = raw.healthConnectSync && capabilities.isAvailable(CapabilityId.HEALTH_SINK_HEALTH_CONNECT)

    val anyHealthSinkEnabled: Boolean
        get() = miHealthSync || healthConnectSync

    val healthAutoSync: Boolean
        get() = anyHealthSinkEnabled && raw.healthAutoSync

    val alarmSync: Boolean
        get() = raw.alarmSync && capabilities.isAvailable(CapabilityId.CLOCK_ALARM_BRIDGE)

    val alarmAlertSync: Boolean
        get() = alarmSync && raw.alarmAlertSync

    val alarmWatchControl: Boolean
        get() = alarmSync && raw.alarmWatchControl

    val timerSyncEnabled: Boolean
        get() = raw.timerSyncEnabled && capabilities.isAvailable(CapabilityId.CLOCK_TIMER_BRIDGE)

    val worldClockSyncEnabled: Boolean
        get() = raw.worldClockSyncEnabled && capabilities.isAvailable(CapabilityId.CLOCK_WORLDCLOCK_BRIDGE)

    val watchDeviceCenterBridge: Boolean
        get() = raw.watchBatteryTelemetry &&
            raw.watchDeviceCenterBridge &&
            capabilities.isAvailable(CapabilityId.HYPEROS_DEVICE_CENTER)

    val voiceRecorderMiImport: Boolean
        get() = raw.voiceRecorderMiImport && capabilities.isAvailable(CapabilityId.RECORDER_EXPORT_MIUI)

    val hasColorOsRecorderPreset: Boolean
        get() = capabilities.providerOf(CapabilityId.RECORDER_EXPORT_GENERIC) ==
            DeviceCapabilities.PROVIDER_COLOROS_RECORDER

    val hasFlymeRecorderPreset: Boolean
        get() = capabilities.providerOf(CapabilityId.RECORDER_EXPORT_GENERIC) ==
            DeviceCapabilities.PROVIDER_FLYME_RECORDER

    val hasVivoRecorderPreset: Boolean
        get() = capabilities.providerOf(CapabilityId.RECORDER_EXPORT_GENERIC) ==
            DeviceCapabilities.PROVIDER_VIVO_RECORDER

    val hasRomRecorderPreset: Boolean
        get() = capabilities.isAvailable(CapabilityId.RECORDER_EXPORT_MIUI) ||
            hasColorOsRecorderPreset ||
            hasFlymeRecorderPreset ||
            hasVivoRecorderPreset

    val customVoiceRecorderExportDir: String
        get() = raw.voiceRecorderExportDir.trim()
            .takeIf { it.isNotEmpty() && VoiceRecorderPathPolicy.validateCustomTargetDir(it) == null }
            ?.let(VoiceRecorderPathPolicy::normalizeCustomTargetDir)
            .orEmpty()

    /** ROM-appropriate default archive directory when no custom directory is configured. */
    val defaultVoiceRecorderExportDir: String
        get() = when {
            capabilities.isAvailable(CapabilityId.RECORDER_EXPORT_MIUI) ->
                MediaBridgeContract.DEFAULT_MI_SOUND_RECORDER_DIR
            hasColorOsRecorderPreset || capabilities.profile.romFamily == RomFamily.COLOR_OS ->
                MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR
            hasFlymeRecorderPreset || capabilities.profile.romFamily == RomFamily.FLYME ->
                MediaBridgeContract.DEFAULT_FLYME_SOUND_RECORDER_DIR
            hasVivoRecorderPreset || capabilities.profile.romFamily == RomFamily.ORIGIN_OS ->
                MediaBridgeContract.DEFAULT_VIVO_SOUND_RECORDER_DIR
            else ->
                MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR
        }

    /** Effective target directory used when archiving received Watch Voice Recorder audio files. */
    val resolvedVoiceRecorderExportDir: String
        get() = customVoiceRecorderExportDir.ifEmpty { defaultVoiceRecorderExportDir }

    /**
     * True when the host has an active archive destination (either an adapted ROM recorder preset
     * such as MIUI/HyperOS or ColorOS, or an explicit valid custom export directory).
     */
    val voiceRecorderExportReady: Boolean
        get() = hasRomRecorderPreset || customVoiceRecorderExportDir.isNotEmpty()

    /** True when received watch recordings should be archived and scanned into [resolvedVoiceRecorderExportDir]. */
    val voiceRecorderAutoArchive: Boolean
        get() = raw.voiceRecorderMiImport && voiceRecorderExportReady

    val watchBluetoothBatteryBridge: Boolean
        get() = raw.watchBatteryTelemetry &&
            raw.watchBluetoothBatteryBroadcast &&
            capabilities.isAvailable(CapabilityId.BT_BATTERY_BROADCAST)

    val hyperOsFocusNotification: Boolean
        get() = raw.watchBatteryTelemetry &&
            capabilities.isAvailable(CapabilityId.HYPEROS_FOCUS_NOTIFICATION)

    val liveChargingCapsuleProvider: String?
        get() = if (raw.watchBatteryTelemetry) {
            capabilities.providerOf(CapabilityId.LIVE_CHARGING_CAPSULE)
        } else {
            null
        }

    val cameraControllerEnabled: Boolean
        get() = raw.cameraControllerEnabled && capabilities.isAvailable(CapabilityId.CAMERA_CONTROLLER)

    val clockProviderId: String
        get() = capabilities.providerOf(CapabilityId.CLOCK_ALARM_BRIDGE)
            ?: capabilities.providerOf(CapabilityId.CLOCK_TIMER_BRIDGE)
            ?: capabilities.providerOf(CapabilityId.CLOCK_WORLDCLOCK_BRIDGE)
            ?: ""

    val clockHostPackage: String
        get() = capabilities.hostPackageOf(CapabilityId.CLOCK_ALARM_BRIDGE)
            ?: capabilities.hostPackageOf(CapabilityId.CLOCK_TIMER_BRIDGE)
            ?: capabilities.hostPackageOf(CapabilityId.CLOCK_WORLDCLOCK_BRIDGE)
            ?: ""

    val clockBridgeAuthority: String
        get() = when (clockProviderId) {
            DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK -> AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY
            else -> ""
        }

    val bluetoothHostPackage: String
        get() = capabilities.hostPackageOf(CapabilityId.BT_BATTERY_BROADCAST)
            ?.takeIf { PackageNames.isBluetoothPackage(it) }
            .orEmpty()

    /**
     * Produces the derived read-only capability snapshot keys published alongside `SyncConfig`
     * into libxposed remote preferences so hooked processes apply lightweight O(1) guards without
     * running full ROM or PackageManager scans.
     */
    fun toCapabilitySnapshot(): Map<String, Any> = linkedMapOf(
        KEY_CAP_SCHEMA_VERSION to CAP_SCHEMA_VERSION,
        KEY_CAP_ROM_FAMILY to capabilities.profile.romFamily.name,
        KEY_CAP_CLOCK_PROVIDER_ID to clockProviderId,
        KEY_CAP_CLOCK_PACKAGE to clockHostPackage,
        KEY_CAP_CLOCK_AUTHORITY to clockBridgeAuthority,
        KEY_CAP_BT_PACKAGE to bluetoothHostPackage,
        KEY_CAP_HEALTH_SINK_READY to (capabilities.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH) || healthConnectSync),
        KEY_CAP_RECORDER_EXPORT_READY to voiceRecorderExportReady,
    )

    companion object {
        const val CAP_SCHEMA_VERSION = 1

        const val KEY_CAP_SCHEMA_VERSION = "cap_schema_version"
        const val KEY_CAP_ROM_FAMILY = "cap_rom_family"
        const val KEY_CAP_CLOCK_PROVIDER_ID = "cap_clock_provider_id"
        const val KEY_CAP_CLOCK_PACKAGE = "cap_clock_package"
        const val KEY_CAP_CLOCK_AUTHORITY = "cap_clock_authority"
        const val KEY_CAP_BT_PACKAGE = "cap_bt_package"
        const val KEY_CAP_HEALTH_SINK_READY = "cap_health_sink_ready"
        const val KEY_CAP_RECORDER_EXPORT_READY = "cap_recorder_export_ready"
    }
}
