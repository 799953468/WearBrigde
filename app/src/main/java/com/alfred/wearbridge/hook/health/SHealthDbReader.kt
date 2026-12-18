package com.alfred.wearbridge.hook.health

import android.database.Cursor
import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.health.AbnormalAlertRecord
import com.alfred.wearbridge.core.health.ActivityAggregator
import com.alfred.wearbridge.core.health.BinningDecoder
import com.alfred.wearbridge.core.health.BinningSample
import com.alfred.wearbridge.core.health.BloodPressureRecord
import com.alfred.wearbridge.core.health.BreathInterval
import com.alfred.wearbridge.core.health.DailyCalorieSummary
import com.alfred.wearbridge.core.health.DaySummary
import com.alfred.wearbridge.core.health.EnergyScoreRecord
import com.alfred.wearbridge.core.health.FloorRecord
import com.alfred.wearbridge.core.health.GpsPoint
import com.alfred.wearbridge.core.health.HealthMetricsMapper
import com.alfred.wearbridge.core.health.HealthQueueData
import com.alfred.wearbridge.core.health.NapInput
import com.alfred.wearbridge.core.health.RawSleepStage
import com.alfred.wearbridge.core.health.RestHrRecord
import com.alfred.wearbridge.core.health.SamplePoint
import com.alfred.wearbridge.core.health.SkinTempRecord
import com.alfred.wearbridge.core.health.SleepAggregator
import com.alfred.wearbridge.core.health.SleepSessionInput
import com.alfred.wearbridge.core.health.StepBin
import com.alfred.wearbridge.core.health.StressRecord
import com.alfred.wearbridge.core.health.SwimmingMeta
import com.alfred.wearbridge.core.health.TempTrendRecord
import com.alfred.wearbridge.core.health.TrainingLoadRecord
import com.alfred.wearbridge.core.health.Vo2MaxRecord
import com.alfred.wearbridge.core.health.WeightRecord
import com.alfred.wearbridge.core.health.WorkoutMapper
import com.alfred.wearbridge.core.health.WorkoutRecord
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect
import java.util.TimeZone

/**
 * Single-pass defensive reflective reader for Samsung Health's decrypted `SecureHealthData.db`.
 *
 * Inspects available tables and columns before querying optional/newer SHealth tables so missing
 * tables or schema differences across SHealth versions cleanly warn and skip without affecting
 * any other category.
 */
internal object SHealthDbReader {
    private const val SEC_MS = 1000L
    private const val MIN_MS = 60_000L
    private const val DAY_SEC = 86_400L

    private const val T_SLEEP = "com_samsung_health_sleep"
    private const val T_STAGE = "com_samsung_health_sleep__stage"
    private const val T_HR = "com_samsung_health_heart__rate"
    private const val T_SPO2 = "com_samsung_health_oxygen__saturation"
    private const val T_STEPS = "com_samsung_health_step__count"
    private const val T_STRESS = "com_samsung_shealth_stress"
    private const val T_BREATH = "com_samsung_health_respiratory__rate"
    private const val T_HRV = "com_samsung_health_hrv"
    private const val T_DAY = "com_samsung_shealth_activity_day__summary"

    // Expanded bridge tables
    private const val T_EXERCISE = "com_samsung_health_exercise"
    private const val T_WEIGHT = "com_samsung_health_weight"
    private const val T_BP = "com_samsung_health_blood__pressure"
    private const val T_SKIN_TEMP = "com_samsung_health_skin__temperature"
    private const val T_VITALS_DAILY = "com_samsung_shealth_vitals_daily"
    private const val T_TRAINING_LOAD = "com_samsung_shealth_training__load_daily"
    private const val T_VITALITY_SCORE = "com_samsung_shealth_vitality__score"
    private const val T_VITALITY_NAP = "com_samsung_shealth_vitality_nap__data"
    private const val T_FLOORS = "com_samsung_health_floors__climbed"
    private const val T_CALORIES_BURNED = "com_samsung_shealth_calories__burned"
    private const val T_ALERT_STRESS = "com_samsung_shealth_alerted__stress"
    private const val T_ALERT_HR = "com_samsung_shealth_alerted__heart__rate"
    private const val T_IHRN = "com_samsung_health_ihrn"

    private val HR_RANGE = 20.0..250.0
    private val SPO2_RANGE = 50.0..100.0
    private val HRV_RANGE = 1L..500L
    private val STRESS_RANGE = 0..100

