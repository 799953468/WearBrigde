package com.alfred.wearbridge.core.dnd

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import java.io.File

/**
 * Android NotificationManager adapter for toggling DND via public APIs.
 *
 * Runs directly in the watch plugin process injected by the hook (so it keeps working even if
 * HyperOS freezes the companion app), and also runs in the companion app on the fallback path.
 * All policy decisions live in [DndPolicyEngine].
 */
object DndController {
    /** Separate prefs file so we never clash with the host plugin's own SharedPreferences. */
    private const val PREFS = "wearbridge_dnd"
    private const val KEY_MANAGED = "managed"
    private const val KEY_MANAGED_FILTER = "managed_filter"
    private const val SUPPRESS_FILE = "reverse_suppress_until"

    fun hasAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationPolicyAccessGranted == true

    fun currentFilter(context: Context): Int =
        context.getSystemService(NotificationManager::class.java)
            ?.currentInterruptionFilter
            ?: DndPolicyEngine.FILTER_UNKNOWN

    fun apply(context: Context, sleeping: Boolean, config: SyncConfig): DndApplyResult {
        if (!config.syncEnabled) return DndApplyResult.UNCHANGED
        val nm = context.getSystemService(NotificationManager::class.java)
            ?: return DndApplyResult.NO_ACCESS

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val currentState = ManagedDndState(
            managed = prefs.getBoolean(KEY_MANAGED, false),
            managedFilter = prefs.getInt(KEY_MANAGED_FILTER, ManagedDndState.UNSET_FILTER),
        )

        val decision = DndPolicyEngine.decide(
            sleeping = sleeping,
            config = config,
            hasAccess = nm.isNotificationPolicyAccessGranted,
            currentFilter = nm.currentInterruptionFilter,
            currentState = currentState,
        )

        if (decision.shouldMarkReverseSuppress) {
            markPhoneChange(context, config.suppressWindowMs)
        }

        val targetFilter = decision.targetFilter
        if (targetFilter != null) {
            nm.setInterruptionFilter(targetFilter)
        }

        if (decision.nextState != currentState) {
            // commit synchronously: HyperOS may freeze/reclaim the process right after the callback.
            prefs.edit()
                .putBoolean(KEY_MANAGED, decision.nextState.managed)
                .putInt(KEY_MANAGED_FILTER, decision.nextState.managedFilter)
                .commit()
        }

        when (decision.result) {
            DndApplyResult.TURNED_ON ->
                Log.i(PackageNames.LOG_TAG, "watch asleep -> DND on ($targetFilter) in ${context.packageName}")
            DndApplyResult.TURNED_OFF ->
                Log.i(PackageNames.LOG_TAG, "watch awake -> DND off in ${context.packageName}")
            DndApplyResult.UNCHANGED, DndApplyResult.NO_ACCESS -> Unit
        }
        return decision.result
    }

    private fun markPhoneChange(context: Context, windowMs: Long) {
        val until = DndPolicyEngine.suppressUntilEpochMs(System.currentTimeMillis(), windowMs)
        try {
            File(context.filesDir, SUPPRESS_FILE).writeText(until.toString())
        } catch (_: Throwable) {
            // Best-effort: failure here should never abort DND switching.
        }
        if (context.packageName == PackageNames.MODULE) {
            SyncConfig.sharedPrefs(context).edit()
                .putLong(SyncConfig.KEY_SUPPRESS_UNTIL, until)
                .commit()
        }
    }

    fun localSuppressUntil(context: Context): Long = try {
        File(context.filesDir, SUPPRESS_FILE).readText().trim().toLong()
    } catch (_: Throwable) {
        0L
    }

    fun isReverseSuppressed(context: Context, remoteSuppressUntilMs: Long = 0L): Boolean =
        DndPolicyEngine.isReverseSuppressed(
            nowMs = System.currentTimeMillis(),
            localSuppressUntilMs = localSuppressUntil(context),
            remoteSuppressUntilMs = remoteSuppressUntilMs,
        )
}
