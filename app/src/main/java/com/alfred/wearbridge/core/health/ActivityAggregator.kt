package com.alfred.wearbridge.core.health

import kotlin.math.roundToInt

/**
 * Pure JVM-testable activity transformers operating on a single in-memory list of [StepBin]s and
 * [DaySummary] rows (eliminating the legacy 4x redundant SQLite scans of `step__count`).
 */
object ActivityAggregator {
    private const val SEC_MS = 1000L
    private const val MIN_MS = 60_000L
    private const val DAY_SEC = 86_400L
    private const val HOUR_SEC = 3600L

    const val CADENCE_THRESHOLD_SPM = 100.0
    const val ACTIVE_STAGE_MAX_GAP_MS = 2 * MIN_MS
    const val VALID_STAND_MIN_STEPS = 20

    const val STAGE_TYPE_RUN = 2
    const val STAGE_TYPE_WALK = 3
    const val STAGE_TYPE_FAST_WALK = 6

    const val RUN_SPEED_MPS = 2.5
    const val FAST_WALK_SPEED_MPS = 1.6

    fun dayIndex(epochMs: Long, tzOffsetSec: Long): Long =
        Math.floorDiv(Math.floorDiv(epochMs, SEC_MS) + tzOffsetSec, DAY_SEC)

    fun dayStartSec(dayIndex: Long, tzOffsetSec: Long): Long =
        dayIndex * DAY_SEC - tzOffsetSec

    /**
     * Merges Samsung step bins sharing the same `startMs` into Mi Health step & calorie records.
     * Bins with `count <= 0` are ignored.
     */
    fun mergeStepsAndCalories(bins: List<StepBin>): Pair<List<StepRecord>, List<CalorieRecord>> {
        class Accumulator(var count: Int, var distance: Double, var calorie: Double)

        val merged = LinkedHashMap<Long, Accumulator>()
        for (bin in bins) {
            if (bin.count <= 0) continue
            val acc = merged[bin.startMs]
            if (acc == null) {
                merged[bin.startMs] = Accumulator(bin.count, bin.distanceMeters, bin.caloriesKcal)
            } else {
                acc.count += bin.count
                acc.distance += bin.distanceMeters
                acc.calorie += bin.caloriesKcal
            }
        }

        val steps = ArrayList<StepRecord>(merged.size)
        val calories = ArrayList<CalorieRecord>(merged.size)
        for ((startMs, acc) in merged) {
            val timeSec = startMs / SEC_MS
            steps.add(
                StepRecord(
                    timeSec = timeSec,
                    count = acc.count,
                    distanceMeters = acc.distance.roundToInt(),
                    caloriesKcal = Math.round(acc.calorie * 10.0) / 10.0,
                ),
            )
            if (acc.calorie > 0.0) {
                calories.add(
                    CalorieRecord(
                        timeSec = timeSec,
                        caloriesKcal = Math.round(acc.calorie * 100.0) / 100.0,
                    ),
                )
            }
        }
        return steps to calories
    }

    /** Extracts daily floor counts (recorded at local midnight per day). */
    fun buildFloors(days: Collection<DaySummary>): List<FloorRecord> = days
        .filter { it.floors > 0 }
        .map { FloorRecord(startSec = it.startSec, floors = it.floors) }

    /**
     * Prefers timestamped floor climbs from `com_samsung_health_floors__climbed` on days that have
     * them, falling back to midnight `activity_day__summary` totals on older days.
     */
    fun buildFloorsWithFallback(
        timestampedFloors: List<FloorRecord>,
        days: Collection<DaySummary>,
        tzOffsetSec: Long,
    ): List<FloorRecord> {
        val validTimed = timestampedFloors.filter { it.startSec > 0L && it.floors > 0 }
        if (validTimed.isEmpty()) return buildFloors(days)

        val coveredDays = HashSet<Long>(validTimed.size)
        for (record in validTimed) {
            coveredDays.add(Math.floorDiv(record.startSec + tzOffsetSec, DAY_SEC))
        }
        val out = ArrayList<FloorRecord>(validTimed.size + days.size)
        out.addAll(validTimed)
        for (day in days) {
            if (day.floors > 0 && day.dayIndex !in coveredDays) {
                out.add(FloorRecord(startSec = day.startSec, floors = day.floors))
            }
        }
        out.sortBy { it.startSec }
        return out
    }

    /**
     * Supplements step-derived [CalorieRecord]s with non-step active calorie deltas from
     * `com_samsung_shealth_calories__burned` (e.g., cycling, swimming, strength, treadmill) without
     * double-counting step calories already present on the same local day.
     */
    fun supplementActiveCalories(
        stepCalories: List<CalorieRecord>,
        dailyBurned: List<DailyCalorieSummary>,
        tzOffsetSec: Long,
    ): List<CalorieRecord> {
        if (dailyBurned.isEmpty()) return stepCalories
        val stepSumByDay = HashMap<Long, Double>()
        val usedTimes = HashSet<Long>(stepCalories.size)
        for (record in stepCalories) {
            val day = Math.floorDiv(record.timeSec + tzOffsetSec, DAY_SEC)
            stepSumByDay[day] = (stepSumByDay[day] ?: 0.0) + record.caloriesKcal
            usedTimes.add(record.timeSec)
        }

        val out = ArrayList<CalorieRecord>(stepCalories.size + dailyBurned.size)
        out.addAll(stepCalories)
        for (summary in dailyBurned) {
            if (summary.activeCaloriesKcal <= 0.0 || summary.activeCaloriesKcal.isNaN()) continue
            val existing = stepSumByDay[summary.dayIndex] ?: 0.0
            val delta = summary.activeCaloriesKcal - existing
            if (delta <= 1.0) continue
            var ts = summary.dayStartSec + 12L * HOUR_SEC
            while (ts in usedTimes) {
                ts += 30L
            }
            usedTimes.add(ts)
            out.add(
                CalorieRecord(
                    timeSec = ts,
                    caloriesKcal = Math.round(delta * 100.0) / 100.0,
                ),
            )
        }
        out.sortBy { it.timeSec }
        return out
    }

