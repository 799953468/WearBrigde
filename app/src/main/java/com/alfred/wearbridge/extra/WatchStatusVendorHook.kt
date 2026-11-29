package com.alfred.wearbridge.extra

import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.HookRuntime
import com.alfred.wearbridge.hook.HookTarget
import com.alfred.wearbridge.hook.Reflect

/**
 * Changes `vender` to samsung in the feature_exchange (capability exchange) message sent from phone to watch.
 *
 * In the phone plugin's CapabilityExchangeMessage data:
 *   "vender" -> Build.BRAND (Xiaomi = Xiaomi)
 * After the watch WCS extension's StatusInfoManager receives feature_exchange,
 * it maps `vender` into CompanionInfoProvider's `vendor`.
 * Watch SHM reads it to decide whether the phone is Samsung; Xiaomi triggers the "Samsung phone required" error.
 */
object WatchStatusVendorHook {
    private const val TAG = "[WatchSleepDnd]"
    private const val PLUGIN_PACKAGE = "com.samsung.wearable.watchuniteplugin"
    private const val CAPABILITY_MESSAGE_CLASS =
        "com.samsung.android.companionservice.capability.CapabilityExchangeMessage"

    fun install(target: HookTarget) {
        if (target.packageName != PLUGIN_PACKAGE) return
        try {
            val cls = Reflect.loadClass(CAPABILITY_MESSAGE_CLASS, target.classLoader)
            for (constructor in cls.declaredConstructors) {
                HookRuntime.hook(constructor).intercept { chain ->
                    val result = chain.proceed()
                    val message = chain.thisObject
                    @Suppress("UNCHECKED_CAST")
                    val data = message?.let { Reflect.getObjectField(it, "data") }
                        as? MutableMap<String, String>
                    if (data != null) {
                        data["vender"] = "samsung"
                        HookLog.raw("$TAG capability vender -> samsung (keys=${data.keys})")
                    }
                    result
                }
            }
            HookLog.raw("$TAG capability vendor hook installed")
            // Proactively trigger a capability exchange so the watch rewrites vendor
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            handler.postDelayed({ triggerCapabilityExchange(target.classLoader) }, 8000)
            handler.postDelayed({ triggerCapabilityExchange(target.classLoader) }, 20000)
        } catch (t: Throwable) {
            HookLog.raw("$TAG capability vendor hook failed: $t")
        }
    }

    private fun triggerCapabilityExchange(cl: ClassLoader) {
        try {
            val connCls = Reflect.loadClass(
                "com.samsung.android.companionservice.linker.ConnectionCompanionLinker", cl
            )
            val conn = Reflect.getStaticObjectField(connCls, "INSTANCE")
            val btAddr = conn?.let { Reflect.callMethod(it, "getActivatedDeviceId") } as? String
            if (btAddr.isNullOrEmpty()) {
                HookLog.raw("$TAG no activated device, skip capability request")
                return
            }
            try {
                val wrCls = Reflect.loadClass(
                    "com.samsung.android.companionservice.service.WRCompanionServiceInterface", cl
                )
                val wr = Reflect.getStaticObjectField(wrCls, "INSTANCE")
                Reflect.callMethod(wr!!, "requestCapabilityExchange", btAddr)
                HookLog.raw("$TAG requested capability exchange (WR) for $btAddr")
            } catch (t: Throwable) {
                HookLog.raw("$TAG WR request failed: $t, fallback linker")
                val capCls = Reflect.loadClass(
                    "com.samsung.android.companionservice.linker.CapabilityCompanionLinker", cl
                )
                val cap = Reflect.getStaticObjectField(capCls, "INSTANCE")
                Reflect.callMethod(cap!!, "requestStartCapabilityExchange", btAddr)
                HookLog.raw("$TAG requested capability exchange (linker) for $btAddr")
            }
        } catch (t: Throwable) {
            HookLog.raw("$TAG trigger capability exchange failed: $t")
        }
    }
}
