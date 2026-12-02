package com.alfred.wearbridge.core

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences

/** DND level to use on the phone while the watch is asleep. */
enum class DndLevel(val filter: Int, val label: String) {
    PRIORITY(NotificationManager.INTERRUPTION_FILTER_PRIORITY, "仅限优先打扰"),
    ALARMS(NotificationManager.INTERRUPTION_FILTER_ALARMS, "仅限闹钟"),
    NONE(NotificationManager.INTERRUPTION_FILTER_NONE, "完全静音"),
}

/**
 * Feature switches. Written by the module app and published to hook processes as libxposed remote
 * preferences (see `RemoteConfig`). When the framework cannot be reached, hooks fall back to defaults.
 */
data class SyncConfig(
    /** Master switch. When off, no automatic DND switching happens on either side. */
    val syncEnabled: Boolean = true,
    /** Watch sleep mode → phone DND. */
    val sleepToDnd: Boolean = true,
    /** Watch manual DND toggle → phone DND. */
    val watchDndToDnd: Boolean = true,
    /** Phone DND → watch (fully enabling/disabling requires restarting the plugin). */
    val phoneDndToWatch: Boolean = true,
    val dndLevel: DndLevel = DndLevel.PRIORITY,
    /** Debounce delay before turning DND off. */
    val offDelayMs: Long = 1500L,
    /** Only turn off DND that this module enabled and the user did not modify. */
    val onlyRestoreOwn: Boolean = true,
    /** How long to ignore reverse sync caused by this module's own DND change. 0 disables filtering. */
    val suppressWindowMs: Long = 10_000L,
    /** Report sync events to the module app for display. */
    val reportEvents: Boolean = true,
    /** Show a Toast when DND is switched automatically. */
    val syncToast: Boolean = false,
    /** Legacy extension: export Samsung Health data and write it to Mi Health. */
    val miHealthSync: Boolean = true,
    /** Legacy extension: unlock Samsung Health Monitor region restrictions. */
    val shmRegionUnlock: Boolean = true,
    /** Legacy extension: bypass the China-account restrictions in Samsung Health. */
    val shealthRegionUnlock: Boolean = true,
    /** Legacy extension: report the phone vendor as Samsung to the watch. */
    val watchVendorSpoof: Boolean = true,
    /** Legacy extension: report the phone as a Samsung device to Galaxy Wearable. */
    val wearableDeviceUnlock: Boolean = true,
    /** Legacy extension: make Galaxy Wearable treat the phone as a non-China model. */
    val wearableRegionUnlock: Boolean = true,
    /** Legacy extension: skip the Samsung Pay gear update checks. */
    val spayUpdateCheckDisabled: Boolean = true,
    /** Legacy extension: skip the Samsung Pay gear account-token step during provisioning. */
    val spaySkipAccountCheck: Boolean = true,
) {
    companion object {
        const val PREFS_NAME = "config"

        const val KEY_SYNC_ENABLED = "sync_enabled"
        const val KEY_SLEEP_TO_DND = "sleep_to_dnd"
        const val KEY_WATCH_DND_TO_DND = "watch_dnd_to_dnd"
        const val KEY_PHONE_DND_TO_WATCH = "phone_dnd_to_watch"
        const val KEY_DND_LEVEL = "dnd_level"
        const val KEY_OFF_DELAY_MS = "off_delay_ms"
        const val KEY_ONLY_RESTORE_OWN = "only_restore_own"
        const val KEY_SUPPRESS_WINDOW_MS = "suppress_window_ms"
        const val KEY_REPORT_EVENTS = "report_events"
        const val KEY_SYNC_TOAST = "sync_toast"
        const val KEY_MI_HEALTH_SYNC = "mi_health_sync"
        const val KEY_SHM_REGION_UNLOCK = "shm_region_unlock"
        const val KEY_SHEALTH_REGION_UNLOCK = "shealth_region_unlock"
        const val KEY_WATCH_VENDOR_SPOOF = "watch_vendor_spoof"
        const val KEY_WEARABLE_DEVICE_UNLOCK = "wearable_device_unlock"
        const val KEY_WEARABLE_REGION_UNLOCK = "wearable_region_unlock"
        const val KEY_SPAY_UPDATE_CHECK_DISABLED = "spay_update_check_disabled"
        const val KEY_SPAY_SKIP_ACCOUNT_CHECK = "spay_skip_account_check"

        const val KEY_SUPPRESS_UNTIL = "suppress_until"

        val OFF_DELAY_CHOICES = longArrayOf(0L, 1500L, 3000L, 5000L, 10_000L)
        val SUPPRESS_WINDOW_CHOICES = longArrayOf(0L, 3_000L, 5_000L, 10_000L, 30_000L)

        private val DEFAULT = SyncConfig()

        fun sharedPrefs(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun from(p: SharedPreferences) = SyncConfig(
            syncEnabled = p.getBoolean(KEY_SYNC_ENABLED, DEFAULT.syncEnabled),
            sleepToDnd = p.getBoolean(KEY_SLEEP_TO_DND, DEFAULT.sleepToDnd),
            watchDndToDnd = p.getBoolean(KEY_WATCH_DND_TO_DND, DEFAULT.watchDndToDnd),
            phoneDndToWatch = p.getBoolean(KEY_PHONE_DND_TO_WATCH, DEFAULT.phoneDndToWatch),
            dndLevel = p.getString(KEY_DND_LEVEL, null)
                ?.let { name -> DndLevel.entries.firstOrNull { it.name == name } }
                ?: DEFAULT.dndLevel,
            offDelayMs = p.getLong(KEY_OFF_DELAY_MS, DEFAULT.offDelayMs).coerceIn(0L, 60_000L),
            onlyRestoreOwn = p.getBoolean(KEY_ONLY_RESTORE_OWN, DEFAULT.onlyRestoreOwn),
            suppressWindowMs = p.getLong(KEY_SUPPRESS_WINDOW_MS, DEFAULT.suppressWindowMs)
                .coerceIn(0L, 120_000L),
            reportEvents = p.getBoolean(KEY_REPORT_EVENTS, DEFAULT.reportEvents),
            syncToast = p.getBoolean(KEY_SYNC_TOAST, DEFAULT.syncToast),
            miHealthSync = p.getBoolean(KEY_MI_HEALTH_SYNC, DEFAULT.miHealthSync),
            shmRegionUnlock = p.getBoolean(KEY_SHM_REGION_UNLOCK, DEFAULT.shmRegionUnlock),
            shealthRegionUnlock = p.getBoolean(
                KEY_SHEALTH_REGION_UNLOCK, DEFAULT.shealthRegionUnlock
            ),
            watchVendorSpoof = p.getBoolean(KEY_WATCH_VENDOR_SPOOF, DEFAULT.watchVendorSpoof),
            wearableDeviceUnlock = p.getBoolean(
                KEY_WEARABLE_DEVICE_UNLOCK, DEFAULT.wearableDeviceUnlock
            ),
            wearableRegionUnlock = p.getBoolean(
                KEY_WEARABLE_REGION_UNLOCK, DEFAULT.wearableRegionUnlock
            ),
            spayUpdateCheckDisabled = p.getBoolean(
                KEY_SPAY_UPDATE_CHECK_DISABLED, DEFAULT.spayUpdateCheckDisabled
            ),
            spaySkipAccountCheck = p.getBoolean(
                KEY_SPAY_SKIP_ACCOUNT_CHECK, DEFAULT.spaySkipAccountCheck
            ),
        )
    }

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor = editor
        .putBoolean(KEY_SYNC_ENABLED, syncEnabled)
        .putBoolean(KEY_SLEEP_TO_DND, sleepToDnd)
        .putBoolean(KEY_WATCH_DND_TO_DND, watchDndToDnd)
        .putBoolean(KEY_PHONE_DND_TO_WATCH, phoneDndToWatch)
        .putString(KEY_DND_LEVEL, dndLevel.name)
        .putLong(KEY_OFF_DELAY_MS, offDelayMs)
        .putBoolean(KEY_ONLY_RESTORE_OWN, onlyRestoreOwn)
        .putLong(KEY_SUPPRESS_WINDOW_MS, suppressWindowMs)
        .putBoolean(KEY_REPORT_EVENTS, reportEvents)
        .putBoolean(KEY_SYNC_TOAST, syncToast)
        .putBoolean(KEY_MI_HEALTH_SYNC, miHealthSync)
        .putBoolean(KEY_SHM_REGION_UNLOCK, shmRegionUnlock)
        .putBoolean(KEY_SHEALTH_REGION_UNLOCK, shealthRegionUnlock)
        .putBoolean(KEY_WATCH_VENDOR_SPOOF, watchVendorSpoof)
        .putBoolean(KEY_WEARABLE_DEVICE_UNLOCK, wearableDeviceUnlock)
        .putBoolean(KEY_WEARABLE_REGION_UNLOCK, wearableRegionUnlock)
        .putBoolean(KEY_SPAY_UPDATE_CHECK_DISABLED, spayUpdateCheckDisabled)
        .putBoolean(KEY_SPAY_SKIP_ACCOUNT_CHECK, spaySkipAccountCheck)
}
