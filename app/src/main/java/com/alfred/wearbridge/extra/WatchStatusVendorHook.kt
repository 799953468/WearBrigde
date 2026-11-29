package com.alfred.wearbridge.extra

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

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

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != PLUGIN_PACKAGE) return
        try {
            val cls = XposedHelpers.findClass(CAPABILITY_MESSAGE_CLASS, lpparam.classLoader)
            XposedBridge.hookAllConstructors(
                cls,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val message = param.thisObject ?: return
                        @Suppress("UNCHECKED_CAST")
                        val data = XposedHelpers.getObjectField(message, "data")
                            as? MutableMap<String, String> ?: return
                        data["vender"] = "samsung"
                        XposedBridge.log("$TAG capability vender -> samsung (keys=${data.keys})")
                    }
                }
            )
            XposedBridge.log("$TAG capability vendor hook installed")
            // Proactively trigger a capability exchange so the watch rewrites vendor
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            handler.postDelayed({ triggerCapabilityExchange(lpparam.classLoader) }, 8000)
            handler.postDelayed({ triggerCapabilityExchange(lpparam.classLoader) }, 20000)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG capability vendor hook failed: $t")
        }
    }

    private fun triggerCapabilityExchange(cl: ClassLoader) {
        try {
            val connCls = XposedHelpers.findClass(
                "com.samsung.android.companionservice.linker.ConnectionCompanionLinker", cl
            )
            val conn = XposedHelpers.getStaticObjectField(connCls, "INSTANCE")
            val btAddr = XposedHelpers.callMethod(conn, "getActivatedDeviceId") as? String
            if (btAddr.isNullOrEmpty()) {
                XposedBridge.log("$TAG no activated device, skip capability request")
                return
            }
            try {
                val wrCls = XposedHelpers.findClass(
                    "com.samsung.android.companionservice.service.WRCompanionServiceInterface", cl
                )
                val wr = XposedHelpers.getStaticObjectField(wrCls, "INSTANCE")
                XposedHelpers.callMethod(wr, "requestCapabilityExchange", btAddr)
                XposedBridge.log("$TAG requested capability exchange (WR) for $btAddr")
            } catch (t: Throwable) {
                XposedBridge.log("$TAG WR request failed: $t, fallback linker")
                val capCls = XposedHelpers.findClass(
                    "com.samsung.android.companionservice.linker.CapabilityCompanionLinker", cl
                )
                val cap = XposedHelpers.getStaticObjectField(capCls, "INSTANCE")
                XposedHelpers.callMethod(cap, "requestStartCapabilityExchange", btAddr)
                XposedBridge.log("$TAG requested capability exchange (linker) for $btAddr")
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG trigger capability exchange failed: $t")
        }
    }
}
