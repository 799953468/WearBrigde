package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.contract.HealthBridgeContract

/** Receives explicit broadcasts from hooked processes: fallback DND path, events, and health dumps. */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val processor = WearBridgeApp.from(context).bridgeEventProcessor
        when (intent.action) {
            HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> processor.onHealthDumpReady(intent)
            else -> processor.onReceive(context, intent)
        }
    }
}
