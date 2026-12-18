package com.alfred.wearbridge.hook.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.health.AbnormalAlertRecord
import com.alfred.wearbridge.core.health.AbnormalAlertType
import com.alfred.wearbridge.core.health.ActiveStageRecord
import com.alfred.wearbridge.core.health.BloodPressureRecord
import com.alfred.wearbridge.core.health.CalorieRecord
import com.alfred.wearbridge.core.health.DaytimeSleepRecord
import com.alfred.wearbridge.core.health.EnergyScoreRecord
import com.alfred.wearbridge.core.health.FloorRecord
import com.alfred.wearbridge.core.health.MhIntensityRecord
import com.alfred.wearbridge.core.health.RestHrRecord
import com.alfred.wearbridge.core.health.SamplePoint
import com.alfred.wearbridge.core.health.SkinTempRecord
import com.alfred.wearbridge.core.health.SleepAggregator
import com.alfred.wearbridge.core.health.SleepRecord
import com.alfred.wearbridge.core.health.StepRecord
import com.alfred.wearbridge.core.health.StressRecord
import com.alfred.wearbridge.core.health.TempTrendRecord
import com.alfred.wearbridge.core.health.TrainingLoadRecord
import com.alfred.wearbridge.core.health.ValidStandRecord
import com.alfred.wearbridge.core.health.Vo2MaxRecord
import com.alfred.wearbridge.core.health.WeightRecord
import com.alfred.wearbridge.core.health.WorkoutMapper
import com.alfred.wearbridge.core.health.WorkoutRecord
import com.alfred.wearbridge.hook.runtime.HookLog
import com.alfred.wearbridge.hook.runtime.Reflect
import java.lang.reflect.Array as JArray
import java.lang.reflect.Constructor
import kotlin.math.roundToInt

/**
 * Typed reflective client for Mi Health's `FitnessDataRecorderImpl`.
 * Reuses [Reflect] and Kotlin class literals with a shared chunked array uploader so
 * serialization, aggregation, and cloud sync stay native to Mi Health.
 *
 * All newly added recorder calls degrade gracefully across Mi Health versions: if a class,
 * constructor, setter, or recorder method is absent on a user's build, a warning is logged and
 * that category is skipped cleanly without disrupting other categories.
 */
internal class MiHealthRecorderClient(private val loader: ClassLoader) {

    private val longPrim: Class<*> = Long::class.javaPrimitiveType!!
    private val longObj: Class<*> = Long::class.javaObjectType
    private val intPrim: Class<*> = Int::class.javaPrimitiveType!!
    private val intObj: Class<*> = Int::class.javaObjectType
    private val floatPrim: Class<*> = Float::class.javaPrimitiveType!!
    private val floatObj: Class<*> = Float::class.javaObjectType

