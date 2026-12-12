package com.alfred.wearbridge.hook.health

import android.database.Cursor
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.health.ActivityAggregator
import com.alfred.wearbridge.core.health.BinningDecoder
import com.alfred.wearbridge.core.health.BinningSample
import com.alfred.wearbridge.core.health.BreathInterval
import com.alfred.wearbridge.core.health.DaySummary
import com.alfred.wearbridge.core.health.HealthQueueData
import com.alfred.wearbridge.core.health.RawSleepStage
import com.alfred.wearbridge.core.health.SamplePoint
import com.alfred.wearbridge.core.health.SleepAggregator
import com.alfred.wearbridge.core.health.SleepSessionInput
import com.alfred.wearbridge.core.health.StepBin
import com.alfred.wearbridge.core.health.StressRecord
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect
import java.util.TimeZone

/**
 * Single-pass reflective reader for Samsung Health's decrypted `SecureHealthData.db`.
 *
 * Each table (notably `com_samsung_health_step__count` and `com_samsung_shealth_activity_day__summary`)
 * is queried at most once and transformed by the pure domain aggregators in `core.health`.
 */
internal object SHealthDbReader {
    private const val SEC_MS = 1000L
    private const val MIN_MS = 60_000L

    private const val T_SLEEP = "com_samsung_health_sleep"
    private const val T_STAGE = "com_samsung_health_sleep__stage"
    private const val T_HR = "com_samsung_health_heart__rate"
    private const val T_SPO2 = "com_samsung_health_oxygen__saturation"
    private const val T_STEPS = "com_samsung_health_step__count"
    private const val T_STRESS = "com_samsung_shealth_stress"
    private const val T_BREATH = "com_samsung_health_respiratory__rate"
    private const val T_HRV = "com_samsung_health_hrv"
    private const val T_DAY = "com_samsung_shealth_activity_day__summary"

    private val HR_RANGE = 20.0..250.0
    private val SPO2_RANGE = 50.0..100.0
    private val HRV_RANGE = 1L..500L
    private val STRESS_RANGE = 0..100

    fun buildQueueData(
        db: Any,
        nowMs: Long = System.currentTimeMillis(),
        tzOffsetSec: Int = TimeZone.getDefault().getOffset(nowMs) / 1000,
    ): HealthQueueData {
        val tzLong = tzOffsetSec.toLong()

        val hr = readSamples(
            db = db,
            table = T_HR,
            valueKey = "heart_rate",
            rowValueColumn = "${T_HR}_heart__rate",
            binningColumn = "${T_HR}_binning__data",
            range = HR_RANGE,
        )
        val spo2 = readSamples(
            db = db,
            table = T_SPO2,
            valueKey = "spo2",
            rowValueColumn = "${T_SPO2}_spo2",
            binningColumn = "${T_SPO2}_binning",
            range = SPO2_RANGE,
        )
        val breath = SleepAggregator.expandBreathIntervals(readBreathIntervals(db))
        val hrv = readHrv(db)

        // Single-pass reads for step bins and daily summaries (reused across all activity metrics).
        val stepBins = readStepBins(db)
        val daySummaries = readDaySummaries(db, tzLong)

        val (steps, calories) = ActivityAggregator.mergeStepsAndCalories(stepBins)
        val activeStages = ActivityAggregator.buildActiveStages(stepBins, daySummaries, tzLong)
        val mhIntensity = ActivityAggregator.buildMhIntensity(stepBins)
        val validStand = ActivityAggregator.buildValidStand(stepBins, tzLong)
        val floors = ActivityAggregator.buildFloors(daySummaries.values)

        val sleepSessions = readSleepSessions(db, tzLong)
        val sleep = SleepAggregator.aggregate(sleepSessions, hr, spo2, breath, hrv)
        val stress = readStress(db)

        return HealthQueueData(
            generatedAtSec = nowMs / SEC_MS,
            source = HealthBridgeContract.SOURCE_ID,
            sid = HealthBridgeContract.DEVICE_SID,
            tzOffsetSec = tzOffsetSec,
            stageScheme = HealthBridgeContract.STAGE_SCHEME,
            sleep = sleep,
            hr = hr,
            spo2 = spo2,
            steps = steps,
            calories = calories,
            activeStages = activeStages,
            mhIntensity = mhIntensity,
            validStand = validStand,
            floors = floors,
            stress = stress,
        )
    }

