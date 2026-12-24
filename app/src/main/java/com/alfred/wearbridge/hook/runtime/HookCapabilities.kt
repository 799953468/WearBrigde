package com.alfred.wearbridge.hook.runtime

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.platform.RomFamily

/**
 * Resolved clock bridge host descriptor derived from remote `cap_clock_*` preferences
 * (or the cold-start `AdditionProvider` fallback when remote capability keys are not yet published).
 */
internal data class ClockBridgeTarget(
    val providerId: String,
    val packageName: String,
    val authority: String,
) {
    val bridgeUri: String
        get() = "content://$authority"
}

/**
 * Lightweight, O(1) capability snapshot reader for hooked processes.
 *
 * Reads derived `cap_*` keys published by `RemoteConfigPublisher` alongside `SyncConfig`, and
 * applies conservative cold-start fallbacks when upgrading users have not yet opened the updated
 * companion app. Pure-JVM overloads take an explicit [SharedPreferences] + fallback lambda so
 * every decision rule can be unit-tested without Android or libxposed runtime classes.
 */
internal object HookCapabilities {
    const val XIAOMI_DESKCLOCK_ADDITION_PROVIDER_CLASS =
        "com.android.deskclock.addition.AdditionProvider"

    private const val HEALTH_SINK_FALLBACK_TTL_MS = 30_000L

    @Volatile
    private var cachedClockFallback: Boolean? = null

    @Volatile
    private var cachedHealthSinkFallback: Pair<Long, Boolean>? = null

    /**
     * Verifies that the loaded `com.android.deskclock` process is Xiaomi DeskClock (which ships
     * `AdditionProvider`), preventing hook installation on AOSP / LineageOS / Honor clocks that
     * share the `com.android.deskclock` package name.
     */
    fun isAdaptedXiaomiDeskClock(classLoader: ClassLoader): Boolean =
        Reflect.loadClassOrNull(XIAOMI_DESKCLOCK_ADDITION_PROVIDER_CLASS, classLoader) != null

    /**
     * Resolves the active clock bridge host for watch plugin hooks.
     *
     * - When `cap_clock_provider_id` exists in remote prefs, trusts it strictly: non-adapted or
     *   empty values immediately return `null` without calling `PackageManager`.
     * - When `cap_clock_provider_id` is absent (cold-start upgrade before companion app launch),
     *   falls back once to an O(1) `resolveContentProvider` check for Xiaomi's `AdditionProvider`.
     */
    fun resolveClockBridge(context: Context? = null): ClockBridgeTarget? {
        val prefs = HookRuntime.remotePreferencesOrNull(SyncConfig.PREFS_NAME)
        return resolveClockBridge(prefs) { resolveClockFallback(context) }
    }

    /**
     * Primes the cold-start `AdditionProvider` fallback cache when `cap_clock_provider_id` is
     * absent from remote prefs; no-op when the capability snapshot is already present.
     */
    fun primeClockFallback(context: Context) {
        val prefs = HookRuntime.remotePreferencesOrNull(SyncConfig.PREFS_NAME)
        if (prefs != null && prefs.contains(EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID)) return
        resolveClockFallback(context)
    }

    internal fun resolveClockBridge(
        prefs: SharedPreferences?,
        fallbackProviderAvailable: () -> Boolean?,
    ): ClockBridgeTarget? {
        if (prefs != null && prefs.contains(EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID)) {
            val providerId = prefs.getString(EffectiveConfig.KEY_CAP_CLOCK_PROVIDER_ID, "")
                .orEmpty()
                .trim()
            if (providerId != DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK) {
                return null
            }
            val pkg = prefs.getString(EffectiveConfig.KEY_CAP_CLOCK_PACKAGE, "")
                .orEmpty()
                .trim()
                .ifEmpty { PackageNames.DESKCLOCK }
            val authority = prefs.getString(EffectiveConfig.KEY_CAP_CLOCK_AUTHORITY, "")
                .orEmpty()
                .trim()
                .ifEmpty { AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY }
            return ClockBridgeTarget(
                providerId = providerId,
                packageName = pkg,
                authority = authority,
            )
        }
        return if (fallbackProviderAvailable() == true) {
            ClockBridgeTarget(
                providerId = DeviceCapabilities.PROVIDER_XIAOMI_DESKCLOCK,
                packageName = PackageNames.DESKCLOCK,
                authority = AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY,
            )
        } else {
            null
        }
    }

