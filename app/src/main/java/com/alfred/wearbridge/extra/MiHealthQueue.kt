package com.alfred.wearbridge.extra

import android.database.Cursor
import android.util.Base64
import com.alfred.wearbridge.hook.HookLog
import com.alfred.wearbridge.hook.Reflect
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Converts Samsung Health's decrypted SecureHealthData.db into a queue Mi Health can ingest.
 *
 * Time conventions (matching Xiaomi internals):
 *  - Sleep SleepSegmentReport bedTime / wakeupTime / sleep stages are all **epoch seconds** (UTC)
 *  - Other daily items HrItem / Spo2Item / StepItem / StressItem / CaloriesItem also use **epoch seconds** for time
 *  - Duration fields (deep/light/rem/wake/sleep duration) are in **minutes**
 */
object MiHealthQueue {

    private const val TAG = "[WatchSleepDnd]"
    private const val SEC = 1000L
    private const val MIN = 60_000L
    private const val GAP_FILL_MS = 60_000L
    private const val DAY_SEC = 86_400L

    private const val T_SLEEP = "com_samsung_health_sleep"
    private const val T_STAGE = "com_samsung_health_sleep__stage"
    private const val T_HR = "com_samsung_health_heart__rate"
    private const val T_SPO2 = "com_samsung_health_oxygen__saturation"
    private const val T_STEPS = "com_samsung_health_step__count"
    private const val T_STRESS = "com_samsung_shealth_stress"
    private const val T_BREATH = "com_samsung_health_respiratory__rate"
    private const val T_HRV = "com_samsung_health_hrv"
    private const val T_FLOORS = "com_samsung_health_floors__climbed"
    private const val T_DAY = "com_samsung_shealth_activity_day__summary"

    // Samsung sleep stages
    private const val SAMSUNG_AWAKE = 40001
    private const val SAMSUNG_LIGHT = 40002
    private const val SAMSUNG_DEEP = 40003
    private const val SAMSUNG_REM = 40004

    // Xiaomi sleep stages
    private const val MI_TRACE = 6
    private const val MI_AWAKE = 5
    private const val MI_REM = 4
    private const val MI_LIGHT = 3
    private const val MI_DEEP = 2

    /** Builds the queue file and returns statistics (record counts per type written to the queue). */
    fun build(db: Any, outFile: File): JSONObject {
        val root = JSONObject()
        root.put("generatedAt", System.currentTimeMillis() / SEC)
        root.put("source", "samsung_health")
        root.put("sid", "samsung_watch")
        root.put("tzOffsetSec", tzOffsetSec())
        // Active stage algorithm version: when the writer sees a higher version it clears old stages and re-imports everything
        root.put("stageScheme", 2)

        val hr = buildSamples(db, T_HR, "heart_rate", "$T_HR" + "_heart__rate", "$T_HR" + "_binning__data",
            20.0..250.0)
        val spo2 = buildSamples(db, T_SPO2, "spo2", "$T_SPO2" + "_spo2", "$T_SPO2" + "_binning",
            50.0..100.0)
        val breath = buildBreathRate(db)
        val hrv = buildHrv(db)
        val steps = buildSteps(db)
        val activeStages = buildActiveStages(db)
        val mhIntensity = buildMhIntensity(db)
        val validStand = buildValidStand(db)
        val floors = buildFloors(db)

        val sleep = buildSleep(db, hr, spo2, breath, hrv)
        root.put("sleep", sleep)
        root.put("hr", toJson(hr))
        root.put("spo2", toJson(spo2))
        root.put("steps", steps.first)
        root.put("calories", steps.second)
        root.put("activeStages", activeStages)
        root.put("mhIntensity", mhIntensity)
        root.put("validStand", validStand)
        root.put("floors", floors)
        root.put("stress", buildStress(db))
        root.put("done", true)

        outFile.writeText(root.toString(), Charsets.UTF_8)
        return JSONObject().apply {
            put("sleep", sleep.length())
            put("hr", hr.size)
            put("spo2", spo2.size)
            put("steps", steps.first.length())
            put("calories", steps.second.length())
            put("activeStages", activeStages.length())
            put("mhIntensity", mhIntensity.length())
            put("validStand", validStand.length())
            put("floors", floors.length())
            put("stress", root.getJSONArray("stress").length())
            put("bytes", outFile.length())
        }
    }

    private fun tzOffsetSec(): Int =
        java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

    // ---------------------------------------------------------------- Sleep

