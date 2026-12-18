package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityAggregatorTest {

    @Test
    fun mergesSameSecondStepsAndCaloriesWithExpectedRounding() {
        val bins = listOf(
            StepBin(1_700_000_000_000L, 1_700_000_060_000L, 50, 35.4, 2.345),
            StepBin(1_700_000_000_000L, 1_700_000_060_000L, 30, 20.2, 1.111),
            StepBin(1_700_000_060_000L, 1_700_000_120_000L, 0, 0.0, 1.0), // zero count ignored
            StepBin(1_700_000_120_000L, 1_700_000_180_000L, 25, 18.0, 0.0), // zero calorie skipped in calories list
        )

        val (steps, calories) = ActivityAggregator.mergeStepsAndCalories(bins)
        assertEquals(2, steps.size)
        assertEquals(StepRecord(1_700_000_000L, 80, 56, 3.5), steps[0])
        assertEquals(StepRecord(1_700_000_120L, 25, 18, 0.0), steps[1])

        assertEquals(1, calories.size)
        assertEquals(CalorieRecord(1_700_000_000L, 3.46), calories[0])
    }

    @Test
    fun buildsActiveStagesMergingShortGapsAndClassifyingSpeed() {
        val tz = 28_800L // UTC+8
        val min = 60_000L
        val base = 1_700_000_000_000L
        val day = ActivityAggregator.dayIndex(base, tz)
        val days = mapOf(day to DaySummary(day, activeMs = 600_000L, floors = 4, startSec = ActivityAggregator.dayStartSec(day, tz)))

        val bins = listOf(
            // Below 100 spm -> ignored
            StepBin(base, base + min, 60, 45.0, 2.0),
            // Fast walk: 110 steps, 108m in 60s -> 1.8 m/s (FAST_WALK)
            StepBin(base + 10 * min, base + 11 * min, 110, 108.0, 5.0),
            // Gap of 2 minutes (start = base + 13m <= base + 11m + 2m) -> merged!
            StepBin(base + 13 * min, base + 14 * min, 120, 114.0, 6.0),
            // Gap of 5 minutes -> separate RUN stage: 160 steps, 180m in 60s -> 3.0 m/s (RUN)
            StepBin(base + 19 * min, base + 20 * min, 160, 180.0, 12.0),
        )

        val stages = ActivityAggregator.buildActiveStages(bins, days, tz)
        assertEquals(2, stages.size)

        // Merged stage: start = base+10m, dur = 2m -> end = base+12m, total dist = 222m / 120s = 1.85 m/s -> FAST_WALK (6)
        assertEquals(ActivityAggregator.STAGE_TYPE_FAST_WALK, stages[0].type)
        assertEquals(230, stages[0].steps)
        assertEquals(222, stages[0].distanceMeters)
        assertEquals(11, stages[0].caloriesKcal)

        // Second stage: 180m / 60s = 3.0 m/s -> RUN (2)
        assertEquals(ActivityAggregator.STAGE_TYPE_RUN, stages[1].type)
        assertEquals(160, stages[1].steps)

        // Floors
        val floors = ActivityAggregator.buildFloors(days.values)
        assertEquals(listOf(FloorRecord(ActivityAggregator.dayStartSec(day, tz), 4)), floors)
    }

    @Test
    fun buildsMhIntensityPerMinuteAndValidStandPerHour() {
        val tz = 28_800L
        val min = 60_000L
        val hourStartMs = (1_700_006_400L - tz) * 1000L // aligned to local hour start
        val bins = listOf(
            // 3-minute bin with 330 steps (110 spm) -> 3 MH intensity records
            StepBin(hourStartMs + 5 * min, hourStartMs + 8 * min, 330, 250.0, 15.0),
            // Next hour: only 15 steps -> below 20 threshold -> no valid stand
            StepBin(hourStartMs + 65 * min, hourStartMs + 66 * min, 15, 10.0, 1.0),
            // Third hour: 12 + 10 = 22 steps -> qualifies for valid stand
            StepBin(hourStartMs + 125 * min, hourStartMs + 126 * min, 12, 8.0, 0.5),
            StepBin(hourStartMs + 135 * min, hourStartMs + 136 * min, 10, 7.0, 0.5),
        )

        val mh = ActivityAggregator.buildMhIntensity(bins)
        assertEquals(3, mh.size)
        val firstStartSec = (hourStartMs + 5 * min) / 1000L
        assertEquals(firstStartSec, mh[0].timeSec)
        assertEquals(firstStartSec + 60L, mh[1].timeSec)
        assertEquals(firstStartSec + 120L, mh[2].timeSec)

        val stands = ActivityAggregator.buildValidStand(bins, tz)
        assertEquals(2, stands.size)
        assertEquals(hourStartMs / 1000L, stands[0].startSec)
        assertEquals(hourStartMs / 1000L + 3600L, stands[0].endSec)
        assertEquals(hourStartMs / 1000L + 7200L, stands[1].startSec)
        assertTrue(stands[1].endSec == stands[1].startSec + 3600L)
    }

    @Test
    fun buildsTimestampedFloorsWithDaySummaryFallback() {
        val tz = 28_800L
        val day1 = 20_000L
        val day2 = 20_001L
        val d1Start = ActivityAggregator.dayStartSec(day1, tz)
        val d2Start = ActivityAggregator.dayStartSec(day2, tz)

        val days = listOf(
            DaySummary(day1, activeMs = 1000L, floors = 5, startSec = d1Start),
            DaySummary(day2, activeMs = 1000L, floors = 6, startSec = d2Start),
        )
        // Day 2 has timestamped floors; day 1 falls back to midnight summary
        val timed = listOf(
            FloorRecord(d2Start + 36_000L, 3),
            FloorRecord(d2Start + 50_000L, 3),
        )

        val merged = ActivityAggregator.buildFloorsWithFallback(timed, days, tz)
        assertEquals(
            listOf(
                FloorRecord(d1Start, 5),
                FloorRecord(d2Start + 36_000L, 3),
                FloorRecord(d2Start + 50_000L, 3),
            ),
            merged,
        )
    }

    @Test
    fun supplementsNonStepActiveCaloriesWithoutDoubleCounting() {
        val tz = 28_800L
        val day = 20_000L
        val dStart = ActivityAggregator.dayStartSec(day, tz)
        val stepCals = listOf(
            CalorieRecord(dStart + 36_000L, 40.0),
            CalorieRecord(dStart + 40_000L, 10.0),
        )
        val burned = listOf(
            DailyCalorieSummary(dayIndex = day, dayStartSec = dStart, activeCaloriesKcal = 256.5),
        )

        val supplemented = ActivityAggregator.supplementActiveCalories(stepCals, burned, tz)
        assertEquals(3, supplemented.size)
        val total = supplemented.sumOf { it.caloriesKcal }
        assertEquals(256.5, total, 0.01)
    }
}
