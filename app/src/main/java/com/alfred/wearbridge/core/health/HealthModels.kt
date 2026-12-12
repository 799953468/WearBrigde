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
    val bytes: Long = 0L,
) {
    val totalRecords: Int
        get() = sleep + hr + spo2 + steps + calories +
            activeStages + mhIntensity + validStand + floors + stress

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
