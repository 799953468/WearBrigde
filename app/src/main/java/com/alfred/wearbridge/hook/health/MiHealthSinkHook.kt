package com.alfred.wearbridge.hook.health

import android.app.Application
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthCategory
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.core.health.ImportWatermarks
import com.alfred.wearbridge.core.health.IncrementalFilter
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mi Health (`com.mi.health`) import hook.
 *
 * Reads `watchsleepdnd/queue.json`, runs optional `stageScheme` purging, filters incrementally via
 * [IncrementalFilter], writes each category through [MiHealthRecorderClient], and advances
 * `state.json` watermarks ONLY for categories that succeeded.
 */
internal object MiHealthSinkHook {
    private val importing = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-MiHealthImport").apply { isDaemon = true }
    }

    fun install(target: HookTarget, application: Application) {
        if (target.packageName != PackageNames.MI_HEALTH) return

        MiHealthSummaryPoked.registerReceiver(application)
        if (target.processName != PackageNames.MI_HEALTH) {
            HookLog.i("Mi Health sink hook installed in ${target.processName} (summary poke only)")
            return
        }

        HookDsl.registerExportedReceiver(
            context = application,
            action = HealthBridgeContract.ACTION_IMPORT,
            logLabel = "Mi Health import",
        ) { _, _ ->
            HookLog.i("import requested by broadcast")
            triggerImport(application)
        }
        HookLog.i("Mi Health sink hook installed in ${target.processName}")
    }

    private fun triggerImport(application: Application) {
        if (!importing.compareAndSet(false, true)) {
            HookLog.i("import already running")
            return
        }
        executor.execute {
            try {
                val result = importAll(application)
                writeResult(application, result)
                HookLog.i("import finished: $result")
            } catch (t: Throwable) {
                HookLog.e("import failed", t)
                ignoreErrors {
                    writeResult(application, JSONObject().put("error", t.toString()))
                }
            } finally {
                importing.set(false)
            }
        }
    }

    private fun importAll(application: Application): JSONObject {
        val queueFile = File(application.filesDir, HealthBridgeContract.MI_QUEUE_REL_PATH)
        if (!queueFile.exists()) {
            return JSONObject().put("error", "queue file not found: ${queueFile.absolutePath}")
        }

        val queue = HealthQueueCodec.decodeQueue(JSONObject(queueFile.readText(Charsets.UTF_8)))
        val recorder = MiHealthRecorderClient(application.classLoader)
        val tzOffsetSec = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
        val result = JSONObject().apply {
            put("startedAt", System.currentTimeMillis())
            put("tzOffsetSec", tzOffsetSec)
        }

        var watermarks = loadWatermarks(application)

        runStep(result, "purgeStages") {
            val purge = MiHealthStagePurger.purgeIfNeeded(
                application = application,
                recorder = recorder,
                queueStageScheme = queue.stageScheme,
                watermarks = watermarks,
            )
            if (purge.changed) {
                watermarks = purge.updatedWatermarks
                saveWatermarks(application, watermarks)
            }
            purge.purgedCount
        }

        val batch = IncrementalFilter.filter(queue, watermarks, tzOffsetSec)
        val succeeded = LinkedHashSet<HealthCategory>()

        runCategory(result, HealthCategory.SLEEP, succeeded) {
            recorder.recordSleep(batch.sleep, tzOffsetSec)
        }
        runCategory(result, HealthCategory.HR, succeeded) {
            recorder.recordHr(batch.hr, tzOffsetSec)
        }
        runCategory(result, HealthCategory.SPO2, succeeded) {
            recorder.recordSpo2(batch.spo2, tzOffsetSec)
        }
        runCategory(result, HealthCategory.STEPS, succeeded) {
            recorder.recordSteps(batch.steps, tzOffsetSec)
        }
        runCategory(result, HealthCategory.ACTIVE_STAGES, succeeded) {
            recorder.recordActiveStages(batch.activeStages, tzOffsetSec)
        }
        runStep(result, "stageDays") {
            recorder.recordSteps(batch.stageTouchSteps, tzOffsetSec)
        }
        runCategory(result, HealthCategory.MH_INTENSITY, succeeded) {
            recorder.recordMhIntensity(batch.mhIntensity, tzOffsetSec)
        }
        runCategory(result, HealthCategory.VALID_STAND, succeeded) {
            recorder.recordValidStand(batch.validStand, tzOffsetSec)
        }
        runCategory(result, HealthCategory.FLOORS, succeeded) {
            recorder.recordFloors(batch.floors, tzOffsetSec)
        }
        runCategory(result, HealthCategory.CALORIES, succeeded) {
            recorder.recordCalories(batch.calories, tzOffsetSec)
        }
        runCategory(result, HealthCategory.STRESS, succeeded) {
            recorder.recordStress(batch.stress, tzOffsetSec)
        }

        val updatedWatermarks = IncrementalFilter.advanceWatermarks(
            current = watermarks,
            queue = queue,
            succeeded = succeeded,
            stageScheme = watermarks.stageScheme,
        )
        saveWatermarks(application, updatedWatermarks)

        try {
            result.put("summarySync", MiHealthSummaryPoked.schedulePokes(application))
        } catch (t: Throwable) {
            result.put("summarySync", "failed: $t")
        }

        result.put("finishedAt", System.currentTimeMillis())
        queueFile.delete()
        return result
    }

    private inline fun runCategory(
        result: JSONObject,
        category: HealthCategory,
        succeeded: MutableSet<HealthCategory>,
        block: () -> Int,
    ) {
        if (runStep(result, category.key, block)) {
            succeeded.add(category)
        }
    }

    private inline fun runStep(result: JSONObject, name: String, block: () -> Int): Boolean =
        try {
            val count = block()
            result.put(name, JSONObject().put("ok", true).put("count", count))
            HookLog.i("$name imported: $count")
            true
        } catch (t: Throwable) {
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            result.put(name, JSONObject().put("ok", false).put("error", cause.toString()))
            HookLog.e("$name import failed", cause)
            false
        }

    private fun loadWatermarks(application: Application): ImportWatermarks {
        val file = File(application.filesDir, HealthBridgeContract.MI_STATE_REL_PATH)
        val raw = try {
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (_: Throwable) {
            null
        }
        return HealthQueueCodec.decodeWatermarks(raw)
    }

    private fun saveWatermarks(application: Application, watermarks: ImportWatermarks) =
        safely("save import state") {
            val file = File(application.filesDir, HealthBridgeContract.MI_STATE_REL_PATH)
            file.parentFile?.mkdirs()
            file.writeText(HealthQueueCodec.encodeWatermarks(watermarks).toString(), Charsets.UTF_8)
        }

    private fun writeResult(application: Application, json: JSONObject) {
        val file = File(application.filesDir, HealthBridgeContract.MI_RESULT_REL_PATH)
        file.parentFile?.mkdirs()
        file.writeText(json.toString(2), Charsets.UTF_8)
    }
}
