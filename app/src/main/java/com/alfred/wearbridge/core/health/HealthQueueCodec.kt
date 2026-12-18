package com.alfred.wearbridge.core.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Pure-JVM & Android codec for `mihealth_queue.json`, `queue_stats.json`, and `state.json`.
 * Preserves the exact legacy wire format for the original 10 categories while cleanly extending
 * with optional fields for the 11 expanded health categories.
 */
object HealthQueueCodec {

    fun encodeQueue(data: HealthQueueData): JSONObject = JSONObject(encodeQueueToString(data))

    fun decodeQueue(json: JSONObject): HealthQueueData = decodeQueueFromString(json.toString())

    fun encodeStats(stats: QueueStats): JSONObject = JSONObject(encodeStatsToString(stats))

    fun encodeWatermarks(watermarks: ImportWatermarks): JSONObject =
        JSONObject(encodeWatermarksToString(watermarks))

    fun encodeQueueToString(data: HealthQueueData): String = buildString(1024) {
        append('{')
        PureJson.appendKey(this, "generatedAt", first = true); append(data.generatedAtSec)
        PureJson.appendKey(this, "source"); PureJson.appendString(this, data.source)
        PureJson.appendKey(this, "sid"); PureJson.appendString(this, data.sid)
        PureJson.appendKey(this, "tzOffsetSec"); append(data.tzOffsetSec)
        PureJson.appendKey(this, "stageScheme"); append(data.stageScheme)
        PureJson.appendKey(this, HealthCategory.SLEEP.key); appendSleep(this, data.sleep)
        PureJson.appendKey(this, HealthCategory.HR.key); appendSamples(this, data.hr)
        PureJson.appendKey(this, HealthCategory.SPO2.key); appendSamples(this, data.spo2)
        PureJson.appendKey(this, HealthCategory.STEPS.key); appendSteps(this, data.steps)
        PureJson.appendKey(this, HealthCategory.CALORIES.key); appendCalories(this, data.calories)
        PureJson.appendKey(this, HealthCategory.ACTIVE_STAGES.key); appendActiveStages(this, data.activeStages)
        PureJson.appendKey(this, HealthCategory.MH_INTENSITY.key); appendMhIntensity(this, data.mhIntensity)
        PureJson.appendKey(this, HealthCategory.VALID_STAND.key); appendValidStand(this, data.validStand)
        PureJson.appendKey(this, HealthCategory.FLOORS.key); appendFloors(this, data.floors)
        PureJson.appendKey(this, HealthCategory.STRESS.key); appendStress(this, data.stress)
        PureJson.appendKey(this, HealthCategory.WORKOUT.key); appendWorkouts(this, data.workouts)
        PureJson.appendKey(this, HealthCategory.WEIGHT.key); appendWeights(this, data.weight)
        PureJson.appendKey(this, HealthCategory.BLOOD_PRESSURE.key); appendBloodPressures(this, data.bloodPressure)
        PureJson.appendKey(this, HealthCategory.SKIN_TEMP.key); appendSkinTemps(this, data.skinTemp)
        PureJson.appendKey(this, HealthCategory.TEMP_TREND.key); appendTempTrends(this, data.tempTrend)
        PureJson.appendKey(this, HealthCategory.REST_HR.key); appendRestHrs(this, data.restHr)
        PureJson.appendKey(this, HealthCategory.TRAINING_LOAD.key); appendTrainingLoads(this, data.trainingLoad)
        PureJson.appendKey(this, HealthCategory.VO2_MAX.key); appendVo2Max(this, data.vo2Max)
        PureJson.appendKey(this, HealthCategory.ENERGY_SCORE.key); appendEnergyScores(this, data.energyScore)
        PureJson.appendKey(this, HealthCategory.DAYTIME_SLEEP.key); appendDaytimeSleep(this, data.daytimeSleep)
        PureJson.appendKey(this, HealthCategory.ABNORMAL_ALERT.key); appendAbnormalAlerts(this, data.abnormalAlerts)
        PureJson.appendKey(this, "done"); append("true")
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeQueueFromString(jsonString: String): HealthQueueData {
        val root = PureJson.parse(jsonString) as? Map<String, Any?>
            ?: throw IllegalArgumentException("Expected JSON object for queue")
        return HealthQueueData(
            generatedAtSec = root.longOr("generatedAt", 0L),
            source = root.stringOr("source", HealthBridgeContract.SOURCE_ID),
            sid = root.stringOr("sid", HealthBridgeContract.DEVICE_SID),
            tzOffsetSec = root.intOr("tzOffsetSec", 0),
            stageScheme = root.intOr("stageScheme", 1),
            sleep = decodeSleep(root[HealthCategory.SLEEP.key] as? List<*>),
            hr = decodeSamples(root[HealthCategory.HR.key] as? List<*>),
            spo2 = decodeSamples(root[HealthCategory.SPO2.key] as? List<*>),
            steps = decodeSteps(root[HealthCategory.STEPS.key] as? List<*>),
            calories = decodeCalories(root[HealthCategory.CALORIES.key] as? List<*>),
            activeStages = decodeActiveStages(root[HealthCategory.ACTIVE_STAGES.key] as? List<*>),
            mhIntensity = decodeMhIntensity(root[HealthCategory.MH_INTENSITY.key] as? List<*>),
            validStand = decodeValidStand(root[HealthCategory.VALID_STAND.key] as? List<*>),
            floors = decodeFloors(root[HealthCategory.FLOORS.key] as? List<*>),
            stress = decodeStress(root[HealthCategory.STRESS.key] as? List<*>),
            workouts = decodeWorkouts(root[HealthCategory.WORKOUT.key] as? List<*>),
            weight = decodeWeights(root[HealthCategory.WEIGHT.key] as? List<*>),
            bloodPressure = decodeBloodPressures(root[HealthCategory.BLOOD_PRESSURE.key] as? List<*>),
            skinTemp = decodeSkinTemps(root[HealthCategory.SKIN_TEMP.key] as? List<*>),
            tempTrend = decodeTempTrends(root[HealthCategory.TEMP_TREND.key] as? List<*>),
            restHr = decodeRestHrs(root[HealthCategory.REST_HR.key] as? List<*>),
            trainingLoad = decodeTrainingLoads(root[HealthCategory.TRAINING_LOAD.key] as? List<*>),
            vo2Max = decodeVo2Max(root[HealthCategory.VO2_MAX.key] as? List<*>),
            energyScore = decodeEnergyScores(root[HealthCategory.ENERGY_SCORE.key] as? List<*>),
            daytimeSleep = decodeDaytimeSleep(root[HealthCategory.DAYTIME_SLEEP.key] as? List<*>),
            abnormalAlerts = decodeAbnormalAlerts(root[HealthCategory.ABNORMAL_ALERT.key] as? List<*>),
        )
    }

    fun encodeStatsToString(stats: QueueStats): String = buildString(256) {
        append('{')
        var first = true
        for ((key, count) in stats.toCountMap()) {
            PureJson.appendKey(this, key, first = first); append(count)
            first = false
        }
        PureJson.appendKey(this, "bytes", first = first); append(stats.bytes)
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeStats(jsonString: String): QueueStats? = runCatching {
        val o = PureJson.parse(jsonString) as? Map<String, Any?> ?: return null
        QueueStats(
            sleep = o.intOr(HealthCategory.SLEEP.key, 0),
            hr = o.intOr(HealthCategory.HR.key, 0),
            spo2 = o.intOr(HealthCategory.SPO2.key, 0),
            steps = o.intOr(HealthCategory.STEPS.key, 0),
            calories = o.intOr(HealthCategory.CALORIES.key, 0),
            activeStages = o.intOr(HealthCategory.ACTIVE_STAGES.key, 0),
            mhIntensity = o.intOr(HealthCategory.MH_INTENSITY.key, 0),
            validStand = o.intOr(HealthCategory.VALID_STAND.key, 0),
            floors = o.intOr(HealthCategory.FLOORS.key, 0),
            stress = o.intOr(HealthCategory.STRESS.key, 0),
            workouts = o.intOr(HealthCategory.WORKOUT.key, 0),
            weight = o.intOr(HealthCategory.WEIGHT.key, 0),
            bloodPressure = o.intOr(HealthCategory.BLOOD_PRESSURE.key, 0),
            skinTemp = o.intOr(HealthCategory.SKIN_TEMP.key, 0),
            tempTrend = o.intOr(HealthCategory.TEMP_TREND.key, 0),
            restHr = o.intOr(HealthCategory.REST_HR.key, 0),
            trainingLoad = o.intOr(HealthCategory.TRAINING_LOAD.key, 0),
            vo2Max = o.intOr(HealthCategory.VO2_MAX.key, 0),
            energyScore = o.intOr(HealthCategory.ENERGY_SCORE.key, 0),
            daytimeSleep = o.intOr(HealthCategory.DAYTIME_SLEEP.key, 0),
            abnormalAlerts = o.intOr(HealthCategory.ABNORMAL_ALERT.key, 0),
            bytes = o.longOr("bytes", 0L),
        )
    }.getOrNull()

    fun encodeWatermarksToString(watermarks: ImportWatermarks): String = buildString(256) {
        append('{')
        PureJson.appendKey(this, "stageScheme", first = true); append(watermarks.stageScheme)
        for (category in HealthCategory.entries) {
            val value = watermarks[category]
            if (value > 0L || category in watermarks.timestamps) {
                PureJson.appendKey(this, category.key); append(value)
            }
        }
        append('}')
    }

    @Suppress("UNCHECKED_CAST")
    fun decodeWatermarks(jsonString: String?): ImportWatermarks {
        if (jsonString.isNullOrBlank()) return ImportWatermarks()
        return runCatching {
            val o = PureJson.parse(jsonString) as? Map<String, Any?> ?: return ImportWatermarks()
            val scheme = o.intOr("stageScheme", 1)
            val map = LinkedHashMap<HealthCategory, Long>()
            for (category in HealthCategory.entries) {
                if (o.containsKey(category.key)) {
                    map[category] = o.longOr(category.key, 0L)
                }
            }
            ImportWatermarks(stageScheme = scheme, timestamps = map)
        }.getOrDefault(ImportWatermarks())
    }

    // --- Encoders ---

    private fun appendSleep(sb: StringBuilder, records: List<SleepRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "id", first = true); PureJson.appendString(sb, r.id)
            PureJson.appendKey(sb, "bed"); sb.append(r.bedSec)
            PureJson.appendKey(sb, "wake"); sb.append(r.wakeSec)
            PureJson.appendKey(sb, "tzOffsetSec"); sb.append(r.tzOffsetSec)
            PureJson.appendKey(sb, "deep"); sb.append(r.deepMin)
            PureJson.appendKey(sb, "light"); sb.append(r.lightMin)
            PureJson.appendKey(sb, "rem"); sb.append(r.remMin)
            PureJson.appendKey(sb, "wakeMin"); sb.append(r.wakeMin)
            PureJson.appendKey(sb, "sleepMin"); sb.append(r.sleepMin)
            PureJson.appendKey(sb, "wakeCount"); sb.append(r.wakeCount)
            PureJson.appendKey(sb, "efficiency"); sb.append(r.efficiency ?: "null")
            PureJson.appendKey(sb, "stages"); appendStages(sb, r.stages)
            r.hr?.let {
                PureJson.appendKey(sb, "hrAvg"); sb.append(it.avg)
                PureJson.appendKey(sb, "hrMax"); sb.append(it.max)
                PureJson.appendKey(sb, "hrMin"); sb.append(it.min)
            }
            r.spo2?.let {
                PureJson.appendKey(sb, "spo2Avg"); sb.append(it.avg)
                PureJson.appendKey(sb, "spo2Max"); sb.append(it.max)
                PureJson.appendKey(sb, "spo2Min"); sb.append(it.min)
            }
            r.breathAvg?.let { PureJson.appendKey(sb, "breathAvg"); sb.append(it) }
            r.hrv?.let {
                PureJson.appendKey(sb, "hrvAvg"); sb.append(it.avg)
                PureJson.appendKey(sb, "hrvMax"); sb.append(it.max)
                PureJson.appendKey(sb, "hrvMin"); sb.append(it.min)
                PureJson.appendKey(sb, "hrvStd"); sb.append(it.std)
                PureJson.appendKey(sb, "hrvTime"); sb.append(it.timeSec)
            }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendStages(sb: StringBuilder, stages: List<MiSleepStage>) {
        sb.append('[')
        for ((j, s) in stages.withIndex()) {
            if (j > 0) sb.append(',')
            sb.append('[').append(s.startSec).append(',').append(s.endSec).append(',').append(s.miStage).append(']')
        }
        sb.append(']')
    }

    private fun appendSamples(sb: StringBuilder, points: List<SamplePoint>) {
        sb.append('[')
        for ((i, p) in points.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(p.timeSec).append(',').append(p.value.roundToInt()).append(']')
        }
        sb.append(']')
    }

    private fun appendSteps(sb: StringBuilder, records: List<StepRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.count).append(',')
                .append(r.distanceMeters).append(',').append(r.caloriesKcal).append(']')
        }
        sb.append(']')
    }

