package com.alfred.wearbridge.hook.health

import com.alfred.wearbridge.core.contract.HealthBridgeContract
import com.alfred.wearbridge.core.health.ActiveStageRecord
import com.alfred.wearbridge.core.health.CalorieRecord
import com.alfred.wearbridge.core.health.FloorRecord
import com.alfred.wearbridge.core.health.MhIntensityRecord
import com.alfred.wearbridge.core.health.SamplePoint
import com.alfred.wearbridge.core.health.SleepRecord
import com.alfred.wearbridge.core.health.StepRecord
import com.alfred.wearbridge.core.health.StressRecord
import com.alfred.wearbridge.core.health.ValidStandRecord
import com.alfred.wearbridge.hook.runtime.Reflect
import java.lang.reflect.Array as JArray
import kotlin.math.roundToInt

/**
 * Typed reflective client for Mi Health's `FitnessDataRecorderImpl`.
 * Reuses [Reflect] and Kotlin class literals (zero Java boxed-type warnings) with a shared
 * chunked array uploader so serialization, aggregation, and cloud sync stay native to Mi Health.
 */
internal class MiHealthRecorderClient(private val loader: ClassLoader) {

    private val longPrim: Class<*> = Long::class.javaPrimitiveType!!
    private val longObj: Class<*> = Long::class.javaObjectType
    private val intPrim: Class<*> = Int::class.javaPrimitiveType!!
    private val intObj: Class<*> = Int::class.javaObjectType
    private val floatPrim: Class<*> = Float::class.javaPrimitiveType!!

    fun recordSleep(records: List<SleepRecord>, tzOffsetSec: Int): Int {
        if (records.isEmpty()) return 0
        val builderCls = Reflect.loadClass("$ITEM_PKG.SleepSegmentReport\$Builder", loader)
        val reportCls = Reflect.loadClass("$ITEM_PKG.SleepSegmentReport", loader)
        val stateItemCls = Reflect.loadClass(
            "com.xiaomi.fit.data.common.data.daily.SleepStateItem",
            loader,
        )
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
        val cls = Reflect.loadClass("$ITEM_PKG.FloorsItem", loader)
        val ctor = Reflect.findPublicConstructor(cls, longPrim, intPrim)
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
            ) ?: return 0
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

    private fun recorderInstance(): Any {
        val implCls = Reflect.loadClass(RECORDER_CLASS, loader)
        val companion = Reflect.getStaticObjectField(implCls, "Companion")
            ?: throw IllegalStateException("FitnessDataRecorderImpl.Companion is null")
        return Reflect.callMethod(companion, "getInstance")
            ?: throw IllegalStateException("FitnessDataRecorderImpl.getInstance() returned null")
    }

    companion object {
        private const val ITEM_PKG = "com.xiaomi.fit.fitness.export.data.item"
        private const val RECORDER_CLASS = "com.xiaomi.fit.fitness.impl.FitnessDataRecorderImpl"
        private const val SID = HealthBridgeContract.DEVICE_SID
        private const val CHUNK_SIZE = 1000
    }
}
