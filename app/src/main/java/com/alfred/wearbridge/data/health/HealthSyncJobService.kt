package com.alfred.wearbridge.data.health

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.contract.PackageNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Background [JobService] that keeps WearBridge unfrozen while running headless Samsung Health ->
 * Mi Health sync handoffs and periodic fallback jobs.
 */
class HealthSyncJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = WearBridgeApp.from(this)
        val config = container.configRepository.currentSyncConfig()

        return when (params.jobId) {
            HealthSyncScheduler.JOB_ID_HANDOFF -> {
                if (!config.miHealthSync || !config.healthAutoSync) {
                    false
                } else {
                    val dumpedAt = params.extras.getString(HealthSyncScheduler.EXTRA_DUMPED_AT)
                    launchJob(params) {
                        container.healthBridgeRepository.runSilentSync(
                            trigger = "auto_event",
                            expectedDumpedAt = dumpedAt,
                            skipDump = true,
                        )
                    }
                    true
                }
            }

            HealthSyncScheduler.JOB_ID_PERIODIC -> {
                if (!config.miHealthSync || !config.healthAutoSync || config.healthSyncIntervalMin <= 0) {
                    container.healthSyncScheduler.syncPeriodicSchedule(config)
                    false
                } else {
                    launchJob(params) {
                        container.healthBridgeRepository.runSilentSync(
                            trigger = "periodic",
                            skipDump = false,
                        )
                    }
                    true
                }
            }

            else -> false
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJobs.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        serviceScope.cancel()
        activeJobs.clear()
        super.onDestroy()
    }

    private fun launchJob(
        params: JobParameters,
        block: () -> HealthActionResult,
    ) {
        val jobId = params.jobId
        activeJobs.remove(jobId)?.cancel()

        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = block()
                val wantsReschedule = !result.ok && !result.permanentFailure
                jobFinished(params, wantsReschedule)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(PackageNames.LOG_TAG, "HealthSyncJobService job $jobId failed", t)
                jobFinished(params, true)
            }
        }
        activeJobs[jobId] = job
        job.invokeOnCompletion { activeJobs.remove(jobId, job) }
        job.start()
    }
}
