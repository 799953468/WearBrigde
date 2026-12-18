package com.alfred.wearbridge.core.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract

/** Timestamped scalar sample (heart rate, SpO2, respiratory rate, HRV) in epoch seconds. */
data class SamplePoint(
    val timeSec: Long,
    val value: Double,
)

/** Raw respiratory-rate interval read from Samsung Health (epoch ms). */
data class BreathInterval(
    val startMs: Long,
    val endMs: Long?,
    val average: Double,
)

/** Raw sleep stage row read from Samsung Health (epoch ms + Samsung stage code 40001..40004). */
data class RawSleepStage(
    val startMs: Long,
    val endMs: Long,
    val samsungStage: Int,
)

/** Raw sleep session joined with its Samsung stages. */
data class SleepSessionInput(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val tzOffsetSec: Long,
    val efficiency: Int?,
    val stages: List<RawSleepStage>,
)

/** Mi Health sleep stage tuple (epoch seconds + Xiaomi stage code 2..6). */
data class MiSleepStage(
    val startSec: Long,
    val endSec: Long,
    val miStage: Int,
)

/** Rounded avg/max/min summary of a physiological metric over a sleep window. */
data class MetricStats(
    val avg: Int,
    val max: Int,
    val min: Int,
)

/** Rounded HRV summary over a sleep window, including last sample timestamp. */
data class HrvStats(
    val avg: Int,
    val max: Int,
    val min: Int,
    val std: Int,
    val timeSec: Long,
)

/** Aggregated sleep segment ready for Mi Health ingestion. */
data class SleepRecord(
    val id: String,
    val bedSec: Long,
    val wakeSec: Long,
    val tzOffsetSec: Long,
    val deepMin: Int,
    val lightMin: Int,
    val remMin: Int,
    val wakeMin: Int,
    val sleepMin: Int,
    val wakeCount: Int,
    val efficiency: Int?,
    val stages: List<MiSleepStage>,
    val hr: MetricStats? = null,
    val spo2: MetricStats? = null,
    val breathAvg: Int? = null,
    val hrv: HrvStats? = null,
)

/** Raw step bin read once from Samsung Health (epoch ms). */
data class StepBin(
    val startMs: Long,
    val endMs: Long,
    val count: Int,
    val distanceMeters: Double,
    val caloriesKcal: Double,
)

/** Samsung daily activity summary keyed by local day index. */
data class DaySummary(
    val dayIndex: Long,
    val activeMs: Long,
    val floors: Int,
    val startSec: Long,
)

data class StepRecord(
    val timeSec: Long,
    val count: Int,
    val distanceMeters: Int,
    val caloriesKcal: Double,
)

data class CalorieRecord(
    val timeSec: Long,
    val caloriesKcal: Double,
)

data class ActiveStageRecord(
    val startSec: Long,
    val endSec: Long,
    val type: Int,
    val steps: Int,
    val distanceMeters: Int,
    val caloriesKcal: Int,
)

data class MhIntensityRecord(
    val timeSec: Long,
)

data class ValidStandRecord(
    val startSec: Long,
    val endSec: Long,
)

data class FloorRecord(
    val startSec: Long,
    val floors: Int,
)

data class StressRecord(
    val timeSec: Long,
    val score: Int,
)

/** Daily calories burned summary from `com_samsung_shealth_calories__burned`. */
data class DailyCalorieSummary(
    val dayIndex: Long,
    val dayStartSec: Long,
    val activeCaloriesKcal: Double,
    val restCaloriesKcal: Double = 0.0,
    val exerciseCaloriesKcal: Double = 0.0,
)

/** Raw daytime nap interval from `com_samsung_shealth_vitality_nap__data` (epoch ms). */
data class NapInput(
    val startMs: Long,
    val endMs: Long,
    val tzOffsetSec: Long,
)

/** Single GPS track coordinate (epoch seconds + WGS-84 degrees). */
data class GpsPoint(
    val timeSec: Long,
    val lat: Float,
    val lon: Float,
)

/** Workout session bridged from `com_samsung_health_exercise` to Mi Health `SportBasicReport`. */
data class WorkoutRecord(
    val id: String,
    val startSec: Long,
    val endSec: Long,
    val durationSec: Int,
    val tzOffsetSec: Long,
    val samsungExerciseType: Int,
    val miSportType: Int,
    val miProtoType: Int,
    val distanceMeters: Int? = null,
    val caloriesKcal: Int? = null,
    val totalCaloriesKcal: Int? = null,
    val steps: Int? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val minHr: Int? = null,
    val avgSpeedKmh: Float? = null,
    val maxSpeedKmh: Float? = null,
    val avgPaceSec: Int? = null,
    val maxPaceSec: Int? = null,
    val avgCadence: Int? = null,
    val maxCadence: Int? = null,
    val riseHeightMeters: Float? = null,
    val fallHeightMeters: Float? = null,
    val maxHeightMeters: Float? = null,
    val minHeightMeters: Float? = null,
    val vo2Max: Int? = null,
    val poolWidthMeters: Int? = null,
    val strokeCount: Int? = null,
    val turnCount: Int? = null,
    val gpsPoints: List<GpsPoint> = emptyList(),
)