    /**
     * Builds active stages (Mi Health `ActiveStageItem`) for days with positive `activeMs`.
     * Keeps bins meeting [CADENCE_THRESHOLD_SPM], merges gaps <= [ACTIVE_STAGE_MAX_GAP_MS],
     * and classifies speed into RUN / FAST_WALK / WALK.
     */
    fun buildActiveStages(
        bins: List<StepBin>,
        days: Map<Long, DaySummary>,
        tzOffsetSec: Long,
    ): List<ActiveStageRecord> {
        if (days.isEmpty() || bins.isEmpty()) return emptyList()

        val binsByDay = LinkedHashMap<Long, MutableList<StepBin>>()
        for (bin in bins) {
            if (bin.count <= 0) continue
            val day = dayIndex(bin.startMs, tzOffsetSec)
            binsByDay.getOrPut(day) { ArrayList() }.add(bin)
        }

        data class ActiveCell(
            val startMs: Long,
            val durationMs: Long,
            val steps: Int,
            val distance: Double,
            val calories: Double,
        )

        val out = ArrayList<ActiveStageRecord>()
        for ((day, dayBins) in binsByDay) {
            if ((days[day]?.activeMs ?: 0L) <= 0L) continue
            val cells = ArrayList<ActiveCell>()
            for (bin in dayBins) {
                val full = (bin.endMs - bin.startMs).coerceAtLeast(MIN_MS)
                val spm = bin.count.toDouble() * MIN_MS / full
                if (spm < CADENCE_THRESHOLD_SPM) continue
                cells.add(ActiveCell(bin.startMs, full, bin.count, bin.distanceMeters, bin.caloriesKcal))
            }
            if (cells.isEmpty()) continue
            cells.sortBy { it.startMs }

            var curStart = cells[0].startMs
            var curDur = cells[0].durationMs
            var curSteps = cells[0].steps
            var curDist = cells[0].distance
            var curCal = cells[0].calories

            fun flush() {
                val endMs = curStart + curDur
                val seconds = (curDur / 1000.0).coerceAtLeast(1.0)
                val speed = curDist / seconds
                val type = when {
                    speed >= RUN_SPEED_MPS -> STAGE_TYPE_RUN
                    speed >= FAST_WALK_SPEED_MPS -> STAGE_TYPE_FAST_WALK
                    else -> STAGE_TYPE_WALK
                }
                out.add(
                    ActiveStageRecord(
                        startSec = curStart / SEC_MS,
                        endSec = endMs / SEC_MS,
                        type = type,
                        steps = curSteps,
                        distanceMeters = curDist.roundToInt(),
                        caloriesKcal = curCal.roundToInt(),
                    ),
                )
            }

            for (i in 1 until cells.size) {
                val c = cells[i]
                if (c.startMs <= curStart + curDur + ACTIVE_STAGE_MAX_GAP_MS) {
                    curDur += c.durationMs
                    curSteps += c.steps
                    curDist += c.distance
                    curCal += c.calories
                } else {
                    flush()
                    curStart = c.startMs
                    curDur = c.durationMs
                    curSteps = c.steps
                    curDist = c.distance
                    curCal = c.calories
                }
            }
            flush()
        }
        return out
    }

    /**
     * Moderate-to-vigorous intensity records (Mi Health `MHStrengthItem`): one record per minute
     * for each bin meeting [CADENCE_THRESHOLD_SPM].
     */
    fun buildMhIntensity(bins: List<StepBin>): List<MhIntensityRecord> {
        val out = ArrayList<MhIntensityRecord>()
        for (bin in bins) {
            if (bin.count <= 0) continue
            val full = (bin.endMs - bin.startMs).coerceAtLeast(MIN_MS)
            val spm = bin.count.toDouble() * MIN_MS / full
            if (spm < CADENCE_THRESHOLD_SPM) continue
            val minutes = (full.toDouble() / MIN_MS).roundToInt().coerceIn(1, 60)
            val startSec = bin.startMs / SEC_MS
            for (m in 0 until minutes) {
                out.add(MhIntensityRecord(startSec + m * 60L))
            }
        }
        return out
    }

    /**
     * Valid standing hours (Mi Health `ValidStandItem`): local hours accumulating at least
     * [VALID_STAND_MIN_STEPS] steps.
     */
    fun buildValidStand(bins: List<StepBin>, tzOffsetSec: Long): List<ValidStandRecord> {
        val stepsByHour = HashMap<Long, Int>()
        for (bin in bins) {
            if (bin.count <= 0) continue
            val startSec = bin.startMs / SEC_MS
            val hour = Math.floorDiv(startSec + tzOffsetSec, HOUR_SEC)
            stepsByHour[hour] = (stepsByHour[hour] ?: 0) + bin.count
        }
        val out = ArrayList<ValidStandRecord>()
        for (hour in stepsByHour.keys.sorted()) {
            if ((stepsByHour[hour] ?: 0) < VALID_STAND_MIN_STEPS) continue
            val startSec = hour * HOUR_SEC - tzOffsetSec
            out.add(ValidStandRecord(startSec = startSec, endSec = startSec + HOUR_SEC))
        }
        return out
    }
}
