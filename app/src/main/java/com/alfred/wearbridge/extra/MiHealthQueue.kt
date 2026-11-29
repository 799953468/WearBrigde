package com.alfred.wearbridge.extra

import android.database.Cursor
import android.util.Base64
import de.robv.android.xposed.XposedHelpers
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 把三星健康解密后的 SecureHealthData.db 转换成小米运动健康可写入的队列。
 *
 * 时间约定（与小米内部一致）：
 *  - 睡眠 SleepSegmentReport 的 bedTime / wakeupTime / 睡眠阶段都是 **epoch 秒**（UTC）
 *  - 其它每日数据项 HrItem / Spo2Item / StepItem / StressItem / CaloriesItem 的 time 也是 **epoch 秒**
 *  - 时长字段（deep/light/rem/wake/sleep duration）单位是 **分钟**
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

    // 三星睡眠阶段
    private const val SAMSUNG_AWAKE = 40001
    private const val SAMSUNG_LIGHT = 40002
    private const val SAMSUNG_DEEP = 40003
    private const val SAMSUNG_REM = 40004

    // 小米睡眠阶段
    private const val MI_TRACE = 6
    private const val MI_AWAKE = 5
    private const val MI_REM = 4
    private const val MI_LIGHT = 3
    private const val MI_DEEP = 2

    /** 生成队列文件，返回统计信息（写入 queue 的各类条数）。 */
    fun build(db: Any, outFile: File): JSONObject {
        val root = JSONObject()
        root.put("generatedAt", System.currentTimeMillis() / SEC)
        root.put("source", "samsung_health")
        root.put("sid", "samsung_watch")
        root.put("tzOffsetSec", tzOffsetSec())
        // 活动阶段算法版本：写入端看到版本变大时会先清空旧阶段再全量重导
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

    // ---------------------------------------------------------------- 睡眠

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
        // 补齐空隙（按 Xiaomi 迁移逻辑记作 TRACE）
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

    // ---------------------------------------------------------------- 心率 / 血氧

    /** 通用逐点数据：优先解析 binning（gzip JSON），否则回退到行级数值列。 */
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

    // ---------------------------------------------------------------- 呼吸率 / HRV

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
                    // 摊到区间内每分钟，方便按睡眠窗口取平均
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

    // ---------------------------------------------------------------- 步数 / 卡路里

    /** 返回 (steps, calories)：三星同一秒可能有多条，按秒合并。 */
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

    /** 三星每日汇总：本地日序号 → (活动时长毫秒, 楼层数, 本地零点秒)。 */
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
                    // day__time 是 UTC 零点，按本地时区换成「本地日」序号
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
     * 楼层：3.61 起用独立的 FloorsItem（StepItem 已没有 floors 字段）。
     * 三星只有每日汇总，所以每天记一条，时间用当天本地零点。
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
     * 活动阶段（ActiveStageItem）。用于小米步数详情页的活动阶段条，
     * 首页卡片上的「活动时长」另有来源（MHStrengthItem，见 [buildMhIntensity]）。
     * 只保留步频达标的分钟，再把相邻的分钟合并成阶段。
     */
    private fun buildActiveStages(db: Any): JSONArray {
        val days = buildDaySummary(db)
        if (days.isEmpty()) return JSONArray()
        val binsByDay = activityBins(db)

        val out = JSONArray()
        for ((day, bins) in binsByDay) {
            val activeMs = days[day]?.activeMs ?: 0L
            if (activeMs <= 0L) continue
            // 阶段只保留步频 >100 步/分的分钟，和 [buildMhIntensity] 用同一套判定，
            // 这样步数详情里的阶段和首页「活动时长」对得上；三星 active__time 的
            // 阈值更低，只用来判断当天有没有活动。
            val cells = ArrayList<DoubleArray>() // start, durMs, steps, distance, calorie
            for (b in bins) {
                val full = (b[1] - b[0]).coerceAtLeast(MIN.toDouble())
                val spm = b[2] * MIN / full
                if (spm < 100.0) continue
                cells.add(doubleArrayOf(b[0], full, b[2], b[3], b[4]))
            }
            if (cells.isEmpty()) continue
            cells.sortBy { it[0] }
            // 相邻（间隔不超过 2 分钟）的活动分钟合并成一个阶段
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

    /** 三星步数分箱，按本地日分组：每行 start, end, steps, distance(米), calorie(kcal)，均为毫秒。 */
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
     * 中高强度活动（MHStrengthItem）：小米首页卡片的「活动时长」就是它按分钟累计出来的。
     * 小米自己的判定是「步频 >100 步/分或心率超过最大心率的 64%」，
     * 这里用三星每分钟步数分箱中步频达标的分钟，每分钟记一条。
     * 心率条件需要用户最大心率，暂不参与判定。
     */
    private fun buildMhIntensity(db: Any): JSONArray {
        val out = JSONArray()
        for (bins in activityBins(db).values) {
            for (b in bins) {
                val full = (b[1] - b[0]).coerceAtLeast(MIN.toDouble())
                val spm = b[2] * MIN / full
                if (spm < 100.0) continue
                // 小米按「分钟」累计，一个分箱可能覆盖多分钟，按分钟逐点记录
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
     * 有效站立（ValidStandItem）：小米的「活动次数」是「有起身活动的小时数」，
     * 判定规则是这一小时里活动量足够（大约 20 步）。用三星步数分箱按本地小时汇总，
     * 达到 20 步的小时记一条 [小时起点秒, 小时终点秒]。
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

    /** 本地日序号（把时区整体平移后再整除一天）。 */
    private fun dayIndex(ms: Long): Long {
        val tz = tzOffsetSec().toLong()
        return (ms / SEC + tz) / DAY_SEC
    }

    // ---------------------------------------------------------------- 压力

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

    // ---------------------------------------------------------------- 工具

    private fun toJson(data: List<DoubleArray>): JSONArray {
        val out = JSONArray()
        for (p in data) {
            out.put(JSONArray().put(p[0].toLong()).put(p[1].roundToInt()))
        }
        return out
    }

    /** 读取 binning 列：通常是 BLOB（gzip），兼容 TEXT（base64 后的 gzip）。 */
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
     * 三星把逐点数据存成 gzip(JSON)，元素形如
     * `{"heart_rate":117.0,"start_time":1795938180000}` /
     * `{"spo2":94,"start_time":1795885150996}`。
     * 返回 [startMs, value] 列表。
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
        XposedHelpers.callMethod(db, "rawQuery", sql, emptyArray<String>()) as Cursor

    private fun log(msg: String) {
        de.robv.android.xposed.XposedBridge.log("$TAG $msg")
    }
}
