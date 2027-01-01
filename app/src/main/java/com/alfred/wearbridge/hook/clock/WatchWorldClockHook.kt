package com.alfred.wearbridge.hook.clock

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.alfred.wearbridge.core.clock.BridgeWorldClockCity
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.clock.WorldClockCodec
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.ClockBridgeTarget
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) world clock bridge.
 *
 * Verified against `_re/apk/dex/classes7.dex`:
 * 1. Spoofs `worldclock.helper.ClockPackageInfo` (`isInstalled = true`, static version fields) so
 *    `WCCompanion.init()` enters `initInternal()` instead of aborting for missing Samsung Clock.
 * 2. Spoofs `WCUtil.Companion.getDeviceManufacturer()` to `"samsung"` and redirects phone-open
 *    actions (`openClockPackage`, `openAddCity`, `openAddCityPopUp`, `openWorldClockCity`) to
 *    Xiaomi DeskClock (`com.android.deskclock`).
 * 3. Bypasses `WCDataHelper.Companion.init()` (which registers an observer on nonexistent
 *    `content://com.sec.android.provider.stri_s1_worldclock/HOMEZONE/`) and backs
 *    `WCDataHelper.Companion.getClockData(Context, long)` with Xiaomi DeskClock cities fetched
 *    over `AdditionProvider` Binder IPC, encoded into Samsung's native `CitySyncItem` + SSE JSON
 *    schema (`ClockSyncData`).
 * 4. Listens for DeskClock world clock change broadcasts and triggers `WCDataHelper.addCityData`
 *    so `/c_worldclock` updates immediately on the watch.
 */
internal object WatchWorldClockHook {
    private const val WC_CLOCK_INFO_CLASS =
        "com.samsung.android.companionapps.worldclock.helper.ClockPackageInfo"
    private const val WC_DATA_HELPER_CLASS =
        "com.samsung.android.companionapps.worldclock.helper.WCDataHelper"
    private const val WC_DATA_HELPER_COMPANION_CLASS = "$WC_DATA_HELPER_CLASS\$Companion"
    private const val WC_UTIL_CLASS =
        "com.samsung.android.companionapps.worldclock.Util.WCUtil"
    private const val WC_UTIL_COMPANION_CLASS = "$WC_UTIL_CLASS\$Companion"
    private const val CITY_SYNC_ITEM_CLASS =
        "com.samsung.android.companionapps.worldclock.sync.CitySyncItem"
    private const val CLOCK_SYNC_DATA_CLASS =
        "com.samsung.android.companionapps.worldclock.sync.ClockSyncData"

    private val installed = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val latestSnapshot = AtomicReference<List<BridgeWorldClockCity>?>(null)

    private val worker
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.worker

    private fun activeClockTarget(context: Context? = null): ClockBridgeTarget? {
        if (!ClockHookSupport.isFeatureEnabled(ClockBridgeContract.KEY_WORLD_CLOCK_SYNC_ENABLED, true)) {
            return null
        }
        return HookCapabilities.resolveClockBridge(context)
    }

