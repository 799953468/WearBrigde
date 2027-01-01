package com.alfred.wearbridge.data.compat

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle

/**
 * Schedules background APK compatibility scans via Android's built-in [JobScheduler]
 * (zero WorkManager dependency, matching `HealthSyncScheduler` 41xx and `KeepAliveScheduler` 42xx):
 * - [JOB_ID_COMPAT_SCAN] (`4301`): one-shot near-immediate scan triggered by `CACHE_MISS`,
 *   `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, or package replacement.
 * - [JOB_ID_COMPAT_PERIODIC] (`4302`): low-overhead 12h persisted reconciliation sweep to keep
 *   caches warm after overnight Play/Galaxy Store updates.
 */
class CompatScanScheduler(context: Context) {

    private val appContext = context.applicationContext
    private val jobScheduler: JobScheduler? = appContext.getSystemService(JobScheduler::class.java)
    private val serviceComponent = ComponentName(appContext, CompatScanJobService::class.java)

    /**
     * Schedules an immediate one-shot scan for a single [packageName] (e.g. on `CACHE_MISS`).
     *
     * Uses a deterministic per-package job ID in `[JOB_ID_COMPAT_PACKAGE_BASE, JOB_ID_COMPAT_PACKAGE_MAX]`
     * so concurrent `CACHE_MISS` reports from multiple hooked processes never clobber one another.
     */
    fun schedulePackageScan(packageName: String, force: Boolean = false) {
        val scheduler = jobScheduler ?: return
        val extras = PersistableBundle().apply {
            putString(EXTRA_TARGET_PACKAGE, packageName)
            putBoolean(EXTRA_FORCE, force)
        }
        val job = JobInfo.Builder(jobIdForPackage(packageName), serviceComponent)
            .setExtras(extras)
            .setOverrideDeadline(IMMEDIATE_DEADLINE_MS)
            .build()
        scheduler.schedule(job)
    }

    /** Schedules an immediate one-shot stale sweep across all 9 scoped packages. */
    fun scheduleStaleScan(force: Boolean = false) {
        val scheduler = jobScheduler ?: return
        val extras = PersistableBundle().apply {
            putBoolean(EXTRA_FORCE, force)
        }
        val job = JobInfo.Builder(JOB_ID_COMPAT_SCAN, serviceComponent)
            .setExtras(extras)
            .setOverrideDeadline(IMMEDIATE_DEADLINE_MS)
            .build()
        scheduler.schedule(job)
    }

    /** Ensures the 12-hour persisted periodic reconciliation sweep is scheduled. */
    fun ensurePeriodicSweep() {
        val scheduler = jobScheduler ?: return
        val existing = scheduler.getPendingJob(JOB_ID_COMPAT_PERIODIC)
        if (existing != null && existing.intervalMillis == PERIODIC_INTERVAL_MS && existing.isPersisted) {
            return
        }
        val job = JobInfo.Builder(JOB_ID_COMPAT_PERIODIC, serviceComponent)
            .setPeriodic(PERIODIC_INTERVAL_MS)
            .setRequiresBatteryNotLow(true)
            .setPersisted(true)
            .build()
        scheduler.schedule(job)
    }

    companion object {
        const val JOB_ID_COMPAT_SCAN = 4301
        const val JOB_ID_COMPAT_PERIODIC = 4302
        const val JOB_ID_COMPAT_PACKAGE_BASE = 4310
        const val JOB_ID_COMPAT_PACKAGE_SLOTS = 64
        const val JOB_ID_COMPAT_PACKAGE_MAX =
            JOB_ID_COMPAT_PACKAGE_BASE + JOB_ID_COMPAT_PACKAGE_SLOTS - 1

        /** Returns a deterministic per-package job ID that never collides with 4301/4302. */
        fun jobIdForPackage(packageName: String): Int {
            val scopeIdx = com.alfred.wearbridge.core.contract.PackageNames.ALL_HOOK_SCOPES
                .indexOf(packageName)
            val slot = if (scopeIdx >= 0) {
                scopeIdx
            } else {
                val baseOffset = com.alfred.wearbridge.core.contract.PackageNames.ALL_HOOK_SCOPES.size
                val remaining = (JOB_ID_COMPAT_PACKAGE_SLOTS - baseOffset).coerceAtLeast(1)
                baseOffset + ((packageName.hashCode() and 0x7fffffff) % remaining)
            }
            return JOB_ID_COMPAT_PACKAGE_BASE + slot
        }

        fun isPackageScanJobId(jobId: Int): Boolean =
            jobId in JOB_ID_COMPAT_PACKAGE_BASE..JOB_ID_COMPAT_PACKAGE_MAX

        const val EXTRA_TARGET_PACKAGE = "target_package"
        const val EXTRA_FORCE = "force"

        private const val IMMEDIATE_DEADLINE_MS = 2_000L
        private const val PERIODIC_INTERVAL_MS = 12L * 60L * 60L * 1000L
    }
}
