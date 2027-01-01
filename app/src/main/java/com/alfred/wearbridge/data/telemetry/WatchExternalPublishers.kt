package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.Intent
import android.util.Log
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.telemetry.BluetoothBatteryPayload
import com.alfred.wearbridge.core.telemetry.DeviceCenterPayload
import com.alfred.wearbridge.core.telemetry.WatchSystemIntegrationPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.Executors

/**
 * Publishes live watch battery & connection state to:
 * 1. Android system Bluetooth (`com.android.bluetooth` or `com.google.android.bluetooth` via
 *    [BridgeActions.BLUETOOTH_BATTERY_PUBLISH]).
 * 2. HyperOS Converged Device Control Center (`com.milink.service.device` via `com.mi.health:device`
 *    headless `content call`, gated strictly on [EffectiveConfig.watchDeviceCenterBridge]).
 */
class WatchExternalPublishers(
    context: Context,
    private val shell: ShellExecutor = RootShell,
    private val capabilitiesProvider: (() -> DeviceCapabilities)? = null,
) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-ExtPub").apply { isDaemon = true }
    }

    @Volatile
    private var lastBluetoothPayload: BluetoothBatteryPayload? = null

    @Volatile
    private var lastDeviceCenterPayload: DeviceCenterPayload? = null

    /** Publishes updated state to system Bluetooth and (on HyperOS) Device Center asynchronously. */
    fun publish(
        state: WatchTelemetryState,
        config: SyncConfig,
        forceBluetooth: Boolean = false,
        forceDeviceCenter: Boolean = false,
    ) {
        val caps = capabilitiesProvider?.invoke()
        val effective = caps?.let { EffectiveConfig(config, it) }

        val btTargetPackage = caps?.hostPackageOf(CapabilityId.BT_BATTERY_BROADCAST)
            ?: PackageNames.BLUETOOTH_PACKAGES.firstOrNull(::isPackageInstalled)
            ?: PackageNames.BLUETOOTH
        val btConfig = if (effective != null && !effective.watchBluetoothBatteryBridge) {
            config.copy(watchBluetoothBatteryBroadcast = false)
        } else {
            config
        }
        val btPayload = WatchSystemIntegrationPolicy.buildBluetoothPayload(state, btConfig)

        val deviceCenterSupported = caps?.isAvailable(CapabilityId.HYPEROS_DEVICE_CENTER)
            ?: (isPackageInstalled(PackageNames.MILINK_SERVICE) && isPackageInstalled(PackageNames.MI_HEALTH))
        val dcConfig = if (effective != null && !effective.watchDeviceCenterBridge) {
            config.copy(watchDeviceCenterBridge = false)
        } else {
            config
        }
        val dcPayload = WatchSystemIntegrationPolicy.buildDeviceCenterPayload(state, dcConfig)

        val shouldSendBt = (caps == null || caps.isAvailable(CapabilityId.BT_BATTERY_BROADCAST)) &&
            (forceBluetooth || btPayload != lastBluetoothPayload)
        val shouldSendDc = deviceCenterSupported && (forceDeviceCenter || dcPayload != lastDeviceCenterPayload)

        if (!shouldSendBt && !shouldSendDc) return

        executor.execute {
            if (shouldSendBt) {
                lastBluetoothPayload = btPayload
                sendBluetoothBroadcast(btPayload, btTargetPackage)
            }
            if (shouldSendDc) {
                lastDeviceCenterPayload = dcPayload
                syncDeviceCenter(dcPayload)
            }
        }
    }

    private fun sendBluetoothBroadcast(payload: BluetoothBatteryPayload, targetPackage: String) {
        try {
            val intent = Intent(BridgeActions.BLUETOOTH_BATTERY_PUBLISH).apply {
                setPackage(targetPackage)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                if (!payload.macAddress.isNullOrBlank()) {
                    putExtra(BridgeActions.EXTRA_DEVICE_ID, payload.macAddress)
                }
                putExtra(BridgeActions.EXTRA_BATTERY_LEVEL, payload.batteryLevel)
                putExtra(BridgeActions.EXTRA_CHARGING, payload.charging)
                putExtra(BridgeActions.EXTRA_CONNECTED, payload.connected)
            }
            BridgeBroadcasts.send(appContext, intent)
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "failed to publish watch BT battery broadcast to $targetPackage", t)
        }
    }

    private fun syncDeviceCenter(payload: DeviceCenterPayload) {
        if (!isPackageInstalled(PackageNames.MILINK_SERVICE) || !isPackageInstalled(PackageNames.MI_HEALTH)) {
            return
        }
        val cmd = buildDeviceCenterContentCallCommand(payload)
        val result = try {
            shell.exec(cmd, timeoutSec = 10L)
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "device center content call failed", t)
            null
        }
        if (result != null && result.ok && result.text.contains("ok=true")) {
            return
        }
        // Fallback: explicit broadcast to Mi Health (works if `:device` is already awake).
        try {
            val intent = Intent(HealthBridgeContract.ACTION_DEVICE_CENTER_SYNC).apply {
                setPackage(PackageNames.MI_HEALTH)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                putExtra(HealthBridgeContract.EXTRA_DC_REMOVE, payload.remove)
                putExtra(HealthBridgeContract.EXTRA_DC_DEVICE_ID, payload.deviceId)
                putExtra(HealthBridgeContract.EXTRA_DC_TITLE, payload.title)
                putExtra(HealthBridgeContract.EXTRA_DC_MAC, payload.macAddress)
                putExtra(HealthBridgeContract.EXTRA_DC_BATTERY, payload.batteryLevel)
                putExtra(HealthBridgeContract.EXTRA_DC_CHARGING, payload.charging)
                putExtra(HealthBridgeContract.EXTRA_DC_CONNECTED, payload.connected)
            }
            BridgeBroadcasts.send(appContext, intent)
        } catch (t: Throwable) {
            Log.w(PackageNames.LOG_TAG, "failed to send device center fallback broadcast", t)
        }
    }

    private fun isPackageInstalled(packageName: String): Boolean = try {
        appContext.packageManager.getPackageInfo(packageName, 0)
        true
    } catch (_: Throwable) {
        false
    }

    companion object {
        /**
         * Builds the headless `content call` shell command targeting `com.mi.health:device`.
         *
         * Android's `content` CLI splits `--extra` tokens on `:` and rejects values containing
         * colons (e.g. `B0:64:E0:0D:8F:E3`), so MAC is passed in compact 12-hex form and title
         * is URL-safe Base64 encoded.
         */
        fun buildDeviceCenterContentCallCommand(payload: DeviceCenterPayload): String {
            val arg = if (payload.remove) "remove" else "upsert"
            val compactMac = payload.macAddress
                .replace(":", "")
                .replace("-", "")
                .filter { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }
            val titleB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.title.toByteArray(StandardCharsets.UTF_8))
            val safeId = payload.deviceId
                .replace(":", "_")
                .filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }
            return buildString {
                append("content call --uri ")
                append(HealthBridgeContract.MI_MAIN_PROVIDER_URI)
                append(" --method ").append(HealthBridgeContract.METHOD_DEVICE_CENTER_SYNC)
                append(" --arg ").append(arg)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_REMOVE).append(":b:").append(payload.remove)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_DEVICE_ID).append(":s:").append(safeId)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_TITLE_B64).append(":s:").append(titleB64)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_MAC).append(":s:").append(compactMac)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_BATTERY).append(":i:").append(payload.batteryLevel)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_CHARGING).append(":b:").append(payload.charging)
                append(" --extra ").append(HealthBridgeContract.EXTRA_DC_CONNECTED).append(":b:").append(payload.connected)
            }
        }
    }
}
