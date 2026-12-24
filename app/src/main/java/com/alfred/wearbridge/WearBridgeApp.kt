package com.alfred.wearbridge

import android.app.Application
import android.content.Context
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.config.RemoteConfigPublisher

/** Initializes the manual DI container and mirrors config changes to hooked processes. */
class WearBridgeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        RemoteConfigPublisher.start(this) { container.effectiveConfig().toCapabilitySnapshot() }
        container.healthSyncScheduler.syncPeriodicSchedule(container.effectiveConfig())
        container.keepAliveScheduler.syncSchedule(container.keepAliveRepository.currentConfig())
    }

    companion object {
        fun from(context: Context): AppContainer =
            (context.applicationContext as WearBridgeApp).container
    }
}