    fun buildQueueData(
        db: Any,
        nowMs: Long = System.currentTimeMillis(),
        tzOffsetSec: Int = TimeZone.getDefault().getOffset(nowMs) / 1000,
        warn: (String) -> Unit = { HookLog.i("WARN: $it") },
    ): HealthQueueData {
        val tzLong = tzOffsetSec.toLong()
        val schema = SchemaInspector(db, warn)

        val hr = readSamples(
            db = db,
            schema = schema,
            table = T_HR,
            valueKey = "heart_rate",
            rowValueColumn = "${T_HR}_heart__rate",
            binningColumn = "${T_HR}_binning__data",
            range = HR_RANGE,
        )
        val spo2 = readSamples(
            db = db,
            schema = schema,
            table = T_SPO2,
            valueKey = "spo2",
            rowValueColumn = "${T_SPO2}_spo2",
            binningColumn = "${T_SPO2}_binning",
            range = SPO2_RANGE,
        )
        val breath = SleepAggregator.expandBreathIntervals(readBreathIntervals(db, schema))
        val hrv = readHrv(db, schema)

        // Single-pass reads for step bins and daily summaries (reused across all activity metrics).
        val stepBins = readStepBins(db, schema)
        val daySummaries = readDaySummaries(db, schema, tzLong)
        val timedFloors = readTimestampedFloors(db, schema)
        val dailyCaloriesBurned = readDailyCaloriesBurned(db, schema, tzLong)

        val (steps, stepCalories) = ActivityAggregator.mergeStepsAndCalories(stepBins)
        val calories = ActivityAggregator.supplementActiveCalories(stepCalories, dailyCaloriesBurned, tzLong)
        val activeStages = ActivityAggregator.buildActiveStages(stepBins, daySummaries, tzLong)
        val mhIntensity = ActivityAggregator.buildMhIntensity(stepBins)
        val validStand = ActivityAggregator.buildValidStand(stepBins, tzLong)
        val floors = ActivityAggregator.buildFloorsWithFallback(timedFloors, daySummaries.values, tzLong)

        val sleepSessions = readSleepSessions(db, schema, tzLong)
        val sleep = SleepAggregator.aggregate(sleepSessions, hr, spo2, breath, hrv)
        val napInputs = readVitalityNaps(db, schema, tzLong)
        val daytimeSleep = SleepAggregator.buildDaytimeNaps(napInputs, sleepSessions, tzLong)
        val stress = readStress(db, schema)

        val (workouts, vo2Max) = readWorkoutsAndVo2Max(db, schema, tzLong)
        val weight = readWeights(db, schema)
        val bloodPressure = readBloodPressures(db, schema)
        val (skinTemp, fallbackTempTrends) = readSkinTemperatures(db, schema)
        val (restHr, dailyTempTrends) = readVitalsDaily(db, schema)
        val tempTrend = mergeTempTrends(dailyTempTrends, fallbackTempTrends, tzLong)
        val trainingLoad = readTrainingLoads(db, schema)
        val energyScore = readEnergyScores(db, schema)
        val abnormalAlerts = readAbnormalAlerts(db, schema)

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
            workouts = workouts,
            weight = weight,
            bloodPressure = bloodPressure,
            skinTemp = skinTemp,
            tempTrend = tempTrend,
            restHr = restHr,
            trainingLoad = trainingLoad,
            vo2Max = vo2Max,
            energyScore = energyScore,
            daytimeSleep = daytimeSleep,
            abnormalAlerts = abnormalAlerts,
        )
    }

    fun rawQuery(db: Any, sql: String): Cursor =
        Reflect.callMethod(db, "rawQuery", sql, emptyArray<String>()) as Cursor

    private class SchemaInspector(
        val db: Any,
        val warn: (String) -> Unit,
    ) {
        private val tables: Set<String>? = loadTables()
        private val columnCache = HashMap<String, Set<String>?>()

        private fun loadTables(): Set<String>? = try {
            val set = HashSet<String>()
            rawQuery(db, "SELECT name FROM sqlite_master WHERE type='table'").use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let(set::add)
                }
            }
            set
        } catch (_: Throwable) {
            null
        }

        fun hasTable(table: String): Boolean {
            val all = tables ?: return true
            if (table in all) return true
            warn("SHealth table missing, skipping: $table")
            return false
        }

        fun columnsOf(table: String): Set<String>? = columnCache.getOrPut(table) {
            try {
                val cols = HashSet<String>()
                rawQuery(db, "PRAGMA table_info($table)").use { c ->
                    val nameIdx = c.getColumnIndex("name").let { if (it >= 0) it else 1 }
                    while (c.moveToNext()) {
                        c.getString(nameIdx)?.let(cols::add)
                    }
                }
                cols.takeIf { it.isNotEmpty() }
            } catch (_: Throwable) {
                null
            }
        }

        fun colOrNull(table: String, column: String): String {
            val cols = columnsOf(table) ?: return column
            return if (column in cols) column else "NULL"
        }

        fun hasColumn(table: String, column: String): Boolean {
            val cols = columnsOf(table) ?: return true
            return column in cols
        }
    }

    private fun readSleepSessions(
        db: Any,
        schema: SchemaInspector,
        defaultTzOffsetSec: Long,
    ): List<SleepSessionInput> {
        if (!schema.hasTable(T_SLEEP) || !schema.hasTable(T_STAGE)) return emptyList()
        data class MutableSession(
            val id: String,
            val startMs: Long,
            val endMs: Long,
            val tzOffsetSec: Long,
            val efficiency: Int?,
            val stages: MutableList<RawSleepStage> = ArrayList(),
        )

        val byId = LinkedHashMap<String, MutableSession>()
        val effExpr = if (schema.hasColumn(T_SLEEP, "com_samsung_shealth_sleep_efficiency")) {
            "s.com_samsung_shealth_sleep_efficiency"
        } else {
            "NULL"
        }
        val sql = """
            SELECT s.${T_SLEEP}_datauuid AS id,
                   s.${T_SLEEP}_start__time AS st,
                   s.${T_SLEEP}_end__time AS en,
                   s.${T_SLEEP}_time__offset AS tz,
                   $effExpr AS eff,
                   g.${T_STAGE}_start__time AS sst,
                   g.${T_STAGE}_end__time AS sen,
                   g.${T_STAGE}_stage AS stage
            FROM $T_SLEEP s
            LEFT JOIN $T_STAGE g ON g.${T_STAGE}_sleep__id = s.${T_SLEEP}_datauuid
            ORDER BY s.${T_SLEEP}_start__time, g.${T_STAGE}_start__time
        """.trimIndent()

        querySafely("sleep", schema, sql) { c ->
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
        schema: SchemaInspector,
        table: String,
        valueKey: String,
        rowValueColumn: String,
        binningColumn: String,
        range: ClosedFloatingPointRange<Double>,
    ): List<SamplePoint> {
        if (!schema.hasTable(table)) return emptyList()
        val out = ArrayList<SamplePoint>()
        val sql =
            "SELECT ${table}_start__time, ${schema.colOrNull(table, rowValueColumn)}, " +
                "${schema.colOrNull(table, binningColumn)} FROM $table ORDER BY ${table}_start__time"
        querySafely(table, schema, sql) { c ->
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

    private fun readBreathIntervals(db: Any, schema: SchemaInspector): List<BreathInterval> {
        if (!schema.hasTable(T_BREATH)) return emptyList()
        val out = ArrayList<BreathInterval>()
        val sql = """
            SELECT ${T_BREATH}_start__time, ${T_BREATH}_end__time, ${T_BREATH}_average
            FROM $T_BREATH ORDER BY ${T_BREATH}_start__time
        """.trimIndent()
        querySafely("breath", schema, sql) { c ->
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

    private fun readHrv(db: Any, schema: SchemaInspector): List<SamplePoint> {
        if (!schema.hasTable(T_HRV)) return emptyList()
        val out = ArrayList<SamplePoint>()
        val sql =
            "SELECT ${T_HRV}_start__time, ${T_HRV}_binning__data FROM $T_HRV ORDER BY ${T_HRV}_start__time"
        querySafely("hrv", schema, sql) { c ->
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

    private fun readStepBins(db: Any, schema: SchemaInspector): List<StepBin> {
        if (!schema.hasTable(T_STEPS)) return emptyList()
        val out = ArrayList<StepBin>()
        val sql = """
            SELECT ${T_STEPS}_start__time, ${T_STEPS}_end__time, ${T_STEPS}_count,
                   ${T_STEPS}_distance, ${T_STEPS}_calorie
            FROM $T_STEPS ORDER BY ${T_STEPS}_start__time
        """.trimIndent()
        querySafely("steps", schema, sql) { c ->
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

    private fun readDaySummaries(
        db: Any,
        schema: SchemaInspector,
        tzOffsetSec: Long,
    ): Map<Long, DaySummary> {
        if (!schema.hasTable(T_DAY)) return emptyMap()
        val out = LinkedHashMap<Long, DaySummary>()
        val sql = """
            SELECT ${T_DAY}_day__time, ${T_DAY}_active__time, ${T_DAY}_floor__count
            FROM $T_DAY ORDER BY ${T_DAY}_day__time
        """.trimIndent()
        querySafely("activity day summary", schema, sql) { c ->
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

    private fun readTimestampedFloors(db: Any, schema: SchemaInspector): List<FloorRecord> {
        if (!schema.hasTable(T_FLOORS)) return emptyList()
        val out = ArrayList<FloorRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_FLOORS, "${T_FLOORS}_start__time")},
                   ${schema.colOrNull(T_FLOORS, "${T_FLOORS}_end__time")},
                   ${schema.colOrNull(T_FLOORS, "${T_FLOORS}_floor")}
            FROM $T_FLOORS
            ORDER BY ${T_FLOORS}_start__time
        """.trimIndent()
        querySafely("floors_climbed", schema, sql) { c ->
            while (c.moveToNext()) {
                val floors = c.intOrNull(2) ?: continue
                if (floors <= 0) continue
                val endMs = c.longOrNull(1)?.takeIf { it > 0L }
                val startMs = c.longOrNull(0)?.takeIf { it > 0L }
                val tsMs = endMs ?: startMs ?: continue
                out.add(FloorRecord(startSec = tsMs / SEC_MS, floors = floors))
            }
        }
        return out
    }

    private fun readDailyCaloriesBurned(
        db: Any,
        schema: SchemaInspector,
        tzOffsetSec: Long,
    ): List<DailyCalorieSummary> {
        if (!schema.hasTable(T_CALORIES_BURNED)) return emptyList()
        val out = ArrayList<DailyCalorieSummary>()
        val sql = """
            SELECT ${schema.colOrNull(T_CALORIES_BURNED, "${T_CALORIES_BURNED}_day__time")},
                   ${schema.colOrNull(T_CALORIES_BURNED, "${T_CALORIES_BURNED}_active__calorie")},
                   ${schema.colOrNull(T_CALORIES_BURNED, "${T_CALORIES_BURNED}_rest__calorie")},
                   ${schema.colOrNull(T_CALORIES_BURNED, "${T_CALORIES_BURNED}_details_total__exercise__calories")}
            FROM $T_CALORIES_BURNED
            ORDER BY ${T_CALORIES_BURNED}_day__time
        """.trimIndent()
        querySafely("calories_burned", schema, sql) { c ->
            while (c.moveToNext()) {
                val dayMs = c.longOrNull(0) ?: continue
                val active = c.doubleOrNull(1) ?: continue
                if (active <= 0.0 || active.isNaN()) continue
                val index = ActivityAggregator.dayIndex(dayMs, tzOffsetSec)
                out.add(
                    DailyCalorieSummary(
                        dayIndex = index,
                        dayStartSec = ActivityAggregator.dayStartSec(index, tzOffsetSec),
                        activeCaloriesKcal = active,
                        restCaloriesKcal = c.doubleOrNull(2) ?: 0.0,
                        exerciseCaloriesKcal = c.doubleOrNull(3) ?: 0.0,
                    ),
                )
            }
        }
        return out
    }

    private fun readStress(db: Any, schema: SchemaInspector): List<StressRecord> {
        if (!schema.hasTable(T_STRESS)) return emptyList()
        val out = ArrayList<StressRecord>()
        val sql = """
            SELECT ${T_STRESS}_start__time, ${T_STRESS}_score
            FROM $T_STRESS ORDER BY ${T_STRESS}_start__time
        """.trimIndent()
        querySafely("stress", schema, sql) { c ->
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

    private fun readWorkoutsAndVo2Max(
        db: Any,
        schema: SchemaInspector,
        defaultTzOffsetSec: Long,
    ): Pair<List<WorkoutRecord>, List<Vo2MaxRecord>> {
        if (!schema.hasTable(T_EXERCISE)) return emptyList<WorkoutRecord>() to emptyList()
        val workouts = ArrayList<WorkoutRecord>()
        val vo2List = ArrayList<Vo2MaxRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_datauuid")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_start__time")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_end__time")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_duration")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_time__offset")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_exercise__type")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_distance")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_calorie")},
                   ${schema.colOrNull(T_EXERCISE, "com_samsung_shealth_exercise_total__calorie")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_count")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_count__type")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_mean__heart__rate")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_max__heart__rate")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_min__heart__rate")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_mean__speed")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_max__speed")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_mean__cadence")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_max__cadence")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_altitude__gain")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_altitude__loss")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_max__altitude")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_min__altitude")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_vo2__max")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_additional")},
                   ${schema.colOrNull(T_EXERCISE, "${T_EXERCISE}_location__data")}
            FROM $T_EXERCISE
            ORDER BY ${T_EXERCISE}_start__time
        """.trimIndent()
        querySafely("exercise", schema, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.longOrNull(1) ?: continue
                val endMs = c.longOrNull(2) ?: 0L
                val durMs = c.longOrNull(3)
                val tzSec = c.longOrNull(4)?.let { it / SEC_MS } ?: defaultTzOffsetSec
                val vo2Val = c.doubleOrNull(22)
                val swimMeta = decodeSwimmingColumn(c, 23)
                val gps = decodeGpsColumn(c, 24)

                val workout = WorkoutMapper.buildWorkoutRecord(
                    id = c.stringOrNull(0).orEmpty(),
                    startMs = startMs,
                    endMs = endMs,
                    durationMs = durMs,
                    tzOffsetSec = tzSec,
                    samsungExerciseType = c.intOrNull(5) ?: 0,
                    distanceMeters = c.doubleOrNull(6),
                    caloriesKcal = c.doubleOrNull(7),
                    totalCaloriesKcal = c.doubleOrNull(8),
                    count = c.intOrNull(9),
                    countType = c.intOrNull(10),
                    meanHr = c.doubleOrNull(11),
                    maxHr = c.doubleOrNull(12),
                    minHr = c.doubleOrNull(13),
                    meanSpeedMps = c.doubleOrNull(14),
                    maxSpeedMps = c.doubleOrNull(15),
                    meanCadence = c.doubleOrNull(16),
                    maxCadence = c.doubleOrNull(17),
                    altitudeGain = c.doubleOrNull(18),
                    altitudeLoss = c.doubleOrNull(19),
                    maxAltitude = c.doubleOrNull(20),
                    minAltitude = c.doubleOrNull(21),
                    vo2Max = vo2Val,
                    swimmingMeta = swimMeta,
                    gpsPoints = gps,
                )
                if (workout != null) workouts.add(workout)

                val vo2TimeMs = if (endMs > 0L) endMs else startMs
                HealthMetricsMapper.buildVo2MaxRecord(vo2TimeMs, vo2Val)?.let(vo2List::add)
            }
        }
        return workouts to vo2List
    }

    private fun readWeights(db: Any, schema: SchemaInspector): List<WeightRecord> {
        if (!schema.hasTable(T_WEIGHT)) return emptyList()
        val out = ArrayList<WeightRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_start__time")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_weight")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_height")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_bmi")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_body__fat")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_body__fat__mass")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_skeletal__muscle")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_skeletal__muscle__mass")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_muscle__mass")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_total__body__water")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_fat__free__mass")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_basal__metabolic__rate")},
                   ${schema.colOrNull(T_WEIGHT, "${T_WEIGHT}_vfa__level")}
            FROM $T_WEIGHT
            ORDER BY ${T_WEIGHT}_start__time
        """.trimIndent()
        querySafely("weight", schema, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.longOrNull(0) ?: continue
                HealthMetricsMapper.buildWeightRecord(
                    startMs = startMs,
                    weightKg = c.doubleOrNull(1),
                    heightCm = c.doubleOrNull(2),
                    bmi = c.doubleOrNull(3),
                    bodyFatPercent = c.doubleOrNull(4),
                    bodyFatMassKg = c.doubleOrNull(5),
                    skeletalMusclePercent = c.doubleOrNull(6),
                    skeletalMuscleMassKg = c.doubleOrNull(7),
                    muscleMassKg = c.doubleOrNull(8),
                    totalBodyWaterKg = c.doubleOrNull(9),
                    fatFreeMassKg = c.doubleOrNull(10),
                    basalMetabolicRate = c.doubleOrNull(11),
                    visceralFatLevel = c.doubleOrNull(12),
                )?.let(out::add)
            }
        }
        return out
    }

    private fun readBloodPressures(db: Any, schema: SchemaInspector): List<BloodPressureRecord> {
        if (!schema.hasTable(T_BP)) return emptyList()
        val out = ArrayList<BloodPressureRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_BP, "${T_BP}_start__time")},
                   ${schema.colOrNull(T_BP, "${T_BP}_systolic")},
                   ${schema.colOrNull(T_BP, "${T_BP}_diastolic")},
                   ${schema.colOrNull(T_BP, "${T_BP}_pulse")}
            FROM $T_BP
            ORDER BY ${T_BP}_start__time
        """.trimIndent()
        querySafely("blood_pressure", schema, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.longOrNull(0) ?: continue
                HealthMetricsMapper.buildBloodPressureRecord(
                    startMs = startMs,
                    systolic = c.doubleOrNull(1),
                    diastolic = c.doubleOrNull(2),
                    pulse = c.doubleOrNull(3),
                )?.let(out::add)
            }
        }
        return out
    }

    private fun readSkinTemperatures(
        db: Any,
        schema: SchemaInspector,
    ): Pair<List<SkinTempRecord>, List<TempTrendRecord>> {
        if (!schema.hasTable(T_SKIN_TEMP)) return emptyList<SkinTempRecord>() to emptyList()
        val temps = ArrayList<SkinTempRecord>()
        val trends = ArrayList<TempTrendRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_SKIN_TEMP, "${T_SKIN_TEMP}_start__time")},
                   ${schema.colOrNull(T_SKIN_TEMP, "${T_SKIN_TEMP}_end__time")},
                   ${schema.colOrNull(T_SKIN_TEMP, "${T_SKIN_TEMP}_temperature")},
                   ${schema.colOrNull(T_SKIN_TEMP, "${T_SKIN_TEMP}_baseline")}
            FROM $T_SKIN_TEMP
            ORDER BY ${T_SKIN_TEMP}_start__time
        """.trimIndent()
        querySafely("skin_temperature", schema, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.longOrNull(0) ?: continue
                val endMs = c.longOrNull(1)?.takeIf { it > 0L } ?: startMs
                val temp = c.doubleOrNull(2)
                val baseline = c.doubleOrNull(3)
                HealthMetricsMapper.buildSkinTempRecord(endMs, temp)?.let(temps::add)
                HealthMetricsMapper.buildTempTrendRecord(endMs, temp, baseline)?.let(trends::add)
            }
        }
        return temps to trends
    }

    private fun readVitalsDaily(
        db: Any,
        schema: SchemaInspector,
    ): Pair<List<RestHrRecord>, List<TempTrendRecord>> {
        if (!schema.hasTable(T_VITALS_DAILY)) return emptyList<RestHrRecord>() to emptyList()
        val restHrs = ArrayList<RestHrRecord>()
        val trends = ArrayList<TempTrendRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_day__time")},
                   ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_shr__average")},
                   ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_skin__temp__average")},
                   ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_skin__temp__baseline")},
                   ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_skin__temp__baseline__min")},
                   ${schema.colOrNull(T_VITALS_DAILY, "${T_VITALS_DAILY}_skin__temp__baseline__max")}
            FROM $T_VITALS_DAILY
            ORDER BY ${T_VITALS_DAILY}_day__time
        """.trimIndent()
        querySafely("vitals_daily", schema, sql) { c ->
            while (c.moveToNext()) {
                val dayMs = c.longOrNull(0) ?: continue
                HealthMetricsMapper.buildRestHrRecord(dayMs, c.doubleOrNull(1))?.let(restHrs::add)
                HealthMetricsMapper.buildTempTrendRecord(
                    timeMs = dayMs,
                    avgTempC = c.doubleOrNull(2),
                    baselineTempC = c.doubleOrNull(3),
                    baselineMinC = c.doubleOrNull(4),
                    baselineMaxC = c.doubleOrNull(5),
                )?.let(trends::add)
            }
        }
        return restHrs to trends
    }

    private fun mergeTempTrends(
        primary: List<TempTrendRecord>,
        fallback: List<TempTrendRecord>,
        tzOffsetSec: Long,
    ): List<TempTrendRecord> {
        if (fallback.isEmpty()) return primary
        if (primary.isEmpty()) return fallback
        val coveredDays = HashSet<Long>(primary.size)
        for (t in primary) {
            coveredDays.add(Math.floorDiv(t.timeSec + tzOffsetSec, DAY_SEC))
        }
        val out = ArrayList<TempTrendRecord>(primary.size + fallback.size)
        out.addAll(primary)
        for (t in fallback) {
            val day = Math.floorDiv(t.timeSec + tzOffsetSec, DAY_SEC)
            if (day !in coveredDays) {
                coveredDays.add(day)
                out.add(t)
            }
        }
        out.sortBy { it.timeSec }
        return out
    }

    private fun readTrainingLoads(db: Any, schema: SchemaInspector): List<TrainingLoadRecord> {
        if (!schema.hasTable(T_TRAINING_LOAD)) return emptyList()
        val out = ArrayList<TrainingLoadRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_TRAINING_LOAD, "${T_TRAINING_LOAD}_time")},
                   ${schema.colOrNull(T_TRAINING_LOAD, "${T_TRAINING_LOAD}_accumulated__training__load")},
                   ${schema.colOrNull(T_TRAINING_LOAD, "${T_TRAINING_LOAD}_acute__training__load")},
                   ${schema.colOrNull(T_TRAINING_LOAD, "${T_TRAINING_LOAD}_recommend__lower__bound")},
                   ${schema.colOrNull(T_TRAINING_LOAD, "${T_TRAINING_LOAD}_recommend__upper__bound")}
            FROM $T_TRAINING_LOAD
            ORDER BY ${T_TRAINING_LOAD}_time
        """.trimIndent()
        querySafely("training_load_daily", schema, sql) { c ->
            while (c.moveToNext()) {
                val timeMs = c.longOrNull(0) ?: continue
                HealthMetricsMapper.buildTrainingLoadRecord(
                    timeMs = timeMs,
                    accumulatedLoad = c.doubleOrNull(1),
                    acuteLoad = c.doubleOrNull(2),
                    recommendLower = c.doubleOrNull(3),
                    recommendUpper = c.doubleOrNull(4),
                )?.let(out::add)
            }
        }
        return out
    }

    private fun readEnergyScores(db: Any, schema: SchemaInspector): List<EnergyScoreRecord> {
        if (!schema.hasTable(T_VITALITY_SCORE)) return emptyList()
        val out = ArrayList<EnergyScoreRecord>()
        val sql = """
            SELECT ${schema.colOrNull(T_VITALITY_SCORE, "${T_VITALITY_SCORE}_day__time")},
                   ${schema.colOrNull(T_VITALITY_SCORE, "${T_VITALITY_SCORE}_main__sleep__wake__up__time")},
                   ${schema.colOrNull(T_VITALITY_SCORE, "${T_VITALITY_SCORE}_total__score")}
            FROM $T_VITALITY_SCORE
            ORDER BY ${T_VITALITY_SCORE}_day__time
        """.trimIndent()
        querySafely("vitality_score", schema, sql) { c ->
            while (c.moveToNext()) {
                val dayMs = c.longOrNull(0)
                val wakeMs = c.longOrNull(1)?.takeIf { it > 0L }
                val timeMs = wakeMs ?: dayMs ?: continue
                HealthMetricsMapper.buildEnergyScoreRecord(timeMs, c.doubleOrNull(2))?.let(out::add)
            }
        }
        return out
    }

    private fun readVitalityNaps(
        db: Any,
        schema: SchemaInspector,
        defaultTzOffsetSec: Long,
    ): List<NapInput> {
        if (!schema.hasTable(T_VITALITY_NAP)) return emptyList()
        val out = ArrayList<NapInput>()
        val sql = """
            SELECT ${schema.colOrNull(T_VITALITY_NAP, "${T_VITALITY_NAP}_start__time")},
                   ${schema.colOrNull(T_VITALITY_NAP, "${T_VITALITY_NAP}_end__time")},
                   ${schema.colOrNull(T_VITALITY_NAP, "${T_VITALITY_NAP}_time__offset")}
            FROM $T_VITALITY_NAP
            ORDER BY ${T_VITALITY_NAP}_start__time
        """.trimIndent()
        querySafely("vitality_nap", schema, sql) { c ->
            while (c.moveToNext()) {
                val startMs = c.longOrNull(0) ?: continue
                val endMs = c.longOrNull(1) ?: continue
                if (endMs <= startMs) continue
                val tzSec = c.longOrNull(2)?.let { it / SEC_MS } ?: defaultTzOffsetSec
                out.add(NapInput(startMs = startMs, endMs = endMs, tzOffsetSec = tzSec))
            }
        }
        return out
    }

    private fun readAbnormalAlerts(db: Any, schema: SchemaInspector): List<AbnormalAlertRecord> {
        val out = ArrayList<AbnormalAlertRecord>()

        if (schema.hasTable(T_ALERT_STRESS)) {
            val sql = """
                SELECT ${schema.colOrNull(T_ALERT_STRESS, "${T_ALERT_STRESS}_start__time")},
                       ${schema.colOrNull(T_ALERT_STRESS, "${T_ALERT_STRESS}_end__time")}
                FROM $T_ALERT_STRESS
                ORDER BY ${T_ALERT_STRESS}_start__time
            """.trimIndent()
            querySafely("alerted_stress", schema, sql) { c ->
                while (c.moveToNext()) {
                    val startMs = c.longOrNull(0) ?: continue
                    HealthMetricsMapper.buildStressAlert(startMs, c.longOrNull(1))?.let(out::add)
                }
            }
        }

        if (schema.hasTable(T_ALERT_HR)) {
            val sql = """
                SELECT ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_start__time")},
                       ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_end__time")},
                       ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_heart__rate")},
                       ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_max")},
                       ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_min")},
                       ${schema.colOrNull(T_ALERT_HR, "${T_ALERT_HR}_threshold")}
                FROM $T_ALERT_HR
                ORDER BY ${T_ALERT_HR}_start__time
            """.trimIndent()
            querySafely("alerted_heart_rate", schema, sql) { c ->
                while (c.moveToNext()) {
                    val startMs = c.longOrNull(0) ?: continue
                    HealthMetricsMapper.buildHrAlert(
                        startMs = startMs,
                        endMs = c.longOrNull(1),
                        heartRate = c.doubleOrNull(2),
                        maxHr = c.doubleOrNull(3),
                        minHr = c.doubleOrNull(4),
                        threshold = c.intOrNull(5),
                    )?.let(out::add)
                }
            }
        }

        if (schema.hasTable(T_IHRN)) {
            val sql = """
                SELECT ${schema.colOrNull(T_IHRN, "${T_IHRN}_start__time")},
                       ${schema.colOrNull(T_IHRN, "${T_IHRN}_end__time")}
                FROM $T_IHRN
                ORDER BY ${T_IHRN}_start__time
            """.trimIndent()
            querySafely("ihrn", schema, sql) { c ->
                while (c.moveToNext()) {
                    val startMs = c.longOrNull(0) ?: continue
                    HealthMetricsMapper.buildAfibAlert(startMs, c.longOrNull(1))?.let(out::add)
                }
            }
        }

        out.sortBy { it.startSec }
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

    private fun decodeGpsColumn(cursor: Cursor, index: Int): List<GpsPoint> {
        if (cursor.isNull(index)) return emptyList()
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_BLOB -> WorkoutMapper.decodeGpsBlob(cursor.getBlob(index))
            Cursor.FIELD_TYPE_STRING -> WorkoutMapper.decodeGpsBase64(cursor.getString(index))
            else -> emptyList()
        }
    }

    private fun decodeSwimmingColumn(cursor: Cursor, index: Int): SwimmingMeta? {
        if (cursor.isNull(index)) return null
        return when (cursor.getType(index)) {
            Cursor.FIELD_TYPE_BLOB -> WorkoutMapper.decodeSwimmingAdditional(cursor.getBlob(index))
            Cursor.FIELD_TYPE_STRING -> WorkoutMapper.decodeSwimmingAdditionalBase64(cursor.getString(index))
            else -> null
        }
    }

    private fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
    private fun Cursor.intOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)
    private fun Cursor.doubleOrNull(index: Int): Double? = if (isNull(index)) null else getDouble(index)
    private fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

    private inline fun querySafely(
        label: String,
        schema: SchemaInspector,
        sql: String,
        block: (Cursor) -> Unit,
    ) {
        try {
            rawQuery(schema.db, sql).use(block)
        } catch (t: Throwable) {
            schema.warn("$label query skipped: ${t.message ?: t}")
        }
    }
}
