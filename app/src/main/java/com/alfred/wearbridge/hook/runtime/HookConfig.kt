package com.alfred.wearbridge.hook.runtime

import android.content.SharedPreferences
import com.alfred.wearbridge.core.config.SyncConfig

/**
 * Live configuration reader for hook processes backed by libxposed remote preferences
 * published by `RemoteConfigPublisher` on the companion app side.
 *
 * Caches the resolved [SyncConfig] snapshot in memory and invalidates immediately via
 * [SharedPreferences.OnSharedPreferenceChangeListener] (with a short TTL safety refresh) so hot
 * hook callbacks avoid re-reading 30+ preference keys on every invocation.
 */
internal object HookConfig {

    private const val CACHE_TTL_MS = 2_000L

    private val lock = Any()

    @Volatile
    private var cachedPrefs: SharedPreferences? = null

    @Volatile
    private var cachedConfig: SyncConfig? = null

    @Volatile
    private var cachedAtMs: Long = 0L

    private val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        cachedAtMs = 0L
    }

    fun current(): SyncConfig {
        val now = System.currentTimeMillis()
        val snap = cachedConfig
        if (snap != null && (now - cachedAtMs) in 0L until CACHE_TTL_MS) {
            return snap
        }
        return try {
            val prefs = resolvePrefs()
            val fresh = SyncConfig.from(prefs)
            cachedConfig = fresh
            cachedAtMs = now
            fresh
        } catch (t: Throwable) {
            HookLog.e("read remote preferences failed", t)
            cachedConfig ?: SyncConfig()
        }
    }

    fun suppressUntil(): Long = runOrNull {
        resolvePrefs().getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L)
    } ?: 0L

    internal fun invalidateCache() {
        cachedConfig = null
        cachedAtMs = 0L
    }

    private fun resolvePrefs(): SharedPreferences {
        cachedPrefs?.let { return it }
        return synchronized(lock) {
            cachedPrefs?.let { return@synchronized it }
            val prefs = HookRuntime.remotePreferences()
            ignoreErrors { prefs.registerOnSharedPreferenceChangeListener(changeListener) }
            cachedPrefs = prefs
            prefs
        }
    }
}
