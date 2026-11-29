package com.alfred.wearbridge.hook

internal object HookLog {
    fun i(msg: String) = HookRuntime.log("[WearBridge] $msg")
    fun e(msg: String, t: Throwable) = HookRuntime.logError("[WearBridge] $msg", t)

    /** Unprefixed line, for the extension hooks that carry their own `[WatchSleepDnd]` tag. */
    fun raw(msg: String) = HookRuntime.log(msg)
}

/** One failed hook installation must not affect later hooks. */
internal inline fun safely(name: String, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        HookLog.e("$name failed", t)
    }
}
