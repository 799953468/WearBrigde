package com.alfred.wearbridge.core.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureMeasurementLocation
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.roundToLong

/** Permission-scoped group of mapped Health Connect records ready for batched upsert. */
data class HealthConnectMappedGroup(
    val permission: String,
    val label: String,
    val records: List<Record>,
)

/**
 * Pure-JVM mapper translating WearBridge's 21-category [HealthQueueData] into official Android
 * Health Connect [Record]s with deterministic `clientRecordId` metadata for idempotent upserts.
 */
object HealthConnectMapper {
    private const val CLIENT_RECORD_VERSION = 1L
    private const val INTERVAL_MINUTE_SEC = 60L
    private const val HR_BUCKET_SEC = 3600L

    private val WATCH_DEVICE = Device(
        manufacturer = "Samsung",
        model = "Galaxy Watch",
        type = Device.TYPE_WATCH,
    )

    val PERM_WRITE_STEPS: String = HealthPermission.getWritePermission(StepsRecord::class)
    val PERM_WRITE_ACTIVE_CALORIES: String = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
    val PERM_WRITE_TOTAL_CALORIES: String = HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class)
    val PERM_WRITE_DISTANCE: String = HealthPermission.getWritePermission(DistanceRecord::class)
    val PERM_WRITE_FLOORS: String = HealthPermission.getWritePermission(FloorsClimbedRecord::class)
    val PERM_WRITE_HEART_RATE: String = HealthPermission.getWritePermission(HeartRateRecord::class)
    val PERM_WRITE_RESTING_HR: String = HealthPermission.getWritePermission(RestingHeartRateRecord::class)
    val PERM_WRITE_HRV: String = HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)
    val PERM_WRITE_SPO2: String = HealthPermission.getWritePermission(OxygenSaturationRecord::class)
    val PERM_WRITE_RESPIRATORY: String = HealthPermission.getWritePermission(RespiratoryRateRecord::class)
    val PERM_WRITE_SLEEP: String = HealthPermission.getWritePermission(SleepSessionRecord::class)
    val PERM_WRITE_EXERCISE: String = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
    val PERM_WRITE_EXERCISE_ROUTE: String = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE
    val PERM_WRITE_WEIGHT: String = HealthPermission.getWritePermission(WeightRecord::class)
    val PERM_WRITE_BODY_FAT: String = HealthPermission.getWritePermission(BodyFatRecord::class)
    val PERM_WRITE_LEAN_BODY_MASS: String = HealthPermission.getWritePermission(LeanBodyMassRecord::class)
    val PERM_WRITE_BODY_WATER_MASS: String = HealthPermission.getWritePermission(BodyWaterMassRecord::class)
    val PERM_WRITE_BMR: String = HealthPermission.getWritePermission(BasalMetabolicRateRecord::class)
    val PERM_WRITE_BLOOD_PRESSURE: String = HealthPermission.getWritePermission(BloodPressureRecord::class)
    val PERM_WRITE_SKIN_TEMP: String = HealthPermission.getWritePermission(SkinTemperatureRecord::class)
    val PERM_WRITE_BODY_TEMP: String = HealthPermission.getWritePermission(BodyTemperatureRecord::class)
    val PERM_WRITE_VO2_MAX: String = HealthPermission.getWritePermission(Vo2MaxRecord::class)

    /** Full set of Health Connect write permissions requested by WearBridge. */
    val ALL_WRITE_PERMISSIONS: Set<String> = linkedSetOf(
        PERM_WRITE_STEPS,
        PERM_WRITE_ACTIVE_CALORIES,
        PERM_WRITE_TOTAL_CALORIES,
        PERM_WRITE_DISTANCE,
        PERM_WRITE_FLOORS,
        PERM_WRITE_HEART_RATE,
        PERM_WRITE_RESTING_HR,
        PERM_WRITE_HRV,
        PERM_WRITE_SPO2,
        PERM_WRITE_RESPIRATORY,
        PERM_WRITE_SLEEP,
        PERM_WRITE_EXERCISE,
        PERM_WRITE_EXERCISE_ROUTE,
        PERM_WRITE_WEIGHT,
        PERM_WRITE_BODY_FAT,
        PERM_WRITE_LEAN_BODY_MASS,
        PERM_WRITE_BODY_WATER_MASS,
        PERM_WRITE_BMR,
        PERM_WRITE_BLOOD_PRESSURE,
        PERM_WRITE_SKIN_TEMP,
        PERM_WRITE_BODY_TEMP,
        PERM_WRITE_VO2_MAX,
    )

    /**
     * Converts [queue] into permission-grouped Health Connect records.
     * Empty categories are omitted so callers only touch granted non-empty groups.
     */
    fun mapQueue(
        queue: HealthQueueData,
        includeExerciseRoute: Boolean = true,
    ): List<HealthConnectMappedGroup> {
        val defaultOffset = safeZoneOffset(queue.tzOffsetSec)
        val groups = ArrayList<HealthConnectMappedGroup>(16)

        fun addIfNotEmpty(permission: String, label: String, records: List<Record>) {
            if (records.isNotEmpty()) {
                groups.add(HealthConnectMappedGroup(permission = permission, label = label, records = records))
            }
        }

        addIfNotEmpty(PERM_WRITE_STEPS, "步数", mapSteps(queue.steps, defaultOffset))
        addIfNotEmpty(PERM_WRITE_ACTIVE_CALORIES, "活动热量", mapCalories(queue.calories, defaultOffset))
        addIfNotEmpty(PERM_WRITE_FLOORS, "爬楼", mapFloors(queue.floors, defaultOffset))
        addIfNotEmpty(PERM_WRITE_HEART_RATE, "心率", mapHeartRate(queue.hr, defaultOffset))
        addIfNotEmpty(PERM_WRITE_RESTING_HR, "静息心率", mapRestingHeartRate(queue.restHr, defaultOffset))
        addIfNotEmpty(PERM_WRITE_SPO2, "血氧", mapSpO2(queue.spo2, defaultOffset))
        addIfNotEmpty(PERM_WRITE_HRV, "HRV", mapSleepHrv(queue.sleep, defaultOffset))
        addIfNotEmpty(PERM_WRITE_RESPIRATORY, "呼吸率", mapSleepRespiratoryRate(queue.sleep, defaultOffset))
        addIfNotEmpty(PERM_WRITE_SLEEP, "睡眠", mapSleepSessions(queue.sleep, queue.daytimeSleep, defaultOffset))

        val workoutBundle = mapWorkouts(queue.workouts, defaultOffset, includeExerciseRoute)
        addIfNotEmpty(PERM_WRITE_EXERCISE, "运动", workoutBundle.sessions)
        addIfNotEmpty(PERM_WRITE_DISTANCE, "运动距离", workoutBundle.distances)
        addIfNotEmpty(PERM_WRITE_TOTAL_CALORIES, "运动热量", workoutBundle.totalCalories)

        val weightBundle = mapBodyComposition(queue.weight, defaultOffset)
        addIfNotEmpty(PERM_WRITE_WEIGHT, "体重", weightBundle.weights)
        addIfNotEmpty(PERM_WRITE_BODY_FAT, "体脂率", weightBundle.bodyFats)
        addIfNotEmpty(PERM_WRITE_LEAN_BODY_MASS, "去脂体重", weightBundle.leanMasses)
        addIfNotEmpty(PERM_WRITE_BODY_WATER_MASS, "体水分", weightBundle.waterMasses)
        addIfNotEmpty(PERM_WRITE_BMR, "基础代谢", weightBundle.bmrs)

        addIfNotEmpty(PERM_WRITE_BLOOD_PRESSURE, "血压", mapBloodPressure(queue.bloodPressure, defaultOffset))

        val tempBundle = mapTemperatures(queue.skinTemp, defaultOffset)
        addIfNotEmpty(PERM_WRITE_SKIN_TEMP, "皮肤温度", tempBundle.skinTemps)
        addIfNotEmpty(PERM_WRITE_BODY_TEMP, "体温", tempBundle.bodyTemps)

        addIfNotEmpty(PERM_WRITE_VO2_MAX, "最大摄氧量", mapVo2Max(queue.vo2Max, defaultOffset))

        return groups
    }

    private fun autoMeta(clientRecordId: String): Metadata {
        return Metadata.autoRecorded(
            clientRecordId = clientRecordId,
            clientRecordVersion = CLIENT_RECORD_VERSION,
            device = WATCH_DEVICE,
        )
    }

    private fun safeZoneOffset(offsetSec: Int): ZoneOffset {
        val clamped = offsetSec.coerceIn(-64800, 64800)
        return ZoneOffset.ofTotalSeconds(clamped)
    }

    private fun mapSteps(steps: List<StepRecord>, offset: ZoneOffset): List<StepsRecord> {
        val out = ArrayList<StepsRecord>(steps.size)
        for (item in steps) {
            if (item.timeSec <= 0L || item.count <= 0) {
                continue
            }
            val start = Instant.ofEpochSecond(item.timeSec)
            val end = Instant.ofEpochSecond(item.timeSec + INTERVAL_MINUTE_SEC)
            out.add(
                StepsRecord(
                    startTime = start,
                    startZoneOffset = offset,
                    endTime = end,
                    endZoneOffset = offset,
                    count = item.count.toLong().coerceAtMost(1_000_000L),
                    metadata = autoMeta("wb_steps_${item.timeSec}"),
                ),
            )
        }
        return out
    }

    private fun mapCalories(calories: List<CalorieRecord>, offset: ZoneOffset): List<ActiveCaloriesBurnedRecord> {
        val out = ArrayList<ActiveCaloriesBurnedRecord>(calories.size)
        for (item in calories) {
            if (item.timeSec <= 0L || !item.caloriesKcal.isFinite() || item.caloriesKcal <= 0.0) {
                continue
            }
            val kcal = item.caloriesKcal.coerceAtMost(50_000.0)
            val start = Instant.ofEpochSecond(item.timeSec)
            val end = Instant.ofEpochSecond(item.timeSec + INTERVAL_MINUTE_SEC)
            out.add(
                ActiveCaloriesBurnedRecord(
                    startTime = start,
                    startZoneOffset = offset,
                    endTime = end,
                    endZoneOffset = offset,
                    energy = Energy.kilocalories(kcal),
                    metadata = autoMeta("wb_cal_${item.timeSec}"),
                ),
            )
        }
        return out
    }

    private fun mapFloors(floors: List<FloorRecord>, offset: ZoneOffset): List<FloorsClimbedRecord> {
        val out = ArrayList<FloorsClimbedRecord>(floors.size)
        for (item in floors) {
            if (item.startSec <= 0L || item.floors <= 0) {
                continue
            }
            val start = Instant.ofEpochSecond(item.startSec)
            val end = Instant.ofEpochSecond(item.startSec + INTERVAL_MINUTE_SEC)
            out.add(
                FloorsClimbedRecord(
                    startTime = start,
                    startZoneOffset = offset,
                    endTime = end,
                    endZoneOffset = offset,
                    floors = item.floors.toDouble().coerceAtMost(10_000.0),
                    metadata = autoMeta("wb_floors_${item.startSec}"),
                ),
            )
        }
        return out
    }

    /** Groups heart-rate points into 1-hour series buckets for compact, fast Health Connect upserts. */
    private fun mapHeartRate(samples: List<SamplePoint>, offset: ZoneOffset): List<HeartRateRecord> {
        val byBucket = linkedMapOf<Long, MutableList<HeartRateRecord.Sample>>()
        for (point in samples) {
            if (point.timeSec <= 0L || !point.value.isFinite()) {
                continue
            }
            val bpm = point.value.roundToLong()
            if (bpm !in 1L..300L) {
                continue
            }
            val bucketStart = (point.timeSec / HR_BUCKET_SEC) * HR_BUCKET_SEC
            byBucket.getOrPut(bucketStart) { ArrayList() }.add(
                HeartRateRecord.Sample(
                    time = Instant.ofEpochSecond(point.timeSec),
                    beatsPerMinute = bpm,
                ),
            )
        }
        val out = ArrayList<HeartRateRecord>(byBucket.size)
        for ((bucketStart, bucketSamples) in byBucket) {
            val sorted = bucketSamples
                .sortedBy { it.time }
                .distinctBy { it.time }
            if (sorted.isEmpty()) {
                continue
            }
            val startTime = sorted.first().time
            val endTime = sorted.last().time.let { last ->
                if (last.isAfter(startTime)) {
                    last
                } else {
                    startTime.plusSeconds(1L)
                }
            }
            out.add(
                HeartRateRecord(
                    startTime = startTime,
                    startZoneOffset = offset,
                    endTime = endTime,
                    endZoneOffset = offset,
                    samples = sorted,
                    metadata = autoMeta("wb_hr_$bucketStart"),
                ),
            )
        }
        return out
    }

    private fun mapRestingHeartRate(records: List<RestHrRecord>, offset: ZoneOffset): List<RestingHeartRateRecord> {
        val out = ArrayList<RestingHeartRateRecord>(records.size)
        for (item in records) {
            if (item.timeSec <= 0L || item.bpm !in 1..300) {
                continue
            }
            out.add(
                RestingHeartRateRecord(
                    time = Instant.ofEpochSecond(item.timeSec),
                    zoneOffset = offset,
                    beatsPerMinute = item.bpm.toLong(),
                    metadata = autoMeta("wb_rhr_${item.timeSec}"),
                ),
            )
        }
        return out
    }

    private fun mapSpO2(samples: List<SamplePoint>, offset: ZoneOffset): List<OxygenSaturationRecord> {
        val out = ArrayList<OxygenSaturationRecord>(samples.size)
        for (point in samples) {
            if (point.timeSec <= 0L || !point.value.isFinite()) {
                continue
            }
            val pct = point.value
            if (pct < 1.0 || pct > 100.0) {
                continue
            }
            out.add(
                OxygenSaturationRecord(
                    time = Instant.ofEpochSecond(point.timeSec),
                    zoneOffset = offset,
                    percentage = Percentage(pct),
                    metadata = autoMeta("wb_spo2_${point.timeSec}"),
                ),
            )
        }
        return out
    }

    private fun mapSleepHrv(sleeps: List<SleepRecord>, defaultOffset: ZoneOffset): List<HeartRateVariabilityRmssdRecord> {
        val out = ArrayList<HeartRateVariabilityRmssdRecord>()
        for (sleep in sleeps) {
            val hrv = sleep.hrv ?: continue
            val ts = if (hrv.timeSec > 0L) hrv.timeSec else sleep.wakeSec
            if (ts <= 0L || hrv.avg !in 1..200) {
                continue
            }
            val offset = if (sleep.tzOffsetSec != 0L) safeZoneOffset(sleep.tzOffsetSec.toInt()) else defaultOffset
            out.add(
                HeartRateVariabilityRmssdRecord(
                    time = Instant.ofEpochSecond(ts),
                    zoneOffset = offset,
                    heartRateVariabilityMillis = hrv.avg.toDouble(),
                    metadata = autoMeta("wb_hrv_$ts"),
                ),
            )
        }
        return out
    }

    private fun mapSleepRespiratoryRate(sleeps: List<SleepRecord>, defaultOffset: ZoneOffset): List<RespiratoryRateRecord> {
        val out = ArrayList<RespiratoryRateRecord>()
        for (sleep in sleeps) {
            val breath = sleep.breathAvg ?: continue
            if (sleep.wakeSec <= 0L || breath !in 1..100) {
                continue
            }
            val offset = if (sleep.tzOffsetSec != 0L) safeZoneOffset(sleep.tzOffsetSec.toInt()) else defaultOffset
            out.add(
                RespiratoryRateRecord(
                    time = Instant.ofEpochSecond(sleep.wakeSec),
                    zoneOffset = offset,
                    rate = breath.toDouble(),
                    metadata = autoMeta("wb_resp_${sleep.wakeSec}"),
                ),
            )
        }
        return out
    }

    private fun mapSleepSessions(
        nightSleeps: List<SleepRecord>,
        daytimeSleeps: List<DaytimeSleepRecord>,
        defaultOffset: ZoneOffset,
    ): List<SleepSessionRecord> {
        val out = ArrayList<SleepSessionRecord>(nightSleeps.size + daytimeSleeps.size)
        for (sleep in nightSleeps) {
            if (sleep.bedSec <= 0L || sleep.wakeSec <= sleep.bedSec) {
                continue
            }
            val offset = if (sleep.tzOffsetSec != 0L) safeZoneOffset(sleep.tzOffsetSec.toInt()) else defaultOffset
            val stages = normalizeSleepStages(sleep.stages, sleep.bedSec, sleep.wakeSec)
            val idKey = sleep.id.trim().ifEmpty { "${sleep.bedSec}_${sleep.wakeSec}" }
            out.add(
                SleepSessionRecord(
                    startTime = Instant.ofEpochSecond(sleep.bedSec),
                    startZoneOffset = offset,
                    endTime = Instant.ofEpochSecond(sleep.wakeSec),
                    endZoneOffset = offset,
                    title = "夜间睡眠",
                    stages = stages,
                    metadata = autoMeta("wb_sleep_$idKey"),
                ),
            )
        }
        for (nap in daytimeSleeps) {
            if (nap.bedSec <= 0L || nap.wakeSec <= nap.bedSec) {
                continue
            }
            val offset = if (nap.tzOffsetSec != 0L) safeZoneOffset(nap.tzOffsetSec.toInt()) else defaultOffset
            val stages = normalizeSleepStages(nap.stages, nap.bedSec, nap.wakeSec)
            out.add(
                SleepSessionRecord(
                    startTime = Instant.ofEpochSecond(nap.bedSec),
                    startZoneOffset = offset,
                    endTime = Instant.ofEpochSecond(nap.wakeSec),
                    endZoneOffset = offset,
                    title = "零星小睡",
                    stages = stages,
                    metadata = autoMeta("wb_nap_${nap.bedSec}_${nap.wakeSec}"),
                ),
            )
        }
        return out
    }

    internal fun mapSleepStageCode(miStage: Int): Int {
        return when (miStage) {
            SleepAggregator.MI_DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
            SleepAggregator.MI_LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
            SleepAggregator.MI_REM -> SleepSessionRecord.STAGE_TYPE_REM
            SleepAggregator.MI_AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
            else -> SleepSessionRecord.STAGE_TYPE_SLEEPING
        }
    }

    private fun normalizeSleepStages(
        rawStages: List<MiSleepStage>,
        sessionStartSec: Long,
        sessionEndSec: Long,
    ): List<SleepSessionRecord.Stage> {
        if (rawStages.isEmpty()) {
            return emptyList()
        }
        val sorted = rawStages.sortedBy { it.startSec }
        val result = ArrayList<SleepSessionRecord.Stage>(sorted.size)
        var cursorSec = sessionStartSec
        for (raw in sorted) {
            val clampedStart = maxOf(raw.startSec, cursorSec)
            val clampedEnd = minOf(raw.endSec, sessionEndSec)
            if (clampedEnd <= clampedStart) {
                continue
            }
            result.add(
                SleepSessionRecord.Stage(
                    startTime = Instant.ofEpochSecond(clampedStart),
                    endTime = Instant.ofEpochSecond(clampedEnd),
                    stage = mapSleepStageCode(raw.miStage),
                ),
            )
            cursorSec = clampedEnd
        }
        return result
    }

    private data class MappedWorkouts(
        val sessions: List<ExerciseSessionRecord>,
        val distances: List<DistanceRecord>,
        val totalCalories: List<TotalCaloriesBurnedRecord>,
    )

    private fun mapWorkouts(
        workouts: List<WorkoutRecord>,
        defaultOffset: ZoneOffset,
        includeExerciseRoute: Boolean,
    ): MappedWorkouts {
        val sessions = ArrayList<ExerciseSessionRecord>(workouts.size)
        val distances = ArrayList<DistanceRecord>()
        val calories = ArrayList<TotalCaloriesBurnedRecord>()

        for (workout in workouts) {
            if (workout.startSec <= 0L || workout.endSec <= workout.startSec) {
                continue
            }
            val offset = if (workout.tzOffsetSec != 0L) {
                safeZoneOffset(workout.tzOffsetSec.toInt())
            } else {
                defaultOffset
            }
            val start = Instant.ofEpochSecond(workout.startSec)
            val end = Instant.ofEpochSecond(workout.endSec)
            val idKey = workout.id.trim().ifEmpty { "${workout.startSec}_${workout.endSec}" }

            val route = if (includeExerciseRoute && workout.gpsPoints.isNotEmpty()) {
                val locations = workout.gpsPoints.mapNotNull { pt ->
                    if (pt.timeSec !in workout.startSec..workout.endSec) {
                        return@mapNotNull null
                    }
                    val lat = pt.lat.toDouble()
                    val lon = pt.lon.toDouble()
                    if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                        return@mapNotNull null
                    }
                    ExerciseRoute.Location(
                        time = Instant.ofEpochSecond(pt.timeSec),
                        latitude = lat,
                        longitude = lon,
                    )
                }.sortedBy { it.time }
                if (locations.isNotEmpty()) {
                    ExerciseRoute(locations)
                } else {
                    null
                }
            } else {
                null
            }

            sessions.add(
                ExerciseSessionRecord(
                    startTime = start,
                    startZoneOffset = offset,
                    endTime = end,
                    endZoneOffset = offset,
                    exerciseType = mapExerciseType(workout.samsungExerciseType),
                    exerciseRoute = route,
                    metadata = autoMeta("wb_workout_$idKey"),
                ),
            )

            val distM = workout.distanceMeters
            if (distM != null && distM > 0) {
                distances.add(
                    DistanceRecord(
                        startTime = start,
                        startZoneOffset = offset,
                        endTime = end,
                        endZoneOffset = offset,
                        distance = Length.meters(distM.toDouble()),
                        metadata = autoMeta("wb_workout_dist_$idKey"),
                    ),
                )
            }

            val totalKcal = workout.totalCaloriesKcal ?: workout.caloriesKcal
            if (totalKcal != null && totalKcal > 0) {
                calories.add(
                    TotalCaloriesBurnedRecord(
                        startTime = start,
                        startZoneOffset = offset,
                        endTime = end,
                        endZoneOffset = offset,
                        energy = Energy.kilocalories(totalKcal.toDouble()),
                        metadata = autoMeta("wb_workout_kcal_$idKey"),
                    ),
                )
            }
        }
        return MappedWorkouts(sessions = sessions, distances = distances, totalCalories = calories)
    }

    internal fun mapExerciseType(samsungExerciseType: Int): Int {
        return when (samsungExerciseType) {
            1001 -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
            1002, 1004, 15006 -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
            1003, 15005 -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
            11007, 11008 -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
            11009, 15002 -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY
            13001, 13002, 13003 -> ExerciseSessionRecord.EXERCISE_TYPE_HIKING
            14001 -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
            14002 -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
            15001 -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
            15003 -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
            9001 -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
            9002 -> ExerciseSessionRecord.EXERCISE_TYPE_PILATES
            9003 -> ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
            10004 -> ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING
            10006, 10007 -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
            10008, 15007 -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
            in 10001..10022 -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
            12001, 12002, 12003 -> ExerciseSessionRecord.EXERCISE_TYPE_SKIING
            2001 -> ExerciseSessionRecord.EXERCISE_TYPE_BASEBALL
            2002 -> ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL
            2003 -> ExerciseSessionRecord.EXERCISE_TYPE_SOCCER
            2004 -> ExerciseSessionRecord.EXERCISE_TYPE_TENNIS
            2005 -> ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON
            2006 -> ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS
            2007 -> ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL
            2008 -> ExerciseSessionRecord.EXERCISE_TYPE_GOLF
            else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
        }
    }

    private data class MappedBodyComposition(
        val weights: List<WeightRecord>,
        val bodyFats: List<BodyFatRecord>,
        val leanMasses: List<LeanBodyMassRecord>,
        val waterMasses: List<BodyWaterMassRecord>,
        val bmrs: List<BasalMetabolicRateRecord>,
    )

    private fun mapBodyComposition(
        records: List<com.alfred.wearbridge.core.health.WeightRecord>,
        offset: ZoneOffset,
    ): MappedBodyComposition {
        val weights = ArrayList<WeightRecord>(records.size)
        val bodyFats = ArrayList<BodyFatRecord>()
        val leanMasses = ArrayList<LeanBodyMassRecord>()
        val waterMasses = ArrayList<BodyWaterMassRecord>()
        val bmrs = ArrayList<BasalMetabolicRateRecord>()

        for (item in records) {
            if (item.timeSec <= 0L) {
                continue
            }
            val time = Instant.ofEpochSecond(item.timeSec)
            if (item.weightKg.isFinite() && item.weightKg in 1f..500f) {
                weights.add(
                    WeightRecord(
                        time = time,
                        zoneOffset = offset,
                        weight = Mass.kilograms(item.weightKg.toDouble()),
                        metadata = autoMeta("wb_weight_${item.timeSec}"),
                    ),
                )
            }
            val bf = item.bodyFatRate
            if (bf != null && bf.isFinite() && bf in 0.1f..99.9f) {
                bodyFats.add(
                    BodyFatRecord(
                        time = time,
                        zoneOffset = offset,
                        percentage = Percentage(bf.toDouble()),
                        metadata = autoMeta("wb_bfat_${item.timeSec}"),
                    ),
                )
            }
            val lbm = item.fatFreeMassKg
            if (lbm != null && lbm.isFinite() && lbm in 1f..500f) {
                leanMasses.add(
                    LeanBodyMassRecord(
                        time = time,
                        zoneOffset = offset,
                        mass = Mass.kilograms(lbm.toDouble()),
                        metadata = autoMeta("wb_lbm_${item.timeSec}"),
                    ),
                )
            }
            val water = item.bodyWaterMassKg
            if (water != null && water.isFinite() && water in 1f..500f) {
                waterMasses.add(
                    BodyWaterMassRecord(
                        time = time,
                        zoneOffset = offset,
                        mass = Mass.kilograms(water.toDouble()),
                        metadata = autoMeta("wb_water_${item.timeSec}"),
                    ),
                )
            }
            val bmr = item.basalMetabolism
            if (bmr != null && bmr in 100..10_000) {
                bmrs.add(
                    BasalMetabolicRateRecord(
                        time = time,
                        zoneOffset = offset,
                        basalMetabolicRate = Power.kilocaloriesPerDay(bmr.toDouble()),
                        metadata = autoMeta("wb_bmr_${item.timeSec}"),
                    ),
                )
            }
        }

        return MappedBodyComposition(
            weights = weights,
            bodyFats = bodyFats,
            leanMasses = leanMasses,
            waterMasses = waterMasses,
            bmrs = bmrs,
        )
    }

    private fun mapBloodPressure(
        records: List<com.alfred.wearbridge.core.health.BloodPressureRecord>,
        offset: ZoneOffset,
    ): List<BloodPressureRecord> {
        val out = ArrayList<BloodPressureRecord>(records.size)
        for (item in records) {
            if (item.timeSec <= 0L || item.systolic !in 20..300 || item.diastolic !in 10..200) {
                continue
            }
            out.add(
                BloodPressureRecord(
                    time = Instant.ofEpochSecond(item.timeSec),
                    zoneOffset = offset,
                    systolic = Pressure.millimetersOfMercury(item.systolic.toDouble()),
                    diastolic = Pressure.millimetersOfMercury(item.diastolic.toDouble()),
                    bodyPosition = BloodPressureRecord.BODY_POSITION_SITTING_DOWN,
                    measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_WRIST,
                    metadata = autoMeta("wb_bp_${item.timeSec}"),
                ),
            )
        }
        return out
    }

    private data class MappedTemperatures(
        val skinTemps: List<SkinTemperatureRecord>,
        val bodyTemps: List<BodyTemperatureRecord>,
    )

    private fun mapTemperatures(
        records: List<SkinTempRecord>,
        offset: ZoneOffset,
    ): MappedTemperatures {
        val skinTemps = ArrayList<SkinTemperatureRecord>(records.size)
        val bodyTemps = ArrayList<BodyTemperatureRecord>()

        for (item in records) {
            if (item.timeSec <= 0L) {
                continue
            }
            val start = Instant.ofEpochSecond(item.timeSec)
            val end = Instant.ofEpochSecond(item.timeSec + INTERVAL_MINUTE_SEC)
            if (item.skinTempC.isFinite() && item.skinTempC in 10f..50f) {
                skinTemps.add(
                    SkinTemperatureRecord(
                        startTime = start,
                        startZoneOffset = offset,
                        endTime = end,
                        endZoneOffset = offset,
                        baseline = Temperature.celsius(item.skinTempC.toDouble()),
                        deltas = listOf(
                            SkinTemperatureRecord.Delta(
                                time = start,
                                delta = TemperatureDelta.celsius(0.0),
                            ),
                        ),
                        measurementLocation = SkinTemperatureRecord.MEASUREMENT_LOCATION_WRIST,
                        metadata = autoMeta("wb_skintemp_${item.timeSec}"),
                    ),
                )
            }
            val bodyC = item.bodyTempC
            if (bodyC != null && bodyC.isFinite() && bodyC in 30f..45f) {
                bodyTemps.add(
                    BodyTemperatureRecord(
                        time = start,
                        zoneOffset = offset,
                        temperature = Temperature.celsius(bodyC.toDouble()),
                        measurementLocation = BodyTemperatureMeasurementLocation.MEASUREMENT_LOCATION_WRIST,
                        metadata = autoMeta("wb_bodytemp_${item.timeSec}"),
                    ),
                )
            }
        }

        return MappedTemperatures(skinTemps = skinTemps, bodyTemps = bodyTemps)
    }

    private fun mapVo2Max(
        records: List<com.alfred.wearbridge.core.health.Vo2MaxRecord>,
        offset: ZoneOffset,
    ): List<Vo2MaxRecord> {
        val out = ArrayList<Vo2MaxRecord>(records.size)
        for (item in records) {
            if (item.timeSec <= 0L || item.vo2Max !in 1..100) {
                continue
            }
            out.add(
                Vo2MaxRecord(
                    time = Instant.ofEpochSecond(item.timeSec),
                    zoneOffset = offset,
                    vo2MillilitersPerMinuteKilogram = item.vo2Max.toDouble(),
                    measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_OTHER,
                    metadata = autoMeta("wb_vo2_${item.timeSec}"),
                ),
            )
        }
        return out
    }
}
