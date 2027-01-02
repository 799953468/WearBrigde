package com.alfred.wearbridge

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.alfred.wearbridge.core.contract.PackageNames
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
        warmUpWatchPluginVisibility(this)
        RemoteConfigPublisher.start(this) { container.effectiveConfig().toCapabilitySnapshot() }
        container.healthSyncScheduler.syncPeriodicSchedule(container.effectiveConfig())
        container.keepAliveScheduler.syncSchedule(container.keepAliveRepository.currentConfig())
    }

    companion object {
        private val resumedActivityCount = AtomicInteger(0)

        fun isForegroundActivityResumed(): Boolean {
            return resumedActivityCount.get() > 0
        }

        /**
         * Grants a lightweight read-URI token from WearBridge's FileProvider to each installed
         * Galaxy Watch plugin so Android 11+ `AppsFilter` immediately registers bidirectional
         * package visibility (`plugin -> cn.com.nameidi.wearbridge`) after cold boot without
         * waking stopped packages or requiring Root.
         */
        fun warmUpWatchPluginVisibility(context: Context) {
            val appCtx = context.applicationContext
            val pm = appCtx.packageManager
            val warmupUri = Uri.parse("content://${appCtx.packageName}.fileprovider/__visibility_warmup__")
            for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
                val installed = try {
                    pm.getPackageInfo(pluginPkg, 0)
                    true
                } catch (_: Throwable) {
                    false
                }
                if (installed) {
                    try {
                        appCtx.grantUriPermission(
                            pluginPkg,
                            warmupUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        fun from(context: Context): AppContainer =
            (context.applicationContext as WearBridgeApp).container
    }
}
