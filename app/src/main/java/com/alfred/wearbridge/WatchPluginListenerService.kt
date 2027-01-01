package com.alfred.wearbridge

import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

/** Receives Wear OS Data Layer messages and log channels from the DirtyFrag watch plugin. */
class WatchPluginListenerService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val path = event.path
        val container = runCatching { WearBridgeApp.from(applicationContext) }.getOrNull() ?: return
        container.watchPluginRepository.onMessage(
            nodeId = event.sourceNodeId,
            path = path,
            data = event.data,
        )
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        val container = runCatching { WearBridgeApp.from(applicationContext) }.getOrNull() ?: return
        container.watchPluginRepository.onChannelOpened(channel)
    }
}
