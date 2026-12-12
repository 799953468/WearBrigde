package com.alfred.wearbridge.core.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Android `org.json` codec for `mihealth_queue.json`, `queue_stats.json`, and `state.json`.
 * Preserves the exact wire format so existing dumps and `state.json` watermarks stay compatible.
 */
object HealthQueueCodec {

    fun encodeQueue(data: HealthQueueData): JSONObject = JSONObject().apply {
        put("generatedAt", data.generatedAtSec)
        put("source", data.source)
        put("sid", data.sid)
        put("tzOffsetSec", data.tzOffsetSec)
        put("stageScheme", data.stageScheme)
        put("sleep", encodeSleep(data.sleep))
        put("hr", encodeSamples(data.hr))
        put("spo2", encodeSamples(data.spo2))
        put("steps", encodeSteps(data.steps))
        put("calories", encodeCalories(data.calories))
        put("activeStages", encodeActiveStages(data.activeStages))
        put("mhIntensity", encodeMhIntensity(data.mhIntensity))
        put("validStand", encodeValidStand(data.validStand))
        put("floors", encodeFloors(data.floors))
        put("stress", encodeStress(data.stress))
        put("done", true)
    }

    fun decodeQueue(json: JSONObject): HealthQueueData = HealthQueueData(
        generatedAtSec = json.optLong("generatedAt", 0L),
        source = json.optString("source", HealthBridgeContract.SOURCE_ID),
        sid = json.optString("sid", HealthBridgeContract.DEVICE_SID),
        tzOffsetSec = json.optInt("tzOffsetSec", 0),
        stageScheme = json.optInt("stageScheme", 1),
        sleep = decodeSleep(json.optJSONArray("sleep")),
        hr = decodeSamples(json.optJSONArray("hr")),
        spo2 = decodeSamples(json.optJSONArray("spo2")),
        steps = decodeSteps(json.optJSONArray("steps")),
        calories = decodeCalories(json.optJSONArray("calories")),
        activeStages = decodeActiveStages(json.optJSONArray("activeStages")),
        mhIntensity = decodeMhIntensity(json.optJSONArray("mhIntensity")),
        validStand = decodeValidStand(json.optJSONArray("validStand")),
        floors = decodeFloors(json.optJSONArray("floors")),
        stress = decodeStress(json.optJSONArray("stress")),
    )

    fun encodeStats(stats: QueueStats): JSONObject = JSONObject().apply {
        put(HealthCategory.SLEEP.key, stats.sleep)
        put(HealthCategory.HR.key, stats.hr)
        put(HealthCategory.SPO2.key, stats.spo2)
        put(HealthCategory.STEPS.key, stats.steps)
        put(HealthCategory.CALORIES.key, stats.calories)
        put(HealthCategory.ACTIVE_STAGES.key, stats.activeStages)
        put(HealthCategory.MH_INTENSITY.key, stats.mhIntensity)
        put(HealthCategory.VALID_STAND.key, stats.validStand)
        put(HealthCategory.FLOORS.key, stats.floors)
        put(HealthCategory.STRESS.key, stats.stress)
        put("bytes", stats.bytes)
    }

    fun decodeStats(jsonString: String): QueueStats? = runCatching {
        val o = JSONObject(jsonString)
        QueueStats(
            sleep = o.optInt(HealthCategory.SLEEP.key, 0),
            hr = o.optInt(HealthCategory.HR.key, 0),
            spo2 = o.optInt(HealthCategory.SPO2.key, 0),
            steps = o.optInt(HealthCategory.STEPS.key, 0),
            calories = o.optInt(HealthCategory.CALORIES.key, 0),
            activeStages = o.optInt(HealthCategory.ACTIVE_STAGES.key, 0),
            mhIntensity = o.optInt(HealthCategory.MH_INTENSITY.key, 0),
            validStand = o.optInt(HealthCategory.VALID_STAND.key, 0),
            floors = o.optInt(HealthCategory.FLOORS.key, 0),
            stress = o.optInt(HealthCategory.STRESS.key, 0),
            bytes = o.optLong("bytes", 0L),
        )
    }.getOrNull()