    fun rawQuery(db: Any, sql: String): Cursor =
        Reflect.callMethod(db, "rawQuery", sql, emptyArray<String>()) as Cursor

    private fun readSleepSessions(db: Any, defaultTzOffsetSec: Long): List<SleepSessionInput> {
        data class MutableSession(
            val id: String,
            val startMs: Long,
            val endMs: Long,
            val tzOffsetSec: Long,
            val efficiency: Int?,
            val stages: MutableList<RawSleepStage> = ArrayList(),
        )

        val byId = LinkedHashMap<String, MutableSession>()
        val sql = """
            SELECT s.${T_SLEEP}_datauuid AS id,
                   s.${T_SLEEP}_start__time AS st,
                   s.${T_SLEEP}_end__time AS en,
                   s.${T_SLEEP}_time__offset AS tz,
                   s.com_samsung_shealth_sleep_efficiency AS eff,
                   g.${T_STAGE}_start__time AS sst,
                   g.${T_STAGE}_end__time AS sen,
                   g.${T_STAGE}_stage AS stage
            FROM $T_SLEEP s
            LEFT JOIN $T_STAGE g ON g.${T_STAGE}_sleep__id = s.${T_SLEEP}_datauuid
            ORDER BY s.${T_SLEEP}_start__time, g.${T_STAGE}_start__time
        """.trimIndent()

        querySafely("sleep", db, sql) { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val session = byId.getOrPut(id) {
                    MutableSession(
                        id = id,
                        startMs = c.getLong(1),
                        endMs = c.getLong(2),
                        tzOffsetSec = if (c.isNull(3)) defaultTzOffsetSec else c.getLong(3) / SEC_MS,
                        efficiency = if (c.isNull(4)) null else c.getInt(4),
                    )
                }
                if (c.isNull(5) || c.isNull(6) || c.isNull(7)) continue
                val stageStart = c.getLong(5)
                val stageEnd = c.getLong(6)
                if (stageEnd <= stageStart) continue
                session.stages.add(RawSleepStage(stageStart, stageEnd, c.getInt(7)))
            }
        }

