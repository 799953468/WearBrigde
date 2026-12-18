package com.alfred.wearbridge.core.health

/**
 * Result of applying incremental watermarks to a [HealthQueueData] snapshot.
 * Includes [stageTouchSteps], which rewrites one step record per day with new active stages so
 * Mi Health's summary trigger rebuilds that day's `activeStageList`.
 */
data class FilteredHealthBatch(
    val sleep: List<SleepRecord>,
    val hr: List<SamplePoint>,
    val spo2: List<SamplePoint>,
    val steps: List<StepRecord>,
    val activeStages: List<ActiveStageRecord>,
    val stageTouchSteps: List<StepRecord>,
    val mhIntensity: List<MhIntensityRecord>,
    val validStand: List<ValidStandRecord>,
    val floors: List<FloorRecord>,
    val calories: List<CalorieRecord>,
    val stress: List<StressRecord>,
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
)

/**
 * Pure JVM-testable incremental filtering and safe watermark advancement for Mi Health imports.
 */
object IncrementalFilter {
    const val DAY_SEC = 86_400L
    const val SLEEP_MARGIN_SEC = 2 * DAY_SEC

    fun filter(
        queue: HealthQueueData,
        watermarks: ImportWatermarks,
        tzOffsetSec: Int,
    ): FilteredHealthBatch {
        val sleep = filterByTime(
            items = queue.sleep,
            sinceSec = watermarks[HealthCategory.SLEEP],
            marginSec = SLEEP_MARGIN_SEC,
            timeOf = { it.wakeSec },
        )
        val hr = filterByTime(queue.hr, watermarks[HealthCategory.HR], 0L) { it.timeSec }
        val spo2 = filterByTime(queue.spo2, watermarks[HealthCategory.SPO2], 0L) { it.timeSec }
        val steps = filterByTime(queue.steps, watermarks[HealthCategory.STEPS], 0L) { it.timeSec }
        val activeStages = filterByTime(
            items = queue.activeStages,
            sinceSec = watermarks[HealthCategory.ACTIVE_STAGES],
            marginSec = DAY_SEC,
            timeOf = { it.endSec },
        )
        val mhIntensity = filterByTime(
            items = queue.mhIntensity,
            sinceSec = watermarks[HealthCategory.MH_INTENSITY],
            marginSec = DAY_SEC,
            timeOf = { it.timeSec },
        )
        val validStand = filterByTime(
            items = queue.validStand,
            sinceSec = watermarks[HealthCategory.VALID_STAND],
            marginSec = DAY_SEC,
            timeOf = { it.startSec },
        )
        val floors = filterByTime(
            items = queue.floors,
            sinceSec = watermarks[HealthCategory.FLOORS],
            marginSec = DAY_SEC,
            timeOf = { it.startSec },
        )
        val calories = filterByTime(
            items = queue.calories,
            sinceSec = watermarks[HealthCategory.CALORIES],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val stress = filterByTime(
            items = queue.stress,
            sinceSec = watermarks[HealthCategory.STRESS],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val workouts = filterByTime(
            items = queue.workouts,
            sinceSec = watermarks[HealthCategory.WORKOUT],
            marginSec = DAY_SEC,
            timeOf = { it.endSec },
        )
        val weight = filterByTime(
            items = queue.weight,
            sinceSec = watermarks[HealthCategory.WEIGHT],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val bloodPressure = filterByTime(
            items = queue.bloodPressure,
            sinceSec = watermarks[HealthCategory.BLOOD_PRESSURE],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val skinTemp = filterByTime(
            items = queue.skinTemp,
            sinceSec = watermarks[HealthCategory.SKIN_TEMP],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val tempTrend = filterByTime(
            items = queue.tempTrend,
            sinceSec = watermarks[HealthCategory.TEMP_TREND],
            marginSec = DAY_SEC,
            timeOf = { it.timeSec },
        )
        val restHr = filterByTime(
            items = queue.restHr,
            sinceSec = watermarks[HealthCategory.REST_HR],
            marginSec = DAY_SEC,
            timeOf = { it.timeSec },
        )
        val trainingLoad = filterByTime(
            items = queue.trainingLoad,
            sinceSec = watermarks[HealthCategory.TRAINING_LOAD],
            marginSec = DAY_SEC,
            timeOf = { it.timeSec },
        )
        val vo2Max = filterByTime(
            items = queue.vo2Max,
            sinceSec = watermarks[HealthCategory.VO2_MAX],
            marginSec = 0L,
            timeOf = { it.timeSec },
        )
        val energyScore = filterByTime(
            items = queue.energyScore,
            sinceSec = watermarks[HealthCategory.ENERGY_SCORE],
            marginSec = DAY_SEC,
            timeOf = { it.timeSec },
        )
        val daytimeSleep = filterByTime(
            items = queue.daytimeSleep,
            sinceSec = watermarks[HealthCategory.DAYTIME_SLEEP],
            marginSec = DAY_SEC,
            timeOf = { it.wakeSec },
        )
        val abnormalAlerts = filterByTime(
            items = queue.abnormalAlerts,
            sinceSec = watermarks[HealthCategory.ABNORMAL_ALERT],
            marginSec = 0L,
            timeOf = { it.endSec },
        )
        val stageTouchSteps = selectStageTouchSteps(queue.steps, activeStages, tzOffsetSec)

        return FilteredHealthBatch(
            sleep = sleep,
            hr = hr,
            spo2 = spo2,
            steps = steps,
            activeStages = activeStages,
            stageTouchSteps = stageTouchSteps,
            mhIntensity = mhIntensity,
            validStand = validStand,
            floors = floors,
            calories = calories,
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

    /**
     * Picks the highest-count step record for each local day present in [filteredStages] so
     * rewriting it triggers Mi Health's summary aggregation for `activeStageList`.
     */
    fun selectStageTouchSteps(
        allSteps: List<StepRecord>,
        filteredStages: List<ActiveStageRecord>,
        tzOffsetSec: Int,
    ): List<StepRecord> {
        if (filteredStages.isEmpty() || allSteps.isEmpty()) return emptyList()
        val days = HashSet<Long>(filteredStages.size)
        for (stage in filteredStages) {
            days.add(Math.floorDiv(stage.startSec + tzOffsetSec, DAY_SEC))
        }
        val bestByDay = LinkedHashMap<Long, StepRecord>()
        for (step in allSteps) {
            val day = Math.floorDiv(step.timeSec + tzOffsetSec, DAY_SEC)
            if (day !in days) continue
            val current = bestByDay[day]
            if (current == null || step.count > current.count) {
                bestByDay[day] = step
            }
        }
        return bestByDay.values.toList()
    }

    /**
     * Advances watermarks ONLY for categories in [succeeded].
     * Failed categories retain their previous watermark so the next import retries them.
     */
    fun advanceWatermarks(
        current: ImportWatermarks,
        queue: HealthQueueData,
        succeeded: Set<HealthCategory>,
        stageScheme: Int = current.stageScheme,
    ): ImportWatermarks {
        val updated = LinkedHashMap<HealthCategory, Long>(current.timestamps)
        for (category in HealthCategory.entries) {
            if (category !in succeeded) continue
            val prev = current[category]
            val maxInQueue = maxTimestamp(queue, category)
            updated[category] = maxOf(prev, maxInQueue)
        }
        return ImportWatermarks(stageScheme = stageScheme, timestamps = updated)
    }

    private fun <T> filterByTime(
        items: List<T>,
        sinceSec: Long,
        marginSec: Long,
        timeOf: (T) -> Long,
    ): List<T> {
        if (sinceSec <= 0L) return items
        val threshold = sinceSec - marginSec
        return items.filter { timeOf(it) > threshold }
    }

    private fun maxTimestamp(queue: HealthQueueData, category: HealthCategory): Long = when (category) {
        HealthCategory.SLEEP -> queue.sleep.maxOfOrNull { it.wakeSec } ?: 0L
        HealthCategory.HR -> queue.hr.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.SPO2 -> queue.spo2.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.STEPS -> queue.steps.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.ACTIVE_STAGES -> queue.activeStages.maxOfOrNull { it.endSec } ?: 0L
        HealthCategory.MH_INTENSITY -> queue.mhIntensity.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.VALID_STAND -> queue.validStand.maxOfOrNull { it.startSec } ?: 0L
        HealthCategory.FLOORS -> queue.floors.maxOfOrNull { it.startSec } ?: 0L
        HealthCategory.CALORIES -> queue.calories.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.STRESS -> queue.stress.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.WORKOUT -> queue.workouts.maxOfOrNull { it.endSec } ?: 0L
        HealthCategory.WEIGHT -> queue.weight.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.BLOOD_PRESSURE -> queue.bloodPressure.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.SKIN_TEMP -> queue.skinTemp.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.TEMP_TREND -> queue.tempTrend.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.REST_HR -> queue.restHr.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.TRAINING_LOAD -> queue.trainingLoad.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.VO2_MAX -> queue.vo2Max.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.ENERGY_SCORE -> queue.energyScore.maxOfOrNull { it.timeSec } ?: 0L
        HealthCategory.DAYTIME_SLEEP -> queue.daytimeSleep.maxOfOrNull { it.wakeSec } ?: 0L
        HealthCategory.ABNORMAL_ALERT -> queue.abnormalAlerts.maxOfOrNull { it.endSec } ?: 0L
    }
}
