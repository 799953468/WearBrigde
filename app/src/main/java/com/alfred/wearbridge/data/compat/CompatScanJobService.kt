package com.alfred.wearbridge.data.compat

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
 * Background [JobService] executing Companion-side static APK compatibility scans (`4301` one-shot
 * and `4302` 12h periodic reconciliation sweep).
 */
class CompatScanJobService : JobService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = WearBridgeApp.from(this)
        val orchestrator = container.compatScanOrchestrator

        val jobId = params.jobId
        return when {
            jobId == CompatScanScheduler.JOB_ID_COMPAT_SCAN ||
                CompatScanScheduler.isPackageScanJobId(jobId) -> {
                val targetPkg = params.extras.getString(CompatScanScheduler.EXTRA_TARGET_PACKAGE)
                val force = params.extras.getBoolean(CompatScanScheduler.EXTRA_FORCE, false)
                launchJob(params) {
                    if (!targetPkg.isNullOrBlank()) {
                        orchestrator.scanPackage(targetPkg, force = force)
                    } else {
                        orchestrator.scanStalePackages(force = force)
                    }
                }
                true
            }

            jobId == CompatScanScheduler.JOB_ID_COMPAT_PERIODIC -> {
                launchJob(params) {
                    orchestrator.scanStalePackages(force = false)
                }
                true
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
        block: suspend () -> Unit,
    ) {
        val jobId = params.jobId
        activeJobs.remove(jobId)?.cancel()

        val job = serviceScope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
                jobFinished(params, false)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(PackageNames.LOG_TAG, "CompatScanJobService job $jobId failed", t)
                jobFinished(params, false)
            }
        }
        activeJobs[jobId] = job
        job.invokeOnCompletion { activeJobs.remove(jobId, job) }
        job.start()
    }
}
