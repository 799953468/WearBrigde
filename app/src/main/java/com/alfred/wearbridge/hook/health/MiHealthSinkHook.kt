package com.alfred.wearbridge.hook.health

import android.app.Application
import android.database.sqlite.SQLiteDatabaseLockedException
import android.os.Bundle
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.HealthCategory
import com.alfred.wearbridge.core.health.HealthQueueCodec
import com.alfred.wearbridge.core.health.ImportWatermarks
import com.alfred.wearbridge.core.health.IncrementalFilter
import com.alfred.wearbridge.hook.runtime.HookConfig
import com.alfred.wearbridge.hook.runtime.HookDsl
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.HookRuntime
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import com.alfred.wearbridge.hook.runtime.ignoreErrors
import com.alfred.wearbridge.hook.runtime.runOrNull
import com.alfred.wearbridge.hook.runtime.safely
import org.json.JSONObject
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mi Health (`com.mi.health:device`) headless import hook.
 *
 * Runs exclusively in `com.mi.health:device` — the native owner of `FitnessDatabase`,
 * `SummarySyncCallback`, `SummarySyncReceiver`, and `DataContentProvider`:
 * - Hooks `DataContentProvider.call` (`__wearbridge_import__`) so WearBridge can wake/unfreeze
 *   `:device` and trigger an import headlessly with zero UI Activity launch.
 * - Preserves `ACTION_IMPORT` broadcast as a fallback trigger.
 * - Writes incremental records directly in-process via [MiHealthRecorderClient], retries transient
 *   `SQLiteDatabaseLockedException` with short backoff, advances `state.json` watermarks ONLY for
 *   categories that succeeded, and refreshes summaries in-process via [MiHealthSummaryPoked].
 */
internal object MiHealthSinkHook {
    private const val DATA_CONTENT_PROVIDER_CLASS =
        "com.xiaomi.fitness.dataprovider.DataContentProvider"
    private const val PROVIDER_WAIT_TIMEOUT_MS = 15_000L
    private const val APP_READY_TIMEOUT_MS = 10_000L
    private const val DB_LOCK_MAX_RETRIES = 3
    private const val DB_LOCK_BASE_DELAY_MS = 200L

