package com.alfred.wearbridge.data.health

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import com.alfred.wearbridge.core.config.SyncConfig

/**
 * Schedules background health bridge jobs via Android's built-in [JobScheduler]:
 * - [JOB_ID_HANDOFF]: one-shot near-immediate handoff triggered when Samsung Health `:remote`
 *   finishes a dump and emits `ACTION_HEALTH_DUMP_READY`.
 * - [JOB_ID_PERIODIC]: optional persisted periodic fallback sync (minimum 15 minutes).
 */
class HealthSyncScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val jobScheduler: JobScheduler? = appContext.getSystemService(JobScheduler::class.java)
    private val serviceComponent = ComponentName(appContext, HealthSyncJobService::class.java)

    /** Schedules a one-shot background handoff to push a freshly dumped queue into Mi Health. */
    fun scheduleHandoff(dumpedAt: String?) {
        val scheduler = jobScheduler ?: return
        val extras = PersistableBundle().apply {
            if (!dumpedAt.isNullOrBlank()) {
                putString(EXTRA_DUMPED_AT, dumpedAt)
            }
        }
        val job = JobInfo.Builder(JOB_ID_HANDOFF, serviceComponent)
            .setExtras(extras)
            .setOverrideDeadline(HANDOFF_DEADLINE_MS)
            .build()
        scheduler.schedule(job)
    }

    /**
     * Reconciles the periodic fallback sync job with [config].
     *
     * Avoids rescheduling when an identical persisted periodic job is already pending, and cancels
     * the periodic job when health bridge, auto-sync, or periodic cadence is disabled.
     */
    fun syncPeriodicSchedule(config: SyncConfig) {
        val scheduler = jobScheduler ?: return
        val enabled = config.miHealthSync && config.healthAutoSync && config.healthSyncIntervalMin > 0
        if (!enabled) {
            scheduler.cancel(JOB_ID_PERIODIC)
            return
        }
        val intervalMs = maxOf(MIN_PERIODIC_MINUTES, config.healthSyncIntervalMin) * 60_000L
        val existing = scheduler.getPendingJob(JOB_ID_PERIODIC)
        if (existing != null && existing.intervalMillis == intervalMs && existing.isPersisted) {
            return
        }
        val job = JobInfo.Builder(JOB_ID_PERIODIC, serviceComponent)
            .setPeriodic(intervalMs)
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    companion object {
        const val JOB_ID_HANDOFF = 4101
        const val JOB_ID_PERIODIC = 4102
        const val EXTRA_DUMPED_AT = "dumped_at"

        private const val HANDOFF_DEADLINE_MS = 5_000L
        private const val MIN_PERIODIC_MINUTES = 15
    }
}
