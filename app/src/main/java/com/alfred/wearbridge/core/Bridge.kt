package com.alfred.wearbridge.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** Explicit broadcasts from any process to the module app. */
object Bridge {
    private val receiver = ComponentName(Pkg.MODULE, "${Pkg.MODULE_CLASS}.BridgeReceiver")

    private fun send(context: Context, action: String, fill: Intent.() -> Unit) {
        runCatching {
            context.sendBroadcast(Intent(action).apply {
                component = receiver
                // The module app may never have been opened (stopped state)
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                fill()
            })
        }
    }

    fun sendSleepState(context: Context, sleeping: Boolean) =
        send(context, Actions.SLEEP_CHANGED) { putExtra(Actions.EXTRA_SLEEPING, sleeping) }

    /**
     * Reports sync status. A non-empty [message] is also written to "recent events" (controlled by the "record sync events" switch in the app).
     * Status is always reported; the home page status is unaffected by that switch.
     */
    fun status(context: Context, kind: StatusKind, message: String? = null, fill: Intent.() -> Unit = {}) =
        send(context, Actions.EVENT) {
            putExtra(Actions.EXTRA_KIND, kind.name)
            message?.let { putExtra(Actions.EXTRA_MESSAGE, it) }
            putExtra(Actions.EXTRA_TIME, System.currentTimeMillis())
            fill()
        }

    /** Boolean? → Int; broadcasts use -1 for unknown. */
    fun tri(value: Boolean?): Int = when (value) { null -> -1; true -> 1; false -> 0 }
}
