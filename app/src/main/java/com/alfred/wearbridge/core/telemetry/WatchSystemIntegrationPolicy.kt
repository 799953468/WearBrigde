package com.alfred.wearbridge.core.telemetry

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import java.util.Locale

/** Payload published to the `com.android.bluetooth` hook for system Bluetooth battery display. */
data class BluetoothBatteryPayload(
    val macAddress: String?,
    val batteryLevel: Int,
    val charging: Boolean,
    val connected: Boolean,
)

/** Payload published to `com.mi.health:device` for HyperOS Converged Device Control Center. */
data class DeviceCenterPayload(
    val deviceId: String,
    val title: String,
    val macAddress: String,
    val batteryLevel: Int,
    val charging: Boolean,
    val connected: Boolean,
    val remove: Boolean,
)

/**
 * Pure JVM-testable policy & payload encoder for:
 * 1. System Bluetooth battery announcement (`com.android.bluetooth` RemoteDevices + Metadata).
 * 2. Xiaomi HyperOS Converged Device Control Center (`com.milink.service.device` via `com.mi.health`).
 */
object WatchSystemIntegrationPolicy {
    const val DEFAULT_WATCH_TITLE = "Galaxy Watch"
    const val DEFAULT_DEVICE_CENTER_ID = "${HealthBridgeContract.DEVICE_CENTER_ID_PREFIX}default"

    const val MILINK_DEVICE_AUTHORITY = "com.milink.service.device"
    const val MILINK_DEVICE_META_URI = "content://$MILINK_DEVICE_AUTHORITY/device"
    const val MILINK_CATEGORY_HEALTH = "health"
    const val MILINK_DEVICE_TYPE_WATCH = "watch"
    const val MILINK_STATE_OFFLINE = 0
    const val MILINK_STATE_ONLINE = 1

    const val BT_METADATA_DEVICE_TYPE = 17
    const val BT_METADATA_MAIN_BATTERY = 18
    const val BT_METADATA_MAIN_CHARGING = 19

    private val MAC_REGEX = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
    private val COMPACT_MAC_REGEX = Regex("^[0-9A-Fa-f]{12}$")

    /** Normalizes a Bluetooth MAC address to uppercase `AA:BB:CC:DD:EE:FF`, or null if invalid. */
    fun normalizeMac(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (MAC_REGEX.matches(trimmed)) {
            return trimmed.uppercase(Locale.ROOT)
        }
        val compact = trimmed.replace("-", "").replace(":", "")
        if (COMPACT_MAC_REGEX.matches(compact)) {
            return compact.uppercase(Locale.ROOT).chunked(2).joinToString(":")
        }
        return null
    }

    /** Deterministic URL-safe MiLink DeviceControl ID prefixed with `wearbridge_watch_`. */
    fun buildDeviceCenterId(macAddress: String?): String {
        val normalized = normalizeMac(macAddress) ?: return DEFAULT_DEVICE_CENTER_ID
        val compact = normalized.replace(":", "").lowercase(Locale.ROOT)
        return "${HealthBridgeContract.DEVICE_CENTER_ID_PREFIX}$compact"
    }

    fun isManagedDeviceCenterId(did: String?): Boolean =
        !did.isNullOrBlank() && did.startsWith(HealthBridgeContract.DEVICE_CENTER_ID_PREFIX)

    fun buildBluetoothPayload(
        state: WatchTelemetryState,
        config: SyncConfig,
    ): BluetoothBatteryPayload {
        val mac = normalizeMac(state.deviceId)
        val active = config.watchBatteryTelemetry &&
            config.watchBluetoothBatteryBroadcast &&
            !state.isDisconnected &&
            state.hasBatteryLevel
        return BluetoothBatteryPayload(
            macAddress = mac,
            batteryLevel = if (active) state.batteryLevel.coerceIn(0, 100) else -1,
            charging = active && state.isCharging,
            connected = active,
        )
    }

    fun buildDeviceCenterPayload(
        state: WatchTelemetryState,
        config: SyncConfig,
    ): DeviceCenterPayload {
        val mac = normalizeMac(state.deviceId).orEmpty()
        val id = buildDeviceCenterId(mac)
        val enabled = config.watchBatteryTelemetry && config.watchDeviceCenterBridge
        val connected = enabled && !state.isDisconnected &&
            (state.connectionType.isConnected || state.hasBatteryLevel)
        val level = if (connected && state.hasBatteryLevel) state.batteryLevel.coerceIn(0, 100) else -1
        val title = state.deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_WATCH_TITLE
        return DeviceCenterPayload(
            deviceId = id,
            title = title,
            macAddress = mac,
            batteryLevel = level,
            charging = connected && state.isCharging,
            connected = connected,
            remove = !enabled,
        )
    }

    /**
     * Encodes battery level (0..100) in the exact `com.miui.circulate.device.api.BatteryInfo.flat()`
     * format written by Mi Health's `XmsDeviceControlManager`: `[0.85]` (or `""` if unknown).
     */
    fun formatMiLinkBatteryJson(batteryLevel: Int): String {
        if (batteryLevel !in 0..100) return ""
        val fraction = batteryLevel / 100.0
        return "[$fraction]"
    }

    /** Encodes a public drawable icon (`Icon.TYPE_RES = 1`) for `DeviceControlProvider`. */
    fun formatMiLinkResIconJson(packageName: String, resId: Int): String {
        if (packageName.isBlank() || resId == 0) return ""
        return "{\"t\":1,\"d\":{\"pkg\":\"${escapeJson(packageName)}\",\"id\":$resId}}"
    }

    /** Encodes `DeviceControlPrivateData` JSON expected by HyperOS WatchControlView. */
    fun formatMiLinkPrivateDataJson(model: String = DEFAULT_WATCH_TITLE): String {
        val safeModel = model.trim().ifEmpty { DEFAULT_WATCH_TITLE }
        return "{\"isSupportStopFind\":false,\"radius\":0,\"width\":0,\"height\":0,\"model\":\"${escapeJson(safeModel)}\"}"
    }

    private fun escapeJson(value: String): String = buildString(value.length + 4) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }
}
