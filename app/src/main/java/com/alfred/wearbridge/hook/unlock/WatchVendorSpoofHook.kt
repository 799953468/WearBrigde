package com.alfred.wearbridge.hook.unlock

import android.os.Handler
import android.os.Looper
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.safely

/**
 * Rewrites watch-bound host identity messages sent from phone to watch:
 * 1. `CapabilityExchangeMessage.data["vender"]` -> `"samsung"` so the watch's CompanionInfoProvider
 *    records the phone as Samsung (required by watch SHM).
 * 2. `StatusExchangeMessage.data["oneUiVersion"]` -> `70000` (One UI 7.0) instead of `0` when SEM
 *    is unavailable on non-Samsung phones.
 */
internal object WatchVendorSpoofHook {
    private const val CAPABILITY_MESSAGE_CLASS =
        "com.samsung.android.companionservice.capability.CapabilityExchangeMessage"
    private const val STATUS_EXCHANGE_MESSAGE_CLASS =
        "com.samsung.android.companionservice.watchstatus.messenger.StatusExchangeMessage"
    private const val CONNECTION_LINKER_CLASS =
        "com.samsung.android.companionservice.linker.ConnectionCompanionLinker"
    private const val WR_SERVICE_INTERFACE_CLASS =
        "com.samsung.android.companionservice.service.WRCompanionServiceInterface"
    private const val CAPABILITY_LINKER_CLASS =
        "com.samsung.android.companionservice.linker.CapabilityCompanionLinker"

    private const val SPOOFED_ONE_UI_VERSION = 70000
    private const val FIRST_EXCHANGE_DELAY_MS = 8_000L
    private const val SECOND_EXCHANGE_DELAY_MS = 20_000L

    fun install(target: HookTarget) {
        if (!PackageNames.isWatchPlugin(target.packageName)) return
        val cls = Reflect.loadClass(CAPABILITY_MESSAGE_CLASS, target.classLoader)
        for (constructor in cls.declaredConstructors) {
            HookRuntime.hook(constructor).intercept { chain ->
                val result = chain.proceed()
                val message = chain.thisObject
                if (message != null) {
                    runCatching { rewriteCapabilityVendor(message) }
                        .onFailure { HookLog.i("capability vender write failed: ${it.message}") }
                        .onSuccess { keys ->
                            if (keys != null) {
                                HookLog.i("capability vender -> samsung (keys=$keys)")
                            }
                        }
                }
                result
            }
        }
        HookLog.i("capability vendor hook installed")

        safely("status exchange oneUiVersion spoof") {
            val statusCls = Reflect.loadClassOrNull(STATUS_EXCHANGE_MESSAGE_CLASS, target.classLoader)
                ?: return@safely
            for (constructor in statusCls.declaredConstructors) {
                HookRuntime.hook(constructor).intercept { chain ->
                    val result = chain.proceed()
                    val message = chain.thisObject ?: return@intercept result
                    @Suppress("UNCHECKED_CAST")
                    val data = Reflect.getObjectField(message, "data") as? Map<String, Any?>
                    if (data != null) {
                        val current = (data["oneUiVersion"] as? Number)?.toInt() ?: 0
                        if (current <= 0) {
                            val updated = LinkedHashMap<String, Any?>(data)
                            updated["oneUiVersion"] = SPOOFED_ONE_UI_VERSION
                            Reflect.setObjectField(message, "data", updated)
                            HookLog.i("status exchange oneUiVersion $current -> $SPOOFED_ONE_UI_VERSION")
                        }
                    }
                    result
                }
            }
            HookLog.i("status exchange oneUiVersion hook installed")
        }

        // Proactively trigger capability exchanges so the watch updates its cached vendor field.
        val handler = Handler(Looper.getMainLooper())
        handler.postDelayed({ triggerCapabilityExchange(target.classLoader) }, FIRST_EXCHANGE_DELAY_MS)
        handler.postDelayed({ triggerCapabilityExchange(target.classLoader) }, SECOND_EXCHANGE_DELAY_MS)
    }

    /**
     * Rewrites `message.data["vender"] = "samsung"`, mutating in place when supported and falling
     * back to replacing the `data` field with a mutable [LinkedHashMap] copy when the map is
     * unmodifiable. Returns the resulting key set if a `data` map was present.
     */
    internal fun rewriteCapabilityVendor(message: Any): Set<Any?>? {
        val data = Reflect.getObjectField(message, "data") as? Map<*, *> ?: return null
        @Suppress("UNCHECKED_CAST")
        val mutable = data as? MutableMap<Any?, Any?>
        if (mutable != null) {
            try {
                mutable["vender"] = "samsung"
                return mutable.keys.toSet()
            } catch (_: UnsupportedOperationException) {
                // Fall through to replace the field with a mutable copy.
            }
        }
        val updated = LinkedHashMap<Any?, Any?>(data)
        updated["vender"] = "samsung"
        Reflect.setObjectField(message, "data", updated)
        return updated.keys.toSet()
    }

    private fun triggerCapabilityExchange(cl: ClassLoader) = safely("trigger capability exchange") {
        val connCls = Reflect.loadClass(CONNECTION_LINKER_CLASS, cl)
        val conn = Reflect.getStaticObjectField(connCls, "INSTANCE") ?: return@safely
        val btAddr = Reflect.callMethod(conn, "getActivatedDeviceId") as? String
        if (btAddr.isNullOrEmpty()) {
            HookLog.i("no activated device, skip capability request")
            return@safely
        }
        try {
            val wrCls = Reflect.loadClass(WR_SERVICE_INTERFACE_CLASS, cl)
            val wr = Reflect.getStaticObjectField(wrCls, "INSTANCE")
                ?: error("WRCompanionServiceInterface.INSTANCE is null")
            Reflect.callMethod(wr, "requestCapabilityExchange", btAddr)
            HookLog.i("requested capability exchange (WR) for $btAddr")
        } catch (t: Throwable) {
            HookLog.i("WR request failed: $t, fallback linker")
            val capCls = Reflect.loadClass(CAPABILITY_LINKER_CLASS, cl)
            val cap = Reflect.getStaticObjectField(capCls, "INSTANCE")
                ?: error("CapabilityCompanionLinker.INSTANCE is null")
            Reflect.callMethod(cap, "requestStartCapabilityExchange", btAddr)
            HookLog.i("requested capability exchange (linker) for $btAddr")
        }
    }
}
