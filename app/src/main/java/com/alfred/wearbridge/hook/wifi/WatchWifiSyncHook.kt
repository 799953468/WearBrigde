package com.alfred.wearbridge.hook.wifi

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Modifier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Galaxy Wearable plugin (`watchuniteplugin` / `watch7plugin` / `waterplugin`) Wi-Fi config sync
 * bridge verified against `WifiConfigCompanion` and `WifiConfigSyncManager`.
 *
 * How it works without relying on obfuscated GMS Wearable client names (`p0`/`f0`/`k0`/`zzmi`):
 * 1. Hooks `SharedCommonUtils.isChinaModel(Context)` at `PRIORITY_HIGHEST` scoped via a
 *    [ThreadLocal] guard to `WifiConfigCompanion.<init>(Context)` ONLY, so `WifiConfigCompanion`
 *    initializes its native `mNodeClient`, `mMessageClient`, `mWifiConfigSyncManager`, and
 *    `mHandler` even while `WearableRegionHook` spoofs non-China everywhere else.
 * 2. Hooks `WifiConfigSyncManager.getSyncData()` to return WearBridge's Root-parsed JSON payload
 *    (bypassing `WifiManager.getPrivilegedConfiguredNetworks()` which requires `READ_WIFI_CREDENTIAL`).
 * 3. Registers a broadcast receiver for [BridgeActions.WIFI_SYNC_PUSH], stages the JSON in memory,
 *    optionally resets `last_sync_wifi_hash`, and invokes `WifiConfigCompanion.requestToSync()` so
 *    Samsung's native `MessageClient` pushes it to `/w_module_sec_watch_setting/wificonfigsync`.
 *
 * Security invariant: NEVER logs Wi-Fi passwords, PSKs, or the raw JSON payload (count only).
 */
internal object WatchWifiSyncHook {
    private const val SHARED_UTILS_CLASS =
        "com.samsung.android.plugin.sharedlib.utils.SharedCommonUtils"
    private const val WIFI_COMPANION_CLASS =
        "com.samsung.android.companionapps.wifi.WifiConfigCompanion"
    private const val WIFI_SYNC_MANAGER_CLASS =
        "com.samsung.android.companionapps.wifi.WifiConfigSyncManager"

    private val earlyInstalled = AtomicBoolean(false)
    private val receiverRegistered = AtomicBoolean(false)
    private val inWifiCompanionInit = ThreadLocal<Boolean>()

