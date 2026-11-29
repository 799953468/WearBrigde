package com.alfred.wearbridge.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.SyncConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Publishes the app's switches to the framework as libxposed remote preferences, so hook processes
 * can read them live without XSharedPreferences.
 *
 * The framework binds its service to the module app; every local config change is mirrored while
 * the service is available. The hook side reads the same group in `HookConfig`.
 */
object RemoteConfig {
    private const val TAG = "RemoteConfig"

    private val started = AtomicBoolean(false)

    @Volatile
    private var service: XposedService? = null

    @Volatile
    private var appContext: Context? = null

    // Binding calls happen on whichever thread wrote the preference; keep binder IPC off the UI thread.
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-RemoteConfig").apply { isDaemon = true }
    }

    // SharedPreferences keeps listeners weakly, so this object owns the strong reference.
    private val changeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schedulePush() }

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(bound: XposedService) {
                service = bound
                ModuleStatus.updateFromService(true, bound.apiVersion)
                Log.i(TAG, "framework service bound, api=${bound.apiVersion}")
                schedulePush()
            }

            override fun onServiceDied(dead: XposedService) {
                if (service === dead) {
                    service = null
                    ModuleStatus.updateFromService(false, 0)
                    Log.i(TAG, "framework service died")
                }
            }
        })
        SyncConfig.sharedPrefs(app).registerOnSharedPreferenceChangeListener(changeListener)
    }

    private fun schedulePush() {
        appContext?.let { context -> executor.execute { push(context) } }
    }

    private fun push(context: Context) {
        val bound = service ?: return
        runCatching {
            val local = SyncConfig.sharedPrefs(context)
            val remote = bound.getRemotePreferences(SyncConfig.PREFS_NAME).edit()
            SyncConfig.from(local).writeTo(remote)
            remote.putLong(
                SyncConfig.KEY_SUPPRESS_UNTIL,
                local.getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L),
            )
            remote.apply()
            Log.i(TAG, "remote config pushed")
        }.onFailure { Log.w(TAG, "push remote config failed", it) }
    }
}
