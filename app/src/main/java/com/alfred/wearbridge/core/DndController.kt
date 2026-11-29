package com.alfred.wearbridge.core

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import java.io.File

/**
 * Toggles DND through public APIs.
 *
 * Runs directly in the watch plugin process injected by the hook; it does not depend on
 * the module app staying alive and keeps working when HyperOS freezes it. When the current
 * process lacks DND access it returns [Result.NO_ACCESS] and the caller falls back to broadcasts.
 */
object DndController {
    /** Separate file name to avoid clashing with the host process's (watch plugin) own SharedPreferences. */
    private const val PREFS = "wearbridge_dnd"
    private const val KEY_MANAGED = "managed"
    private const val KEY_MANAGED_FILTER = "managed_filter"

    private const val SUPPRESS_FILE = "reverse_suppress_until"

    enum class Result { TURNED_ON, TURNED_OFF, UNCHANGED, NO_ACCESS }

    fun hasAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    fun currentFilter(context: Context): Int =
        context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN

    fun apply(context: Context, sleeping: Boolean, config: SyncConfig): Result {
        if (!config.syncEnabled) return Result.UNCHANGED
        val nm = context.getSystemService(NotificationManager::class.java) ?: return Result.NO_ACCESS
        if (!nm.isNotificationPolicyAccessGranted) return Result.NO_ACCESS

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = nm.currentInterruptionFilter
        val all = NotificationManager.INTERRUPTION_FILTER_ALL

        if (sleeping) {
            // User already turned DND on manually: do not take over, and do not turn it off on wake
            if (current != all) return Result.UNCHANGED
            val target = config.dndLevel.filter
            markPhoneChange(context, config.suppressWindowMs)
            nm.setInterruptionFilter(target)
            // commit synchronously to disk: HyperOS may freeze/reclaim the process right after the callback
            prefs.edit().putBoolean(KEY_MANAGED, true).putInt(KEY_MANAGED_FILTER, target).commit()
            Log.i(LOG_TAG, "watch asleep -> DND on ($target) in ${context.packageName}")
            return Result.TURNED_ON
        }

        val managed = prefs.getBoolean(KEY_MANAGED, false)
        val managedFilter = prefs.getInt(KEY_MANAGED_FILTER, -1)
        if (managed) prefs.edit().putBoolean(KEY_MANAGED, false).commit()
        if (current == all) return Result.UNCHANGED

        val shouldTurnOff = if (config.onlyRestoreOwn) {
            // User changed the DND level during sleep: treat as user takeover and leave it alone
            managed && (managedFilter == -1 || managedFilter == current)
        } else {
            true
        }
        if (!shouldTurnOff) return Result.UNCHANGED
        markPhoneChange(context, config.suppressWindowMs)
        nm.setInterruptionFilter(all)
        Log.i(LOG_TAG, "watch awake -> DND off in ${context.packageName}")
        return Result.TURNED_OFF
    }

    private fun markPhoneChange(context: Context, windowMs: Long) {
        val until = if (windowMs <= 0L) 0L else System.currentTimeMillis() + windowMs
        runCatching { File(context.filesDir, SUPPRESS_FILE).writeText(until.toString()) }
        if (context.packageName == Pkg.MODULE) {
            SyncConfig.sharedPrefs(context).edit()
                .putLong(SyncConfig.KEY_SUPPRESS_UNTIL, until).commit()
        }
    }

    fun isReverseSuppressed(context: Context): Boolean {
        val until = runCatching {
            File(context.filesDir, SUPPRESS_FILE).readText().toLong()
        }.getOrDefault(0L)
        return System.currentTimeMillis() <= until
    }
}
