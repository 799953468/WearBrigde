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

    /**
     * Builds Mi Health daytime nap records (`recordDaytimeSleep`) from explicit Samsung
     * `vitality_nap__data` rows plus any non-overlapping short daytime segments (< 3h) in
     * `com_samsung_health_sleep`. Attaches Mi sleep stages when a matching sleep session exists.
     */
    fun buildDaytimeNaps(
        naps: List<NapInput>,
        sessions: List<SleepSessionInput>,
        defaultTzOffsetSec: Long,
    ): List<DaytimeSleepRecord> {
        val out = ArrayList<DaytimeSleepRecord>()

        fun overlapsExisting(bedSec: Long, wakeSec: Long): Boolean =
            out.any { existing -> bedSec < existing.wakeSec && wakeSec > existing.bedSec }

        fun stagesForWindow(bedMs: Long, wakeMs: Long): List<MiSleepStage> {
            val matched = sessions.firstOrNull { s ->
                s.stages.isNotEmpty() &&
                    kotlin.math.abs(s.startMs - bedMs) <= 10 * MIN_MS &&
                    kotlin.math.abs(s.endMs - wakeMs) <= 15 * MIN_MS
            }
            if (matched != null) {
                val mapped = matched.stages
                    .filter { it.endMs > it.startMs }
                    .sortedBy { it.startMs }
                    .map { MiSleepStage(it.startMs / SEC_MS, it.endMs / SEC_MS, mapStage(it.samsungStage)) }
                if (mapped.isNotEmpty()) return mapped
            }
            return listOf(MiSleepStage(bedMs / SEC_MS, wakeMs / SEC_MS, MI_LIGHT))
        }

        for (nap in naps.sortedBy { it.startMs }) {
            if (nap.startMs <= 0L || nap.endMs <= nap.startMs) continue
            val durMin = ((nap.endMs - nap.startMs) / MIN_MS).toInt()
            if (durMin !in 10..240) continue
            val bedSec = nap.startMs / SEC_MS
            val wakeSec = nap.endMs / SEC_MS
            if (overlapsExisting(bedSec, wakeSec)) continue
            out.add(
                DaytimeSleepRecord(
                    bedSec = bedSec,
                    wakeSec = wakeSec,
                    durationMin = durMin,
                    tzOffsetSec = if (nap.tzOffsetSec != 0L) nap.tzOffsetSec else defaultTzOffsetSec,
                    stages = stagesForWindow(nap.startMs, nap.endMs),
                ),
            )
        }

        for (session in sessions.sortedBy { it.startMs }) {
            if (session.startMs <= 0L || session.endMs <= session.startMs) continue
            val durMin = ((session.endMs - session.startMs) / MIN_MS).toInt()
            if (durMin !in 15..180) continue
            val tz = if (session.tzOffsetSec != 0L) session.tzOffsetSec else defaultTzOffsetSec
            val wakeSec = session.endMs / SEC_MS
            val localWakeHour = Math.floorMod(wakeSec + tz, 86_400L) / 3600L
            if (localWakeHour !in 9L..21L) continue
            val bedSec = session.startMs / SEC_MS
            if (overlapsExisting(bedSec, wakeSec)) continue
            val stages = session.stages
                .filter { it.endMs > it.startMs }
                .sortedBy { it.startMs }
                .map { MiSleepStage(it.startMs / SEC_MS, it.endMs / SEC_MS, mapStage(it.samsungStage)) }
                .ifEmpty { listOf(MiSleepStage(bedSec, wakeSec, MI_LIGHT)) }
            out.add(
                DaytimeSleepRecord(
                    bedSec = bedSec,
                    wakeSec = wakeSec,
                    durationMin = durMin,
                    tzOffsetSec = tz,
                    stages = stages,
                ),
            )
        }

        out.sortBy { it.bedSec }
        return out
    }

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
