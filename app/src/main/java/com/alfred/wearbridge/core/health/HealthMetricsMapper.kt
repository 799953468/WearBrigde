package com.alfred.wearbridge.core.health

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure JVM-testable validators and mappers for Weight/BIA, Blood Pressure, Skin Temperature,
 * Temperature Trend, Resting HR, Training Load, VO2 Max, Energy Score, and Abnormal Health Alerts.
 */
object HealthMetricsMapper {
    private const val SEC_MS = 1000L

    private val WEIGHT_RANGE = 10.0..400.0
    private val HEIGHT_RANGE = 50.0..260.0
    private val PERCENT_RANGE = 0.5..95.0
    private val SYSTOLIC_RANGE = 40..300
    private val DIASTOLIC_RANGE = 20..200
    private val PULSE_RANGE = 20..250
    private val SKIN_TEMP_RANGE = 20.0..45.0
    private val REST_HR_RANGE = 25..200
    private val VO2_MAX_RANGE = 10..100
    private val ENERGY_SCORE_RANGE = 0..100

    /**
     * Normalizes a Samsung Health `com_samsung_health_weight` row into a Mi Health [WeightRecord].
     * Automatically derives BMI from `weight` + `height` when Samsung's `bmi` column is null,
     * and computes `moistureRate` from `total__body__water / weight * 100`.
     */
    @Suppress("LongParameterList")
    fun buildWeightRecord(
        startMs: Long,
        weightKg: Double?,
        heightCm: Double? = null,
        bmi: Double? = null,
        bodyFatPercent: Double? = null,
        bodyFatMassKg: Double? = null,
        skeletalMusclePercent: Double? = null,
        skeletalMuscleMassKg: Double? = null,
        muscleMassKg: Double? = null,
        totalBodyWaterKg: Double? = null,
        fatFreeMassKg: Double? = null,
        basalMetabolicRate: Double? = null,
        visceralFatLevel: Double? = null,
    ): WeightRecord? {
        if (startMs <= 0L || weightKg == null || weightKg.isNaN() || weightKg !in WEIGHT_RANGE) {
            return null
        }
        val validHeight = heightCm?.takeIf { !it.isNaN() && it in HEIGHT_RANGE }
        val resolvedBmi = bmi?.takeIf { !it.isNaN() && it in 8.0..100.0 }
            ?: validHeight?.let { h ->
                val hm = h / 100.0
                weightKg / (hm * hm)
            }
        val validWater = totalBodyWaterKg?.takeIf { !it.isNaN() && it in 5.0..weightKg }
        val moistureRate = validWater?.let { (it / weightKg) * 100.0 }?.takeIf { it in PERCENT_RANGE }

        val validSkelMass = skeletalMuscleMassKg?.takeIf { !it.isNaN() && it in 2.0..weightKg }
        val validMuscleMass = muscleMassKg?.takeIf { !it.isNaN() && it in 2.0..weightKg }
        val resolvedMuscleRate = skeletalMusclePercent?.takeIf { !it.isNaN() && it in PERCENT_RANGE }
            ?: (validMuscleMass ?: validSkelMass)?.let { (it / weightKg) * 100.0 }
                ?.takeIf { it in PERCENT_RANGE }

        return WeightRecord(
            timeSec = startMs / SEC_MS,
            weightKg = round2(weightKg),
            heightCm = validHeight?.let(::round1),
            bmi = resolvedBmi?.let(::round1),
            bodyFatRate = bodyFatPercent?.takeIf { !it.isNaN() && it in PERCENT_RANGE }?.let(::round1),
            fatMassKg = bodyFatMassKg?.takeIf { !it.isNaN() && it in 0.5..weightKg }?.let(::round2),
            skeletalMuscleMassKg = validSkelMass?.let(::round2),
            muscleMassKg = validMuscleMass?.let(::round2),
            muscleRate = resolvedMuscleRate?.let(::round1),
            bodyWaterMassKg = validWater?.let(::round2),
            moistureRate = moistureRate?.let(::round1),
            fatFreeMassKg = fatFreeMassKg?.takeIf { !it.isNaN() && it in 5.0..weightKg }?.let(::round2),
            basalMetabolism = basalMetabolicRate?.takeIf { !it.isNaN() && it in 300.0..10_000.0 }?.roundToInt(),
            visceralFat = visceralFatLevel?.takeIf { !it.isNaN() && it in 1.0..60.0 }?.let(::round1),
        )
    }

