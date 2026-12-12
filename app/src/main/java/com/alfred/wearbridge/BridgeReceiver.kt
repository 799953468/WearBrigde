package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Receives explicit broadcasts from hooked processes: fallback DND path + status/event reports. */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WearBridgeApp.from(context).bridgeEventProcessor.onReceive(context, intent)
    }
}
