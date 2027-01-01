package com.alfred.wearbridge.hook.health

import android.app.Application
import android.content.Intent
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.safely
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Triggers Mi Health's summary aggregation and HealthKit refresh directly in `com.mi.health:device`.
 *
 * Running inside `:device` (the process owning `FitnessDatabase`'s `SummarySyncCallback` and
 * `SummarySyncReceiver`) lets us invoke `SummarySyncManager.doSummarySync` and
 * `HealthKitDataController.triggerAggregation` directly in-process with a single 3-second safety
 * retry, eliminating the legacy 5-minute 20-pulse background polling loop.
 */
internal object MiHealthSummaryPoked {
    private const val SUMMARY_SYNC_MANAGER_CLASS =
        "com.xiaomi.fitness.aggregation.summary.SummarySyncManager"
    private const val HEALTH_KIT_CONTROLLER_CLASS =
        "com.xiaomi.fit.fitness.persist.db.utils.HealthKitDataController"
    private const val RECENT_DATA_CHANGED_ACTION = "recent_data_changed_broadcast"
    private const val REASON_WATCH_IMPORT = "watch_import"
    private const val SAFETY_PULSE_DELAY_SEC = 3L

    private val lock = Any()
    private val scheduler
        get() = com.alfred.wearbridge.hook.runtime.HookExecutors.scheduler
    private var pendingSafetyPulse: ScheduledFuture<*>? = null
    private var activeGeneration: Long = 0L

    /** Registers the manual summary poke receiver in `com.mi.health:device`. */
    fun registerReceiver(application: Application) {
        val processName = application.applicationInfo.processName
        HookDsl.registerExportedReceiver(
            context = application,
            action = HealthBridgeContract.ACTION_SUMMARY_POKE,
            logLabel = "summary poke",
            allowedPackages = setOf(PackageNames.MODULE, PackageNames.MI_HEALTH),
            allowSelf = true,
            allowPrivilegedShell = true,
        ) { _, _ ->
            safely("summary poke in $processName") {
                triggerNow(application)
            }
        }
    }

    /** Fires an immediate in-process summary sync plus one cancellable 3-second safety pulse. */
    fun schedulePokes(application: Application): String {
        val directOk = triggerNow(application)
        synchronized(lock) {
            pendingSafetyPulse?.cancel(false)
            val generation = ++activeGeneration
            pendingSafetyPulse = scheduler.schedule(
                {
                    triggerNow(application)
                    synchronized(lock) {
                        if (activeGeneration == generation) {
                            pendingSafetyPulse = null
                        }
                    }
                    HookLog.i("summary sync safety pulse completed")
                },
                SAFETY_PULSE_DELAY_SEC,
                TimeUnit.SECONDS,
            )
        }
        return if (directOk) "in_process" else "broadcast"
    }

    /** Invokes `SummarySyncManager`, `HealthKitDataController`, and internal broadcast once. */
    fun triggerNow(application: Application): Boolean {
        val loader = application.classLoader
        var summaryTriggered = false
        safely("SummarySyncManager.doSummarySync") {
            triggerSummarySync(loader)
            summaryTriggered = true
        }
        ignoreErrors {
            triggerHealthKitAggregation(loader)
        }
        ignoreErrors {
            application.sendBroadcast(
                Intent(RECENT_DATA_CHANGED_ACTION)
                    .setPackage(PackageNames.MI_HEALTH)
                    .putExtra("reason_data_changed", REASON_WATCH_IMPORT),
            )
        }
        return summaryTriggered
    }

    private fun triggerSummarySync(loader: ClassLoader) {
        val cls = Reflect.loadClass(SUMMARY_SYNC_MANAGER_CLASS, loader)
        val instance = runCatching { Reflect.getStaticObjectField(cls, "instance") }.getOrNull()
            ?: Reflect.getStaticObjectField(cls, "INSTANCE")?.let { companion ->
                Reflect.callMethod(companion, "getInstance")
            }
            ?: throw IllegalStateException("SummarySyncManager instance null")
        Reflect.callMethod(instance, "doSummarySync", RECENT_DATA_CHANGED_ACTION, REASON_WATCH_IMPORT)
    }

    private fun triggerHealthKitAggregation(loader: ClassLoader) {
        val cls = Reflect.loadClassOrNull(HEALTH_KIT_CONTROLLER_CLASS, loader) ?: return
        val instance = Reflect.getStaticObjectField(cls, "INSTANCE") ?: return
        Reflect.callMethod(instance, "triggerAggregation", RECENT_DATA_CHANGED_ACTION, REASON_WATCH_IMPORT)
    }
}
