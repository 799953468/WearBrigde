package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SleepAggregatorTest {

    @Test
    fun mapsAllSamsungStagesAndUnknownToTrace() {
        assertEquals(SleepAggregator.MI_AWAKE, SleepAggregator.mapStage(SleepAggregator.SAMSUNG_AWAKE))
        assertEquals(SleepAggregator.MI_LIGHT, SleepAggregator.mapStage(SleepAggregator.SAMSUNG_LIGHT))
        assertEquals(SleepAggregator.MI_DEEP, SleepAggregator.mapStage(SleepAggregator.SAMSUNG_DEEP))
        assertEquals(SleepAggregator.MI_REM, SleepAggregator.mapStage(SleepAggregator.SAMSUNG_REM))
        assertEquals(SleepAggregator.MI_TRACE, SleepAggregator.mapStage(99999))
    }

    @Test
    fun fillsGapsAboveSixtySecondsAndAggregatesDurationsAndVitals() {
        val t0 = 1_700_000_000_000L // exact epoch seconds * 1000
        val min = 60_000L
        val session = SleepSessionInput(
            id = "sleep-1",
            startMs = t0,
            endMs = t0 + 90 * min,
            tzOffsetSec = 28_800L,
            efficiency = 91,
            stages = listOf(
                // Unsorted input to verify sorting
                RawSleepStage(t0 + 45 * min, t0 + 60 * min, SleepAggregator.SAMSUNG_REM),
                RawSleepStage(t0, t0 + 20 * min, SleepAggregator.SAMSUNG_LIGHT),
                // 5-minute gap between 20m and 25m -> should insert MI_TRACE
                RawSleepStage(t0 + 25 * min, t0 + 45 * min, SleepAggregator.SAMSUNG_DEEP),
                // 60s exact gap -> should NOT insert MI_TRACE (strictly > 60_000ms)
                RawSleepStage(t0 + 61 * min, t0 + 70 * min, SleepAggregator.SAMSUNG_AWAKE),
                RawSleepStage(t0 + 70 * min, t0 + 90 * min, SleepAggregator.SAMSUNG_LIGHT),
            ),
        )

        val t0Sec = t0 / 1000L
        val hr = listOf(
            SamplePoint(t0Sec - 60, 120.0), // outside window
            SamplePoint(t0Sec + 600, 60.0),
            SamplePoint(t0Sec + 1200, 70.0),
            SamplePoint(t0Sec + 1800, 80.0),
        )
        val spo2 = listOf(
            SamplePoint(t0Sec + 600, 95.0),
            SamplePoint(t0Sec + 1800, 99.0),
        )
        val breath = SleepAggregator.expandBreathIntervals(
            listOf(
                BreathInterval(t0 + 10 * min, t0 + 12 * min, 15.0),
                BreathInterval(t0 + 20 * min, t0 + 20 * min, 3.0), // out of 4..60 range -> ignored
            ),
        )
        val hrv = listOf(
            SamplePoint(t0Sec + 600, 40.0),
            SamplePoint(t0Sec + 2400, 60.0),
        )

        val record = SleepAggregator.aggregateOne(session, hr, spo2, breath, hrv)
        assertNotNull(record)
        record!!

        assertEquals(6, record.stages.size) // 5 valid stages + 1 TRACE gap fill
        assertEquals(SleepAggregator.MI_TRACE, record.stages[1].miStage)
        assertEquals(t0Sec + 20 * 60, record.stages[1].startSec)
        assertEquals(t0Sec + 25 * 60, record.stages[1].endSec)

        assertEquals(20, record.deepMin)
        assertEquals(40, record.lightMin)
        assertEquals(15, record.remMin)
        assertEquals(9, record.wakeMin)
        assertEquals(84, record.sleepMin)
        assertEquals(1, record.wakeCount)
        assertEquals(91, record.efficiency)

        assertEquals(MetricStats(avg = 70, max = 80, min = 60), record.hr)
        assertEquals(MetricStats(avg = 97, max = 99, min = 95), record.spo2)
        assertEquals(15, record.breathAvg)
        assertEquals(HrvStats(avg = 50, max = 60, min = 40, std = 10, timeSec = t0Sec + 2400), record.hrv)
    }

    @Test
    fun rejectsSessionsWithoutValidStagesOrPositiveDuration() {
        val empty = SleepSessionInput("s1", 1000L, 600_000L, 0L, null, emptyList())
        assertNull(SleepAggregator.aggregateOne(empty, emptyList(), emptyList(), emptyList(), emptyList()))

        val tooShort = SleepSessionInput(
            id = "s2",
            startMs = 10_000L,
            endMs = 40_000L,
            tzOffsetSec = 0L,
            efficiency = null,
            stages = listOf(RawSleepStage(10_000L, 40_000L, SleepAggregator.SAMSUNG_LIGHT)),
        )
        assertNull(SleepAggregator.aggregateOne(tooShort, emptyList(), emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun buildsDaytimeNapsAttachingStagesAndDeduplicatingOverlaps() {
        val tz = 28_800L
        val min = 60_000L
        // Local 13:00 on a day
        val dayStartSec = ActivityAggregator.dayStartSec(20_000L, tz)
        val nap1StartMs = (dayStartSec + 13 * 3600L) * 1000L
        val nap1EndMs = nap1StartMs + 60 * min
        val nap2StartMs = (dayStartSec + 16 * 3600L) * 1000L
        val nap2EndMs = nap2StartMs + 45 * min

        val naps = listOf(NapInput(nap1StartMs, nap1EndMs, tz))
        val sessions = listOf(
            // Overlapping sleep session for nap1 with explicit stages -> attaches stages, no duplicate
            SleepSessionInput(
                id = "s-nap1",
                startMs = nap1StartMs,
                endMs = nap1EndMs,
                tzOffsetSec = tz,
                efficiency = 90,
                stages = listOf(
                    RawSleepStage(nap1StartMs, nap1StartMs + 30 * min, SleepAggregator.SAMSUNG_LIGHT),
                    RawSleepStage(nap1StartMs + 30 * min, nap1EndMs, SleepAggregator.SAMSUNG_DEEP),
                ),
            ),
            // Non-overlapping afternoon short sleep -> included as daytime nap
            SleepSessionInput(
                id = "s-nap2",
                startMs = nap2StartMs,
                endMs = nap2EndMs,
                tzOffsetSec = tz,
                efficiency = 85,
                stages = emptyList(),
            ),
        )

        val result = SleepAggregator.buildDaytimeNaps(naps, sessions, tz)
        assertEquals(2, result.size)
        assertEquals(60, result[0].durationMin)
        assertEquals(2, result[0].stages.size)
        assertEquals(SleepAggregator.MI_DEEP, result[0].stages[1].miStage)
        assertEquals(45, result[1].durationMin)
        assertEquals(1, result[1].stages.size)
        assertEquals(SleepAggregator.MI_LIGHT, result[1].stages[0].miStage)
    }
}