    private fun appendCalories(sb: StringBuilder, records: List<CalorieRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.caloriesKcal).append(']')
        }
        sb.append(']')
    }

    private fun appendActiveStages(sb: StringBuilder, records: List<ActiveStageRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.startSec).append(',').append(r.endSec).append(',')
                .append(r.type).append(',').append(r.steps).append(',')
                .append(r.distanceMeters).append(',').append(r.caloriesKcal).append(']')
        }
        sb.append(']')
    }

    private fun appendMhIntensity(sb: StringBuilder, records: List<MhIntensityRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(']')
        }
        sb.append(']')
    }

    private fun appendValidStand(sb: StringBuilder, records: List<ValidStandRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.startSec).append(',').append(r.endSec).append(']')
        }
        sb.append(']')
    }

    private fun appendFloors(sb: StringBuilder, records: List<FloorRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.startSec).append(',').append(r.floors).append(']')
        }
        sb.append(']')
    }

    private fun appendStress(sb: StringBuilder, records: List<StressRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.score).append(']')
        }
        sb.append(']')
    }

    private fun appendWorkouts(sb: StringBuilder, records: List<WorkoutRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "id", first = true); PureJson.appendString(sb, r.id)
            PureJson.appendKey(sb, "start"); sb.append(r.startSec)
            PureJson.appendKey(sb, "end"); sb.append(r.endSec)
            PureJson.appendKey(sb, "dur"); sb.append(r.durationSec)
            PureJson.appendKey(sb, "tzOffsetSec"); sb.append(r.tzOffsetSec)
            PureJson.appendKey(sb, "sType"); sb.append(r.samsungExerciseType)
            PureJson.appendKey(sb, "miType"); sb.append(r.miSportType)
            PureJson.appendKey(sb, "proto"); sb.append(r.miProtoType)
            r.distanceMeters?.let { PureJson.appendKey(sb, "dist"); sb.append(it) }
            r.caloriesKcal?.let { PureJson.appendKey(sb, "cal"); sb.append(it) }
            r.totalCaloriesKcal?.let { PureJson.appendKey(sb, "totalCal"); sb.append(it) }
            r.steps?.let { PureJson.appendKey(sb, "steps"); sb.append(it) }
            r.avgHr?.let { PureJson.appendKey(sb, "avgHr"); sb.append(it) }
            r.maxHr?.let { PureJson.appendKey(sb, "maxHr"); sb.append(it) }
            r.minHr?.let { PureJson.appendKey(sb, "minHr"); sb.append(it) }
            r.avgSpeedKmh?.let { PureJson.appendKey(sb, "avgSpd"); sb.append(it) }
            r.maxSpeedKmh?.let { PureJson.appendKey(sb, "maxSpd"); sb.append(it) }
            r.avgPaceSec?.let { PureJson.appendKey(sb, "avgPace"); sb.append(it) }
            r.maxPaceSec?.let { PureJson.appendKey(sb, "maxPace"); sb.append(it) }
            r.avgCadence?.let { PureJson.appendKey(sb, "avgCad"); sb.append(it) }
            r.maxCadence?.let { PureJson.appendKey(sb, "maxCad"); sb.append(it) }
            r.riseHeightMeters?.let { PureJson.appendKey(sb, "rise"); sb.append(it) }
            r.fallHeightMeters?.let { PureJson.appendKey(sb, "fall"); sb.append(it) }
            r.maxHeightMeters?.let { PureJson.appendKey(sb, "maxAlt"); sb.append(it) }
            r.minHeightMeters?.let { PureJson.appendKey(sb, "minAlt"); sb.append(it) }
            r.vo2Max?.let { PureJson.appendKey(sb, "vo2"); sb.append(it) }
            r.poolWidthMeters?.let { PureJson.appendKey(sb, "pool"); sb.append(it) }
            r.strokeCount?.let { PureJson.appendKey(sb, "strokes"); sb.append(it) }
            r.turnCount?.let { PureJson.appendKey(sb, "turns"); sb.append(it) }
            if (r.gpsPoints.isNotEmpty()) {
                PureJson.appendKey(sb, "gps")
                sb.append('[')
                for ((j, p) in r.gpsPoints.withIndex()) {
                    if (j > 0) sb.append(',')
                    sb.append('[').append(p.timeSec).append(',').append(p.lat).append(',').append(p.lon).append(']')
                }
                sb.append(']')
            }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendWeights(sb: StringBuilder, records: List<WeightRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "t", first = true); sb.append(r.timeSec)
            PureJson.appendKey(sb, "w"); sb.append(r.weightKg)
            r.heightCm?.let { PureJson.appendKey(sb, "h"); sb.append(it) }
            r.bmi?.let { PureJson.appendKey(sb, "bmi"); sb.append(it) }
            r.bodyFatRate?.let { PureJson.appendKey(sb, "fatRate"); sb.append(it) }
            r.fatMassKg?.let { PureJson.appendKey(sb, "fatMass"); sb.append(it) }
            r.skeletalMuscleMassKg?.let { PureJson.appendKey(sb, "skelMass"); sb.append(it) }
            r.muscleMassKg?.let { PureJson.appendKey(sb, "musMass"); sb.append(it) }
            r.muscleRate?.let { PureJson.appendKey(sb, "musRate"); sb.append(it) }
            r.bodyWaterMassKg?.let { PureJson.appendKey(sb, "waterMass"); sb.append(it) }
            r.moistureRate?.let { PureJson.appendKey(sb, "waterRate"); sb.append(it) }
            r.fatFreeMassKg?.let { PureJson.appendKey(sb, "ffm"); sb.append(it) }
            r.basalMetabolism?.let { PureJson.appendKey(sb, "bmr"); sb.append(it) }
            r.visceralFat?.let { PureJson.appendKey(sb, "vfa"); sb.append(it) }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendBloodPressures(sb: StringBuilder, records: List<BloodPressureRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.systolic).append(',').append(r.diastolic)
            if (r.pulse != null) sb.append(',').append(r.pulse)
            sb.append(']')
        }
        sb.append(']')
    }

    private fun appendSkinTemps(sb: StringBuilder, records: List<SkinTempRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.skinTempC)
            if (r.bodyTempC != null) sb.append(',').append(r.bodyTempC)
            sb.append(']')
        }
        sb.append(']')
    }

    private fun appendTempTrends(sb: StringBuilder, records: List<TempTrendRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.baseTempC).append(',')
                .append(r.baseLineC).append(',').append(r.diffTempC).append(',').append(r.status).append(']')
        }
        sb.append(']')
    }

    private fun appendRestHrs(sb: StringBuilder, records: List<RestHrRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.bpm).append(']')
        }
        sb.append(']')
    }

    private fun appendTrainingLoads(sb: StringBuilder, records: List<TrainingLoadRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "t", first = true); sb.append(r.timeSec)
            PureJson.appendKey(sb, "wtl"); sb.append(r.wtlSum)
            r.currentDayTl?.let { PureJson.appendKey(sb, "cur"); sb.append(it) }
            r.optimalMin?.let { PureJson.appendKey(sb, "optMin"); sb.append(it) }
            r.optimalMax?.let { PureJson.appendKey(sb, "optMax"); sb.append(it) }
            r.overreaching?.let { PureJson.appendKey(sb, "over"); sb.append(it) }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendVo2Max(sb: StringBuilder, records: List<Vo2MaxRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('[').append(r.timeSec).append(',').append(r.vo2Max).append(']')
        }
        sb.append(']')
    }

    private fun appendEnergyScores(sb: StringBuilder, records: List<EnergyScoreRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "t", first = true); sb.append(r.timeSec)
            PureJson.appendKey(sb, "s"); sb.append(r.score)
            r.state?.let { PureJson.appendKey(sb, "st"); sb.append(it) }
            r.stateValue?.let { PureJson.appendKey(sb, "sv"); sb.append(it) }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendDaytimeSleep(sb: StringBuilder, records: List<DaytimeSleepRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "bed", first = true); sb.append(r.bedSec)
            PureJson.appendKey(sb, "wake"); sb.append(r.wakeSec)
            PureJson.appendKey(sb, "dur"); sb.append(r.durationMin)
            PureJson.appendKey(sb, "tzOffsetSec"); sb.append(r.tzOffsetSec)
            if (r.stages.isNotEmpty()) {
                PureJson.appendKey(sb, "stages"); appendStages(sb, r.stages)
            }
            sb.append('}')
        }
        sb.append(']')
    }

    private fun appendAbnormalAlerts(sb: StringBuilder, records: List<AbnormalAlertRecord>) {
        sb.append('[')
        for ((i, r) in records.withIndex()) {
            if (i > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "type", first = true); PureJson.appendString(sb, r.type)
            PureJson.appendKey(sb, "st"); sb.append(r.startSec)
            PureJson.appendKey(sb, "en"); sb.append(r.endSec)
            r.value?.let { PureJson.appendKey(sb, "v"); sb.append(it) }
            if (r.threshold != 0) {
                PureJson.appendKey(sb, "thr"); sb.append(r.threshold)
            }
            sb.append('}')
        }
        sb.append(']')
    }

    // --- Decoders ---

    @Suppress("UNCHECKED_CAST")
    private fun decodeSleep(arr: List<*>?): List<SleepRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        val out = ArrayList<SleepRecord>(arr.size)
        for (item in arr) {
            val r = item as? Map<String, Any?> ?: continue
            val stages = decodeStages(r["stages"] as? List<*>)
            val hr = if (r["hrAvg"] != null) {
                MetricStats(r.intOr("hrAvg", 0), r.intOr("hrMax", 0), r.intOr("hrMin", 0))
            } else {
                null
            }
            val spo2 = if (r["spo2Avg"] != null) {
                MetricStats(r.intOr("spo2Avg", 0), r.intOr("spo2Max", 0), r.intOr("spo2Min", 0))
            } else {
                null
            }
            val breathAvg = r.intOrNull("breathAvg")
            val wake = r.longOr("wake", 0L)
            val hrv = if (r["hrvAvg"] != null) {
                HrvStats(
                    avg = r.intOr("hrvAvg", 0),
                    max = r.intOr("hrvMax", 0),
                    min = r.intOr("hrvMin", 0),
                    std = r.intOr("hrvStd", 0),
                    timeSec = r.longOr("hrvTime", wake),
                )
            } else {
                null
            }
            out.add(
                SleepRecord(
                    id = r.stringOr("id", ""),
                    bedSec = r.longOr("bed", 0L),
                    wakeSec = wake,
                    tzOffsetSec = r.longOr("tzOffsetSec", 0L),
                    deepMin = r.intOr("deep", 0),
                    lightMin = r.intOr("light", 0),
                    remMin = r.intOr("rem", 0),
                    wakeMin = r.intOr("wakeMin", 0),
                    sleepMin = r.intOr("sleepMin", 0),
                    wakeCount = r.intOr("wakeCount", 0),
                    efficiency = r.intOrNull("efficiency"),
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

    private fun decodeStages(arr: List<*>?): List<MiSleepStage> {
        if (arr.isNullOrEmpty()) return emptyList()
        val out = ArrayList<MiSleepStage>(arr.size)
        for (item in arr) {
            val s = item as? List<*> ?: continue
            if (s.size < 3) continue
            out.add(MiSleepStage(s.longAt(0), s.longAt(1), s.intAt(2)))
        }
        return out
    }

    private fun decodeSamples(arr: List<*>?): List<SamplePoint> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            SamplePoint(row.longAt(0), row.doubleAt(1))
        }
    }

    private fun decodeSteps(arr: List<*>?): List<StepRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 4) return@mapNotNull null
            StepRecord(row.longAt(0), row.intAt(1), row.intAt(2), row.doubleAt(3))
        }
    }

    private fun decodeCalories(arr: List<*>?): List<CalorieRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            CalorieRecord(row.longAt(0), row.doubleAt(1))
        }
    }

    private fun decodeActiveStages(arr: List<*>?): List<ActiveStageRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 6) return@mapNotNull null
            ActiveStageRecord(
                startSec = row.longAt(0),
                endSec = row.longAt(1),
                type = row.intAt(2),
                steps = row.intAt(3),
                distanceMeters = row.intAt(4),
                caloriesKcal = row.intAt(5),
            )
        }
    }

    private fun decodeMhIntensity(arr: List<*>?): List<MhIntensityRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.isEmpty()) return@mapNotNull null
            MhIntensityRecord(row.longAt(0))
        }
    }

    private fun decodeValidStand(arr: List<*>?): List<ValidStandRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            ValidStandRecord(row.longAt(0), row.longAt(1))
        }
    }

    private fun decodeFloors(arr: List<*>?): List<FloorRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            FloorRecord(row.longAt(0), row.intAt(1))
        }
    }

    private fun decodeStress(arr: List<*>?): List<StressRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            StressRecord(row.longAt(0), row.intAt(1))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeWorkouts(arr: List<*>?): List<WorkoutRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            val gpsRaw = r["gps"] as? List<*>
            val gps = if (gpsRaw.isNullOrEmpty()) {
                emptyList()
            } else {
                gpsRaw.mapNotNull { pt ->
                    val row = pt as? List<*> ?: return@mapNotNull null
                    if (row.size < 3) return@mapNotNull null
                    GpsPoint(row.longAt(0), row.floatAt(1), row.floatAt(2))
                }
            }
            WorkoutRecord(
                id = r.stringOr("id", ""),
                startSec = r.longOr("start", 0L),
                endSec = r.longOr("end", 0L),
                durationSec = r.intOr("dur", 0),
                tzOffsetSec = r.longOr("tzOffsetSec", 0L),
                samsungExerciseType = r.intOr("sType", 0),
                miSportType = r.intOr("miType", WorkoutMapper.MI_SPORT_FREE_TRAINING),
                miProtoType = r.intOr("proto", WorkoutMapper.MI_PROTO_FREE_TRAINING),
                distanceMeters = r.intOrNull("dist"),
                caloriesKcal = r.intOrNull("cal"),
                totalCaloriesKcal = r.intOrNull("totalCal"),
                steps = r.intOrNull("steps"),
                avgHr = r.intOrNull("avgHr"),
                maxHr = r.intOrNull("maxHr"),
                minHr = r.intOrNull("minHr"),
                avgSpeedKmh = r.floatOrNull("avgSpd"),
                maxSpeedKmh = r.floatOrNull("maxSpd"),
                avgPaceSec = r.intOrNull("avgPace"),
                maxPaceSec = r.intOrNull("maxPace"),
                avgCadence = r.intOrNull("avgCad"),
                maxCadence = r.intOrNull("maxCad"),
                riseHeightMeters = r.floatOrNull("rise"),
                fallHeightMeters = r.floatOrNull("fall"),
                maxHeightMeters = r.floatOrNull("maxAlt"),
                minHeightMeters = r.floatOrNull("minAlt"),
                vo2Max = r.intOrNull("vo2"),
                poolWidthMeters = r.intOrNull("pool"),
                strokeCount = r.intOrNull("strokes"),
                turnCount = r.intOrNull("turns"),
                gpsPoints = gps,
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeWeights(arr: List<*>?): List<WeightRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            val w = r.floatOrNull("w") ?: return@mapNotNull null
            WeightRecord(
                timeSec = r.longOr("t", 0L),
                weightKg = w,
                heightCm = r.floatOrNull("h"),
                bmi = r.floatOrNull("bmi"),
                bodyFatRate = r.floatOrNull("fatRate"),
                fatMassKg = r.floatOrNull("fatMass"),
                skeletalMuscleMassKg = r.floatOrNull("skelMass"),
                muscleMassKg = r.floatOrNull("musMass"),
                muscleRate = r.floatOrNull("musRate"),
                bodyWaterMassKg = r.floatOrNull("waterMass"),
                moistureRate = r.floatOrNull("waterRate"),
                fatFreeMassKg = r.floatOrNull("ffm"),
                basalMetabolism = r.intOrNull("bmr"),
                visceralFat = r.floatOrNull("vfa"),
            )
        }
    }

    private fun decodeBloodPressures(arr: List<*>?): List<BloodPressureRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 3) return@mapNotNull null
            BloodPressureRecord(
                timeSec = row.longAt(0),
                systolic = row.intAt(1),
                diastolic = row.intAt(2),
                pulse = if (row.size >= 4) (row[3] as? Number)?.toInt() else null,
            )
        }
    }

    private fun decodeSkinTemps(arr: List<*>?): List<SkinTempRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            SkinTempRecord(
                timeSec = row.longAt(0),
                skinTempC = row.floatAt(1),
                bodyTempC = if (row.size >= 3) (row[2] as? Number)?.toFloat() else null,
            )
        }
    }

    private fun decodeTempTrends(arr: List<*>?): List<TempTrendRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 5) return@mapNotNull null
            TempTrendRecord(
                timeSec = row.longAt(0),
                baseTempC = row.floatAt(1),
                baseLineC = row.floatAt(2),
                diffTempC = row.floatAt(3),
                status = row.intAt(4),
            )
        }
    }

    private fun decodeRestHrs(arr: List<*>?): List<RestHrRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            RestHrRecord(row.longAt(0), row.intAt(1))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeTrainingLoads(arr: List<*>?): List<TrainingLoadRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            TrainingLoadRecord(
                timeSec = r.longOr("t", 0L),
                wtlSum = r.intOr("wtl", 0),
                currentDayTl = r.intOrNull("cur"),
                optimalMin = r.intOrNull("optMin"),
                optimalMax = r.intOrNull("optMax"),
                overreaching = r.intOrNull("over"),
            )
        }
    }

    private fun decodeVo2Max(arr: List<*>?): List<Vo2MaxRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val row = item as? List<*> ?: return@mapNotNull null
            if (row.size < 2) return@mapNotNull null
            Vo2MaxRecord(row.longAt(0), row.intAt(1))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeEnergyScores(arr: List<*>?): List<EnergyScoreRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            EnergyScoreRecord(
                timeSec = r.longOr("t", 0L),
                score = r.intOr("s", 0),
                state = r.intOrNull("st"),
                stateValue = r.intOrNull("sv"),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeDaytimeSleep(arr: List<*>?): List<DaytimeSleepRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            DaytimeSleepRecord(
                bedSec = r.longOr("bed", 0L),
                wakeSec = r.longOr("wake", 0L),
                durationMin = r.intOr("dur", 0),
                tzOffsetSec = r.longOr("tzOffsetSec", 0L),
                stages = decodeStages(r["stages"] as? List<*>),
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeAbnormalAlerts(arr: List<*>?): List<AbnormalAlertRecord> {
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.mapNotNull { item ->
            val r = item as? Map<String, Any?> ?: return@mapNotNull null
            val type = r["type"] as? String ?: return@mapNotNull null
            AbnormalAlertRecord(
                type = type,
                startSec = r.longOr("st", 0L),
                endSec = r.longOr("en", 0L),
                value = r.intOrNull("v"),
                threshold = r.intOr("thr", 0),
            )
        }
    }

    // --- Typed accessors ---

    private fun Map<String, Any?>.longOr(key: String, default: Long): Long =
        (this[key] as? Number)?.toLong() ?: default

    private fun Map<String, Any?>.intOr(key: String, default: Int): Int =
        (this[key] as? Number)?.toInt() ?: default

    private fun Map<String, Any?>.intOrNull(key: String): Int? =
        (this[key] as? Number)?.toInt()

    private fun Map<String, Any?>.floatOrNull(key: String): Float? =
        (this[key] as? Number)?.toFloat()

    private fun Map<String, Any?>.stringOr(key: String, default: String): String =
        this[key] as? String ?: default

    private fun List<*>.longAt(index: Int): Long = (this[index] as? Number)?.toLong() ?: 0L
    private fun List<*>.intAt(index: Int): Int = (this[index] as? Number)?.toInt() ?: 0
    private fun List<*>.doubleAt(index: Int): Double = (this[index] as? Number)?.toDouble() ?: 0.0
    private fun List<*>.floatAt(index: Int): Float = (this[index] as? Number)?.toFloat() ?: 0f
}
