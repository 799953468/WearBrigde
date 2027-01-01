package com.alfred.wearbridge.hook.bluetooth

import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.compat.HookAvailabilityState
import com.alfred.wearbridge.core.compat.InstallSummaryUnit
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.telemetry.BluetoothBatteryPayload
import com.alfred.wearbridge.core.telemetry.WatchSystemIntegrationPolicy
import com.alfred.wearbridge.hook.compat.HookCompatReporter
import com.alfred.wearbridge.hook.compat.HookOrchestrator
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * System Bluetooth (`com.android.bluetooth` / `com.google.android.bluetooth`) battery announcer hook.
 *
 * Listens for [BridgeActions.BLUETOOTH_BATTERY_PUBLISH] broadcasts and feeds Galaxy Watch battery
 * level + charging state directly into Android's `RemoteDevices` and `AdapterService` metadata DB:
 * - Updates `RemoteDevices.updateBatteryLevel(device, level, fromBas = true)` so
 *   `BluetoothDevice.getBatteryLevel()` returns the real percentage and the system emits the
 *   genuine `android.bluetooth.device.action.BATTERY_LEVEL_CHANGED` broadcast (visible in
 *   Settings -> Bluetooth, Status Bar Bluetooth indicator, and Battery Widget).
 * - Updates `METADATA_MAIN_BATTERY` (18) and `METADATA_MAIN_CHARGING` (19) via
 *   `AdapterService.setMetadata(...)` for richer device detail cards and charging indicators.
 * - Resets battery level & metadata cleanly on watch disconnect or when toggled off.
 */
internal object BluetoothBatteryHook {
    private const val ADAPTER_SERVICE_CLASS = "com.android.bluetooth.btservice.AdapterService"
    internal const val COMPAT_UNIT_ID = WearBridgeHookCatalog.UNIT_BLUETOOTH_ANCHOR
    internal const val COMPAT_PHASE_TAG = "BT_ADAPTER_EARLY"

    private val earlyInstalled = AtomicBoolean(false)
    private val receiverInstalled = AtomicBoolean(false)

    @Volatile
    private var adapterServiceClass: Class<*>? = null

    @Volatile
    private var adapterServiceInstance: Any? = null

    @Volatile
    private var lastPayload: BluetoothBatteryPayload? = null