    private val earlyInstalled = AtomicBoolean(false)
    private val appReady = CountDownLatch(1)
    private val importing = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-MiHealthImport").apply { isDaemon = true }
    }

    @Volatile
    private var app: Application? = null

    private data class ImportOutcome(
        val ok: Boolean,
        val error: String? = null,
    )

    /**
     * Installs the `DataContentProvider.call` hook during `onPackageReady` (before
     * `Application.onCreate()` and `publishContentProviders()`), so a cold-start `content call`
     * binder thread is intercepted immediately and awaits [appReady] before importing.
     */
    fun installEarly(target: HookTarget) {
        if (target.packageName != PackageNames.MI_HEALTH) return
        if (target.processName != HealthBridgeContract.MI_DEVICE_PROCESS) return
        if (!earlyInstalled.compareAndSet(false, true)) return

        installDataProviderHook(target.classLoader)
        HookLog.i("Mi Health early provider hook installed in ${target.processName}")
    }

    fun install(target: HookTarget, application: Application) {
        if (target.packageName != PackageNames.MI_HEALTH) return
        if (target.processName != HealthBridgeContract.MI_DEVICE_PROCESS) {
            HookLog.i("Mi Health sink hook skipped in ${target.processName} (device process only)")
            return
        }
        app = application
        try {
            MiHealthSummaryPoked.registerReceiver(application)
            MiLinkDeviceCenterHook.install(target, application)
            if (earlyInstalled.compareAndSet(false, true)) {
                installDataProviderHook(target.classLoader)
            }

            HookDsl.registerExportedReceiver(
                context = application,
                action = HealthBridgeContract.ACTION_IMPORT,
                logLabel = "Mi Health import",
                allowedPackages = setOf(PackageNames.MODULE),
                allowPrivilegedShell = true,
            ) { _, _ ->
                if (!HookConfig.current().miHealthSync) {
                    HookLog.i("import broadcast ignored (miHealthSync disabled)")
                    return@registerExportedReceiver
                }
                HookLog.i("import requested by broadcast")
                submitImport(application)
            }
            HookLog.i("Mi Health sink hook installed in ${target.processName}")
        } finally {
            appReady.countDown()
        }
    }

    private fun installDataProviderHook(loader: ClassLoader) {
        val providerCls = Reflect.loadClassOrNull(DATA_CONTENT_PROVIDER_CLASS, loader) ?: run {
            HookLog.i("DataContentProvider not found, headless provider hook skipped")
            return
        }
        val callMethod = runOrNull {
            Reflect.findMethodExact(
                providerCls,
                "call",
                String::class.java,
                String::class.java,
                Bundle::class.java,
            )
        } ?: run {
            HookLog.i("DataContentProvider.call(String,String,Bundle) not found")
            return
        }
        safely("hook DataContentProvider.call") {
            HookRuntime.hook(callMethod).intercept { chain ->
                val method = chain.args.getOrNull(0) as? String
                when (method) {
                    HealthBridgeContract.METHOD_IMPORT -> {
                        HookLog.i("headless import requested via DataContentProvider")
                        handleProviderImport()
                    }
                    HealthBridgeContract.METHOD_DEVICE_CENTER_SYNC -> {
                        val arg = chain.args.getOrNull(1) as? String
                        val extras = chain.args.getOrNull(2) as? Bundle
                        handleDeviceCenterProviderSync(arg, extras)
                    }
                    else -> chain.proceed()
                }
            }
            HookLog.i("DataContentProvider headless import hook installed")
        }
    }

    private fun handleDeviceCenterProviderSync(arg: String?, extras: Bundle?): Bundle {
        val ready = try {
            appReady.await(APP_READY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        val application = app
        if (!ready || application == null) {
            return makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = "Mi Health device application not ready",
            )
        }
        return MiLinkDeviceCenterHook.handleProviderCall(application, arg, extras)
    }

    private fun handleProviderImport(): Bundle {
        val ready = try {
            appReady.await(APP_READY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        val application = app
        if (!ready || application == null) {
            return makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = "Mi Health device application not ready",
            )
        }
        if (!HookConfig.current().miHealthSync) {
            return makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = "miHealthSync disabled",
            )
        }
        val future = submitImport(application)
            ?: return makeBundle(ok = false, status = HealthBridgeContract.STATUS_BUSY)

        return try {
            val outcome: ImportOutcome = future.get(PROVIDER_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                ?: ImportOutcome(ok = false, error = "import task returned null")
            if (outcome.ok) {
                makeBundle(ok = true, status = HealthBridgeContract.STATUS_OK)
            } else {
                makeBundle(
                    ok = false,
                    status = HealthBridgeContract.STATUS_ERROR,
                    error = outcome.error ?: "import reported failure",
                )
            }
        } catch (_: TimeoutException) {
            HookLog.i("headless import still running after ${PROVIDER_WAIT_TIMEOUT_MS}ms; returning started")
            makeBundle(ok = true, status = HealthBridgeContract.STATUS_STARTED)
        } catch (t: Throwable) {
            HookLog.e("headless import wait failed", t)
            makeBundle(
                ok = false,
                status = HealthBridgeContract.STATUS_ERROR,
                error = t.message ?: t.toString(),
            )
        }
    }

    private fun submitImport(application: Application): Future<ImportOutcome>? {
        if (!importing.compareAndSet(false, true)) {
            HookLog.i("import already running")
            return null
        }
        return executor.submit<ImportOutcome> {
            try {
                val result = importAll(application)
                writeResult(application, result)
                HookLog.i("import finished: $result")
                evaluateOutcome(result)
            } catch (t: Throwable) {
                HookLog.e("import failed", t)
                val msg = t.message ?: t.toString()
                ignoreErrors {
                    writeResult(application, JSONObject().put("error", msg))
                }
                ImportOutcome(ok = false, error = msg)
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

        val queue = HealthQueueCodec.decodeQueueFromString(queueFile.readText(Charsets.UTF_8))
        val recorder = MiHealthRecorderClient(application.classLoader)
        val tzOffsetSec = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000
        val result = JSONObject().apply {
            put("startedAt", System.currentTimeMillis())
            put("tzOffsetSec", tzOffsetSec)
        }

        var watermarks = loadWatermarks(application)
        var writtenOrPurgedCount = 0

        writtenOrPurgedCount += runStepCount(result, "purgeStages") {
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

        writtenOrPurgedCount += runCategory(result, HealthCategory.SLEEP, succeeded) {
            recorder.recordSleep(batch.sleep, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.HR, succeeded) {
            recorder.recordHr(batch.hr, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.SPO2, succeeded) {
            recorder.recordSpo2(batch.spo2, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.STEPS, succeeded) {
            recorder.recordSteps(batch.steps, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.ACTIVE_STAGES, succeeded) {
            recorder.recordActiveStages(batch.activeStages, tzOffsetSec)
        }
        writtenOrPurgedCount += runStepCount(result, "stageDays") {
            recorder.recordSteps(batch.stageTouchSteps, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.MH_INTENSITY, succeeded) {
            recorder.recordMhIntensity(batch.mhIntensity, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.VALID_STAND, succeeded) {
            recorder.recordValidStand(batch.validStand, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.FLOORS, succeeded) {
            recorder.recordFloors(batch.floors, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.CALORIES, succeeded) {
            recorder.recordCalories(batch.calories, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.STRESS, succeeded) {
            recorder.recordStress(batch.stress, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.WORKOUT, succeeded) {
            recorder.recordWorkouts(batch.workouts, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.WEIGHT, succeeded) {
            recorder.recordWeights(batch.weight, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.BLOOD_PRESSURE, succeeded) {
            recorder.recordBloodPressures(batch.bloodPressure, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.SKIN_TEMP, succeeded) {
            recorder.recordSkinTemps(batch.skinTemp, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.TEMP_TREND, succeeded) {
            recorder.recordTempTrends(batch.tempTrend, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.REST_HR, succeeded) {
            recorder.recordRestHrs(batch.restHr, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.TRAINING_LOAD, succeeded) {
            recorder.recordTrainingLoads(batch.trainingLoad, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.VO2_MAX, succeeded) {
            recorder.recordVo2Max(batch.vo2Max, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.ENERGY_SCORE, succeeded) {
            recorder.recordEnergyScores(batch.energyScore, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.DAYTIME_SLEEP, succeeded) {
            recorder.recordDaytimeSleep(batch.daytimeSleep, tzOffsetSec)
        }
        writtenOrPurgedCount += runCategory(result, HealthCategory.ABNORMAL_ALERT, succeeded) {
            recorder.recordAbnormalAlerts(batch.abnormalAlerts, tzOffsetSec)
        }

        val updatedWatermarks = IncrementalFilter.advanceWatermarks(
            current = watermarks,
            queue = queue,
            succeeded = succeeded,
            stageScheme = watermarks.stageScheme,
        )
        saveWatermarks(application, updatedWatermarks)

        if (writtenOrPurgedCount > 0 && succeeded.isNotEmpty()) {
            try {
                result.put("summarySync", MiHealthSummaryPoked.schedulePokes(application))
            } catch (t: Throwable) {
                result.put("summarySync", "failed: $t")
            }
        } else {
            result.put("summarySync", "skipped_no_writes")
        }

        result.put("finishedAt", System.currentTimeMillis())
        val outcome = evaluateOutcome(result)
        if (outcome.ok) {
            queueFile.delete()
        } else {
            HookLog.i("keeping Mi Health queue file for retry due to partial failure: ${outcome.error}")
        }
        return result
    }

    private inline fun runCategory(
        result: JSONObject,
        category: HealthCategory,
        succeeded: MutableSet<HealthCategory>,
        block: () -> Int,
    ): Int {
        val count = runStep(result, category.key, block)
        if (count >= 0) {
            succeeded.add(category)
            return count
        }
        return 0
    }

    private inline fun runStepCount(result: JSONObject, name: String, block: () -> Int): Int =
        runStep(result, name, block).coerceAtLeast(0)

    /** Executes one import step; returns imported/purged count (>= 0) on success or -1 on failure. */
    private inline fun runStep(result: JSONObject, name: String, block: () -> Int): Int {
        var attempt = 1
        while (true) {
            try {
                val count = block()
                result.put(name, JSONObject().put("ok", true).put("count", count))
                HookLog.i("$name imported: $count")
                return count
            } catch (t: Throwable) {
                val cause = (t as? InvocationTargetException)?.targetException ?: t
                if (isDbLockedError(cause) && attempt < DB_LOCK_MAX_RETRIES) {
                    val delayMs = DB_LOCK_BASE_DELAY_MS shl (attempt - 1)
                    HookLog.i("$name hit DB lock (attempt $attempt/$DB_LOCK_MAX_RETRIES), retrying in ${delayMs}ms")
                    try {
                        Thread.sleep(delayMs)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        result.put(name, JSONObject().put("ok", false).put("error", cause.toString()))
                        return -1
                    }
                    attempt++
                    continue
                }
                result.put(name, JSONObject().put("ok", false).put("error", cause.toString()))
                HookLog.e("$name import failed", cause)
                return -1
            }
        }
    }

    private fun isDbLockedError(t: Throwable): Boolean =
        generateSequence(t) { it.cause?.takeIf { c -> c !== it } }.take(8).any { cause ->
            cause is SQLiteDatabaseLockedException ||
                cause.javaClass.simpleName.contains("DatabaseLocked", ignoreCase = true)
        }

    private fun evaluateOutcome(result: JSONObject): ImportOutcome {
        if (result.has("error")) {
            return ImportOutcome(ok = false, error = result.optString("error"))
        }
        val errors = ArrayList<String>()
        val keys = result.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val step = result.optJSONObject(key)
            if (step != null && step.has("ok") && !step.optBoolean("ok", true)) {
                errors.add("$key: ${step.optString("error")}")
            }
        }
        return if (errors.isEmpty()) {
            ImportOutcome(ok = true)
        } else {
            ImportOutcome(ok = false, error = errors.joinToString("; "))
        }
    }

    private fun makeBundle(
        ok: Boolean,
        status: String,
        error: String? = null,
    ): Bundle = Bundle().apply {
        putBoolean(HealthBridgeContract.BUNDLE_OK, ok)
        putString(HealthBridgeContract.BUNDLE_STATUS, status)
        if (error != null) putString(HealthBridgeContract.BUNDLE_ERROR, error)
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
            file.writeText(HealthQueueCodec.encodeWatermarksToString(watermarks), Charsets.UTF_8)
        }

    private fun writeResult(application: Application, json: JSONObject) {
        val file = File(application.filesDir, HealthBridgeContract.MI_RESULT_REL_PATH)
        file.parentFile?.mkdirs()
        file.writeText(json.toString(2), Charsets.UTF_8)
    }
}
