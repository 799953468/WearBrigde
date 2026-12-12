package com.alfred.wearbridge.data.telemetry

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.StatusKind
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.contract.TriState
import com.alfred.wearbridge.core.dnd.DndApplyResult
import com.alfred.wearbridge.core.dnd.DndController
import com.alfred.wearbridge.data.config.ConfigRepository
import com.alfred.wearbridge.data.health.HealthSyncScheduler

/**
 * Processes explicit IPC broadcasts received by `BridgeReceiver` from hooked processes or debug
 * simulations.
 */
class BridgeEventProcessor(
    private val configRepository: ConfigRepository,
    private val syncStatusStore: SyncStatusStore,
    private val eventLogStore: EventLogStore,
    private val healthSyncScheduler: HealthSyncScheduler? = null,
) {

    fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BridgeActions.SLEEP_CHANGED -> onFallbackSleepChanged(context, intent)
            BridgeActions.EVENT -> onHookEvent(context, intent)
            HealthBridgeContract.ACTION_HEALTH_DUMP_READY -> onHealthDumpReady(intent)
        }
    }

    /** Schedules an asynchronous background push to Mi Health when auto-sync is enabled. */
    fun onHealthDumpReady(intent: Intent) {
        val config = configRepository.currentSyncConfig()
        if (!config.miHealthSync || !config.healthAutoSync) return
        val dumpedAt = intent.getStringExtra(HealthBridgeContract.EXTRA_DUMPED_AT)
        healthSyncScheduler?.scheduleHandoff(dumpedAt)
    }

    /** Fallback DND path when the watch plugin lacks notification policy access (or debug sim). */
    private fun onFallbackSleepChanged(context: Context, intent: Intent) {
        if (!intent.hasExtra(BridgeActions.EXTRA_SLEEPING)) return
        val sleeping = intent.getBooleanExtra(BridgeActions.EXTRA_SLEEPING, false)
        val config = configRepository.currentSyncConfig()
        if (!config.syncEnabled) return

        val result = DndController.apply(context, sleeping, config)
        syncStatusStore.updateFallback(sleeping, result)

        val message = when (result) {
            DndApplyResult.TURNED_ON -> "备用链路：已开启手机勿扰（${config.dndLevel.label}）"
            DndApplyResult.TURNED_OFF -> "备用链路：已关闭手机勿扰"
            DndApplyResult.UNCHANGED -> "备用链路：勿扰状态无需改变"
            DndApplyResult.NO_ACCESS -> "备用链路：本应用没有勿扰权限，无法切换"
        }
        if (config.reportEvents) {
            eventLogStore.add(
                message = message,
                direction = SyncDirection.WATCH_TO_PHONE,
                kind = StatusKind.WATCH_TO_PHONE,
            )
        }
        if (config.syncToast && result != DndApplyResult.UNCHANGED) {
            showSyncToast(context, message)
        }
    }

    private fun onHookEvent(context: Context, intent: Intent) {
        val time = intent.getLongExtra(BridgeActions.EXTRA_TIME, System.currentTimeMillis())
        val kind = StatusKind.fromName(intent.getStringExtra(BridgeActions.EXTRA_KIND))
        if (kind != null) {
            syncStatusStore.updateFromHook(
                kind = kind,
                time = time,
                version = intent.getStringExtra(BridgeActions.EXTRA_VERSION),
                bedtime = intent.getIntExtra(BridgeActions.EXTRA_BEDTIME, TriState.UNKNOWN),
                watchDnd = intent.getIntExtra(BridgeActions.EXTRA_WATCH_DND, TriState.UNKNOWN),
                sleeping = intent.getBooleanExtra(BridgeActions.EXTRA_SLEEPING, false),
                result = intent.getStringExtra(BridgeActions.EXTRA_RESULT),
                viaApp = intent.getBooleanExtra(BridgeActions.EXTRA_VIA_APP, false),
            )
        }
        val message = intent.getStringExtra(BridgeActions.EXTRA_MESSAGE) ?: return
        val config = configRepository.currentSyncConfig()
        if (config.reportEvents) {
            eventLogStore.add(
                message = message,
                direction = SyncDirection.fromStatusKind(kind),
                kind = kind,
                time = time,
            )
        }
        if (config.syncToast && (kind == StatusKind.WATCH_TO_PHONE || kind == StatusKind.PHONE_TO_WATCH)) {
            showSyncToast(context, message)
        }
    }

    private fun showSyncToast(context: Context, message: String) {
        try {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            // Background toast may fail on restricted contexts; ignore silently.
        }
    }
}
