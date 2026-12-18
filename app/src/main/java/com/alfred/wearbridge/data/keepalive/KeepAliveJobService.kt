package com.alfred.wearbridge.data.keepalive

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
 * Background [JobService] that periodically re-applies Root keep-alive policies, thaws frozen
 * bridge processes, re-asserts OOM `-700`, and headlessly revives a dead watch plugin.
 */
class KeepAliveJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = WearBridgeApp.from(this)
        val config = container.keepAliveRepository.currentConfig()

        return when (params.jobId) {
            KeepAliveScheduler.JOB_ID_BOOT -> {
                if (!config.enabled || !config.applyOnBoot) {
                    false
                } else {
                    launchJob(params) {
                        container.keepAliveRepository.applyKeepAlive(
                            trigger = "boot",
                            config = config,
                        )
                    }
                    true
                }
            }

            KeepAliveScheduler.JOB_ID_PERIODIC -> {
                if (!config.enabled || config.guardIntervalMin <= 0) {
                    container.keepAliveScheduler.syncSchedule(config)
                    false
                } else {
                    launchJob(params) {
                        container.keepAliveRepository.applyKeepAlive(
                            trigger = "periodic",
                            config = config,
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
        block: () -> KeepAliveActionResult,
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
                Log.e(PackageNames.LOG_TAG, "KeepAliveJobService job $jobId failed", t)
                jobFinished(params, false)
            }
        }
        activeJobs[jobId] = job
        job.invokeOnCompletion { activeJobs.remove(jobId, job) }
        job.start()
    }
}
