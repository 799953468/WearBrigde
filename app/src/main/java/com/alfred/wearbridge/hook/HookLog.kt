package com.alfred.wearbridge.hook

import de.robv.android.xposed.XposedBridge

internal object HookLog {
    fun i(msg: String) = XposedBridge.log("[WearBridge] $msg")
    fun e(msg: String, t: Throwable) = XposedBridge.log("[WearBridge] $msg: $t")
}

/** 单个 Hook 安装失败不能影响后面的 Hook。 */
internal inline fun safely(name: String, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        HookLog.e("$name failed", t)
    }
}
