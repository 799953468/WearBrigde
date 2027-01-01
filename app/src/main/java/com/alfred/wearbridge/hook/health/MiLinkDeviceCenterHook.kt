package com.alfred.wearbridge.hook.health

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.telemetry.DeviceCenterPayload
import com.alfred.wearbridge.core.telemetry.WatchSystemIntegrationPolicy
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

/**
 * HyperOS Converged Device Control Center (`com.milink.service.device`) bridge running inside
 * `com.mi.health:device`.
 *
 * Why `com.mi.health:device`?
 * 1. `com.milink.service`'s `DeviceControlProvider` restricts access to Xiaomi-signed system apps
 *    and an explicit package allowlist that includes `com.mi.health` (already in WearBridge's
 *    LSPosed scope).
 * 2. When a user taps the watch card in Control Center / Smart Hub (`WatchControlView`), MiLink
 *    binds to `com.mi.health`'s `DeviceSettingsXmsService` (also in `:device`) to query live
 *    connection status (`checkDeviceConnectStatus`), battery level (`getDeviceBattery`), and
 *    "More Settings" (`jumpToMiHealthPage`).
 *
 * Only synthetic device IDs prefixed with [HealthBridgeContract.DEVICE_CENTER_ID_PREFIX] are
 * intercepted; real Xiaomi watches/bands managed by Mi Health are never modified or deleted.
 */
internal object MiLinkDeviceCenterHook {
    private const val XMS_API_IMPL_CLASS =
        "com.xiaomi.fitness.devicesettings.xms.DeviceSettingsXmsApiImpl"
    private const val PREFS_NAME = "wearbridge_device_center"
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_TITLE = "title"
    private const val KEY_MAC = "mac"
    private const val KEY_BATTERY = "battery"
    private const val KEY_CHARGING = "charging"
    private const val KEY_CONNECTED = "connected"
    private const val KEY_UPDATED_AT = "updated_at"
    private const val RECENT_INTERACTION_WINDOW_MS = 60_000L

    private val DEVICE_META_URI: Uri = Uri.parse(WatchSystemIntegrationPolicy.MILINK_DEVICE_META_URI)

    private val hooksInstalled = AtomicBoolean(false)

    @Volatile
    private var cachedSnapshot: DeviceCenterPayload? = null

    @Volatile
    private var lastManagedInteractionAtMs: Long = 0L

    fun install(target: HookTarget, application: Application) {
        if (target.packageName != PackageNames.MI_HEALTH) return
        if (target.processName != HealthBridgeContract.MI_DEVICE_PROCESS) return
        if (!hooksInstalled.compareAndSet(false, true)) return

        loadSnapshot(application)?.let { cachedSnapshot = it }
        installXmsApiHooks(target.classLoader, application)

        HookDsl.registerExportedReceiver(
            context = application,
            action = HealthBridgeContract.ACTION_DEVICE_CENTER_SYNC,
            logLabel = "MiLink device center sync",
            allowedPackages = setOf(PackageNames.MODULE),
            allowPrivilegedShell = true,
        ) { _, intent ->
            val payload = intent?.let(::parsePayloadFromIntent) ?: return@registerExportedReceiver
            safely("apply device center sync broadcast") {
                applySync(application, payload)
            }
        }
        HookLog.i("MiLink Device Center hook installed in ${target.processName}")
    }

    /** Called by [MiHealthSinkHook]'s `DataContentProvider.call` interception for headless wake. */
    fun handleProviderCall(application: Application, arg: String?, extras: Bundle?): Bundle {
        val payload = parsePayloadFromBundle(arg, extras)
            ?: return Bundle().apply {
                putBoolean(HealthBridgeContract.BUNDLE_OK, false)
                putString(HealthBridgeContract.BUNDLE_STATUS, HealthBridgeContract.STATUS_ERROR)
                putString(HealthBridgeContract.BUNDLE_ERROR, "invalid device center payload")
            }
        return try {
            val ok = applySync(application, payload)
            Bundle().apply {
                putBoolean(HealthBridgeContract.BUNDLE_OK, ok)
                putString(
                    HealthBridgeContract.BUNDLE_STATUS,
                    if (ok) HealthBridgeContract.STATUS_OK else HealthBridgeContract.STATUS_ERROR,
                )
            }
        } catch (t: Throwable) {
            HookLog.e("device center provider sync failed", t)
            Bundle().apply {
                putBoolean(HealthBridgeContract.BUNDLE_OK, false)
                putString(HealthBridgeContract.BUNDLE_STATUS, HealthBridgeContract.STATUS_ERROR)
                putString(HealthBridgeContract.BUNDLE_ERROR, t.message ?: t.toString())
            }
        }
    }

