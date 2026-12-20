package com.alfred.wearbridge.hook.runtime

import com.alfred.wearbridge.core.contract.PackageNames

/** Unified `[WearBridge]` logger for all hook processes. */
internal object HookLog {
    private const val PREFIX = "[${PackageNames.LOG_TAG}]"

    fun i(msg: String) = HookRuntime.log("$PREFIX $msg")

    fun e(msg: String, t: Throwable? = null) = HookRuntime.logError("$PREFIX $msg", t)
}

/** Isolates a hook installation or callback so one failure never breaks subsequent hooks. */
internal inline fun safely(name: String, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        val detail = t.message?.takeIf { it.isNotBlank() }
            ?.let { "${t.javaClass.simpleName}: $it" }
            ?: t.javaClass.simpleName
        HookLog.e("$name failed: $detail", t)
    }
}

/** Runs a best-effort side effect and discards any failure without triggering unused-Result warnings. */
internal inline fun ignoreErrors(block: () -> Unit) {
    try {
        block()
    } catch (_: Throwable) {
        // Intentionally ignored.
    }
}

/** Evaluates [block] and returns null if it throws. */
internal inline fun <T> runOrNull(block: () -> T): T? = try {
    block()
} catch (_: Throwable) {
    null
}
