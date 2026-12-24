package com.alfred.wearbridge.data.config

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.config.SyncConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mirrors local `SyncConfig` changes to libxposed API 102 remote preferences so hooked processes
 * read live settings without file polling or world-readable files.
 */
object RemoteConfigPublisher {
    private const val TAG = "RemoteConfigPublisher"

    private val started = AtomicBoolean(false)

    private val observers = CopyOnWriteArrayList<XposedServiceHelper.OnServiceListener>()

    @Volatile
    private var service: XposedService? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var capabilitySnapshotProvider: (() -> Map<String, Any>)? = null

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-RemoteConfig").apply { isDaemon = true }
    }

    // SharedPreferences keeps listeners weakly, so retain a strong reference here.
    private val changeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schedulePush() }

    /** Registers or replaces the provider supplying derived `cap_*` capability snapshot keys. */
    fun setCapabilitySnapshotProvider(provider: () -> Map<String, Any>) {
        capabilitySnapshotProvider = provider
    }

    fun start(
        context: Context,
        capabilitySnapshotProvider: (() -> Map<String, Any>)? = null,
    ) {
        if (capabilitySnapshotProvider != null) {
            this.capabilitySnapshotProvider = capabilitySnapshotProvider
        }
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        appContext = app
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(bound: XposedService) {
                service = bound
                ModuleStatus.updateFromService(true, bound.apiVersion)
                Log.i(TAG, "framework service bound, api=${bound.apiVersion}")
                schedulePush()
                for (observer in observers) {
                    try {
                        observer.onServiceBind(bound)
                    } catch (t: Throwable) {
                        Log.w(TAG, "service observer onServiceBind failed", t)
                    }
                }
            }

            override fun onServiceDied(dead: XposedService) {
                if (service === dead) {
                    service = null
                    ModuleStatus.updateFromService(false, 0)
                    Log.i(TAG, "framework service died")
                    for (observer in observers) {
                        try {
                            observer.onServiceDied(dead)
                        } catch (t: Throwable) {
                            Log.w(TAG, "service observer onServiceDied failed", t)
                        }
                    }
                }
            }
        })
        SyncConfig.sharedPrefs(app).registerOnSharedPreferenceChangeListener(changeListener)
    }

    fun pushNow() {
        schedulePush()
    }

    /** Returns the currently bound [XposedService], if active. */
    fun currentService(): XposedService? = service

    /**
     * Registers an additional [XposedServiceHelper.OnServiceListener] without overwriting
     * `XposedServiceHelper`'s single static listener slot. Replays `onServiceBind` immediately
     * if already bound.
     */
    fun addServiceObserver(observer: XposedServiceHelper.OnServiceListener) {
        observers.addIfAbsent(observer)
        val current = service
        if (current != null) {
            try {
                observer.onServiceBind(current)
            } catch (t: Throwable) {
                Log.w(TAG, "service observer replay onServiceBind failed", t)
            }
        }
    }

    private fun schedulePush() {
        appContext?.let { context -> executor.execute { push(context) } }
    }

    private fun push(context: Context) {
        val bound = service ?: return
        try {
            val local = SyncConfig.sharedPrefs(context)
            val remote = bound.getRemotePreferences(SyncConfig.PREFS_NAME).edit()
            SyncConfig.from(local).writeTo(remote)
            remote.putLong(
                SyncConfig.KEY_SUPPRESS_UNTIL,
                local.getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L),
            )
            capabilitySnapshotProvider?.invoke()?.forEach { (key, value) ->
                when (value) {
                    is Boolean -> remote.putBoolean(key, value)
                    is Int -> remote.putInt(key, value)
                    is Long -> remote.putLong(key, value)
                    is String -> remote.putString(key, value)
                    is Float -> remote.putFloat(key, value)
                }
            }
            remote.apply()
            Log.i(TAG, "remote config pushed")
        } catch (t: Throwable) {
            Log.w(TAG, "push remote config failed", t)
        }
    }
}
