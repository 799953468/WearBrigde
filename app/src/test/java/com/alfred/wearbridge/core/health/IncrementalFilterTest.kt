package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Test

class IncrementalFilterTest {

    private fun sampleQueue(): HealthQueueData {
        val d = IncrementalFilter.DAY_SEC
        val base = 1_700_000_000L
        return HealthQueueData(
            generatedAtSec = base + 5 * d,
            tzOffsetSec = 28_800,
            sleep = listOf(
                SleepRecord("old", base, base + 100, 28_800, 10, 20, 5, 0, 35, 0, 90, emptyList()),
                SleepRecord("recent", base + 2 * d, base + 2 * d + 100, 28_800, 10, 20, 5, 0, 35, 0, 90, emptyList()),
                SleepRecord("new", base + 4 * d, base + 4 * d + 100, 28_800, 10, 20, 5, 0, 35, 0, 90, emptyList()),
            ),
            hr = listOf(SamplePoint(base + 10, 70.0), SamplePoint(base + 200, 75.0)),
            steps = listOf(
                StepRecord(base + 4 * d + 100, 50, 30, 2.0),
                StepRecord(base + 4 * d + 200, 180, 120, 8.0),
            ),
            activeStages = listOf(
                ActiveStageRecord(base + 100, base + 500, 3, 200, 150, 10),
                ActiveStageRecord(base + 4 * d + 100, base + 4 * d + 500, 3, 250, 180, 12),
            ),
            stress = listOf(StressRecord(base + 50, 42), StressRecord(base + 300, 38)),
        )
    }

    @Test
    fun firstImportReturnsEverything() {
        val queue = sampleQueue()
        val batch = IncrementalFilter.filter(queue, ImportWatermarks(), tzOffsetSec = 28_800)

        assertEquals(3, batch.sleep.size)
        assertEquals(2, batch.hr.size)
        assertEquals(2, batch.activeStages.size)
        assertEquals(2, batch.stress.size)
    }

    @Test
    fun appliesCategorySpecificMarginsAndSelectsStageTouchSteps() {
        val d = IncrementalFilter.DAY_SEC
        val base = 1_700_000_000L
        val queue = sampleQueue()
        val watermarks = ImportWatermarks(
            stageScheme = 2,
            timestamps = mapOf(
                HealthCategory.SLEEP to base + 3 * d, // margin 2d -> threshold = base + 1d
                HealthCategory.HR to base + 100,      // margin 0 -> keeps base + 200
                HealthCategory.ACTIVE_STAGES to base + 3 * d, // margin 1d -> threshold = base + 2d
                HealthCategory.STRESS to base + 300,  // keeps nothing
            ),
        )

        val batch = IncrementalFilter.filter(queue, watermarks, tzOffsetSec = 28_800)
        assertEquals(listOf("recent", "new"), batch.sleep.map { it.id })
        assertEquals(listOf(base + 200), batch.hr.map { it.timeSec })
        assertEquals(1, batch.activeStages.size)
        assertEquals(0, batch.stress.size)

        // Stage touch step must pick the highest step-count record (180) on the active-stage day
        assertEquals(1, batch.stageTouchSteps.size)
        assertEquals(180, batch.stageTouchSteps.first().count)
    }

    @Test
    fun failedCategoriesDoNotAdvanceWatermarks() {
        val base = 1_700_000_000L
        val queue = sampleQueue()
        val initial = ImportWatermarks(
            stageScheme = 2,
            timestamps = mapOf(
                HealthCategory.SLEEP to base + 100,
                HealthCategory.HR to base + 10,
                HealthCategory.STRESS to base + 50,
            ),
        )

        // Simulate HR succeeding while SLEEP and STRESS failed
        val updated = IncrementalFilter.advanceWatermarks(
            current = initial,
            queue = queue,
            succeeded = setOf(HealthCategory.HR),
        )

        assertEquals(base + 200, updated[HealthCategory.HR])
        // Failed categories MUST retain their previous watermark so retry re-imports them
        assertEquals(base + 100, updated[HealthCategory.SLEEP])
        assertEquals(base + 50, updated[HealthCategory.STRESS])
        assertEquals(0L, updated[HealthCategory.STEPS])
    }

