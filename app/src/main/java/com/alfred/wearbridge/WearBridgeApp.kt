package com.alfred.wearbridge

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.config.RemoteConfigPublisher
import java.util.concurrent.atomic.AtomicInteger

/** Initializes the manual DI container and mirrors config changes to hooked processes. */
class WearBridgeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityResumed(activity: Activity) {
                    resumedActivityCount.incrementAndGet()
                }
                override fun onActivityPaused(activity: Activity) {
                    resumedActivityCount.updateAndGet { current ->
                        if (current > 0) {
                            current - 1
                        } else {
                            0
                        }
                    }
                }
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
        container = AppContainer(this)
        RemoteConfigPublisher.start(this) { container.effectiveConfig().toCapabilitySnapshot() }
        container.healthSyncScheduler.syncPeriodicSchedule(container.effectiveConfig())
        container.keepAliveScheduler.syncSchedule(container.keepAliveRepository.currentConfig())
    }

    companion object {
        private val resumedActivityCount = AtomicInteger(0)

        fun isForegroundActivityResumed(): Boolean {
            return resumedActivityCount.get() > 0
        }

        fun from(context: Context): AppContainer =
            (context.applicationContext as WearBridgeApp).container
    }
}