    fun installEarly(target: HookTarget) {
        if (!PackageNames.isBluetoothPackage(target.packageName)) return

        val cls = Reflect.loadClassOrNull(ADAPTER_SERVICE_CLASS, target.classLoader) ?: run {
            HookLog.i("AdapterService not found in ${target.processName}, BT battery hook skipped")
            return
        }
        if (!earlyInstalled.compareAndSet(false, true)) return
        adapterServiceClass = cls

        val startMs = System.currentTimeMillis()
        var installedHooks = 0

        for (method in Reflect.findMethods(cls, "setAdapterService")) {
            safely("hook AdapterService.setAdapterService") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val instance = chain.args.firstOrNull()
                    if (instance != null) {
                        adapterServiceInstance = instance
                        HookLog.i("captured AdapterService instance")
                        (instance as? Context)?.let { serviceCtx ->
                            val appCtx = serviceCtx.applicationContext ?: serviceCtx
                            ensureReceiverRegistered(appCtx, target.processName)
                            safely("attach Bluetooth service context") {
                                HookOrchestrator.shared.attachContext(appCtx)
                            }
                        }
                        val cached = lastPayload
                        if (cached != null && cached.connected && HookConfig.current().watchBluetoothBatteryBroadcast) {
                            safely("re-apply cached watch BT battery") {
                                applyPayload(cached)
                            }
                        }
                    }
                    result
                }
                installedHooks++
            }
        }
        for (method in Reflect.findMethods(cls, "onCreate")) {
            safely("hook AdapterService.onCreate") {
                HookRuntime.hook(method).intercept { chain ->
                    val result = chain.proceed()
                    val self = chain.thisObject
                    if (self != null) {
                        if (adapterServiceInstance == null) {
                            adapterServiceInstance = self
                        }
                        (self as? Context)?.let { serviceCtx ->
                            val appCtx = serviceCtx.applicationContext ?: serviceCtx
                            ensureReceiverRegistered(appCtx, target.processName)
                            safely("attach Bluetooth service context") {
                                HookOrchestrator.shared.attachContext(appCtx)
                            }
                        }
                    }
                    result
                }
                installedHooks++
            }
        }
        if (installedHooks > 0) {
            reportAdapterServiceInstalled(
                target = target,
                installedHooks = installedHooks,
                elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
            )
        }
        HookLog.i(
            "BT battery early hook installed in ${target.processName} " +
                "(pkg=${target.packageName}, hooks=$installedHooks)",
        )
    }

    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isBluetoothPackage(target.packageName)) return
        installEarly(target)
        if (adapterServiceClass == null) {
            adapterServiceClass = Reflect.loadClassOrNull(ADAPTER_SERVICE_CLASS, target.classLoader)
        }
        safely("attach Bluetooth application context") {
            HookOrchestrator.shared.attachContext(app)
        }
        ensureReceiverRegistered(app, target.processName)
    }

    internal fun reportAdapterServiceInstalled(
        target: HookTarget,
        installedHooks: Int,
        elapsedMs: Long,
        reporter: HookCompatReporter = HookOrchestrator.shared.reporter,
    ) {
        if (installedHooks <= 0) return
        safely("report Bluetooth AdapterService install summary") {
            reporter.reportInstallSummary(
                packageName = target.packageName,
                processName = target.processName,
                fastKey = target.fastKey,
                phaseTag = COMPAT_PHASE_TAG,
                units = listOf(
                    InstallSummaryUnit(
                        unitId = COMPAT_UNIT_ID,
                        state = HookAvailabilityState.AVAILABLE,
                        installedHooks = installedHooks,
                        elapsedMs = elapsedMs.coerceAtLeast(0L),
                        fallbackUsed = true,
                    ),
                ),
            )
        }
    }

    private fun ensureReceiverRegistered(context: Context, processName: String) {
        if (!receiverInstalled.compareAndSet(false, true)) return
        HookDsl.registerExportedReceiver(
            context = context,
            action = BridgeActions.BLUETOOTH_BATTERY_PUBLISH,
            logLabel = "BT watch battery publish",
            allowedPackages = setOf(PackageNames.MODULE) + PackageNames.PLUGIN_PACKAGES,
        ) { _, intent ->
            if (intent != null) handlePublishIntent(intent)
        }
        HookLog.i("BT battery receiver installed in $processName")
    }

    private fun handlePublishIntent(intent: Intent) {
        val rawMac = intent.getStringExtra(BridgeActions.EXTRA_DEVICE_ID)
        val level = intent.getIntExtra(BridgeActions.EXTRA_BATTERY_LEVEL, -1)
        val charging = intent.getBooleanExtra(BridgeActions.EXTRA_CHARGING, false)
        val connected = intent.getBooleanExtra(BridgeActions.EXTRA_CONNECTED, level in 0..100)

        val payload = BluetoothBatteryPayload(
            macAddress = WatchSystemIntegrationPolicy.normalizeMac(rawMac),
            batteryLevel = if (connected && level in 0..100) level else -1,
            charging = connected && charging,
            connected = connected && level in 0..100,
        )
        lastPayload = payload

        val config = HookConfig.current()
        if (!config.watchBluetoothBatteryBroadcast && payload.connected) {
            HookLog.i("BT watch battery publish ignored (switch disabled)")
            return
        }
        applyPayload(payload)
    }

    private fun applyPayload(payload: BluetoothBatteryPayload) {
        val adapterService = resolveAdapterService() ?: run {
            HookLog.i("AdapterService not ready yet, deferring BT watch battery update")
            return
        }
        val device = resolveWatchDevice(adapterService, payload.macAddress) ?: run {
            HookLog.i("watch BluetoothDevice not found (mac=${payload.macAddress ?: "auto"})")
            return
        }
        val remoteDevices = resolveRemoteDevices(adapterService) ?: run {
            HookLog.i("RemoteDevices not available on AdapterService")
            return
        }

        if (payload.connected && payload.batteryLevel in 0..100) {
            val updated = updateRemoteBatteryLevel(remoteDevices, device, payload.batteryLevel)
            setDeviceMetadata(
                adapterService = adapterService,
                device = device,
                key = WatchSystemIntegrationPolicy.BT_METADATA_MAIN_BATTERY,
                value = payload.batteryLevel.toString(),
            )
            setDeviceMetadata(
                adapterService = adapterService,
                device = device,
                key = WatchSystemIntegrationPolicy.BT_METADATA_MAIN_CHARGING,
                value = payload.charging.toString(),
            )
            HookLog.i(
                "announced watch BT battery: addr=${device.address.takeLast(5)} " +
                    "level=${payload.batteryLevel}% charging=${payload.charging} updated=$updated",
            )
        } else {
            resetRemoteBatteryLevel(remoteDevices, device)
            setDeviceMetadata(
                adapterService = adapterService,
                device = device,
                key = WatchSystemIntegrationPolicy.BT_METADATA_MAIN_BATTERY,
                value = "-1",
            )
            setDeviceMetadata(
                adapterService = adapterService,
                device = device,
                key = WatchSystemIntegrationPolicy.BT_METADATA_MAIN_CHARGING,
                value = "false",
            )
            HookLog.i("reset watch BT battery: addr=${device.address.takeLast(5)}")
        }
    }

    private fun resolveAdapterService(): Any? {
        adapterServiceInstance?.let { return it }
        val cls = adapterServiceClass ?: return null
        val resolved = runOrNull { Reflect.getStaticObjectField(cls, "sAdapterService") }
            ?: runOrNull { Reflect.callStaticMethod(cls, "deprecatedGetAdapterService") }
            ?: runOrNull { Reflect.callStaticMethod(cls, "getAdapterService") }
        if (resolved != null) {
            adapterServiceInstance = resolved
        }
        return resolved
    }

    private fun resolveRemoteDevices(adapterService: Any): Any? =
        runOrNull { Reflect.callMethod(adapterService, "getRemoteDevices") }
            ?: runOrNull { Reflect.getObjectField(adapterService, "mRemoteDevices") }

    private fun resolveWatchDevice(adapterService: Any, mac: String?): BluetoothDevice? {
        if (!mac.isNullOrBlank()) {
            val byService = runOrNull {
                Reflect.findMethodExact(adapterService.javaClass, "getRemoteDevice", String::class.java)
                    .invoke(adapterService, mac) as? BluetoothDevice
            }
            if (byService != null) return byService
            @Suppress("DEPRECATION")
            val byAdapter = runOrNull { BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(mac) }
            if (byAdapter != null) return byAdapter
        }

        // Fallback: find a bonded Galaxy Watch / Watch metadata device when MAC was not yet observed.
        val bonded = runOrNull {
            @Suppress("UNCHECKED_CAST")
            Reflect.callMethod(adapterService, "getBondedDevices") as? Array<BluetoothDevice>
        }?.toList() ?: runOrNull {
            @Suppress("DEPRECATION", "MissingPermission")
            BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.toList()
        }.orEmpty()

        return bonded.firstOrNull { dev ->
            val name = runOrNull {
                @Suppress("MissingPermission")
                dev.name
            }.orEmpty()
            name.contains("Galaxy Watch", ignoreCase = true)
        } ?: bonded.firstOrNull { dev ->
            val meta = runOrNull {
                Reflect.findMethodExact(
                    adapterService.javaClass,
                    "getMetadata",
                    BluetoothDevice::class.java,
                    Int::class.javaPrimitiveType!!,
                ).invoke(adapterService, dev, WatchSystemIntegrationPolicy.BT_METADATA_DEVICE_TYPE) as? ByteArray
            }
            meta != null && String(meta, StandardCharsets.UTF_8).equals("Watch", ignoreCase = true)
        }
    }

    private fun updateRemoteBatteryLevel(
        remoteDevices: Any,
        device: BluetoothDevice,
        level: Int,
    ): Boolean {
        val cls = remoteDevices.javaClass
        // Android 13-17 signature: updateBatteryLevel(BluetoothDevice, int, boolean fromBas)
        val threeArg = runOrNull {
            Reflect.findMethodExact(
                cls,
                "updateBatteryLevel",
                BluetoothDevice::class.java,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
            )
        }
        if (threeArg != null) {
            return runOrNull {
                threeArg.invoke(remoteDevices, device, level, true)
                true
            } ?: false
        }
        // Fallback 2-arg signature: updateBatteryLevel(BluetoothDevice, int)
        val twoArg = runOrNull {
            Reflect.findMethodExact(
                cls,
                "updateBatteryLevel",
                BluetoothDevice::class.java,
                Int::class.javaPrimitiveType!!,
            )
        }
        if (twoArg != null) {
            return runOrNull {
                twoArg.invoke(remoteDevices, device, level)
                true
            } ?: false
        }
        HookLog.i("RemoteDevices.updateBatteryLevel signature not found")
        return false
    }

    private fun resetRemoteBatteryLevel(remoteDevices: Any, device: BluetoothDevice) {
        val cls = remoteDevices.javaClass
        val twoArg = runOrNull {
            Reflect.findMethodExact(
                cls,
                "resetBatteryLevel",
                BluetoothDevice::class.java,
                Boolean::class.javaPrimitiveType!!,
            )
        }
        if (twoArg != null) {
            runOrNull { twoArg.invoke(remoteDevices, device, true) }
            runOrNull { twoArg.invoke(remoteDevices, device, false) }
            return
        }
        val oneArg = runOrNull {
            Reflect.findMethodExact(cls, "resetBatteryLevel", BluetoothDevice::class.java)
        }
        if (oneArg != null) {
            runOrNull { oneArg.invoke(remoteDevices, device) }
        }
    }

    private fun setDeviceMetadata(
        adapterService: Any,
        device: BluetoothDevice,
        key: Int,
        value: String,
    ) {
        runOrNull {
            val method = Reflect.findMethodExact(
                adapterService.javaClass,
                "setMetadata",
                BluetoothDevice::class.java,
                Int::class.javaPrimitiveType!!,
                ByteArray::class.java,
            )
            method.invoke(adapterService, device, key, value.toByteArray(StandardCharsets.UTF_8))
        }
    }
}
