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
}