    private val companionRef = AtomicReference<Any?>(null)
    private val stagedPayloadJson = AtomicReference<String?>(null)
    private val stagedNetworkCount = AtomicInteger(0)

    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-WatchWifiSync").apply { isDaemon = true }
    }

    private val bridgeReceiverComponent = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private val isEnabled: Boolean
        get() = HookConfig.current().wifiConfigSyncEnabled

    /**
     * Installs early hooks in `onPackageReady` (before `CompanionAppsApplication.createInSubThread`
     * constructs `WifiConfigCompanion`).
     */
    fun installEarly(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return
        if (!earlyInstalled.compareAndSet(false, true)) return

        val cl = target.classLoader
        installChinaModelScopedBypass(cl)
        installWifiCompanionCtorHook(cl)
        installWifiSyncManagerHook(cl)
        HookLog.i("watch wifi sync early hooks installed in ${target.processName}")
    }

    fun install(target: HookTarget, app: Application) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        if (target.processName != target.packageName) return

        installEarly(target)
        registerSyncReceiver(app, target.classLoader)
    }

    private fun installChinaModelScopedBypass(cl: ClassLoader) {
        val utilsCls = Reflect.loadClassOrNull(SHARED_UTILS_CLASS, cl) ?: return
        val method = Reflect.findMatchingMethod(utilsCls) {
            it.name == "isChinaModel" &&
                Modifier.isStatic(it.modifiers) &&
                it.parameterCount == 1 &&
                it.parameterTypes[0] == Context::class.java &&
                Reflect.isBooleanType(it.returnType)
        } ?: return

        safely("hook SharedCommonUtils.isChinaModel for WifiConfigCompanion") {
            HookRuntime.hook(method)
                .setPriority(XposedInterface.PRIORITY_HIGHEST)
                .intercept { chain ->
                    if (inWifiCompanionInit.get() == true && isEnabled) {
                        true
                    } else {
                        chain.proceed()
                    }
                }
        }
    }

    private fun installWifiCompanionCtorHook(cl: ClassLoader) {
        val companionCls = Reflect.loadClassOrNull(WIFI_COMPANION_CLASS, cl) ?: run {
            HookLog.i("WifiConfigCompanion not found, wifi sync hook skipped")
            return
        }
        val ctor = runOrNull { Reflect.findConstructorExact(companionCls, Context::class.java) }
            ?: return

        safely("hook WifiConfigCompanion.<init>") {
            HookRuntime.hook(ctor).intercept { chain ->
                val allowBypass = isEnabled
                if (allowBypass) inWifiCompanionInit.set(true)
                try {
                    val result = chain.proceed()
                    val self = chain.thisObject
                    if (self != null && isInitializedCompanion(self)) {
                        companionRef.set(self)
                        HookLog.i("WifiConfigCompanion initialized and captured")
                    }
                    result
                } finally {
                    if (allowBypass) inWifiCompanionInit.remove()
                }
            }
        }
    }

    private fun installWifiSyncManagerHook(cl: ClassLoader) {
        val managerCls = Reflect.loadClassOrNull(WIFI_SYNC_MANAGER_CLASS, cl) ?: return
        for (method in Reflect.findMethods(managerCls, "getSyncData")) {
            safely("hook WifiConfigSyncManager.getSyncData") {
                HookRuntime.hook(method).intercept { chain ->
                    if (!isEnabled) return@intercept chain.proceed()
                    val staged = stagedPayloadJson.get()
                    if (!staged.isNullOrBlank()) {
                        val count = stagedNetworkCount.get()
                        HookLog.i("WifiConfigSyncManager.getSyncData supplied $count networks from WearBridge")
                        return@intercept staged
                    }
                    chain.proceed()
                }
            }
        }
    }

    private fun registerSyncReceiver(app: Application, cl: ClassLoader) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter(BridgeActions.WIFI_SYNC_PUSH)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BridgeActions.WIFI_SYNC_PUSH) return
                if (!isEnabled) {
                    HookLog.i("wifi sync push ignored: feature disabled in config")
                    return
                }
                val payloadJson = intent.getStringExtra(BridgeActions.EXTRA_WIFI_PAYLOAD_JSON)
                val networkCount = intent.getIntExtra(BridgeActions.EXTRA_WIFI_NETWORK_COUNT, 0)
                val force = intent.getBooleanExtra(BridgeActions.EXTRA_WIFI_FORCE, true)
                if (payloadJson.isNullOrBlank() || networkCount <= 0) {
                    reportResult(
                        context = app,
                        success = false,
                        networkCount = 0,
                        detail = "收到空的 Wi-Fi 同步数据，已忽略",
                    )
                    return
                }

                val pendingResult = goAsync()
                try {
                    worker.execute {
                        try {
                            handlePush(app, cl, payloadJson, networkCount, force)
                        } catch (t: Throwable) {
                            HookLog.e("wifi sync push failed (count=$networkCount)", t)
                            reportResult(
                                context = app,
                                success = false,
                                networkCount = networkCount,
                                detail = "手表插件推送 Wi-Fi 配置失败：${t.javaClass.simpleName}",
                            )
                        } finally {
                            ignoreErrors { pendingResult.finish() }
                        }
                    }
                } catch (t: Throwable) {
                    HookLog.e("wifi sync worker rejected (count=$networkCount)", t)
                    ignoreErrors { pendingResult.finish() }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            app.registerReceiver(receiver, filter)
        }
        HookLog.i("watch wifi sync receiver registered")
    }

    private fun handlePush(
        app: Application,
        cl: ClassLoader,
        payloadJson: String,
        networkCount: Int,
        force: Boolean,
    ) {
        // Stage payload in memory ONLY; never log payloadJson.
        stagedPayloadJson.set(payloadJson)
        stagedNetworkCount.set(networkCount)

        val companion = ensureCompanionInstance(app, cl)
        if (companion == null) {
            HookLog.e("WifiConfigCompanion unavailable in plugin process")
            reportResult(
                context = app,
                success = false,
                networkCount = networkCount,
                detail = "无法初始化手表插件 WifiConfigCompanion",
            )
            return
        }

        if (force) {
            runOrNull { Reflect.callMethod(companion, "setLastSyncWifiConfigHash", "") }
        }

        // Prefer immediate execution of mStartSync if present, otherwise call requestToSync().
        val startSync = runOrNull { Reflect.getObjectField(companion, "mStartSync") as? Runnable }
        if (startSync != null) {
            startSync.run()
        } else {
            Reflect.callMethod(companion, "requestToSync")
        }

        HookLog.i("wifi config sync triggered for $networkCount networks (force=$force)")
        reportResult(
            context = app,
            success = true,
            networkCount = networkCount,
            detail = "手表插件已触发推送 $networkCount 个 Wi-Fi 配置到手表",
        )
    }

    private fun ensureCompanionInstance(app: Application, cl: ClassLoader): Any? {
        val existing = companionRef.get()
        if (existing != null && isInitializedCompanion(existing)) {
            return existing
        }
        val companionCls = Reflect.loadClassOrNull(WIFI_COMPANION_CLASS, cl) ?: return null
        val ctor = runOrNull { Reflect.findConstructorExact(companionCls, Context::class.java) }
            ?: return null

        inWifiCompanionInit.set(true)
        return try {
            val instance = ctor.newInstance(app)
            if (isInitializedCompanion(instance)) {
                companionRef.set(instance)
                instance
            } else {
                null
            }
        } catch (t: Throwable) {
            HookLog.e("failed to construct WifiConfigCompanion on demand", t)
            null
        } finally {
            inWifiCompanionInit.remove()
        }
    }

    private fun isInitializedCompanion(companion: Any): Boolean =
        runOrNull {
            Reflect.getObjectField(companion, "mMessageClient") != null &&
                Reflect.getObjectField(companion, "mNodeClient") != null
        } == true

    private fun reportResult(
        context: Context,
        success: Boolean,
        networkCount: Int,
        targetCount: Int = 1,
        detail: String,
    ) {
        try {
            context.sendBroadcast(
                Intent(BridgeActions.WIFI_SYNC_RESULT).apply {
                    component = bridgeReceiverComponent
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    putExtra(BridgeActions.EXTRA_WIFI_SUCCESS, success)
                    putExtra(BridgeActions.EXTRA_WIFI_NETWORK_COUNT, networkCount)
                    putExtra(BridgeActions.EXTRA_WIFI_TARGET_COUNT, targetCount)
                    putExtra(BridgeActions.EXTRA_MESSAGE, detail)
                    putExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
                },
            )
        } catch (_: Throwable) {
            // Never propagate IPC failures back into host plugin processes.
        }
    }
}