    fun buildBloodPressureRecord(
        startMs: Long,
        systolic: Double?,
        diastolic: Double?,
        pulse: Double? = null,
    ): BloodPressureRecord? {
        if (startMs <= 0L || systolic == null || diastolic == null) return null
        if (systolic.isNaN() || diastolic.isNaN()) return null
        val sys = systolic.roundToInt()
        val dia = diastolic.roundToInt()
        if (sys !in SYSTOLIC_RANGE || dia !in DIASTOLIC_RANGE || sys <= dia) return null
        val validPulse = pulse?.takeIf { !it.isNaN() }?.roundToInt()?.takeIf { it in PULSE_RANGE }
        return BloodPressureRecord(
            timeSec = startMs / SEC_MS,
            systolic = sys,
            diastolic = dia,
            pulse = validPulse,
        )
    }

    fun buildSkinTempRecord(
        timeMs: Long,
        skinTempC: Double?,
        bodyTempC: Double? = null,
    ): SkinTempRecord? {
        if (timeMs <= 0L || skinTempC == null || skinTempC.isNaN() || skinTempC !in SKIN_TEMP_RANGE) {
            return null
        }
        val validBody = bodyTempC?.takeIf { !it.isNaN() && it in 30.0..45.0 }?.let(::round2)
        return SkinTempRecord(
            timeSec = timeMs / SEC_MS,
            skinTempC = round2(skinTempC),
            bodyTempC = validBody,
        )
    }

    /**
     * Builds a Mi Health [TempTrendRecord] from daily average and baseline skin temperature.
     * Status: `0` = normal (within baseline range or |diff| <= 0.5°C), `1` = elevated, `2` = lower.
     */
    fun buildTempTrendRecord(
        timeMs: Long,
        avgTempC: Double?,
        baselineTempC: Double?,
        baselineMinC: Double? = null,
        baselineMaxC: Double? = null,
    ): TempTrendRecord? {
        if (timeMs <= 0L || avgTempC == null || baselineTempC == null) return null
        if (avgTempC.isNaN() || baselineTempC.isNaN()) return null
        if (avgTempC !in SKIN_TEMP_RANGE || baselineTempC !in SKIN_TEMP_RANGE) return null

        val diff = avgTempC - baselineTempC
        val status = when {
            baselineMaxC != null && baselineMaxC in SKIN_TEMP_RANGE && avgTempC > baselineMaxC -> 1
            baselineMinC != null && baselineMinC in SKIN_TEMP_RANGE && avgTempC < baselineMinC -> 2
            abs(diff) <= 0.5 -> 0
            diff > 0.5 -> 1
            else -> 2
        }
        return TempTrendRecord(
            timeSec = timeMs / SEC_MS,
            baseTempC = round2(avgTempC),
            baseLineC = round2(baselineTempC),
            diffTempC = round2(diff),
            status = status,
        )
    }

    fun buildRestHrRecord(timeMs: Long, shrAvg: Double?): RestHrRecord? {
        if (timeMs <= 0L || shrAvg == null || shrAvg.isNaN()) return null
        val bpm = shrAvg.roundToInt()
        if (bpm !in REST_HR_RANGE) return null
        return RestHrRecord(timeSec = timeMs / SEC_MS, bpm = bpm)
    }