/** Weight & BIA body composition measurement bridged to Mi Health `WeightItem`. */
data class WeightRecord(
    val timeSec: Long,
    val weightKg: Float,
    val heightCm: Float? = null,
    val bmi: Float? = null,
    val bodyFatRate: Float? = null,
    val fatMassKg: Float? = null,
    val skeletalMuscleMassKg: Float? = null,
    val muscleMassKg: Float? = null,
    val muscleRate: Float? = null,
    val bodyWaterMassKg: Float? = null,
    val moistureRate: Float? = null,
    val fatFreeMassKg: Float? = null,
    val basalMetabolism: Int? = null,
    val visceralFat: Float? = null,
)

/** Blood pressure measurement bridged to Mi Health `BloodPressureItem`. */
data class BloodPressureRecord(
    val timeSec: Long,
    val systolic: Int,
    val diastolic: Int,
    val pulse: Int? = null,
)

/** Nightly/measured skin temperature bridged to Mi Health `TemperatureItem`. */
data class SkinTempRecord(
    val timeSec: Long,
    val skinTempC: Float,
    val bodyTempC: Float? = null,
)

/** Daily skin temperature baseline trend bridged to Mi Health `TemperatureTrendItem`. */
data class TempTrendRecord(
    val timeSec: Long,
    val baseTempC: Float,
    val baseLineC: Float,
    val diffTempC: Float,
    val status: Int,
)

/** Daily resting heart rate bridged to Mi Health `RestHrItem`. */
data class RestHrRecord(
    val timeSec: Long,
    val bpm: Int,
)

/** Daily training load bridged to Mi Health `TrainingLoadItem`. */
data class TrainingLoadRecord(
    val timeSec: Long,
    val wtlSum: Int,
    val currentDayTl: Int? = null,
    val optimalMin: Int? = null,
    val optimalMax: Int? = null,
    val overreaching: Int? = null,
)

/** VO2 max measurement bridged to Mi Health `Vo2MaxItem`. */
data class Vo2MaxRecord(
    val timeSec: Long,
    val vo2Max: Int,
)

/** Daily vitality / energy score bridged to Mi Health `EnergyItem`. */
data class EnergyScoreRecord(
    val timeSec: Long,
    val score: Int,
    val state: Int? = null,
    val stateValue: Int? = null,
)

/** Daytime nap record bridged to Mi Health `DayNightSleepReport` via `recordDaytimeSleep`. */
data class DaytimeSleepRecord(
    val bedSec: Long,
    val wakeSec: Long,
    val durationMin: Int,
    val tzOffsetSec: Long,
    val stages: List<MiSleepStage> = emptyList(),
)

/** Alert subtypes carried in [AbnormalAlertRecord.type]. */
object AbnormalAlertType {
    const val STRESS = "stress"
    const val HR_HIGH = "hr_high"
    const val HR_LOW = "hr_low"
    const val AFIB = "afib"
}

/** Abnormal health alert bridged to Mi Health `AbnormalRecordItem` / `AbnormalFibItem`. */
data class AbnormalAlertRecord(
    val type: String,
    val startSec: Long,
    val endSec: Long,
    val value: Int? = null,
    val threshold: Int = 0,
)

/** Complete typed payload exchanged via `mihealth_queue.json`. */
data class HealthQueueData(
    val generatedAtSec: Long,
    val source: String = HealthBridgeContract.SOURCE_ID,
    val sid: String = HealthBridgeContract.DEVICE_SID,
    val tzOffsetSec: Int,
    val stageScheme: Int = HealthBridgeContract.STAGE_SCHEME,
    val sleep: List<SleepRecord> = emptyList(),
    val hr: List<SamplePoint> = emptyList(),
    val spo2: List<SamplePoint> = emptyList(),
    val steps: List<StepRecord> = emptyList(),
    val calories: List<CalorieRecord> = emptyList(),
    val activeStages: List<ActiveStageRecord> = emptyList(),
    val mhIntensity: List<MhIntensityRecord> = emptyList(),
    val validStand: List<ValidStandRecord> = emptyList(),
    val floors: List<FloorRecord> = emptyList(),
    val stress: List<StressRecord> = emptyList(),
    val workouts: List<WorkoutRecord> = emptyList(),
    val weight: List<WeightRecord> = emptyList(),
    val bloodPressure: List<BloodPressureRecord> = emptyList(),
    val skinTemp: List<SkinTempRecord> = emptyList(),
    val tempTrend: List<TempTrendRecord> = emptyList(),
    val restHr: List<RestHrRecord> = emptyList(),
    val trainingLoad: List<TrainingLoadRecord> = emptyList(),
    val vo2Max: List<Vo2MaxRecord> = emptyList(),
    val energyScore: List<EnergyScoreRecord> = emptyList(),
    val daytimeSleep: List<DaytimeSleepRecord> = emptyList(),
    val abnormalAlerts: List<AbnormalAlertRecord> = emptyList(),
) {
    fun stats(bytes: Long = 0L): QueueStats = QueueStats(
        sleep = sleep.size,
        hr = hr.size,
        spo2 = spo2.size,
        steps = steps.size,
        calories = calories.size,
        activeStages = activeStages.size,
        mhIntensity = mhIntensity.size,
        validStand = validStand.size,
        floors = floors.size,
        stress = stress.size,
        workouts = workouts.size,
        weight = weight.size,
        bloodPressure = bloodPressure.size,
        skinTemp = skinTemp.size,
        tempTrend = tempTrend.size,
        restHr = restHr.size,
        trainingLoad = trainingLoad.size,
        vo2Max = vo2Max.size,
        energyScore = energyScore.size,
        daytimeSleep = daytimeSleep.size,
        abnormalAlerts = abnormalAlerts.size,
        bytes = bytes,
    )
}

