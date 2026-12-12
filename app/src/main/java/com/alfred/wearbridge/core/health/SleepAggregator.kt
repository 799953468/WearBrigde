package com.alfred.wearbridge.core.health

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure JVM-testable sleep session transformer converting Samsung Health sleep + stage + vitals
 * records into Mi Health [SleepRecord]s.
 */
object SleepAggregator {
    private const val SEC_MS = 1000L
    private const val MIN_MS = 60_000L
    const val GAP_FILL_MS = 60_000L

    // Samsung sleep stage constants
    const val SAMSUNG_AWAKE = 40001
    const val SAMSUNG_LIGHT = 40002
    const val SAMSUNG_DEEP = 40003
    const val SAMSUNG_REM = 40004

    // Xiaomi sleep stage constants
    const val MI_DEEP = 2
    const val MI_LIGHT = 3
    const val MI_REM = 4
    const val MI_AWAKE = 5
    const val MI_TRACE = 6

    private val BREATH_RANGE = 4.0..60.0

    fun mapStage(samsungStage: Int): Int = when (samsungStage) {
        SAMSUNG_AWAKE -> MI_AWAKE
        SAMSUNG_DEEP -> MI_DEEP
        SAMSUNG_LIGHT -> MI_LIGHT
        SAMSUNG_REM -> MI_REM
        else -> MI_TRACE
    }

    /** Expands respiratory-rate intervals to per-minute points so sleep-window averages work. */
    fun expandBreathIntervals(intervals: List<BreathInterval>): List<SamplePoint> {
        val out = ArrayList<SamplePoint>()
        for (interval in intervals) {
            if (interval.average !in BREATH_RANGE) continue
            val startSec = interval.startMs / SEC_MS
            val endSec = (interval.endMs ?: interval.startMs) / SEC_MS
            var t = startSec
            while (t <= endSec) {
                out.add(SamplePoint(t, interval.average))
                t += 60L
            }
        }
        return out
    }

    fun aggregate(
        sessions: List<SleepSessionInput>,
        hr: List<SamplePoint>,
        spo2: List<SamplePoint>,
        breath: List<SamplePoint>,
        hrv: List<SamplePoint>,
    ): List<SleepRecord> = sessions.mapNotNull { aggregateOne(it, hr, spo2, breath, hrv) }

    fun aggregateOne(
        session: SleepSessionInput,
        hr: List<SamplePoint>,
        spo2: List<SamplePoint>,
        breath: List<SamplePoint>,
        hrv: List<SamplePoint>,
    ): SleepRecord? {
        val validStages = session.stages
            .filter { it.endMs > it.startMs }
            .sortedBy { it.startMs }
        if (validStages.isEmpty()) return null

        // Fill gaps larger than GAP_FILL_MS as MI_TRACE (matching Xiaomi migration logic).
        val filled = ArrayList<Triple<Long, Long, Int>>(validStages.size)
        for ((index, stage) in validStages.withIndex()) {
            if (index > 0) {
                val prevEnd = validStages[index - 1].endMs
                if (stage.startMs - prevEnd > GAP_FILL_MS) {
                    filled.add(Triple(prevEnd, stage.startMs, MI_TRACE))
                }
            }
            filled.add(Triple(stage.startMs, stage.endMs, mapStage(stage.samsungStage)))
        }

        val bedMs = session.startMs.takeIf { it > 0L } ?: filled.first().first
        val wakeMs = session.endMs.takeIf { it > 0L } ?: filled.last().second
        if (wakeMs <= bedMs) return null

        var deepMs = 0L
        var lightMs = 0L
        var remMs = 0L
        var awakeMs = 0L
        var wakeCount = 0
        for ((startMs, endMs, miStage) in filled) {
            val dur = endMs - startMs
            when (miStage) {
                MI_DEEP -> deepMs += dur
                MI_LIGHT -> lightMs += dur
                MI_REM -> remMs += dur
                MI_AWAKE -> {
                    awakeMs += dur
                    wakeCount++
                }
            }
        }

        val sleepMin = ((deepMs + lightMs + remMs + awakeMs) / MIN_MS).toInt()
        if (sleepMin <= 0) return null

        val bedSec = bedMs / SEC_MS
        val wakeSec = wakeMs / SEC_MS
        val miStages = filled.map { (startMs, endMs, miStage) ->
            MiSleepStage(startMs / SEC_MS, endMs / SEC_MS, miStage)
        }

        val hrStats = windowStats(hr, bedSec, wakeSec)?.toMetricStats()
        val spo2Stats = windowStats(spo2, bedSec, wakeSec)?.toMetricStats()
        val breathAvg = windowStats(breath, bedSec, wakeSec)?.avg?.roundToInt()
        val hrvWindow = windowStats(hrv, bedSec, wakeSec)
        val hrvStats = hrvWindow?.let { stats ->
            HrvStats(
                avg = stats.avg.roundToInt(),
                max = stats.max.roundToInt(),
                min = stats.min.roundToInt(),
                std = stats.std.roundToInt(),
                timeSec = lastTimestampIn(hrv, bedSec, wakeSec),
            )
        }

        return SleepRecord(
            id = session.id,
            bedSec = bedSec,
            wakeSec = wakeSec,
            tzOffsetSec = session.tzOffsetSec,
            deepMin = (deepMs / MIN_MS).toInt(),
            lightMin = (lightMs / MIN_MS).toInt(),
            remMin = (remMs / MIN_MS).toInt(),
            wakeMin = (awakeMs / MIN_MS).toInt(),
            sleepMin = sleepMin,
            wakeCount = wakeCount,
            efficiency = session.efficiency,
            stages = miStages,
            hr = hrStats,
            spo2 = spo2Stats,
            breathAvg = breathAvg,
            hrv = hrvStats,
        )
    }

    private data class WindowStats(
        val avg: Double,
        val max: Double,
        val min: Double,
        val std: Double,
    ) {
        fun toMetricStats() = MetricStats(
            avg = avg.roundToInt(),
            max = max.roundToInt(),
            min = min.roundToInt(),
        )
    }

    private fun windowStats(
        data: List<SamplePoint>,
        bedSec: Long,
        wakeSec: Long,
    ): WindowStats? {
        if (data.isEmpty()) return null
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE
        for (point in data) {
            if (point.timeSec < bedSec || point.timeSec > wakeSec) continue
            val v = point.value
            if (v <= 0.0) continue
            sum += v
            sumSq += v * v
            count++
            if (v < min) min = v
            if (v > max) max = v
        }
        if (count == 0) return null
        val avg = sum / count
        val variance = (sumSq / count - avg * avg).coerceAtLeast(0.0)
        return WindowStats(avg = avg, max = max, min = min, std = sqrt(variance))
    }

    private fun lastTimestampIn(data: List<SamplePoint>, bedSec: Long, wakeSec: Long): Long {
        var last = 0L
        for (point in data) {
            if (point.timeSec in bedSec..wakeSec) last = point.timeSec
        }
        return if (last > 0L) last else wakeSec
    }
}
