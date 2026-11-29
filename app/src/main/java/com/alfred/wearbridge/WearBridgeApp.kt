package com.alfred.wearbridge

import android.app.Application
import com.alfred.wearbridge.data.RemoteConfig

/** Starts the framework-service listener that mirrors config changes to the hook processes. */
class WearBridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        RemoteConfig.start(this)
    }
}