/** Per-category record counts written into `queue_stats.json`. */
data class QueueStats(
    val sleep: Int = 0,
    val hr: Int = 0,
    val spo2: Int = 0,
    val steps: Int = 0,
    val calories: Int = 0,
    val activeStages: Int = 0,
    val mhIntensity: Int = 0,
    val validStand: Int = 0,
    val floors: Int = 0,
    val stress: Int = 0,
    val workouts: Int = 0,
    val weight: Int = 0,
    val bloodPressure: Int = 0,
    val skinTemp: Int = 0,
    val tempTrend: Int = 0,
    val restHr: Int = 0,
    val trainingLoad: Int = 0,
    val vo2Max: Int = 0,
    val energyScore: Int = 0,
    val daytimeSleep: Int = 0,
    val abnormalAlerts: Int = 0,
    val bytes: Long = 0L,
) {
    val totalRecords: Int
        get() = sleep + hr + spo2 + steps + calories +
            activeStages + mhIntensity + validStand + floors + stress +
            workouts + weight + bloodPressure + skinTemp + tempTrend +
            restHr + trainingLoad + vo2Max + energyScore + daytimeSleep + abnormalAlerts

    fun toCountMap(): Map<String, Int> = linkedMapOf(
        HealthCategory.SLEEP.key to sleep,
        HealthCategory.HR.key to hr,
        HealthCategory.SPO2.key to spo2,
        HealthCategory.STEPS.key to steps,
        HealthCategory.CALORIES.key to calories,
        HealthCategory.ACTIVE_STAGES.key to activeStages,
        HealthCategory.MH_INTENSITY.key to mhIntensity,
        HealthCategory.VALID_STAND.key to validStand,
        HealthCategory.FLOORS.key to floors,
        HealthCategory.STRESS.key to stress,
        HealthCategory.WORKOUT.key to workouts,
        HealthCategory.WEIGHT.key to weight,
        HealthCategory.BLOOD_PRESSURE.key to bloodPressure,
        HealthCategory.SKIN_TEMP.key to skinTemp,
        HealthCategory.TEMP_TREND.key to tempTrend,
        HealthCategory.REST_HR.key to restHr,
        HealthCategory.TRAINING_LOAD.key to trainingLoad,
        HealthCategory.VO2_MAX.key to vo2Max,
        HealthCategory.ENERGY_SCORE.key to energyScore,
        HealthCategory.DAYTIME_SLEEP.key to daytimeSleep,
        HealthCategory.ABNORMAL_ALERT.key to abnormalAlerts,
    )
}

/** Logical health sync categories matching the keys in `state.json` and `queue_stats.json`. */
enum class HealthCategory(val key: String) {
    SLEEP("sleep"),
    HR("hr"),
    SPO2("spo2"),
    STEPS("steps"),
    ACTIVE_STAGES("activeStages"),
    MH_INTENSITY("mhIntensity"),
    VALID_STAND("validStand"),
    FLOORS("floors"),
    CALORIES("calories"),
    STRESS("stress"),
    WORKOUT("workouts"),
    WEIGHT("weight"),
    BLOOD_PRESSURE("bloodPressure"),
    SKIN_TEMP("skinTemp"),
    TEMP_TREND("tempTrend"),
    REST_HR("restHr"),
    TRAINING_LOAD("trainingLoad"),
    VO2_MAX("vo2Max"),
    ENERGY_SCORE("energyScore"),
    DAYTIME_SLEEP("daytimeSleep"),
    ABNORMAL_ALERT("abnormalAlerts"),
    ;

    companion object {
        fun fromKey(key: String?): HealthCategory? =
            key?.let { k -> entries.firstOrNull { it.key == k } }
    }
}

/** Persisted per-category high-watermarks stored in Mi Health's `state.json`. */
data class ImportWatermarks(
    val stageScheme: Int = 1,
    val timestamps: Map<HealthCategory, Long> = emptyMap(),
) {
    operator fun get(category: HealthCategory): Long = timestamps[category] ?: 0L

    fun withResetActiveStages(newScheme: Int): ImportWatermarks = copy(
        stageScheme = newScheme,
        timestamps = timestamps + (HealthCategory.ACTIVE_STAGES to 0L),
    )
}
