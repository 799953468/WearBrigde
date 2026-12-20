package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Reconciles background schedulers and triggers post-boot Root keep-alive restoration after
 * device startup or package upgrade without blocking the main broadcast thread.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val container = WearBridgeApp.from(context)
        val syncConfig = container.configRepository.currentSyncConfig()
        container.healthSyncScheduler.syncPeriodicSchedule(syncConfig)

        val keepAliveConfig = container.keepAliveRepository.currentConfig()
        container.keepAliveScheduler.syncSchedule(keepAliveConfig)
        if (keepAliveConfig.enabled && keepAliveConfig.applyOnBoot) {
            container.keepAliveScheduler.scheduleBootApply()
        }

        // Reconcile APK compatibility scan caches after device boot or WearBridge module update.
        container.compatScanScheduler.ensurePeriodicSweep()
        container.compatScanScheduler.scheduleStaleScan(force = false)
    }
}