    /**
     * Checks whether the Mi Health sink is ready to receive automatic Samsung Health exports.
     *
     * Falls back conservatively to checking whether `com.mi.health` is installed via
     * `PackageManager` when `cap_health_sink_ready` has not yet been written to remote prefs.
     */
    fun isHealthSinkReady(context: Context? = null): Boolean {
        val prefs = HookRuntime.remotePreferencesOrNull(SyncConfig.PREFS_NAME)
        return isHealthSinkReady(prefs) { resolveHealthSinkFallback(context) }
    }

    internal fun isHealthSinkReady(
        prefs: SharedPreferences?,
        fallbackMiHealthInstalled: () -> Boolean,
    ): Boolean {
        if (prefs != null && prefs.contains(EffectiveConfig.KEY_CAP_HEALTH_SINK_READY)) {
            return prefs.getBoolean(EffectiveConfig.KEY_CAP_HEALTH_SINK_READY, false)
        }
        return fallbackMiHealthInstalled()
    }

    /**
     * Returns `true` when `cap_rom_family` identifies a Xiaomi ROM (`HYPER_OS` or `MIUI`), or
     * when the key has not yet been published (preserving compatibility for upgrading users).
     */
    fun isXiaomiRomOrLegacyUnknown(): Boolean =
        isXiaomiRomOrLegacyUnknown(HookRuntime.remotePreferencesOrNull(SyncConfig.PREFS_NAME))

    internal fun isXiaomiRomOrLegacyUnknown(prefs: SharedPreferences?): Boolean {
        if (prefs == null || !prefs.contains(EffectiveConfig.KEY_CAP_ROM_FAMILY)) {
            return true
        }
        val raw = prefs.getString(EffectiveConfig.KEY_CAP_ROM_FAMILY, null)?.trim()
            ?: return true
        return raw.equals(RomFamily.HYPER_OS.name, ignoreCase = true) ||
            raw.equals(RomFamily.MIUI.name, ignoreCase = true)
    }

    /**
     * Gates watch voice recorder archive dispatch on the user switch plus the published
     * `cap_recorder_export_ready` snapshot (falling back to Xiaomi ROM / legacy behavior when the
     * capability key has not been published yet).
     */
    fun shouldTriggerVoiceRecorderMiImport(): Boolean =
        shouldTriggerVoiceRecorderMiImport(HookRuntime.remotePreferencesOrNull(SyncConfig.PREFS_NAME))

    internal fun shouldTriggerVoiceRecorderMiImport(prefs: SharedPreferences?): Boolean {
        val switchEnabled = if (prefs != null) {
            prefs.getBoolean(
                MediaBridgeContract.KEY_VOICE_RECORDER_MI_IMPORT,
                MediaBridgeContract.DEFAULT_VOICE_RECORDER_MI_IMPORT,
            )
        } else {
            MediaBridgeContract.DEFAULT_VOICE_RECORDER_MI_IMPORT
        }
        if (!switchEnabled) return false
        if (prefs != null && prefs.contains(EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY)) {
            return prefs.getBoolean(EffectiveConfig.KEY_CAP_RECORDER_EXPORT_READY, false)
        }
        return isXiaomiRomOrLegacyUnknown(prefs)
    }

    internal fun resetCachesForTest() {
        cachedClockFallback = null
        cachedHealthSinkFallback = null
    }

    private fun resolveClockFallback(context: Context?): Boolean? {
        cachedClockFallback?.let { return it }
        val ctx = context?.applicationContext ?: context ?: resolveCurrentApplication() ?: return null
        val adapted = runOrNull {
            @Suppress("DEPRECATION")
            ctx.packageManager
                .resolveContentProvider(AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY, 0)
                ?.packageName == PackageNames.DESKCLOCK
        } ?: return null
        cachedClockFallback = adapted
        HookLog.i(
            "clock capability cold-start fallback: " +
                "authority=${AlarmBridgeContract.DESKCLOCK_BRIDGE_AUTHORITY} adapted=$adapted",
        )
        return adapted
    }

    private fun resolveHealthSinkFallback(context: Context?): Boolean {
        val now = System.currentTimeMillis()
        cachedHealthSinkFallback?.let { (checkedAt, ready) ->
            if (now - checkedAt < HEALTH_SINK_FALLBACK_TTL_MS) return ready
        }
        val ctx = context?.applicationContext ?: context ?: resolveCurrentApplication() ?: return false
        val installed = runOrNull {
            ctx.packageManager.getPackageInfo(
                PackageNames.MI_HEALTH,
                PackageManager.PackageInfoFlags.of(0L),
            )
            true
        } ?: false
        cachedHealthSinkFallback = now to installed
        return installed
    }

    private fun resolveCurrentApplication(): Application? = runOrNull {
        val activityThreadCls = Class.forName("android.app.ActivityThread")
        Reflect.callStaticMethod(activityThreadCls, "currentApplication") as? Application
    }
}