    @Test
    fun filtersAndAdvancesWatermarksForExpandedHealthCategories() {
        val d = IncrementalFilter.DAY_SEC
        val base = 1_790_000_000L
        val queue = HealthQueueData(
            generatedAtSec = base + 5 * d,
            tzOffsetSec = 28_800,
            workouts = listOf(
                WorkoutRecord("w-old", base, base + 1000, 1000, 28_800, 1002, 1, 22),
                WorkoutRecord("w-new", base + 3 * d, base + 3 * d + 1000, 1000, 28_800, 1002, 1, 22),
            ),
            weight = listOf(
                WeightRecord(base + 100, 75.0f),
                WeightRecord(base + 2 * d, 74.5f),
            ),
            bloodPressure = listOf(
                BloodPressureRecord(base + 100, 120, 80, 70),
                BloodPressureRecord(base + 2 * d, 118, 76, 68),
            ),
            skinTemp = listOf(SkinTempRecord(base + 100, 33.8f), SkinTempRecord(base + 2 * d, 33.9f)),
            tempTrend = listOf(TempTrendRecord(base, 33.8f, 33.6f, 0.2f, 0), TempTrendRecord(base + 3 * d, 33.9f, 33.6f, 0.3f, 0)),
            restHr = listOf(RestHrRecord(base, 58), RestHrRecord(base + 3 * d, 56)),
            trainingLoad = listOf(TrainingLoadRecord(base, 40), TrainingLoadRecord(base + 3 * d, 48)),
            vo2Max = listOf(Vo2MaxRecord(base + 100, 50), Vo2MaxRecord(base + 2 * d, 51)),
            energyScore = listOf(EnergyScoreRecord(base, 80), EnergyScoreRecord(base + 3 * d, 85)),
            daytimeSleep = listOf(
                DaytimeSleepRecord(base, base + 1800, 30, 28_800),
                DaytimeSleepRecord(base + 3 * d, base + 3 * d + 2400, 40, 28_800),
            ),
            abnormalAlerts = listOf(
                AbnormalAlertRecord(AbnormalAlertType.STRESS, base + 100, base + 160),
                AbnormalAlertRecord(AbnormalAlertType.AFIB, base + 2 * d, base + 2 * d + 120),
            ),
        )

        val watermarks = ImportWatermarks(
            stageScheme = 2,
            timestamps = mapOf(
                HealthCategory.WORKOUT to base + 2 * d,
                HealthCategory.WEIGHT to base + 100,
                HealthCategory.BLOOD_PRESSURE to base + 100,
                HealthCategory.SKIN_TEMP to base + 100,
                HealthCategory.TEMP_TREND to base + 2 * d,
                HealthCategory.REST_HR to base + 2 * d,
                HealthCategory.TRAINING_LOAD to base + 2 * d,
                HealthCategory.VO2_MAX to base + 100,
                HealthCategory.ENERGY_SCORE to base + 2 * d,
                HealthCategory.DAYTIME_SLEEP to base + 2 * d,
                HealthCategory.ABNORMAL_ALERT to base + 160,
            ),
        )

        val batch = IncrementalFilter.filter(queue, watermarks, tzOffsetSec = 28_800)
        assertEquals(listOf("w-new"), batch.workouts.map { it.id })
        assertEquals(listOf(74.5f), batch.weight.map { it.weightKg })
        assertEquals(listOf(118), batch.bloodPressure.map { it.systolic })
        assertEquals(1, batch.skinTemp.size)
        assertEquals(1, batch.tempTrend.size)
        assertEquals(listOf(56), batch.restHr.map { it.bpm })
        assertEquals(listOf(48), batch.trainingLoad.map { it.wtlSum })
        assertEquals(listOf(51), batch.vo2Max.map { it.vo2Max })
        assertEquals(listOf(85), batch.energyScore.map { it.score })
        assertEquals(1, batch.daytimeSleep.size)
        assertEquals(listOf(AbnormalAlertType.AFIB), batch.abnormalAlerts.map { it.type })

        val updated = IncrementalFilter.advanceWatermarks(
            current = watermarks,
            queue = queue,
            succeeded = setOf(HealthCategory.WORKOUT, HealthCategory.WEIGHT, HealthCategory.ABNORMAL_ALERT),
        )
        assertEquals(base + 3 * d + 1000, updated[HealthCategory.WORKOUT])
        assertEquals(base + 2 * d, updated[HealthCategory.WEIGHT])
        assertEquals(base + 2 * d + 120, updated[HealthCategory.ABNORMAL_ALERT])
        // Categories not in succeeded retain previous watermarks
        assertEquals(base + 100, updated[HealthCategory.BLOOD_PRESSURE])
    }
}
