package com.alfred.wearbridge.hook

import de.robv.android.xposed.XposedBridge

internal object HookLog {
    fun i(msg: String) = XposedBridge.log("[WearBridge] $msg")
    fun e(msg: String, t: Throwable) = XposedBridge.log("[WearBridge] $msg: $t")
}

/** One failed hook installation must not affect later hooks. */
internal inline fun safely(name: String, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        HookLog.e("$name failed", t)
    }
}