    private fun buildSleep(
        db: Any,
        hr: List<DoubleArray>,
        spo2: List<DoubleArray>,
        breath: List<DoubleArray>,
        hrv: List<DoubleArray>
    ): JSONArray {
        val byId = LinkedHashMap<String, JSONObject>()
        val sql = """
            SELECT s.${T_SLEEP}_datauuid AS id,
                   s.${T_SLEEP}_start__time AS st,
                   s.${T_SLEEP}_end__time AS en,
                   s.${T_SLEEP}_time__offset AS tz,
                   s.com_samsung_shealth_sleep_efficiency AS eff,
                   g.${T_STAGE}_start__time AS sst,
                   g.${T_STAGE}_end__time AS sen,
                   g.${T_STAGE}_stage AS stage
            FROM $T_SLEEP s
            LEFT JOIN $T_STAGE g ON g.${T_STAGE}_sleep__id = s.${T_SLEEP}_datauuid
            ORDER BY s.${T_SLEEP}_start__time, g.${T_STAGE}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val entry = byId.getOrPut(id) {
                        JSONObject().apply {
                            put("id", id)
                            put("startMs", c.getLong(1))
                            put("endMs", c.getLong(2))
                            put("tzOffsetSec", if (c.isNull(3)) tzOffsetSec() else c.getLong(3) / 1000)
                            put("efficiency", if (c.isNull(4)) JSONObject.NULL else c.getInt(4))
                            put("stages", JSONArray())
                        }
                    }
                    if (c.isNull(5) || c.isNull(6) || c.isNull(7)) continue
                    val sst = c.getLong(5)
                    val sen = c.getLong(6)
                    if (sen <= sst) continue
                    entry.getJSONArray("stages").put(
                        JSONArray().put(sst).put(sen).put(mapStage(c.getInt(7)))
                    )
                }
            }
        }.onFailure { log("sleep query failed: $it") }

        val out = JSONArray()
        for (entry in byId.values) {
            val record = finishSleep(entry, hr, spo2, breath, hrv) ?: continue
            out.put(record)
        }
        return out
    }

    private fun mapStage(stage: Int): Int = when (stage) {
        SAMSUNG_AWAKE -> MI_AWAKE
        SAMSUNG_DEEP -> MI_DEEP
        SAMSUNG_LIGHT -> MI_LIGHT
        SAMSUNG_REM -> MI_REM
        else -> MI_TRACE
    }

    private fun finishSleep(
        entry: JSONObject,
        hr: List<DoubleArray>,
        spo2: List<DoubleArray>,
        breath: List<DoubleArray>,
        hrv: List<DoubleArray>
    ): JSONObject? {
        val stages = entry.getJSONArray("stages")
        if (stages.length() == 0) return null
        val items = ArrayList<LongArray>() // startMs, endMs, state
        for (i in 0 until stages.length()) {
            val a = stages.getJSONArray(i)
            items.add(longArrayOf(a.getLong(0), a.getLong(1), a.getInt(2).toLong()))
        }
        items.sortBy { it[0] }
        // Fill gaps (recorded as TRACE per Xiaomi's migration logic)
        val filled = ArrayList<LongArray>()
        for ((i, item) in items.withIndex()) {
            if (i > 0) {
                val prevEnd = items[i - 1][1]
                if (item[0] - prevEnd > GAP_FILL_MS) {
                    filled.add(longArrayOf(prevEnd, item[0], MI_TRACE.toLong()))
                }
            }
            filled.add(item)
        }
        val bedMs = entry.optLong("startMs", filled.first()[0]).let { if (it > 0) it else filled.first()[0] }
        val wakeMs = entry.optLong("endMs", filled.last()[1]).let { if (it > 0) it else filled.last()[1] }
        if (wakeMs <= bedMs) return null

        var deep = 0L
        var light = 0L
        var rem = 0L
        var awake = 0L
        var wakeCount = 0
        for (item in filled) {
            val d = item[1] - item[0]
            when (item[2].toInt()) {
                MI_DEEP -> deep += d
                MI_LIGHT -> light += d
                MI_REM -> rem += d
                MI_AWAKE -> {
                    awake += d
                    wakeCount++
                }
            }
        }
        val sleepMinutes = ((deep + light + rem + awake) / MIN).toInt()
        if (sleepMinutes <= 0) return null

        val bedSec = bedMs / SEC
        val wakeSec = wakeMs / SEC
        val stageArr = JSONArray()
        for (item in filled) {
            stageArr.put(
                JSONArray().put(item[0] / SEC).put(item[1] / SEC).put(item[2].toInt())
            )
        }
        return JSONObject().apply {
            put("id", entry.getString("id"))
            put("bed", bedSec)
            put("wake", wakeSec)
            put("tzOffsetSec", entry.getLong("tzOffsetSec"))
            put("deep", (deep / MIN).toInt())
            put("light", (light / MIN).toInt())
            put("rem", (rem / MIN).toInt())
            put("wakeMin", (awake / MIN).toInt())
            put("sleepMin", sleepMinutes)
            put("wakeCount", wakeCount)
            put("stages", stageArr)
            val eff = entry.opt("efficiency")
            put("efficiency", if (eff == null || eff == JSONObject.NULL) JSONObject.NULL else eff)
            putStats(this, "hr", hr, bedSec, wakeSec)
            putStats(this, "spo2", spo2, bedSec, wakeSec)
            val breathAvg = avgIn(breath, bedSec, wakeSec)
            if (breathAvg != null) put("breathAvg", breathAvg.roundToInt())
            val hrvStats = statsIn(hrv, bedSec, wakeSec)
            if (hrvStats != null) {
                put("hrvAvg", hrvStats[0].roundToInt())
                put("hrvMax", hrvStats[1].roundToInt())
                put("hrvMin", hrvStats[2].roundToInt())
                put("hrvStd", hrvStats[3].roundToInt())
                put("hrvTime", hrvTimeIn(hrv, bedSec, wakeSec))
            }
        }
    }

    private fun putStats(obj: JSONObject, prefix: String, data: List<DoubleArray>, bedSec: Long, wakeSec: Long) {
        val stats = statsIn(data, bedSec, wakeSec) ?: return
        obj.put("${prefix}Avg", stats[0].roundToInt())
        obj.put("${prefix}Max", stats[1].roundToInt())
        obj.put("${prefix}Min", stats[2].roundToInt())
    }

    private fun statsIn(data: List<DoubleArray>, bedSec: Long, wakeSec: Long): DoubleArray? {
        if (data.isEmpty()) return null
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var min = Double.MAX_VALUE
        var max = -Double.MAX_VALUE
        for (p in data) {
            val t = p[0].toLong()
            if (t < bedSec || t > wakeSec) continue
            val v = p[1]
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
        return doubleArrayOf(avg, max, min, sqrt(variance))
    }

    private fun avgIn(data: List<DoubleArray>, bedSec: Long, wakeSec: Long): Double? {
        val stats = statsIn(data, bedSec, wakeSec) ?: return null
        return stats[0]
    }

    private fun hrvTimeIn(data: List<DoubleArray>, bedSec: Long, wakeSec: Long): Long {
        var last = 0L
        for (p in data) {
            val t = p[0].toLong()
            if (t in bedSec..wakeSec) last = t
        }
        return if (last > 0) last else wakeSec
    }

    // ---------------------------------------------------------------- Heart rate / SpO2

    /** Generic per-point data: parse binning (gzip JSON) first, otherwise fall back to row-level numeric columns. */
    private fun buildSamples(
        db: Any,
        table: String,
        valueKey: String,
        rowValueColumn: String,
        binningColumn: String,
        range: ClosedFloatingPointRange<Double>
    ): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        val sql = "SELECT ${table}_start__time, $rowValueColumn, $binningColumn FROM $table ORDER BY ${table}_start__time"
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val samples = decodeBinning(readBinning(c, 2), valueKey, start)
                    if (samples.isEmpty()) {
                        if (!c.isNull(1)) {
                            val v = c.getDouble(1)
                            if (v in range) out.add(doubleArrayOf((start / SEC).toDouble(), v))
                        }
                    } else {
                        for (s in samples) {
                            if (s[1].toDouble() in range) out.add(doubleArrayOf((s[0] / SEC).toDouble(), s[1].toDouble()))
                        }
                    }
                }
            }
        }.onFailure { log("$table query failed: $it") }
        return out
    }

    // ---------------------------------------------------------------- Respiratory rate / HRV

    private fun buildBreathRate(db: Any): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        val sql = """
            SELECT ${T_BREATH}_start__time, ${T_BREATH}_end__time, ${T_BREATH}_average
            FROM $T_BREATH ORDER BY ${T_BREATH}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    if (c.isNull(2)) continue
                    val v = c.getDouble(2)
                    if (v !in 4.0..60.0) continue
                    val start = c.getLong(0) / SEC
                    val end = if (c.isNull(1)) start else c.getLong(1) / SEC
                    // Spread across each minute in the interval so sleep-window averages work
                    var t = start
                    while (t <= end) {
                        out.add(doubleArrayOf(t.toDouble(), v))
                        t += 60
                    }
                }
            }
        }.onFailure { log("breath query failed: $it") }
        return out
    }

    private fun buildHrv(db: Any): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        val sql = "SELECT ${T_HRV}_start__time, ${T_HRV}_binning__data FROM $T_HRV ORDER BY ${T_HRV}_start__time"
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val samples = decodeBinning(readBinning(c, 1), "sdnn", start)
                    for (s in samples) {
                        if (s[1] in 1L..500L) out.add(doubleArrayOf((s[0] / SEC).toDouble(), s[1].toDouble()))
                    }
                }
            }
        }.onFailure { log("hrv query failed: $it") }
        return out
    }

    // ---------------------------------------------------------------- Steps / calories

    /** Returns (steps, calories): Samsung may have several rows in one second, merged per second. */
    private fun buildSteps(db: Any): Pair<JSONArray, JSONArray> {
        val merged = LinkedHashMap<Long, DoubleArray>() // count, distance, calorie
        val sql = """
            SELECT ${T_STEPS}_start__time, ${T_STEPS}_count, ${T_STEPS}_distance, ${T_STEPS}_calorie
            FROM $T_STEPS ORDER BY ${T_STEPS}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val count = if (c.isNull(1)) 0 else c.getInt(1)
                    if (count <= 0) continue
                    val distance = if (c.isNull(2)) 0.0 else c.getDouble(2)
                    val calorie = if (c.isNull(3)) 0.0 else c.getDouble(3)
                    val acc = merged[start]
                    if (acc == null) {
                        merged[start] = doubleArrayOf(count.toDouble(), distance, calorie)
                    } else {
                        acc[0] += count
                        acc[1] += distance
                        acc[2] += calorie
                    }
                }
            }
        }.onFailure { log("steps query failed: $it") }

        val steps = JSONArray()
        val calories = JSONArray()
        for ((start, acc) in merged) {
            steps.put(
                JSONArray().put(start / SEC).put(acc[0].roundToInt())
                    .put(acc[1].roundToInt()).put(Math.round(acc[2] * 10) / 10.0)
            )
            if (acc[2] > 0.0) {
                calories.put(
                    JSONArray().put(start / SEC).put(Math.round(acc[2] * 100) / 100.0)
                )
            }
        }
        return steps to calories
    }

    /** Samsung daily summary: local day index → (active duration ms, floor count, local midnight epoch seconds). */
    private class DaySummary(val activeMs: Long, val floors: Int, val startSec: Long)

    private fun buildDaySummary(db: Any): Map<Long, DaySummary> {
        val out = HashMap<Long, DaySummary>()
        val tz = tzOffsetSec().toLong()
        val sql = """
            SELECT ${T_DAY}_day__time, ${T_DAY}_active__time, ${T_DAY}_floor__count
            FROM $T_DAY ORDER BY ${T_DAY}_day__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    // day__time is UTC midnight; convert to a local day index using the local time zone
                    val index = (c.getLong(0) / SEC + tz) / DAY_SEC
                    val activeMs = if (c.isNull(1)) 0L else c.getLong(1)
                    val floors = if (c.isNull(2)) 0 else c.getInt(2)
                    out[index] = DaySummary(activeMs, floors, index * DAY_SEC - tz)
                }
            }
        }.onFailure { log("activity day summary query failed: $it") }
        return out
    }

    /**
     * Floors: starting with 3.61 these come from the separate FloorsItem (StepItem no longer has a floors field).
     * Samsung only provides a daily summary, so record one per day at local midnight.
     */
    private fun buildFloors(db: Any): JSONArray {
        val out = JSONArray()
        for (summary in buildDaySummary(db).values) {
            if (summary.floors > 0) {
                out.put(JSONArray().put(summary.startSec).put(summary.floors))
            }
        }
        return out
    }

    /**
     * Active stages (ActiveStageItem). Used for the active stage bar on Mi Health's step details page;
     * the home card's active duration comes from a different source (MHStrengthItem, see [buildMhIntensity]).
     * Keep only minutes that meet the cadence threshold, then merge adjacent minutes into stages.
     */
    private fun buildActiveStages(db: Any): JSONArray {
        val days = buildDaySummary(db)
        if (days.isEmpty()) return JSONArray()
        val binsByDay = activityBins(db)

        val out = JSONArray()
        for ((day, bins) in binsByDay) {
            val activeMs = days[day]?.activeMs ?: 0L
            if (activeMs <= 0L) continue
            // Keep only minutes with cadence >100 steps/min, using the same rule as [buildMhIntensity],
            // so the stage bar on step details matches the home page's active duration; Samsung's active__time
            // uses a lower threshold and is only used to decide whether there was any activity that day.
            val cells = ArrayList<DoubleArray>() // start, durMs, steps, distance, calorie
            for (b in bins) {
                val full = (b[1] - b[0]).coerceAtLeast(MIN.toDouble())
                val spm = b[2] * MIN / full
                if (spm < 100.0) continue
                cells.add(doubleArrayOf(b[0], full, b[2], b[3], b[4]))
            }
            if (cells.isEmpty()) continue
            cells.sortBy { it[0] }
            // Merge adjacent active minutes (gap of at most 2 minutes) into one stage
            var curStart = cells[0][0]
            var curDur = cells[0][1]
            var curSteps = cells[0][2]
            var curDist = cells[0][3]
            var curCal = cells[0][4]
            fun flush() {
                val end = curStart + curDur
                val seconds = (curDur / 1000.0).coerceAtLeast(1.0)
                val speed = curDist / seconds
                val type = when {
                    speed >= 2.5 -> 2 // RUN
                    speed >= 1.6 -> 6 // FAST_WALK
                    else -> 3 // WALK
                }
                out.put(
                    JSONArray().put((curStart / SEC).toLong()).put((end / SEC).toLong())
                        .put(type).put(curSteps.roundToInt()).put(curDist.roundToInt())
                        .put(curCal.roundToInt())
                )
            }
            for (i in 1 until cells.size) {
                val c = cells[i]
                if (c[0] <= curStart + curDur + 2 * MIN) {
                    curDur += c[1]
                    curSteps += c[2]
                    curDist += c[3]
                    curCal += c[4]
                } else {
                    flush()
                    curStart = c[0]
                    curDur = c[1]
                    curSteps = c[2]
                    curDist = c[3]
                    curCal = c[4]
                }
            }
            flush()
        }
        return out
    }

    /** Samsung step bins grouped by local day: each row has start, end, steps, distance (m), calorie (kcal), all in milliseconds. */
    private fun activityBins(db: Any): LinkedHashMap<Long, MutableList<DoubleArray>> {
        val binsByDay = LinkedHashMap<Long, MutableList<DoubleArray>>()
        val sql = """
            SELECT ${T_STEPS}_start__time, ${T_STEPS}_end__time, ${T_STEPS}_count,
                   ${T_STEPS}_distance, ${T_STEPS}_calorie
            FROM $T_STEPS ORDER BY ${T_STEPS}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val count = if (c.isNull(2)) 0 else c.getInt(2)
                    if (count <= 0) continue
                    val end = if (c.isNull(1)) start + MIN else c.getLong(1)
                    val distance = if (c.isNull(3)) 0.0 else c.getDouble(3)
                    val calorie = if (c.isNull(4)) 0.0 else c.getDouble(4)
                    val day = dayIndex(start)
                    binsByDay.getOrPut(day) { ArrayList() }.add(
                        doubleArrayOf(start.toDouble(), end.toDouble(), count.toDouble(), distance, calorie)
                    )
                }
            }
        }.onFailure { log("activity bins query failed: $it") }
        return binsByDay
    }

    /**
     * Moderate-to-vigorous activity (MHStrengthItem): Mi Health's home active duration is accumulated from it per minute.
     * Xiaomi's own rule is "cadence >100 steps/min or heart rate above 64% of max",
     * so here we use Samsung's per-minute step bins that meet the cadence threshold, one record per minute.
     * The heart-rate condition needs the user's max heart rate, so it is not applied.
     */
    private fun buildMhIntensity(db: Any): JSONArray {
        val out = JSONArray()
        for (bins in activityBins(db).values) {
            for (b in bins) {
                val full = (b[1] - b[0]).coerceAtLeast(MIN.toDouble())
                val spm = b[2] * MIN / full
                if (spm < 100.0) continue
                // Xiaomi accumulates per minute; one bin may cover several minutes, so emit one record per minute
                val minutes = (full / MIN).roundToInt().coerceIn(1, 60)
                val startSec = b[0].toLong() / SEC
                for (m in 0 until minutes) {
                    out.put(JSONArray().put(startSec + m * 60L))
                }
            }
        }
        return out
    }

    /**
     * Valid standing (ValidStandItem): Mi Health's activity count is the number of hours with standing activity,
     * defined as hours with enough activity (about 20 steps). Aggregate Samsung step bins by local hour,
     * and record [hour start seconds, hour end seconds] for each hour reaching 20 steps.
     */
    private fun buildValidStand(db: Any): JSONArray {
        val tz = tzOffsetSec().toLong()
        val stepsByHour = HashMap<Long, Int>()
        val sql = """
            SELECT ${T_STEPS}_start__time, ${T_STEPS}_count FROM $T_STEPS
            ORDER BY ${T_STEPS}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val startSec = c.getLong(0) / SEC
                    val count = if (c.isNull(1)) 0 else c.getInt(1)
                    if (count <= 0) continue
                    val hour = (startSec + tz) / 3600
                    stepsByHour[hour] = (stepsByHour[hour] ?: 0) + count
                }
            }
        }.onFailure { log("valid stand query failed: $it") }
        val out = JSONArray()
        for (hour in stepsByHour.keys.sorted()) {
            if ((stepsByHour[hour] ?: 0) < 20) continue
            val startSec = hour * 3600 - tz
            out.put(JSONArray().put(startSec).put(startSec + 3600))
        }
        return out
    }

    /** Local day index (shift the whole timestamp by the time zone, then divide by one day). */
    private fun dayIndex(ms: Long): Long {
        val tz = tzOffsetSec().toLong()
        return (ms / SEC + tz) / DAY_SEC
    }

    // ---------------------------------------------------------------- Stress

    private fun buildStress(db: Any): JSONArray {
        val out = JSONArray()
        val sql = """
            SELECT ${T_STRESS}_start__time, ${T_STRESS}_score
            FROM $T_STRESS ORDER BY ${T_STRESS}_start__time
        """.trimIndent()
        runCatching {
            rawQuery(db, sql).use { c ->
                while (c.moveToNext()) {
                    val start = c.getLong(0)
                    val score = if (c.isNull(1)) -1 else c.getInt(1)
                    if (score in 0..100) out.put(JSONArray().put(start / SEC).put(score))
                }
            }
        }.onFailure { log("stress query failed: $it") }
        return out
    }

    // ---------------------------------------------------------------- Utilities

    private fun toJson(data: List<DoubleArray>): JSONArray {
        val out = JSONArray()
        for (p in data) {
            out.put(JSONArray().put(p[0].toLong()).put(p[1].roundToInt()))
        }
        return out
    }

    /** Reads a binning column: usually BLOB (gzip), also supports TEXT (base64-encoded gzip). */
    private fun readBinning(c: Cursor, index: Int): ByteArray? {
        if (c.isNull(index)) return null
        return when (c.getType(index)) {
            Cursor.FIELD_TYPE_BLOB -> c.getBlob(index)
            Cursor.FIELD_TYPE_STRING -> runCatching {
                Base64.decode(c.getString(index), Base64.DEFAULT)
            }.getOrNull()
            else -> null
        }
    }

    /**
     * Samsung stores per-point data as gzip(JSON) with elements like
     * `{"heart_rate":117.0,"start_time":1795938180000}` /
     * `{"spo2":94,"start_time":1795885150996}`。
     * Returns a list of [startMs, value].
     */
    private fun decodeBinning(gz: ByteArray?, valueKey: String, fallbackStart: Long): List<LongArray> {
        if (gz == null || gz.isEmpty()) return emptyList()
        return runCatching {
            val json = GZIPInputStream(ByteArrayInputStream(gz)).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(json)
            val result = ArrayList<LongArray>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val start = o.optLong("start_time", fallbackStart)
                val value = o.optDouble(valueKey, Double.NaN)
                if (value.isNaN()) continue
                result.add(longArrayOf(start, value.roundToInt().toLong()))
            }
            result
        }.getOrElse {
            emptyList()
        }
    }

    private fun rawQuery(db: Any, sql: String): Cursor =
        Reflect.callMethod(db, "rawQuery", sql, emptyArray<String>()) as Cursor

    private fun log(msg: String) {
        HookLog.raw("$TAG $msg")
    }
}
