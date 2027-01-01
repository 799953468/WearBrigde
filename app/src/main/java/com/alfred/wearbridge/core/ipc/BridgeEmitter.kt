package com.alfred.wearbridge.core.ipc

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.contract.StatusKind

/** Sends explicit broadcasts from any hooked process (or debug UI) to BridgeReceiver. */
object BridgeEmitter {
    private val receiver = ComponentName(
        PackageNames.MODULE,
        "${PackageNames.MODULE_CLASS}.BridgeReceiver",
    )

    private fun send(context: Context, action: String, fill: Intent.() -> Unit) {
        try {
            BridgeBroadcasts.send(
                context,
                Intent(action).apply {
                    component = receiver
                    // Module app may never have been opened (stopped state).
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    fill()
                },
            )
        } catch (_: Throwable) {
            // Never propagate IPC failures back into host app processes.
        }
    }

    fun sendSleepState(context: Context, sleeping: Boolean) {
        send(context, BridgeActions.SLEEP_CHANGED) {
            putExtra(BridgeActions.EXTRA_SLEEPING, sleeping)
        }
    }

    /**
     * Reports sync status to the companion app.
     * Status is always stored; a non-empty [message] is also appended to event logs when enabled.
     */
    fun sendStatus(
        context: Context,
        kind: StatusKind,
        message: String? = null,
        fill: Intent.() -> Unit = {},
    ) {
        send(context, BridgeActions.EVENT) {
            putExtra(BridgeActions.EXTRA_KIND, kind.name)
            if (message != null) {
                putExtra(BridgeActions.EXTRA_MESSAGE, message)
            }
            putExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
            fill()
        }
    }

    /** Notifies the companion app that Samsung Health `:remote` finished writing a fresh dump. */
    fun sendHealthDumpReady(
        ctx: Context,
        dumpedAt: String,
        queueBytes: Long,
        recordCount: Int,
        auto: Boolean,
        mode: String,
    ) {
        send(ctx, HealthBridgeContract.ACTION_HEALTH_DUMP_READY) {
            setPackage(PackageNames.MODULE)
            putExtra(HealthBridgeContract.EXTRA_DUMPED_AT, dumpedAt)
            putExtra(HealthBridgeContract.EXTRA_QUEUE_BYTES, queueBytes)
            putExtra(HealthBridgeContract.EXTRA_RECORD_COUNT, recordCount)
            putExtra(HealthBridgeContract.EXTRA_AUTO, auto)
            putExtra(HealthBridgeContract.EXTRA_DUMP_MODE, mode)
        }
    }

    /** Triggers an immediate full phone -> watch alarm sync inside the watch plugin process. */
    fun requestAlarmSyncNow(context: Context): Boolean {
        var sent = false
        for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
            try {
                BridgeBroadcasts.send(
                    context,
                    Intent(AlarmBridgeContract.ACTION_ALARM_SYNC_NOW).apply {
                        setPackage(pluginPkg)
                    },
                )
                sent = true
            } catch (_: Throwable) {
                // Try the remaining supported plugin packages.
            }
        }
        return sent
    }
}