    fun buildTrainingLoadRecord(
        timeMs: Long,
        accumulatedLoad: Double?,
        acuteLoad: Double? = null,
        recommendLower: Double? = null,
        recommendUpper: Double? = null,
    ): TrainingLoadRecord? {
        if (timeMs <= 0L) return null
        val wtl = accumulatedLoad?.takeIf { !it.isNaN() && it > 0.0 }?.roundToInt() ?: 0
        val acute = acuteLoad?.takeIf { !it.isNaN() && it > 0.0 }?.roundToInt()
        if (wtl <= 0 && (acute == null || acute <= 0)) return null
        val minOpt = recommendLower?.takeIf { !it.isNaN() && it > 0.0 }?.roundToInt()
        val maxOpt = recommendUpper?.takeIf { !it.isNaN() && it > 0.0 }?.roundToInt()
        return TrainingLoadRecord(
            timeSec = timeMs / SEC_MS,
            wtlSum = if (wtl > 0) wtl else (acute ?: 0),
            currentDayTl = acute,
            optimalMin = minOpt,
            optimalMax = maxOpt,
        )
    }

    fun buildVo2MaxRecord(timeMs: Long, vo2Max: Double?): Vo2MaxRecord? {
        if (timeMs <= 0L || vo2Max == null || vo2Max.isNaN()) return null
        val value = vo2Max.roundToInt()
        if (value !in VO2_MAX_RANGE) return null
        return Vo2MaxRecord(timeSec = timeMs / SEC_MS, vo2Max = value)
    }

    fun buildEnergyScoreRecord(timeMs: Long, totalScore: Double?): EnergyScoreRecord? {
        if (timeMs <= 0L || totalScore == null || totalScore.isNaN()) return null
        val score = totalScore.roundToInt()
        if (score !in ENERGY_SCORE_RANGE) return null
        return EnergyScoreRecord(timeSec = timeMs / SEC_MS, score = score)
    }

    fun buildStressAlert(startMs: Long, endMs: Long?): AbnormalAlertRecord? {
        if (startMs <= 0L) return null
        val startSec = startMs / SEC_MS
        val endSec = ((endMs ?: startMs) / SEC_MS).coerceAtLeast(startSec + 60L)
        return AbnormalAlertRecord(
            type = AbnormalAlertType.STRESS,
            startSec = startSec,
            endSec = endSec,
            threshold = 80,
        )
    }

    /**
     * Classifies a Samsung `com_samsung_shealth_alerted__heart__rate` row into Mi Health
     * high-HR or low-HR alert (matching Mi Health's threshold convention: >=100 high, <=50 low).
     */
    fun buildHrAlert(
        startMs: Long,
        endMs: Long?,
        heartRate: Double?,
        maxHr: Double?,
        minHr: Double?,
        threshold: Int?,
    ): AbnormalAlertRecord? {
        if (startMs <= 0L) return null
        val startSec = startMs / SEC_MS
        val endSec = ((endMs ?: startMs) / SEC_MS).coerceAtLeast(startSec + 60L)
        val measured = (heartRate ?: maxHr ?: minHr)?.takeIf { !it.isNaN() && it in 20.0..250.0 }?.roundToInt()
        val thr = threshold?.takeIf { it in 20..250 } ?: 0
        val isHigh = when {
            thr >= 100 -> true
            thr in 20..65 -> false
            measured != null && thr > 0 -> measured >= thr
            measured != null -> measured >= 100
            else -> return null
        }
        return AbnormalAlertRecord(
            type = if (isHigh) AbnormalAlertType.HR_HIGH else AbnormalAlertType.HR_LOW,
            startSec = startSec,
            endSec = endSec,
            value = measured,
            threshold = thr,
        )
    }

    fun buildAfibAlert(startMs: Long, endMs: Long?): AbnormalAlertRecord? {
        if (startMs <= 0L) return null
        val startSec = startMs / SEC_MS
        val endSec = ((endMs ?: startMs) / SEC_MS).coerceAtLeast(startSec + 60L)
        return AbnormalAlertRecord(
            type = AbnormalAlertType.AFIB,
            startSec = startSec,
            endSec = endSec,
        )
    }

    private fun round1(v: Double): Float = ((v * 10.0).roundToInt() / 10.0).toFloat()
    private fun round2(v: Double): Float = ((v * 100.0).roundToInt() / 100.0).toFloat()
}