    fun recordSleep(records: List<SleepRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val builderCls = Reflect.loadClass("$ITEM_PKG.SleepSegmentReport\$Builder", loader)
        val reportCls = Reflect.loadClass("$ITEM_PKG.SleepSegmentReport", loader)
        val stateItemCls = Reflect.loadClass(SLEEP_STATE_ITEM_CLASS, loader)
        val stateItemCtor = Reflect.findConstructorExact(stateItemCls, longPrim, longPrim, intPrim)
        val builderCtor = Reflect.findConstructorExact(builderCls)

        val setSleepState = Reflect.findPublicMethod(builderCls, "setSleepState", List::class.java)
        val build = Reflect.findPublicMethod(builderCls, "build")
        val setTz = Reflect.findPublicMethod(builderCls, "setTzIn15Min", intObj)
        val bedTime = Reflect.findPublicMethod(builderCls, "bedTime", longPrim)
        val wakeupTime = Reflect.findPublicMethod(builderCls, "wakeupTime", longPrim)
        val deviceBedTime = Reflect.findPublicMethod(builderCls, "deviceBedTime", longObj)
        val deviceWakeupTime = Reflect.findPublicMethod(builderCls, "deviceWakeupTime", longObj)
        val deepDur = Reflect.findPublicMethod(builderCls, "deepSleepDuration", intPrim)
        val lightDur = Reflect.findPublicMethod(builderCls, "lightSleepDuration", intPrim)
        val remDur = Reflect.findPublicMethod(builderCls, "remDuration", intPrim)
        val sleepDur = Reflect.findPublicMethod(builderCls, "sleepDuration", intPrim)
        val wakeCount = Reflect.findPublicMethod(builderCls, "setWakeCount", intObj)
        val wakeDur = Reflect.findPublicMethod(builderCls, "setWakeDuration", intObj)
        val efficiency = Reflect.findPublicMethod(builderCls, "sleepEfficiency", intObj)
        val hrMethod = Reflect.findPublicMethod(builderCls, "hr", intPrim, intPrim, intPrim)
        val spo2Method = Reflect.findPublicMethod(builderCls, "spo2", intPrim, intPrim, intPrim)
        val breathMethod = Reflect.findPublicMethod(builderCls, "avgBreathRate", intPrim)
        val hrvMethod = Reflect.findPublicMethod(
            builderCls,
            "hrv",
            longObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
            intObj,
        )

        val reports = ArrayList<Any>(records.size)
        for (r in records) {
            val builder = builderCtor.newInstance()
            val tzIn15Min = ((if (r.tzOffsetSec != 0L) r.tzOffsetSec else tzOffsetSec.toLong()) / 900L).toInt()
            setTz.invoke(builder, tzIn15Min)
            bedTime.invoke(builder, r.bedSec)
            wakeupTime.invoke(builder, r.wakeSec)
            deviceBedTime.invoke(builder, r.bedSec)
            deviceWakeupTime.invoke(builder, r.wakeSec)
            deepDur.invoke(builder, r.deepMin)
            lightDur.invoke(builder, r.lightMin)
            remDur.invoke(builder, r.remMin)
            sleepDur.invoke(builder, r.sleepMin)
            wakeCount.invoke(builder, r.wakeCount)
            wakeDur.invoke(builder, r.wakeMin)
            r.efficiency?.let { efficiency.invoke(builder, it) }
            r.hr?.let { hrMethod.invoke(builder, it.avg, it.max, it.min) }
            r.spo2?.let { spo2Method.invoke(builder, it.avg, it.max, it.min) }
            r.breathAvg?.let { breathMethod.invoke(builder, it) }
            r.hrv?.let { hrv ->
                hrvMethod.invoke(
                    builder,
                    hrv.timeSec,
                    hrv.avg,
                    hrv.min,
                    hrv.max,
                    null,
                    null,
                    hrv.std,
                    null,
                    null,
                    null,
                    null,
                )
            }
            val stageItems = ArrayList<Any>(r.stages.size)
            for (s in r.stages) {
                stageItems.add(stateItemCtor.newInstance(s.startSec, s.endSec, s.miStage))
            }
            setSleepState.invoke(builder, stageItems)
            val built = build.invoke(builder)
                ?: throw IllegalStateException("SleepSegmentReport.Builder.build() returned null")
            reports.add(built)
        }

        val recorder = recorderInstance()
        val arrayCls = JArray.newInstance(reportCls, 0).javaClass
        val method = Reflect.findPublicMethod(
            recorder.javaClass,
            "recordSleepSegment",
            String::class.java,
            intPrim,
            arrayCls,
        )
        val arg = JArray.newInstance(reportCls, reports.size)
        reports.forEachIndexed { i, v -> JArray.set(arg, i, v) }
        val ok = method.invoke(recorder, SID, tzOffsetSec, arg) as? Boolean == true
        if (!ok) throw IllegalStateException("recordSleepSegment returned false")
        return reports.size
    }