    private fun applySync(application: Application, payload: DeviceCenterPayload): Boolean {
        val resolver = application.contentResolver
        val previousId = cachedSnapshot?.deviceId ?: loadSnapshot(application)?.deviceId

        if (payload.remove) {
            var deleted = false
            val targets = linkedSetOf(payload.deviceId)
            if (!previousId.isNullOrBlank()) targets.add(previousId)
            for (id in targets) {
                if (!WatchSystemIntegrationPolicy.isManagedDeviceCenterId(id)) continue
                val rows = runOrNull {
                    resolver.delete(Uri.withAppendedPath(DEVICE_META_URI, id), null, null)
                } ?: 0
                if (rows > 0) deleted = true
            }
            cachedSnapshot = null
            clearSnapshot(application)
            HookLog.i("removed watch from HyperOS Device Center (id=${payload.deviceId}, deleted=$deleted)")
            return true
        }

        // If MAC transitioned from `default` to a real MAC, clean up the old synthetic row first.
        if (!previousId.isNullOrBlank() &&
            previousId != payload.deviceId &&
            WatchSystemIntegrationPolicy.isManagedDeviceCenterId(previousId)
        ) {
            runOrNull {
                resolver.delete(Uri.withAppendedPath(DEVICE_META_URI, previousId), null, null)
            }
        }

        val iconJson = resolveWatchIconJson(application)
        val stateValue = if (payload.connected) {
            WatchSystemIntegrationPolicy.MILINK_STATE_ONLINE
        } else {
            WatchSystemIntegrationPolicy.MILINK_STATE_OFFLINE
        }
        val batteryJson = WatchSystemIntegrationPolicy.formatMiLinkBatteryJson(payload.batteryLevel)
        val privateDataJson = WatchSystemIntegrationPolicy.formatMiLinkPrivateDataJson(payload.title)

        val values = ContentValues().apply {
            put("id", payload.deviceId)
            put("category", WatchSystemIntegrationPolicy.MILINK_CATEGORY_HEALTH)
            put("deviceType", WatchSystemIntegrationPolicy.MILINK_DEVICE_TYPE_WATCH)
            put("title", payload.title)
            put("subtitle", "")
            put("icon", iconJson)
            put("state", stateValue)
            put("accountId", "")
            put("mac", payload.macAddress)
            put("battery", batteryJson)
            put("ssid", "")
            put("privateData", privateDataJson)
            put("updateTime", System.currentTimeMillis())
            put("priority", 0)
            put("pinTime", 0L)
            put("pinIcon", "")
        }

        val insertedUri = resolver.insert(DEVICE_META_URI, values)
        cachedSnapshot = payload
        saveSnapshot(application, payload)
        HookLog.i(
            "synced watch to HyperOS Device Center: id=${payload.deviceId} " +
                "title=${payload.title} state=$stateValue battery=${payload.batteryLevel}% uri=$insertedUri",
        )
        return insertedUri != null
    }