        return byId.values.map { s ->
            SleepSessionInput(
                id = s.id,
                startMs = s.startMs,
                endMs = s.endMs,
                tzOffsetSec = s.tzOffsetSec,
                efficiency = s.efficiency,
                stages = s.stages,
            )
        }
    }

    private fun readSamples(
        db: Any,
        table: String,
        valueKey: String,
        rowValueColumn: String,
        binningColumn: String,
        range: ClosedFloatingPointRange<Double>,
    ): List<SamplePoint> {
        val out = ArrayList<SamplePoint>()
        val sql =
            "SELECT ${table}_start__time, $rowValueColumn, $binningColumn FROM $table ORDER BY ${table}_start__time"
        querySafely(table, db, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(0)
                val samples = decodeBinningColumn(c, 2, valueKey, startMs)
                if (samples.isEmpty()) {
                    if (!c.isNull(1)) {
                        val value = c.getDouble(1)
                        if (value in range) out.add(SamplePoint(startMs / SEC_MS, value))
                    }
                } else {
                    for (sample in samples) {
                        val value = sample.value.toDouble()
                        if (value in range) out.add(SamplePoint(sample.startMs / SEC_MS, value))
                    }
                }
            }
        }
        return out
    }

    private fun readBreathIntervals(db: Any): List<BreathInterval> {
        val out = ArrayList<BreathInterval>()
        val sql = """
            SELECT ${T_BREATH}_start__time, ${T_BREATH}_end__time, ${T_BREATH}_average
            FROM $T_BREATH ORDER BY ${T_BREATH}_start__time
        """.trimIndent()
        querySafely("breath", db, sql) { c ->
            while (c.moveToNext()) {
                if (c.isNull(2)) continue
                out.add(
                    BreathInterval(
                        startMs = c.getLong(0),
                        endMs = if (c.isNull(1)) null else c.getLong(1),
                        average = c.getDouble(2),
                    ),
                )
            }
        }
        return out
    }

    private fun readHrv(db: Any): List<SamplePoint> {
        val out = ArrayList<SamplePoint>()
        val sql =
            "SELECT ${T_HRV}_start__time, ${T_HRV}_binning__data FROM $T_HRV ORDER BY ${T_HRV}_start__time"
        querySafely("hrv", db, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(0)
                val samples = decodeBinningColumn(c, 1, "sdnn", startMs)
                for (sample in samples) {
                    if (sample.value in HRV_RANGE) {
                        out.add(SamplePoint(sample.startMs / SEC_MS, sample.value.toDouble()))
                    }
                }
            }
        }
        return out
    }

    private fun readStepBins(db: Any): List<StepBin> {
        val out = ArrayList<StepBin>()
        val sql = """
            SELECT ${T_STEPS}_start__time, ${T_STEPS}_end__time, ${T_STEPS}_count,
                   ${T_STEPS}_distance, ${T_STEPS}_calorie
            FROM $T_STEPS ORDER BY ${T_STEPS}_start__time
        """.trimIndent()
        querySafely("steps", db, sql) { c ->
            while (c.moveToNext()) {
                val count = if (c.isNull(2)) 0 else c.getInt(2)
                if (count <= 0) continue
                val startMs = c.getLong(0)
                val endMs = if (c.isNull(1)) startMs + MIN_MS else c.getLong(1)
                val distance = if (c.isNull(3)) 0.0 else c.getDouble(3)
                val calorie = if (c.isNull(4)) 0.0 else c.getDouble(4)
                out.add(
                    StepBin(
                        startMs = startMs,
                        endMs = endMs,
                        count = count,
                        distanceMeters = distance,
                        caloriesKcal = calorie,
                    ),
                )
            }
        }
        return out
    }

    private fun readDaySummaries(db: Any, tzOffsetSec: Long): Map<Long, DaySummary> {
        val out = LinkedHashMap<Long, DaySummary>()
        val sql = """
            SELECT ${T_DAY}_day__time, ${T_DAY}_active__time, ${T_DAY}_floor__count
            FROM $T_DAY ORDER BY ${T_DAY}_day__time
        """.trimIndent()
        querySafely("activity day summary", db, sql) { c ->
            while (c.moveToNext()) {
                val dayMs = c.getLong(0)
                val index = ActivityAggregator.dayIndex(dayMs, tzOffsetSec)
                val activeMs = if (c.isNull(1)) 0L else c.getLong(1)
                val floors = if (c.isNull(2)) 0 else c.getInt(2)
                out[index] = DaySummary(
                    dayIndex = index,
                    activeMs = activeMs,
                    floors = floors,
                    startSec = ActivityAggregator.dayStartSec(index, tzOffsetSec),
                )
            }
        }
        return out
    }

    private fun readStress(db: Any): List<StressRecord> {
        val out = ArrayList<StressRecord>()
        val sql = """
            SELECT ${T_STRESS}_start__time, ${T_STRESS}_score
            FROM $T_STRESS ORDER BY ${T_STRESS}_start__time
        """.trimIndent()
        querySafely("stress", db, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.getLong(0)
                val score = if (c.isNull(1)) -1 else c.getInt(1)
                if (score in STRESS_RANGE) {
                    out.add(StressRecord(startMs / SEC_MS, score))
                }
            }
        }
        return out
    }

    private fun decodeBinningColumn(
        cursor: Cursor,
        index: Int,
        valueKey: String,
        fallbackStartMs: Long,
    ): List<BinningSample> {
        if (cursor.isNull(index)) return emptyList()
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_BLOB ->
                BinningDecoder.decodeGzip(cursor.getBlob(index), valueKey, fallbackStartMs)
            Cursor.FIELD_TYPE_STRING ->
                BinningDecoder.decodeBase64Gzip(cursor.getString(index), valueKey, fallbackStartMs)
            else -> emptyList()
        }
    }

    private inline fun querySafely(label: String, db: Any, sql: String, block: (Cursor) -> Unit) {
        try {
            rawQuery(db, sql).use(block)
        } catch (t: Throwable) {
            HookLog.e("$label query failed", t)
        }
    }
}
