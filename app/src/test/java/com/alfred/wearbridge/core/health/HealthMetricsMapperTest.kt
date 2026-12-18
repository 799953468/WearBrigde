package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HealthMetricsMapperTest {

    @Test
    fun mapsWeightAndBiaWithAutoBmiAndMoistureRate() {
        // Real Samsung Health BIA row from dump (weight=75, height=175, bmi=null)
        val w = HealthMetricsMapper.buildWeightRecord(
            startMs = 1_787_752_224_778L,
            weightKg = 75.0,
            heightCm = 175.0,
            bmi = null,
            bodyFatPercent = 26.794395,
            bodyFatMassKg = 20.095796,
            skeletalMusclePercent = 39.139736,
            skeletalMuscleMassKg = 29.354801,
            muscleMassKg = null,
            totalBodyWaterKg = 40.187683,
            fatFreeMassKg = 54.904205,
            basalMetabolicRate = 1555.0,
            visceralFatLevel = 9.0,
        )
        assertNotNull(w)
        w!!
        assertEquals(1_787_752_224L, w.timeSec)
        assertEquals(75.0f, w.weightKg)
        assertEquals(24.5f, w.bmi) // 75 / (1.75^2) = 24.4898 -> 24.5
        assertEquals(26.8f, w.bodyFatRate)
        assertEquals(20.1f, w.fatMassKg)
        assertEquals(29.35f, w.skeletalMuscleMassKg)
        assertEquals(39.1f, w.muscleRate)
        assertEquals(40.19f, w.bodyWaterMassKg)
        assertEquals(53.6f, w.moistureRate) // 40.1877 / 75 * 100 = 53.58 -> 53.6
        assertEquals(54.9f, w.fatFreeMassKg)
        assertEquals(1555, w.basalMetabolism)
        assertEquals(9.0f, w.visceralFat)

        // Invalid weight rejected
        assertNull(HealthMetricsMapper.buildWeightRecord(1_787_752_224_778L, 0.0))
        assertNull(HealthMetricsMapper.buildWeightRecord(1_787_752_224_778L, 500.0))
    }

    @Test
    fun validatesBloodPressureRangesAndOrdering() {
        val ok = HealthMetricsMapper.buildBloodPressureRecord(1_790_000_000_000L, 124.4, 79.6, 71.2)
        assertEquals(BloodPressureRecord(1_790_000_000L, 124, 80, 71), ok)

        // Diastolic >= systolic rejected
        assertNull(HealthMetricsMapper.buildBloodPressureRecord(1_790_000_000_000L, 80.0, 90.0, 70.0))
        assertNull(HealthMetricsMapper.buildBloodPressureRecord(1_790_000_000_000L, 10.0, 5.0, 70.0))
    }

    @Test
    fun mapsSkinTempAndTempTrendStatuses() {
        val skin = HealthMetricsMapper.buildSkinTempRecord(1_787_790_300_000L, 33.900001)
        assertEquals(SkinTempRecord(1_787_790_300L, 33.9f, null), skin)
        assertNull(HealthMetricsMapper.buildSkinTempRecord(1_787_790_300_000L, 10.0))

        val normal = HealthMetricsMapper.buildTempTrendRecord(
            timeMs = 1_790_294_400_000L,
            avgTempC = 33.6,
            baselineTempC = 33.5,
            baselineMinC = 32.0,
            baselineMaxC = 35.0,
        )
        assertEquals(TempTrendRecord(1_790_294_400L, 33.6f, 33.5f, 0.1f, 0), normal)

        val elevated = HealthMetricsMapper.buildTempTrendRecord(
            timeMs = 1_790_294_400_000L,
            avgTempC = 35.4,
            baselineTempC = 33.5,
            baselineMinC = 32.0,
            baselineMaxC = 35.0,
        )
        assertEquals(1, elevated!!.status)
        assertEquals(1.9f, elevated.diffTempC)

        val lowered = HealthMetricsMapper.buildTempTrendRecord(
            timeMs = 1_790_294_400_000L,
            avgTempC = 32.7,
            baselineTempC = 33.6,
        )
        assertEquals(2, lowered!!.status)
    }

    @Test
    fun mapsRestHrTrainingLoadVo2MaxEnergyScoreAndAbnormalAlerts() {
        assertEquals(RestHrRecord(1_790_294_400L, 59), HealthMetricsMapper.buildRestHrRecord(1_790_294_400_000L, 59.0))
        assertNull(HealthMetricsMapper.buildRestHrRecord(1_790_294_400_000L, 10.0))

        val tl = HealthMetricsMapper.buildTrainingLoadRecord(
            timeMs = 1_787_760_000_000L,
            accumulatedLoad = 47.68,
            acuteLoad = 21.4,
            recommendLower = 17.5,
            recommendUpper = 37.5,
        )
        assertEquals(TrainingLoadRecord(1_787_760_000L, 48, 21, 18, 38, null), tl)
        assertNull(HealthMetricsMapper.buildTrainingLoadRecord(1_787_760_000_000L, 0.0, 0.0))

        assertEquals(Vo2MaxRecord(1_787_832_175L, 51), HealthMetricsMapper.buildVo2MaxRecord(1_787_832_175_881L, 50.78))
        assertEquals(EnergyScoreRecord(1_787_904_120L, 84), HealthMetricsMapper.buildEnergyScoreRecord(1_787_904_120_000L, 84.18))

        val stressAlert = HealthMetricsMapper.buildStressAlert(1_790_340_566_117L, 1_790_340_566_117L)
        assertEquals(AbnormalAlertType.STRESS, stressAlert!!.type)
        assertEquals(stressAlert.startSec + 60L, stressAlert.endSec)

        val hrHigh = HealthMetricsMapper.buildHrAlert(1_790_000_000_000L, 1_790_000_600_000L, 138.0, 145.0, 122.0, 120)
        assertEquals(AbnormalAlertType.HR_HIGH, hrHigh!!.type)
        assertEquals(138, hrHigh.value)

        val hrLow = HealthMetricsMapper.buildHrAlert(1_790_000_000_000L, 1_790_000_600_000L, 38.0, 42.0, 36.0, 45)
        assertEquals(AbnormalAlertType.HR_LOW, hrLow!!.type)

        val afib = HealthMetricsMapper.buildAfibAlert(1_790_000_000_000L, null)
        assertEquals(AbnormalAlertType.AFIB, afib!!.type)
        assertEquals(afib.startSec + 60L, afib.endSec)
    }
}
