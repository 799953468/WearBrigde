package com.alfred.wearbridge.data.keepalive

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

/**
 * Schedules background Root process keep-alive passes via Android's [JobScheduler]:
 * - [JOB_ID_PERIODIC]: persisted periodic keep-alive guard (minimum 15 minutes).
 * - [JOB_ID_BOOT]: one-shot near-immediate pass triggered after device boot or app update.
 */
class KeepAliveScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val jobScheduler: JobScheduler? = appContext.getSystemService(JobScheduler::class.java)
    private val serviceComponent = ComponentName(appContext, KeepAliveJobService::class.java)

    /**
     * Reconciles the periodic keep-alive guard job with [config].
     *
     * Cancels all scheduled keep-alive jobs when disabled, and avoids redundant rescheduling
     * when an identical persisted periodic job is already pending.
     */
    fun syncSchedule(config: KeepAliveConfig) {
        val scheduler = jobScheduler ?: return
        if (!config.enabled) {
            cancelAll()
            return
        }
        if (config.guardIntervalMin <= 0) {
            scheduler.cancel(JOB_ID_PERIODIC)
            return
        }
        val intervalMs = maxOf(MIN_PERIODIC_MINUTES, config.guardIntervalMin) * 60_000L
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

    /** Schedules a near-immediate one-shot keep-alive pass after boot or package replacement. */
    fun scheduleBootApply() {
        val scheduler = jobScheduler ?: return
        val job = JobInfo.Builder(JOB_ID_BOOT, serviceComponent)
            .setOverrideDeadline(BOOT_DEADLINE_MS)
            .build()
        scheduler.schedule(job)
    }

    /** Cancels all pending keep-alive jobs cleanly. */
    fun cancelAll() {
        val scheduler = jobScheduler ?: return
        scheduler.cancel(JOB_ID_PERIODIC)
        scheduler.cancel(JOB_ID_BOOT)
    }

    companion object {
        const val JOB_ID_PERIODIC = 4201
        const val JOB_ID_BOOT = 4202

        private const val BOOT_DEADLINE_MS = 5_000L
        private const val MIN_PERIODIC_MINUTES = 15
    }
}