    fun encodeWatermarks(watermarks: ImportWatermarks): JSONObject = JSONObject().apply {
        put("stageScheme", watermarks.stageScheme)
        for (category in HealthCategory.entries) {
            val value = watermarks[category]
            if (value > 0L || category in watermarks.timestamps) {
                put(category.key, value)
            }
        }
    }

    fun decodeWatermarks(jsonString: String?): ImportWatermarks {
        if (jsonString.isNullOrBlank()) return ImportWatermarks()
        return runCatching {
            val o = JSONObject(jsonString)
            val scheme = o.optInt("stageScheme", 1)
            val map = LinkedHashMap<HealthCategory, Long>()
            for (category in HealthCategory.entries) {
                if (o.has(category.key)) {
                    map[category] = o.optLong(category.key, 0L)
                }
            }
            ImportWatermarks(stageScheme = scheme, timestamps = map)
        }.getOrDefault(ImportWatermarks())
    }

    private fun encodeSleep(records: List<SleepRecord>): JSONArray = JSONArray().apply {
        for (r in records) {
            put(
                JSONObject().apply {
                    put("id", r.id)
                    put("bed", r.bedSec)
                    put("wake", r.wakeSec)
                    put("tzOffsetSec", r.tzOffsetSec)
                    put("deep", r.deepMin)
                    put("light", r.lightMin)
                    put("rem", r.remMin)
                    put("wakeMin", r.wakeMin)
                    put("sleepMin", r.sleepMin)
                    put("wakeCount", r.wakeCount)
                    put("efficiency", r.efficiency ?: JSONObject.NULL)
                    put(
                        "stages",
                        JSONArray().apply {
                            for (s in r.stages) {
                                put(JSONArray().put(s.startSec).put(s.endSec).put(s.miStage))
                            }
                        },
                    )
                    r.hr?.let {
                        put("hrAvg", it.avg)
                        put("hrMax", it.max)
                        put("hrMin", it.min)
                    }
                    r.spo2?.let {
                        put("spo2Avg", it.avg)
                        put("spo2Max", it.max)
                        put("spo2Min", it.min)
                    }
                    r.breathAvg?.let { put("breathAvg", it) }
                    r.hrv?.let {
                        put("hrvAvg", it.avg)
                        put("hrvMax", it.max)
                        put("hrvMin", it.min)
                        put("hrvStd", it.std)
                        put("hrvTime", it.timeSec)
                    }
                },
            )
        }
    }