    private fun installXmsApiHooks(cl: ClassLoader, application: Application) {
        val apiCls = Reflect.loadClassOrNull(XMS_API_IMPL_CLASS, cl) ?: run {
            HookLog.i("DeviceSettingsXmsApiImpl not found, XMS card hooks skipped")
            return
        }

        for (method in Reflect.findMethods(apiCls, "checkDeviceConnectStatus")) {
            safely("hook DeviceSettingsXmsApiImpl.checkDeviceConnectStatus") {
                HookRuntime.hook(method).intercept { chain ->
                    val decoded = decodeDid(chain.args.firstOrNull() as? String)
                    if (WatchSystemIntegrationPolicy.isManagedDeviceCenterId(decoded)) {
                        lastManagedInteractionAtMs = System.currentTimeMillis()
                        val snap = currentSnapshot(application)
                        val connected = snap != null && snap.connected && !snap.remove
                        HookLog.i("XMS checkDeviceConnectStatus($decoded) -> ${if (connected) 1 else 0}")
                        if (connected) 1 else 0
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(apiCls, "getDeviceBattery")) {
            safely("hook DeviceSettingsXmsApiImpl.getDeviceBattery") {
                HookRuntime.hook(method).intercept { chain ->
                    val decoded = decodeDid(chain.args.firstOrNull() as? String)
                    if (WatchSystemIntegrationPolicy.isManagedDeviceCenterId(decoded)) {
                        lastManagedInteractionAtMs = System.currentTimeMillis()
                        val snap = currentSnapshot(application)
                        val level = snap?.takeIf { it.connected && it.batteryLevel in 0..100 }?.batteryLevel
                        val result = level?.toString() ?: "-1"
                        HookLog.i("XMS getDeviceBattery($decoded) -> $result")
                        result
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(apiCls, "jumpToMiHealthPage")) {
            safely("hook DeviceSettingsXmsApiImpl.jumpToMiHealthPage") {
                HookRuntime.hook(method).intercept { chain ->
                    val elapsed = System.currentTimeMillis() - lastManagedInteractionAtMs
                    if (elapsed in 0..RECENT_INTERACTION_WINDOW_MS) {
                        HookLog.i("XMS jumpToMiHealthPage redirected to Galaxy Wearable / WearBridge")
                        launchWatchCompanionApp(application)
                        null
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(apiCls, "startFindDevice")) {
            safely("hook DeviceSettingsXmsApiImpl.startFindDevice") {
                HookRuntime.hook(method).intercept { chain ->
                    val decoded = decodeDid(chain.args.firstOrNull() as? String)
                    if (WatchSystemIntegrationPolicy.isManagedDeviceCenterId(decoded)) {
                        lastManagedInteractionAtMs = System.currentTimeMillis()
                        val callback = chain.args.getOrNull(1)
                        HookLog.i("XMS startFindDevice($decoded) -> opening Galaxy Wearable")
                        launchWatchCompanionApp(application)
                        // Notify callback immediately so WatchControlView does not hang in loading state.
                        if (callback != null) {
                            runOrNull {
                                Reflect.findMethodExact(callback.javaClass, "onResult", Int::class.javaPrimitiveType!!)
                                    .invoke(callback, 0)
                            }
                        }
                        null
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun launchWatchCompanionApp(context: Context) {
        val pm = context.packageManager
        val intent = pm.getLaunchIntentForPackage(PackageNames.WEARABLE)
            ?: pm.getLaunchIntentForPackage(PackageNames.MODULE)
            ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runOrNull { context.startActivity(intent) }
    }

    private fun resolveWatchIconJson(context: Context): String {
        val milinkPkg = PackageNames.MILINK_SERVICE
        val resId = runOrNull {
            val res = context.packageManager.getResourcesForApplication(milinkPkg)
            res.getIdentifier("circulate_device_watch", "drawable", milinkPkg)
        } ?: 0
        if (resId != 0) {
            return WatchSystemIntegrationPolicy.formatMiLinkResIconJson(milinkPkg, resId)
        }
        return ""
    }

    private fun decodeDid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runOrNull { URLDecoder.decode(raw, "UTF-8") } ?: raw
    }

    private fun parsePayloadFromIntent(intent: Intent): DeviceCenterPayload? {
        val remove = intent.getBooleanExtra(HealthBridgeContract.EXTRA_DC_REMOVE, false)
        val deviceId = intent.getStringExtra(HealthBridgeContract.EXTRA_DC_DEVICE_ID)
            ?.takeIf { it.isNotBlank() }
            ?: WatchSystemIntegrationPolicy.DEFAULT_DEVICE_CENTER_ID
        val title = intent.getStringExtra(HealthBridgeContract.EXTRA_DC_TITLE)
            ?.takeIf { it.isNotBlank() }
            ?: WatchSystemIntegrationPolicy.DEFAULT_WATCH_TITLE
        val mac = WatchSystemIntegrationPolicy.normalizeMac(
            intent.getStringExtra(HealthBridgeContract.EXTRA_DC_MAC),
        ).orEmpty()
        val battery = intent.getIntExtra(HealthBridgeContract.EXTRA_DC_BATTERY, -1)
        val charging = intent.getBooleanExtra(HealthBridgeContract.EXTRA_DC_CHARGING, false)
        val connected = intent.getBooleanExtra(HealthBridgeContract.EXTRA_DC_CONNECTED, false)
        return DeviceCenterPayload(
            deviceId = deviceId,
            title = title,
            macAddress = mac,
            batteryLevel = battery,
            charging = charging,
            connected = connected,
            remove = remove,
        )
    }

    private fun parsePayloadFromBundle(arg: String?, extras: Bundle?): DeviceCenterPayload? {
        val remove = extras?.getBoolean(HealthBridgeContract.EXTRA_DC_REMOVE, false)
            ?: (arg == "remove")
        val deviceId = extras?.getString(HealthBridgeContract.EXTRA_DC_DEVICE_ID)
            ?.takeIf { it.isNotBlank() }
            ?: WatchSystemIntegrationPolicy.DEFAULT_DEVICE_CENTER_ID
        val titleFromB64 = extras?.getString(HealthBridgeContract.EXTRA_DC_TITLE_B64)
            ?.takeIf { it.isNotBlank() }
            ?.let { encoded ->
                runOrNull {
                    String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8)
                }?.trim()?.takeIf { it.isNotEmpty() }
            }
        val title = titleFromB64
            ?: extras?.getString(HealthBridgeContract.EXTRA_DC_TITLE)
                ?.takeIf { it.isNotBlank() }
            ?: WatchSystemIntegrationPolicy.DEFAULT_WATCH_TITLE
        val mac = WatchSystemIntegrationPolicy.normalizeMac(
            extras?.getString(HealthBridgeContract.EXTRA_DC_MAC),
        ).orEmpty()
        val battery = extras?.getInt(HealthBridgeContract.EXTRA_DC_BATTERY, -1) ?: -1
        val charging = extras?.getBoolean(HealthBridgeContract.EXTRA_DC_CHARGING, false) ?: false
        val connected = extras?.getBoolean(HealthBridgeContract.EXTRA_DC_CONNECTED, false) ?: false
        return DeviceCenterPayload(
            deviceId = deviceId,
            title = title,
            macAddress = mac,
            batteryLevel = battery,
            charging = charging,
            connected = connected,
            remove = remove,
        )
    }

    private fun currentSnapshot(context: Context): DeviceCenterPayload? =
        cachedSnapshot ?: loadSnapshot(context)?.also { cachedSnapshot = it }

    private fun saveSnapshot(context: Context, payload: DeviceCenterPayload) {
        safely("save device center snapshot") {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DEVICE_ID, payload.deviceId)
                .putString(KEY_TITLE, payload.title)
                .putString(KEY_MAC, payload.macAddress)
                .putInt(KEY_BATTERY, payload.batteryLevel)
                .putBoolean(KEY_CHARGING, payload.charging)
                .putBoolean(KEY_CONNECTED, payload.connected)
                .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
                .commit()
        }
    }

    private fun loadSnapshot(context: Context): DeviceCenterPayload? = runOrNull {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val deviceId = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() } ?: return@runOrNull null
        DeviceCenterPayload(
            deviceId = deviceId,
            title = prefs.getString(KEY_TITLE, WatchSystemIntegrationPolicy.DEFAULT_WATCH_TITLE)
                ?: WatchSystemIntegrationPolicy.DEFAULT_WATCH_TITLE,
            macAddress = prefs.getString(KEY_MAC, "").orEmpty(),
            batteryLevel = prefs.getInt(KEY_BATTERY, -1),
            charging = prefs.getBoolean(KEY_CHARGING, false),
            connected = prefs.getBoolean(KEY_CONNECTED, false),
            remove = false,
        )
    }

    private fun clearSnapshot(context: Context) {
        safely("clear device center snapshot") {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