    private fun isBridgeActive(context: Context? = null): Boolean =
        activeClockTarget(context) != null

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!installed.compareAndSet(false, true)) return

        val cl = target.classLoader
        installClockPackageInfoHook(cl)
        installWCUtilHooks(cl)
        installWCDataHelperHooks(cl)
        ClockHookSupport.onApplicationReady("WatchWorldClockHook") { app ->
            HookCapabilities.primeClockFallback(app)
            registerBridgeReceiver(app, cl)
        }
        HookLog.i("watch world clock hooks installed in ${target.processName}")
    }

    private fun installClockPackageInfoHook(cl: ClassLoader) {
        val infoCls = Reflect.loadClassOrNull(WC_CLOCK_INFO_CLASS, cl) ?: run {
            HookLog.i("worldclock ClockPackageInfo not found, world clock hook skipped")
            return
        }

        val initInfo = runOrNull {
            Reflect.findMethodExact(infoCls, "initInfo", Context::class.java)
        }
        if (initInfo != null) {
            safely("hook worldclock ClockPackageInfo.initInfo") {
                HookRuntime.hook(initInfo).intercept { chain ->
                    val result = chain.proceed()
                    val ctx = chain.args.firstOrNull() as? Context
                    if (isBridgeActive(ctx)) {
                        spoofWorldClockInfo(infoCls)
                    }
                    result
                }
            }
        }

        for (method in Reflect.findMethods(infoCls, "isInstalled")) {
            safely("hook worldclock ClockPackageInfo.isInstalled") {
                HookDsl.hookForceTrueWhen(method) { isBridgeActive() }
            }
        }
    }

    private fun spoofWorldClockInfo(infoCls: Class<*>) = safely("spoof worldclock ClockPackageInfo") {
        val alreadyInstalled = runOrNull {
            Reflect.getStaticObjectField(infoCls, "isInstalled") as? Boolean
        } == true
        val currentVersion = runOrNull {
            Reflect.getStaticObjectField(infoCls, "versionCode") as? Int
        } ?: -1
        if (alreadyInstalled && currentVersion >= ClockBridgeContract.SPOOFED_WORLDCLOCK_VERSION_CODE) {
            return@safely
        }
        Reflect.setStaticObjectField(infoCls, "isInstalled", true)
        Reflect.setStaticObjectField(
            infoCls,
            "versionCode",
            ClockBridgeContract.SPOOFED_WORLDCLOCK_VERSION_CODE,
        )
        Reflect.setStaticObjectField(
            infoCls,
            "longVersionCode",
            ClockBridgeContract.SPOOFED_WORLDCLOCK_LONG_VERSION_CODE,
        )
        HookLog.i(
            "spoofed worldclock ClockPackageInfo installed=true v=${ClockBridgeContract.SPOOFED_WORLDCLOCK_VERSION_CODE}",
        )
    }

    private fun installWCUtilHooks(cl: ClassLoader) {
        val companionCls = Reflect.loadClassOrNull(WC_UTIL_COMPANION_CLASS, cl) ?: return

        for (method in Reflect.findMethods(companionCls, "getDeviceManufacturer")) {
            safely("hook WCUtil.getDeviceManufacturer") {
                HookRuntime.hook(method).intercept { chain ->
                    if (isBridgeActive()) "samsung" else chain.proceed()
                }
            }
        }

        val launchMethods = listOf(
            "openClockPackage",
            "openAddCity",
            "openAddCityPopUp",
            "openWorldClockCity",
        )
        for (methodName in launchMethods) {
            for (method in Reflect.findMethods(companionCls, methodName)) {
                safely("hook WCUtil.$methodName") {
                    HookRuntime.hook(method).intercept { chain ->
                        val ctx = chain.args.firstOrNull() as? Context
                        if (!isBridgeActive(ctx)) return@intercept chain.proceed()
                        if (ctx == null) return@intercept Unit
                        openDeskClock(ctx)
                        Unit
                    }
                }
            }
        }
    }

    private fun installWCDataHelperHooks(cl: ClassLoader) {
        val companionCls = Reflect.loadClassOrNull(WC_DATA_HELPER_COMPANION_CLASS, cl) ?: run {
            HookLog.i("WCDataHelper.Companion not found, world clock data hook skipped")
            return
        }

        // Avoid registering a ContentObserver on nonexistent Samsung WorldClock URI.
        for (method in Reflect.findMethods(companionCls, "init")) {
            safely("hook WCDataHelper.init") {
                HookRuntime.hook(method).intercept { chain ->
                    val ctx = chain.args.firstOrNull() as? Context
                    if (isBridgeActive(ctx)) {
                        HookLog.i("WCDataHelper.init bypassed (using DeskClock worldclock bridge)")
                        Unit
                    } else {
                        chain.proceed()
                    }
                }
            }
        }

        for (method in Reflect.findMethods(companionCls, "getClockData")) {
            val returnType = method.returnType
            safely("hook WCDataHelper.getClockData") {
                HookRuntime.hook(method).intercept { chain ->
                    val context = chain.args.getOrNull(0) as? Context ?: return@intercept chain.proceed()
                    if (!isBridgeActive(context)) return@intercept chain.proceed()
                    val timestamp = (chain.args.getOrNull(1) as? Long) ?: System.currentTimeMillis()
                    val cities = queryDeskClockWorldClocks(context) ?: latestSnapshot.get().orEmpty()
                    val built = buildWorldClockReturnValue(cl, returnType, cities, timestamp)
                    if (built != null) {
                        HookLog.i("WCDataHelper.getClockData bridged ${cities.size} world clock cities")
                        built
                    } else {
                        chain.proceed()
                    }
                }
            }
        }
    }

    private fun registerBridgeReceiver(app: Application, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(ClockBridgeContract.ACTION_WORLDCLOCK_LIST_CHANGED)
            addAction(ClockBridgeContract.ACTION_WORLDCLOCK_SYNC_NOW)
        }
        val registered = HookDsl.registerExportedReceiverHandle(
            context = app,
            filter = filter,
            logLabel = "watch world clock bridge",
            allowedPackages = setOf(PackageNames.DESKCLOCK, PackageNames.MODULE),
            allowPrivilegedShell = true,
        ) { receiver, context, intent ->
            val action = intent?.action ?: return@registerExportedReceiverHandle
            val ctx = context?.applicationContext ?: app
            if (!isBridgeActive(ctx)) return@registerExportedReceiverHandle
            when (action) {
                ClockBridgeContract.ACTION_WORLDCLOCK_LIST_CHANGED -> {
                    val json = intent.getStringExtra(ClockBridgeContract.EXTRA_WORLDCLOCKS_JSON)
                    if (!json.isNullOrBlank()) {
                        latestSnapshot.set(WorldClockCodec.decodeBridgeList(json))
                    }
                    triggerWorldClockSync(ctx, cl, receiver.goAsync(), "world clock list changed")
                }

                ClockBridgeContract.ACTION_WORLDCLOCK_SYNC_NOW ->
                    triggerWorldClockSync(ctx, cl, receiver.goAsync(), "manual world clock sync")
            }
        }
        if (registered == null) {
            receiverRegistered.set(false)
        } else {
            HookLog.i("watch world clock bridge receiver registered")
        }
    }

    private fun triggerWorldClockSync(
        context: Context,
        cl: ClassLoader,
        pendingResult: BroadcastReceiver.PendingResult,
        reason: String,
    ) {
        ClockHookSupport.dispatchBroadcastAsync(worker, pendingResult, reason) {
            Reflect.loadClassOrNull(WC_CLOCK_INFO_CLASS, cl)?.let { spoofWorldClockInfo(it) }
            val helperCls = Reflect.loadClassOrNull(WC_DATA_HELPER_CLASS, cl) ?: run {
                HookLog.e("$WC_DATA_HELPER_CLASS not found")
                return@dispatchBroadcastAsync
            }
            val companion = Reflect.getStaticFieldByType(
                helperCls,
                setOf(WC_DATA_HELPER_COMPANION_CLASS, WC_DATA_HELPER_CLASS),
            ) ?: run {
                HookLog.e("WCDataHelper companion not found on ${helperCls.name}")
                return@dispatchBroadcastAsync
            }
            Reflect.callMethod(companion, "addCityData", context)
            HookLog.i("triggered watch world clock sync ($reason)")
        }
    }

    private fun queryDeskClockWorldClocks(context: Context): List<BridgeWorldClockCity>? {
        val bundle = ClockHookSupport.callDeskClockBridge(
            context = context,
            method = ClockBridgeContract.METHOD_WORLDCLOCK_LIST,
        ) ?: return null
        if (!bundle.getBoolean(ClockBridgeContract.EXTRA_OK, false)) {
            HookLog.i(
                "DeskClock worldclock query failed: ${bundle.getString(ClockBridgeContract.EXTRA_ERROR)}",
            )
            return null
        }
        val list = WorldClockCodec.decodeBridgeList(
            bundle.getString(ClockBridgeContract.EXTRA_WORLDCLOCKS_JSON),
        )
        latestSnapshot.set(list)
        return list
    }

    /**
     * Builds the return object expected by `WCDataHelper.Companion.getClockData(Context, long)`:
     * - Watch7 plugin (`2.2.15.x`): returns `ArrayList<CitySyncItem>` directly (`ClockSyncData` absent).
     * - WatchUnite plugin: returns `ClockSyncData(ArrayList<CitySyncItem>, String sseCityJson)`.
     */
    internal fun buildWorldClockReturnValue(
        cl: ClassLoader,
        returnType: Class<*>,
        cities: List<BridgeWorldClockCity>,
        timestampMs: Long,
        citySyncItemClassName: String = CITY_SYNC_ITEM_CLASS,
        clockSyncDataClassName: String = CLOCK_SYNC_DATA_CLASS,
    ): Any? = try {
        val itemCls = Reflect.loadClass(citySyncItemClassName, cl)
        val itemCtor = Reflect.findConstructorExact(
            itemCls,
            Int::class.javaPrimitiveType!!,
            Long::class.javaPrimitiveType!!,
        )
        val payload = WorldClockCodec.toSamsungPayload(cities, timestampMs)
        val syncItems = ArrayList<Any>(payload.items.size)
        for (item in payload.items) {
            syncItems.add(itemCtor.newInstance(item.cityUniqueId, item.timestamp))
        }
        if (List::class.java.isAssignableFrom(returnType)) {
            syncItems
        } else {
            val syncDataCls = Reflect.loadClass(clockSyncDataClassName, cl)
            val syncDataCtor = Reflect.findConstructorExact(
                syncDataCls,
                ArrayList::class.java,
                String::class.java,
            )
            syncDataCtor.newInstance(syncItems, payload.sseCityJson)
        }
    } catch (t: Throwable) {
        HookLog.e(
            "buildWorldClockReturnValue failed (cities=${cities.size}, returnType=${returnType.name})",
            t,
        )
        null
    }

    private fun openDeskClock(context: Context) = safely("open DeskClock from watch worldclock") {
        val clockPkg = activeClockTarget(context)?.packageName ?: return@safely
        val intent = context.packageManager.getLaunchIntentForPackage(clockPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return@safely
        context.startActivity(intent)
    }
}