    fun recordHr(records: List<SamplePoint>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.HrItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, intPrim)
        return recordChunked("recordDailyHr", cls, records, tzOffsetSec) { p ->
            ctor.newInstance(p.timeSec, p.value.roundToInt())
        }
    }

    fun recordSpo2(records: List<SamplePoint>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.Spo2Item", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, intPrim)
        return recordChunked("recordDailySpo2", cls, records, tzOffsetSec) { p ->
            ctor.newInstance(p.timeSec, p.value.roundToInt())
        }
    }

    fun recordSteps(records: List<StepRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.StepItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, intPrim, intPrim, floatPrim)
        return recordChunked("recordStep", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.timeSec, r.count, r.distanceMeters, r.caloriesKcal.toFloat())
        }
    }

    fun recordActiveStages(records: List<ActiveStageRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.ActiveStageItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, longPrim, intPrim, intObj, intPrim, intPrim)
        return recordChunked("recordActiveStage", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.startSec, r.endSec, r.type, r.steps, r.distanceMeters, r.caloriesKcal)
        }
    }

    fun recordMhIntensity(records: List<MhIntensityRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.MHStrengthItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim)
        return recordChunked("recordMHStrength", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.timeSec)
        }
    }

    fun recordValidStand(records: List<ValidStandRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.ValidStandItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, longPrim)
        return recordChunked("recordValidStand", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.startSec, r.endSec)
        }
    }

    /** Dedicated `recordFloors` exists from Mi Health 3.61 onward; gracefully skipped on older builds. */
    fun recordFloors(records: List<FloorRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.FloorsItem", loader) ?: run {
            HookLog.i("WARN: FloorsItem not found in Mi Health; skipping floors")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, intPrim) ?: run {
            HookLog.i("WARN: FloorsItem(long,int) constructor not found; skipping floors")
            return 0
        }
        return recordChunked(
            recorderMethod = "recordFloors",
            itemCls = cls,
            items = records,
            tzOffsetSec = tzOffsetSec,
            optionalMethod = true,
        ) { r ->
            ctor.newInstance(r.startSec, r.floors)
        }
    }

    fun recordCalories(records: List<CalorieRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.CaloriesItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, floatPrim)
        return recordChunked("recordCalorie", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.timeSec, r.caloriesKcal.toFloat())
        }
    }

    fun recordStress(records: List<StressRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClass("$ITEM_PKG.StressItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, intPrim)
        return recordChunked("recordDailyStress", cls, records, tzOffsetSec) { r ->
            ctor.newInstance(r.timeSec, r.score)
        }
    }

    // --- Expanded health bridge recorders (gracefully defensive across Mi Health versions) ---

    fun recordWorkouts(records: List<WorkoutRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val dataIdCls = Reflect.loadClassOrNull(FITNESS_DATA_ID_CLASS, loader)
        val idBuilderCls = Reflect.loadClassOrNull("$FITNESS_DATA_ID_CLASS\$Builder", loader)
        val reportCls = Reflect.loadClassOrNull(SPORT_BASIC_REPORT_CLASS, loader)
        if (dataIdCls == null || idBuilderCls == null || reportCls == null) {
            HookLog.i("WARN: SportBasicReport or FitnessDataId not found in Mi Health; skipping workouts")
            return 0
        }
        val idBuilderCtor = findPublicConstructorOrNull(idBuilderCls)
        val reportCtor = findPublicConstructorOrNull(reportCls, dataIdCls)
        if (idBuilderCtor == null || reportCtor == null) {
            HookLog.i("WARN: SportBasicReport/FitnessDataId.Builder constructor mismatch; skipping workouts")
            return 0
        }

        val recorder = recorderInstance()
        val recordMethod = Reflect.findPublicMethodOrNull(
            recorder.javaClass,
            "recordSportReport",
            String::class.java,
            intPrim,
            reportCls,
        ) ?: run {
            HookLog.i("WARN: FitnessDataRecorder.recordSportReport not found; skipping workouts")
            return 0
        }

        var written = 0
        for (r in records) {
            val tzSec = if (r.tzOffsetSec != 0L) r.tzOffsetSec.toInt() else tzOffsetSec
            val tzIn15Min = tzSec / 900
            val dataId = buildFitnessDataId(
                builderCtor = idBuilderCtor,
                fileType = 1,
                version = 2,
                dataType = 1,
                tzIn15Min = tzIn15Min,
                timeSec = r.startSec,
                sportType = r.miProtoType,
            ) ?: continue

            val report = reportCtor.newInstance(dataId)
            invokeOptionalSetter(report, "setSportType", intPrim, r.miSportType)
            invokeOptionalSetter(report, "setStartTime", longPrim, r.startSec)
            invokeOptionalSetter(report, "setEndTime", longPrim, r.endSec)
            invokeOptionalSetter(report, "setDuration", intPrim, r.durationSec)
            invokeOptionalSetter(report, "setDistance", intObj, r.distanceMeters)
            invokeOptionalSetter(report, "setCalories", intObj, r.caloriesKcal)
            invokeOptionalSetter(report, "setTotalCal", intObj, r.totalCaloriesKcal)
            invokeOptionalSetter(report, "setSteps", intObj, r.steps)
            invokeOptionalSetter(report, "setAvgHr", intObj, r.avgHr)
            invokeOptionalSetter(report, "setMaxHr", intObj, r.maxHr)
            invokeOptionalSetter(report, "setMinHr", intObj, r.minHr)
            invokeOptionalSetter(report, "setAvgSpeed", floatObj, r.avgSpeedKmh)
            invokeOptionalSetter(report, "setMaxSpeed", floatObj, r.maxSpeedKmh)
            invokeOptionalSetter(report, "setAvgPace", intObj, r.avgPaceSec)
            invokeOptionalSetter(report, "setMaxPace", intObj, r.maxPaceSec)
            invokeOptionalSetter(report, "setAvgCadence", intObj, r.avgCadence)
            invokeOptionalSetter(report, "setMaxCadence", intObj, r.maxCadence)
            invokeOptionalSetter(report, "setRiseHeight", floatObj, r.riseHeightMeters)
            invokeOptionalSetter(report, "setFallHeight", floatObj, r.fallHeightMeters)
            invokeOptionalSetter(report, "setMaxHeight", floatObj, r.maxHeightMeters)
            invokeOptionalSetter(report, "setMinHeight", floatObj, r.minHeightMeters)
            invokeOptionalSetter(report, "setVo2max", intObj, r.vo2Max)
            invokeOptionalSetter(report, "setPoolWidth", intObj, r.poolWidthMeters)
            invokeOptionalSetter(report, "setStrokeCount", intObj, r.strokeCount)
            invokeOptionalSetter(report, "setTurnCount", intObj, r.turnCount)

            val ok = recordMethod.invoke(recorder, SID, tzSec, report) as? Boolean == true
            if (ok) {
                written++
                if (r.gpsPoints.size >= 2) {
                    recordWorkoutGpsSafely(recorder, dataIdCls, idBuilderCtor, r, tzIn15Min)
                }
            } else {
                HookLog.i("WARN: recordSportReport returned false for workout ${r.id}")
            }
        }
        return written
    }

    private fun recordWorkoutGpsSafely(
        recorder: Any,
        dataIdCls: Class<*>,
        idBuilderCtor: Constructor<*>,
        workout: WorkoutRecord,
        tzIn15Min: Int,
    ) {
        try {
            val headerCls = Reflect.loadClassOrNull(FITNESS_DATA_HEADER_CLASS, loader) ?: return
            val companion = Reflect.getStaticObjectField(headerCls, "Companion") ?: return
            val toHeader = Reflect.findPublicMethodOrNull(
                companion.javaClass,
                "toDataHeaderBytes",
                dataIdCls,
                ByteArray::class.java,
            ) ?: return
            val recordFds = Reflect.findPublicMethodOrNull(
                recorder.javaClass,
                "recordFDSData",
                String::class.java,
                dataIdCls,
                ByteArray::class.java,
            ) ?: return

            val gpsDataId = buildFitnessDataId(
                builderCtor = idBuilderCtor,
                fileType = 2,
                version = 1,
                dataType = 1,
                tzIn15Min = tzIn15Min,
                timeSec = workout.startSec,
                sportType = workout.miProtoType,
            ) ?: return

            val headerBytes = toHeader.invoke(companion, gpsDataId, WorkoutMapper.GPS_DATA_VALID_BYTES)
                as? ByteArray ?: return
            val payload = WorkoutMapper.encodeGpsFdsPayload(headerBytes, workout.gpsPoints)
            val ok = recordFds.invoke(recorder, SID, gpsDataId, payload) as? Boolean == true
            if (!ok) {
                HookLog.i("WARN: recordFDSData(gps) returned false for workout ${workout.id}")
            }
        } catch (t: Throwable) {
            HookLog.i("WARN: GPS FDS write skipped for workout ${workout.id}: ${t.message ?: t}")
        }
    }

    private fun buildFitnessDataId(
        builderCtor: Constructor<*>,
        fileType: Int,
        version: Int,
        dataType: Int,
        tzIn15Min: Int,
        timeSec: Long,
        sportType: Int,
    ): Any? = try {
        val builder = builderCtor.newInstance()
        invokeOptionalSetter(builder, "setFileType", intPrim, fileType)
        invokeOptionalSetter(builder, "setVersion", intPrim, version)
        invokeOptionalSetter(builder, "setDataType", intPrim, dataType)
        invokeOptionalSetter(builder, "setTzIn15Min", intPrim, tzIn15Min)
        invokeOptionalSetter(builder, "setTimeStamp", longPrim, timeSec)
        invokeOptionalSetter(builder, "setSportType", intPrim, sportType)
        Reflect.findPublicMethod(builder.javaClass, "build").invoke(builder)
    } catch (t: Throwable) {
        HookLog.i("WARN: FitnessDataId.Builder failed: ${t.message ?: t}")
        null
    }

    fun recordWeights(records: List<WeightRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.WeightItem", loader) ?: run {
            HookLog.i("WARN: WeightItem not found in Mi Health; skipping weight")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, floatPrim, floatObj) ?: run {
            HookLog.i("WARN: WeightItem(long,float,Float) constructor not found; skipping weight")
            return 0
        }
        return recordChunked("recordWeight", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            val item = ctor.newInstance(r.timeSec, r.weightKg, r.bmi)
            invokeOptionalSetter(item, "setBodyFatRate", floatObj, r.bodyFatRate)
            invokeOptionalSetter(item, "setFatMass", floatObj, r.fatMassKg)
            invokeOptionalSetter(item, "setSkeletalMuscleMass", floatObj, r.skeletalMuscleMassKg)
            invokeOptionalSetter(item, "setMuscleMass", floatObj, r.muscleMassKg)
            invokeOptionalSetter(item, "setMuscleRate", floatObj, r.muscleRate)
            invokeOptionalSetter(item, "setBodyMoistureMass", floatObj, r.bodyWaterMassKg)
            invokeOptionalSetter(item, "setMoistureRate", floatObj, r.moistureRate)
            invokeOptionalSetter(item, "setFatFreeBody", floatObj, r.fatFreeMassKg)
            invokeOptionalSetter(item, "setBasalMetabolism", intObj, r.basalMetabolism)
            invokeOptionalSetter(item, "setVisceralFat", floatObj, r.visceralFat)
            item
        }
    }

    fun recordBloodPressures(records: List<BloodPressureRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.BloodPressureItem", loader) ?: run {
            HookLog.i("WARN: BloodPressureItem not found in Mi Health; skipping bloodPressure")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, intPrim, intPrim) ?: run {
            HookLog.i("WARN: BloodPressureItem(long,int,int) constructor not found; skipping bloodPressure")
            return 0
        }
        return recordChunked("recordBloodPressure", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            val item = ctor.newInstance(r.timeSec, r.systolic, r.diastolic)
            invokeOptionalSetter(item, "setPulse", intObj, r.pulse)
            item
        }
    }

    fun recordSkinTemps(records: List<SkinTempRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.TemperatureItem", loader) ?: run {
            HookLog.i("WARN: TemperatureItem not found in Mi Health; skipping skinTemp")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, floatObj, floatObj) ?: run {
            HookLog.i("WARN: TemperatureItem(long,Float,Float) constructor not found; skipping skinTemp")
            return 0
        }
        return recordChunked("recordTemperatureItem", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            ctor.newInstance(r.timeSec, r.skinTempC, r.bodyTempC)
        }
    }

    fun recordTempTrends(records: List<TempTrendRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.TemperatureTrendItem", loader) ?: run {
            HookLog.i("WARN: TemperatureTrendItem not found in Mi Health; skipping tempTrend")
            return 0
        }
        val ctor = findPublicConstructorOrNull(
            cls,
            longPrim,
            floatPrim,
            floatPrim,
            floatPrim,
            intPrim,
        ) ?: run {
            HookLog.i("WARN: TemperatureTrendItem constructor not found; skipping tempTrend")
            return 0
        }
        return recordChunked("recordTemperatureTrendItem", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            ctor.newInstance(r.timeSec, r.baseTempC, r.baseLineC, r.diffTempC, r.status)
        }
    }

    fun recordRestHrs(records: List<RestHrRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.RestHrItem", loader) ?: run {
            HookLog.i("WARN: RestHrItem not found in Mi Health; skipping restHr")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, intPrim) ?: run {
            HookLog.i("WARN: RestHrItem(long,int) constructor not found; skipping restHr")
            return 0
        }
        return recordChunked("recordRestHr", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            ctor.newInstance(r.timeSec, r.bpm)
        }
    }

    fun recordTrainingLoads(records: List<TrainingLoadRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.TrainingLoadItem", loader) ?: run {
            HookLog.i("WARN: TrainingLoadItem not found in Mi Health; skipping trainingLoad")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, intPrim) ?: run {
            HookLog.i("WARN: TrainingLoadItem(long,int) constructor not found; skipping trainingLoad")
            return 0
        }
        return recordChunked("recordTrainingLoad", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            val item = ctor.newInstance(r.timeSec, r.wtlSum)
            invokeOptionalSetter(item, "setCurrentDayTL", intObj, r.currentDayTl)
            invokeOptionalSetter(item, "setWtlSumOptimalMin", intObj, r.optimalMin)
            invokeOptionalSetter(item, "setWtlSumOptimalMax", intObj, r.optimalMax)
            invokeOptionalSetter(item, "setWtlSumOverreaching", intObj, r.overreaching)
            item
        }
    }

    fun recordVo2Max(records: List<Vo2MaxRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.Vo2MaxItem", loader) ?: run {
            HookLog.i("WARN: Vo2MaxItem not found in Mi Health; skipping vo2Max")
            return 0
        }
        val ctor = findPublicConstructorOrNull(cls, longPrim, intPrim) ?: run {
            HookLog.i("WARN: Vo2MaxItem(long,int) constructor not found; skipping vo2Max")
            return 0
        }
        // Exact Mi Health method name uses digit zero: `recordV02max`.
        return recordChunked("recordV02max", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            ctor.newInstance(r.timeSec, r.vo2Max)
        }
    }

    fun recordEnergyScores(records: List<EnergyScoreRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val cls = Reflect.loadClassOrNull("$ITEM_PKG.EnergyItem", loader) ?: run {
            HookLog.i("WARN: EnergyItem not found in Mi Health; skipping energyScore")
            return 0
        }
        val ctor4 = findPublicConstructorOrNull(cls, longPrim, intPrim, intObj, intObj)
        val ctor2 = findPublicConstructorOrNull(cls, longPrim, intPrim)
        if (ctor4 == null && ctor2 == null) {
            HookLog.i("WARN: EnergyItem constructor not found; skipping energyScore")
            return 0
        }
        return recordChunked("recordDailyEnergy", cls, records, tzOffsetSec, optionalMethod = true) { r ->
            if (ctor4 != null) {
                ctor4.newInstance(r.timeSec, r.score, r.state, r.stateValue)
            } else {
                ctor2!!.newInstance(r.timeSec, r.score)
            }
        }
    }

    fun recordDaytimeSleep(records: List<DaytimeSleepRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val reportCls = Reflect.loadClassOrNull("$ITEM_PKG.DayNightSleepReport", loader)
        val stateItemCls = Reflect.loadClassOrNull(SLEEP_STATE_ITEM_CLASS, loader)
        if (reportCls == null || stateItemCls == null) {
            HookLog.i("WARN: DayNightSleepReport or SleepStateItem not found; skipping daytimeSleep")
            return 0
        }
        val reportCtor = findPublicConstructorOrNull(reportCls, longPrim, intPrim)
        val stateCtor = findPublicConstructorOrNull(stateItemCls, longPrim, longPrim, intPrim)
        if (reportCtor == null || stateCtor == null) {
            HookLog.i("WARN: DayNightSleepReport constructor mismatch; skipping daytimeSleep")
            return 0
        }
        val byTz = records.groupBy { r ->
            if (r.tzOffsetSec != 0L) r.tzOffsetSec.toInt() else tzOffsetSec
        }
        var total = 0
        for ((groupTzSec, groupRecords) in byTz) {
            val tzIn15Min = groupTzSec / 900
            total += recordChunked(
                "recordDaytimeSleep",
                reportCls,
                groupRecords,
                groupTzSec,
                optionalMethod = true,
            ) { r ->
                val report = reportCtor.newInstance(r.wakeSec, tzIn15Min)
                invokeOptionalSetter(report, "setBedTime", longPrim, r.bedSec)
                invokeOptionalSetter(report, "setWakeUpTime", longPrim, r.wakeSec)
                invokeOptionalSetter(report, "setSleepDuration", intPrim, r.durationMin)
                val stageList = ArrayList<Any>(maxOf(1, r.stages.size))
                if (r.stages.isNotEmpty()) {
                    for (s in r.stages) {
                        stageList.add(stateCtor.newInstance(s.startSec, s.endSec, s.miStage))
                    }
                } else {
                    stageList.add(stateCtor.newInstance(r.bedSec, r.wakeSec, SleepAggregator.MI_LIGHT))
                }
                invokeOptionalSetter(report, "setSleepItems", List::class.java, stageList)
                report
            }
        }
        return total
    }

    fun recordAbnormalAlerts(records: List<AbnormalAlertRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        var total = 0

        val stressAlerts = records.filter { it.type == AbnormalAlertType.STRESS }
        val hrHighAlerts = records.filter { it.type == AbnormalAlertType.HR_HIGH }
        val hrLowAlerts = records.filter { it.type == AbnormalAlertType.HR_LOW }
        val afibAlerts = records.filter { it.type == AbnormalAlertType.AFIB }

        if (stressAlerts.isNotEmpty() || hrHighAlerts.isNotEmpty() || hrLowAlerts.isNotEmpty()) {
            val segCls = Reflect.loadClassOrNull("$ITEM_PKG.AbnormalRecordItem", loader)
                ?: Reflect.loadClassOrNull("$ITEM_PKG.SegmentItem", loader)
            val segCtor = segCls?.let {
                findPublicConstructorOrNull(it, longPrim, longPrim, List::class.java, intPrim)
            }
            val itemCls = Reflect.loadClassOrNull("$ITEM_PKG.AbnormalItem", loader)
            val itemCtor = itemCls?.let { findPublicConstructorOrNull(it, longPrim, intPrim) }

            if (segCls == null || segCtor == null) {
                HookLog.i("WARN: AbnormalRecordItem not found in Mi Health; skipping stress/HR alerts")
            } else {
                val buildSeg: (AbnormalAlertRecord) -> Any = { r ->
                    val points = if (r.value != null && itemCtor != null) {
                        listOf(itemCtor.newInstance(r.startSec, r.value))
                    } else {
                        null
                    }
                    segCtor.newInstance(r.startSec, r.endSec, points, r.threshold)
                }
                if (stressAlerts.isNotEmpty()) {
                    total += recordChunked(
                        "recordAbnormalStress",
                        segCls,
                        stressAlerts,
                        tzOffsetSec,
                        optionalMethod = true,
                        toItem = buildSeg,
                    )
                }
                if (hrHighAlerts.isNotEmpty()) {
                    total += recordChunked(
                        "recordAbnormalHrHigh",
                        segCls,
                        hrHighAlerts,
                        tzOffsetSec,
                        optionalMethod = true,
                        toItem = buildSeg,
                    )
                }
                if (hrLowAlerts.isNotEmpty()) {
                    total += recordChunked(
                        "recordAbnormalHrLow",
                        segCls,
                        hrLowAlerts,
                        tzOffsetSec,
                        optionalMethod = true,
                        toItem = buildSeg,
                    )
                }
            }
        }

        if (afibAlerts.isNotEmpty()) {
            val fibCls = Reflect.loadClassOrNull("$ITEM_PKG.AbnormalFibItem", loader)
            val fibCtor = fibCls?.let { findPublicConstructorOrNull(it, longPrim, longPrim) }
            if (fibCls == null || fibCtor == null) {
                HookLog.i("WARN: AbnormalFibItem not found in Mi Health; skipping afib alerts")
            } else {
                total += recordChunked(
                    "recordAbnormalFib",
                    fibCls,
                    afibAlerts,
                    tzOffsetSec,
                    optionalMethod = true,
                ) { r ->
                    fibCtor.newInstance(r.startSec, r.endSec)
                }
            }
        }

        return total
    }

    fun deleteDynamicStages(times: List<Long>): Int {
        if (times.isEmpty()) return 0
        val itemCls = Reflect.loadClass("$ITEM_PKG.ActiveStageItem", loader)
        val dailyCls = Reflect.loadClass("$ITEM_PKG.DailyRecordItem", loader)
        val ctor = Reflect.findPublicConstructor(itemCls, longPrim, longPrim, intPrim, intObj, intPrim, intPrim)
        val setSid = Reflect.findPublicMethod(dailyCls, "setSid", String::class.java)
        val recorder = recorderInstance()
        val arrayCls = JArray.newInstance(dailyCls, 0).javaClass
        val deleteMethod = Reflect.findPublicMethod(
            recorder.javaClass,
            "deleteDailyItems",
            String::class.java,
            arrayCls,
        )

        var offset = 0
        while (offset < times.size) {
            val size = minOf(CHUNK_SIZE, times.size - offset)
            val arg = JArray.newInstance(dailyCls, size)
            for (i in 0 until size) {
                val t = times[offset + i]
                val item = ctor.newInstance(t, t + 60L, 3, 0, 0, 0)
                setSid.invoke(item, SID)
                JArray.set(arg, i, item)
            }
            val ok = deleteMethod.invoke(recorder, "dynamic", arg) as? Boolean == true
            if (!ok) throw IllegalStateException("deleteDailyItems(dynamic) returned false")
            offset += size
        }
        return times.size
    }

    private fun <T> recordChunked(
        recorderMethod: String,
        itemCls: Class<*>,
        items: List<T>,
        tzOffsetSec: Int,
        optionalMethod: Boolean = false,
        toItem: (T) -> Any,
    ): Int {
        val recorder = recorderInstance()
        val arrayCls = JArray.newInstance(itemCls, 0).javaClass
        val method = if (optionalMethod) {
            Reflect.findPublicMethodOrNull(
                recorder.javaClass,
                recorderMethod,
                String::class.java,
                intPrim,
                arrayCls,
            ) ?: run {
                HookLog.i("WARN: FitnessDataRecorder.$recorderMethod(${itemCls.simpleName}[]) not found; skipping")
                return 0
            }
        } else {
            Reflect.findPublicMethod(
                recorder.javaClass,
                recorderMethod,
                String::class.java,
                intPrim,
                arrayCls,
            )
        }

        var total = 0
        var offset = 0
        while (offset < items.size) {
            val size = minOf(CHUNK_SIZE, items.size - offset)
            val arg = JArray.newInstance(itemCls, size)
            for (i in 0 until size) {
                JArray.set(arg, i, toItem(items[offset + i]))
            }
            val ok = method.invoke(recorder, SID, tzOffsetSec, arg) as? Boolean == true
            if (!ok) throw IllegalStateException("$recorderMethod returned false")
            total += size
            offset += size
        }
        return total
    }

    private fun invokeOptionalSetter(
        target: Any,
        methodName: String,
        paramType: Class<*>,
        value: Any?,
    ) {
        if (value == null) return
        val method = Reflect.findPublicMethodOrNull(target.javaClass, methodName, paramType)
        if (method == null) {
            HookLog.i("WARN: ${target.javaClass.simpleName}.$methodName(${paramType.simpleName}) not found")
            return
        }
        try {
            method.invoke(target, value)
        } catch (t: Throwable) {
            HookLog.i("WARN: ${target.javaClass.simpleName}.$methodName failed: ${t.message ?: t}")
        }
    }

    private fun findPublicConstructorOrNull(
        clazz: Class<*>,
        vararg parameterTypes: Class<*>,
    ): Constructor<*>? = try {
        Reflect.findPublicConstructor(clazz, *parameterTypes)
    } catch (_: Throwable) {
        null
    }

    private fun recorderInstance(): Any {
        val implCls = Reflect.loadClass(RECORDER_CLASS, loader)
        val companion = Reflect.getStaticObjectField(implCls, "Companion")
            ?: throw IllegalStateException("FitnessDataRecorderImpl.Companion is null")
        return Reflect.callMethod(companion, "getInstance")
            ?: throw IllegalStateException("FitnessDataRecorderImpl.getInstance() returned null")
    }

    companion object {
        private const val ITEM_PKG = "com.xiaomi.fit.fitness.export.data.item"
        private const val SLEEP_STATE_ITEM_CLASS = "com.xiaomi.fit.data.common.data.daily.SleepStateItem"
        private const val FITNESS_DATA_ID_CLASS = "com.xiaomi.fit.data.common.data.mi.FitnessDataId"
        private const val FITNESS_DATA_HEADER_CLASS = "com.xiaomi.fit.data.common.data.mi.FitnessDataHeader"
        private const val SPORT_BASIC_REPORT_CLASS = "com.xiaomi.fit.data.common.data.sport.SportBasicReport"
        private const val RECORDER_CLASS = "com.xiaomi.fit.fitness.impl.FitnessDataRecorderImpl"
        private const val SID = HealthBridgeContract.DEVICE_SID
        private const val CHUNK_SIZE = 1000
    }
}