    private fun decodeSleep(arr: JSONArray?): List<SleepRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<SleepRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val stagesArr = r.optJSONArray("stages")
            val stages = if (stagesArr == null) {
                emptyList()
            } else {
                List(stagesArr.length()) { j ->
                    val s = stagesArr.getJSONArray(j)
                    MiSleepStage(s.getLong(0), s.getLong(1), s.getInt(2))
                }
            }
            val hr = if (r.has("hrAvg")) {
                MetricStats(r.getInt("hrAvg"), r.getInt("hrMax"), r.getInt("hrMin"))
            } else {
                null
            }
            val spo2 = if (r.has("spo2Avg")) {
                MetricStats(r.getInt("spo2Avg"), r.getInt("spo2Max"), r.getInt("spo2Min"))
            } else {
                null
            }
            val breathAvg = if (r.has("breathAvg")) r.getInt("breathAvg") else null
            val wake = r.getLong("wake")
            val hrv = if (r.has("hrvAvg")) {
                HrvStats(
                    avg = r.getInt("hrvAvg"),
                    max = r.getInt("hrvMax"),
                    min = r.getInt("hrvMin"),
                    std = r.getInt("hrvStd"),
                    timeSec = r.optLong("hrvTime", wake),
                )
            } else {
                null
            }
            out.add(
                SleepRecord(
                    id = r.optString("id", ""),
                    bedSec = r.getLong("bed"),
                    wakeSec = wake,
                    tzOffsetSec = r.optLong("tzOffsetSec", 0L),
                    deepMin = r.optInt("deep", 0),
                    lightMin = r.optInt("light", 0),
                    remMin = r.optInt("rem", 0),
                    wakeMin = r.optInt("wakeMin", 0),
                    sleepMin = r.optInt("sleepMin", 0),
                    wakeCount = r.optInt("wakeCount", 0),
                    efficiency = if (r.isNull("efficiency")) null else r.getInt("efficiency"),
                    stages = stages,
                    hr = hr,
                    spo2 = spo2,
                    breathAvg = breathAvg,
                    hrv = hrv,
                ),
            )
        }
        return out
    }

    private fun encodeSamples(points: List<SamplePoint>): JSONArray = JSONArray().apply {
        for (p in points) {
            put(JSONArray().put(p.timeSec).put(p.value.roundToInt()))
        }
    }

    private fun decodeSamples(arr: JSONArray?): List<SamplePoint> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            SamplePoint(row.getLong(0), row.getDouble(1))
        }
    }

    private fun encodeSteps(records: List<StepRecord>): JSONArray = JSONArray().apply {
        for (r in records) {
            put(JSONArray().put(r.timeSec).put(r.count).put(r.distanceMeters).put(r.caloriesKcal))
        }
    }

    private fun decodeSteps(arr: JSONArray?): List<StepRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            StepRecord(row.getLong(0), row.getInt(1), row.getInt(2), row.getDouble(3))
        }
    }

    private fun encodeCalories(records: List<CalorieRecord>): JSONArray = JSONArray().apply {
        for (r in records) {
            put(JSONArray().put(r.timeSec).put(r.caloriesKcal))
        }
    }

    private fun decodeCalories(arr: JSONArray?): List<CalorieRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            CalorieRecord(row.getLong(0), row.getDouble(1))
        }
    }

    private fun encodeActiveStages(records: List<ActiveStageRecord>): JSONArray = JSONArray().apply {
        for (r in records) {
            put(
                JSONArray()
                    .put(r.startSec)
                    .put(r.endSec)
                    .put(r.type)
                    .put(r.steps)
                    .put(r.distanceMeters)
                    .put(r.caloriesKcal),
            )
        }
    }

    private fun decodeActiveStages(arr: JSONArray?): List<ActiveStageRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            ActiveStageRecord(
                startSec = row.getLong(0),
                endSec = row.getLong(1),
                type = row.getInt(2),
                steps = row.getInt(3),
                distanceMeters = row.getInt(4),
                caloriesKcal = row.getInt(5),
            )
        }
    }

    private fun encodeMhIntensity(records: List<MhIntensityRecord>): JSONArray = JSONArray().apply {
        for (r in records) put(JSONArray().put(r.timeSec))
    }

    private fun decodeMhIntensity(arr: JSONArray?): List<MhIntensityRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i -> MhIntensityRecord(arr.getJSONArray(i).getLong(0)) }
    }

    private fun encodeValidStand(records: List<ValidStandRecord>): JSONArray = JSONArray().apply {
        for (r in records) put(JSONArray().put(r.startSec).put(r.endSec))
    }

    private fun decodeValidStand(arr: JSONArray?): List<ValidStandRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            ValidStandRecord(row.getLong(0), row.getLong(1))
        }
    }

    private fun encodeFloors(records: List<FloorRecord>): JSONArray = JSONArray().apply {
        for (r in records) put(JSONArray().put(r.startSec).put(r.floors))
    }

    private fun decodeFloors(arr: JSONArray?): List<FloorRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            FloorRecord(row.getLong(0), row.getInt(1))
        }
    }

    private fun encodeStress(records: List<StressRecord>): JSONArray = JSONArray().apply {
        for (r in records) put(JSONArray().put(r.timeSec).put(r.score))
    }

    private fun decodeStress(arr: JSONArray?): List<StressRecord> {
        if (arr == null || arr.length() == 0) return emptyList()
        return List(arr.length()) { i ->
            val row = arr.getJSONArray(i)
            StressRecord(row.getLong(0), row.getInt(1))
        }
    }
}
