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
import java.util.concurrent.atomic.AtomicInteger

/**
 * Triggers Mi Health's summary aggregation across processes (`com.mi.health`, `com.mi.health:device`,
 * `com.xiaomi.healthkit`) using a single cancellable scheduler so repeated imports never stack
 * overlapping 5-minute sleep threads.
 */
internal object MiHealthSummaryPoked {
    private const val SUMMARY_SYNC_MANAGER_CLASS =
        "com.xiaomi.fitness.aggregation.summary.SummarySyncManager"
    private const val RECENT_DATA_CHANGED_ACTION = "recent_data_changed_broadcast"
    private const val POKE_INTERVAL_SEC = 15L
    private const val TOTAL_POKES = 20

    private val lock = Any()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "WearBridge-SummaryPoke").apply { isDaemon = true }
    }
    private var activeTask: ScheduledFuture<*>? = null
    private var activeGeneration: Long = 0L

    /**
     * Registers the cross-process summary poke receiver. Only the process holding the active
     * SummaryConnector (`com.mi.health:device`) actually updates the database.
     */
    fun registerReceiver(application: Application) {
        val processName = application.applicationInfo.processName
        HookDsl.registerExportedReceiver(
            context = application,
            action = HealthBridgeContract.ACTION_SUMMARY_POKE,
            logLabel = "summary poke",
        ) { _, _ ->
            safely("summary poke in $processName") {
                triggerSummarySync(application.classLoader)
            }
        }
    }

    /** Cancels any previous poke sequence and starts a fresh 20-pulse sequence every 15 seconds. */
    fun schedulePokes(application: Application): String {
        val remaining = AtomicInteger(TOTAL_POKES)
        synchronized(lock) {
            activeTask?.cancel(false)
            val generation = ++activeGeneration
            activeTask = scheduler.scheduleWithFixedDelay(
                {
                    pokeOnce(application)
                    if (remaining.decrementAndGet() <= 0) {
                        HookLog.i("summary sync broadcast poked $TOTAL_POKES times")
                        synchronized(lock) {
                            if (activeGeneration == generation) {
                                activeTask?.cancel(false)
                                activeTask = null
                            }
                        }
                    }
                },
                0L,
                POKE_INTERVAL_SEC,
                TimeUnit.SECONDS,
            )
        }
        return "broadcast"
    }

    private fun pokeOnce(application: Application) {
        safely("summary broadcast") {
            application.sendBroadcast(
                Intent(RECENT_DATA_CHANGED_ACTION).putExtra("reason_data_changed", "watch_import"),
            )
        }
        ignoreErrors {
            application.sendBroadcast(
                Intent(HealthBridgeContract.ACTION_SUMMARY_POKE).setPackage(PackageNames.MI_HEALTH),
            )
        }
    }

    private fun triggerSummarySync(loader: ClassLoader) {
        val cls = Reflect.loadClass(SUMMARY_SYNC_MANAGER_CLASS, loader)
        val instance = Reflect.getStaticObjectField(cls, "instance")
            ?: throw IllegalStateException("SummarySyncManager instance null")
        Reflect.callMethod(instance, "doSummarySync", RECENT_DATA_CHANGED_ACTION, "watch_import")
    }
}
