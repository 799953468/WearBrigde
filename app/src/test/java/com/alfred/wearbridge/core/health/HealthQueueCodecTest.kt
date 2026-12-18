package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthQueueCodecTest {

    @Test
    fun roundTripsFullExpandedQueueAcrossAll21Categories() {
        val original = HealthQueueData(
            generatedAtSec = 1_790_500_000L,
            tzOffsetSec = 28_800,
            stageScheme = 2,
            sleep = listOf(
                SleepRecord(
                    id = "slp-1",
                    bedSec = 1_790_400_000L,
                    wakeSec = 1_790_425_200L,
                    tzOffsetSec = 28_800L,
                    deepMin = 90,
                    lightMin = 240,
                    remMin = 80,
                    wakeMin = 10,
                    sleepMin = 420,
                    wakeCount = 1,
                    efficiency = 94,
                    stages = listOf(MiSleepStage(1_790_400_000L, 1_790_405_400L, 2)),
                    hr = MetricStats(58, 72, 49),
                    spo2 = MetricStats(97, 99, 93),
                    breathAvg = 15,
                    hrv = HrvStats(62, 85, 42, 11, 1_790_424_000L),
                ),
            ),
            hr = listOf(SamplePoint(1_790_430_000L, 72.0)),
            spo2 = listOf(SamplePoint(1_790_430_100L, 98.0)),
            steps = listOf(StepRecord(1_790_430_200L, 120, 90, 4.5)),
            calories = listOf(CalorieRecord(1_790_430_200L, 4.5)),
            activeStages = listOf(ActiveStageRecord(1_790_430_000L, 1_790_430_600L, 6, 1100, 900, 55)),
            mhIntensity = listOf(MhIntensityRecord(1_790_430_000L)),
            validStand = listOf(ValidStandRecord(1_790_428_800L, 1_790_432_400L)),
            floors = listOf(FloorRecord(1_790_431_000L, 3)),
            stress = listOf(StressRecord(1_790_432_000L, 34)),
            workouts = listOf(
                WorkoutRecord(
                    id = "ex-run-1",
                    startSec = 1_790_440_000L,
                    endSec = 1_790_441_800L,
                    durationSec = 1800,
                    tzOffsetSec = 28_800L,
                    samsungExerciseType = 1002,
                    miSportType = WorkoutMapper.MI_SPORT_OUTDOOR_RUN,
                    miProtoType = WorkoutMapper.MI_PROTO_OUTDOOR_FOOT,
                    distanceMeters = 5000,
                    caloriesKcal = 350,
                    totalCaloriesKcal = 365,
                    steps = 4800,
                    avgHr = 154,
                    maxHr = 176,
                    minHr = 112,
                    avgSpeedKmh = 10.0f,
                    maxSpeedKmh = 13.5f,
                    avgPaceSec = 360,
                    maxPaceSec = 267,
                    avgCadence = 168,
                    maxCadence = 182,
                    riseHeightMeters = 42.5f,
                    fallHeightMeters = 38.0f,
                    maxHeightMeters = 85.2f,
                    minHeightMeters = 41.0f,
                    vo2Max = 51,
                    poolWidthMeters = null,
                    strokeCount = null,
                    turnCount = null,
                    gpsPoints = listOf(
                        GpsPoint(1_790_440_000L, 31.2304f, 121.4737f),
                        GpsPoint(1_790_440_010L, 31.2309f, 121.4742f),
                    ),
                ),
            ),
            weight = listOf(
                WeightRecord(
                    timeSec = 1_790_450_000L,
                    weightKg = 75.0f,
                    heightCm = 175.0f,
                    bmi = 24.5f,
                    bodyFatRate = 26.8f,
                    fatMassKg = 20.1f,
                    skeletalMuscleMassKg = 29.35f,
                    muscleMassKg = 51.2f,
                    muscleRate = 39.1f,
                    bodyWaterMassKg = 40.19f,
                    moistureRate = 53.6f,
                    fatFreeMassKg = 54.9f,
                    basalMetabolism = 1555,
                    visceralFat = 8.0f,
                ),
            ),
            bloodPressure = listOf(
                BloodPressureRecord(1_790_451_000L, 122, 78, 68),
                BloodPressureRecord(1_790_452_000L, 118, 74, null),
            ),
            skinTemp = listOf(SkinTempRecord(1_790_425_000L, 33.85f, null)),
            tempTrend = listOf(TempTrendRecord(1_790_425_000L, 33.85f, 33.60f, 0.25f, 0)),
            restHr = listOf(RestHrRecord(1_790_425_000L, 57)),
            trainingLoad = listOf(TrainingLoadRecord(1_790_425_000L, 48, 22, 18, 38, null)),
            vo2Max = listOf(Vo2MaxRecord(1_790_441_800L, 51)),
            energyScore = listOf(EnergyScoreRecord(1_790_425_200L, 84, 3, 10)),
            daytimeSleep = listOf(
                DaytimeSleepRecord(
                    bedSec = 1_790_460_000L,
                    wakeSec = 1_790_463_600L,
                    durationMin = 60,
                    tzOffsetSec = 28_800L,
                    stages = listOf(MiSleepStage(1_790_460_000L, 1_790_463_600L, 3)),
                ),
            ),
            abnormalAlerts = listOf(
                AbnormalAlertRecord(AbnormalAlertType.STRESS, 1_790_470_000L, 1_790_470_060L, null, 80),
                AbnormalAlertRecord(AbnormalAlertType.HR_HIGH, 1_790_471_000L, 1_790_471_600L, 132, 120),
                AbnormalAlertRecord(AbnormalAlertType.AFIB, 1_790_472_000L, 1_790_472_120L, null, 0),
            ),
        )

        val encoded = HealthQueueCodec.encodeQueueToString(original)
        val decoded = HealthQueueCodec.decodeQueueFromString(encoded)
        assertEquals(original, decoded)

        val stats = original.stats(bytes = encoded.length.toLong())
        val statsJson = HealthQueueCodec.encodeStatsToString(stats)
        val decodedStats = HealthQueueCodec.decodeStats(statsJson)
        assertNotNull(decodedStats)
        assertEquals(stats, decodedStats)
        assertEquals(24, stats.totalRecords)
        assertEquals(1, stats.toCountMap()[HealthCategory.WORKOUT.key])
        assertEquals(3, stats.toCountMap()[HealthCategory.ABNORMAL_ALERT.key])
    }

    @Test
    fun decodesLegacyTenCategoryQueueAndStatsWithoutNewKeys() {
        val legacyQueueJson = """
            {
              "generatedAt": 1700000000,
              "source": "samsung_health",
              "sid": "samsung_watch",
              "tzOffsetSec": 28800,
              "stageScheme": 2,
              "sleep": [],
              "hr": [[1700000100, 68]],
              "spo2": [],
              "steps": [[1700000200, 50, 35, 2.5]],
              "calories": [[1700000200, 2.5]],
              "activeStages": [],
              "mhIntensity": [],
              "validStand": [],
              "floors": [[1700000000, 4]],
              "stress": [[1700000300, 40]],
              "done": true
            }
        """.trimIndent()

        val decoded = HealthQueueCodec.decodeQueueFromString(legacyQueueJson)
        assertEquals(1, decoded.hr.size)
        assertEquals(1, decoded.steps.size)
        assertEquals(1, decoded.floors.size)
        assertEquals(1, decoded.stress.size)
        assertTrue(decoded.workouts.isEmpty())
        assertTrue(decoded.weight.isEmpty())
        assertTrue(decoded.bloodPressure.isEmpty())
        assertTrue(decoded.daytimeSleep.isEmpty())
        assertTrue(decoded.abnormalAlerts.isEmpty())

        val legacyStats = HealthQueueCodec.decodeStats(
            """{"sleep":1,"hr":10,"spo2":2,"steps":5,"calories":5,"activeStages":1,"mhIntensity":2,"validStand":3,"floors":1,"stress":4,"bytes":1234}""",
        )
        assertNotNull(legacyStats)
        assertEquals(34, legacyStats!!.totalRecords)
        assertEquals(0, legacyStats.workouts)
        assertEquals(1234L, legacyStats.bytes)
    }

    @Test
    fun roundTripsWatermarksForLegacyAndExpandedCategories() {
        val wm = ImportWatermarks(
            stageScheme = 2,
            timestamps = mapOf(
                HealthCategory.SLEEP to 1_790_000_000L,
                HealthCategory.WORKOUT to 1_790_441_800L,
                HealthCategory.WEIGHT to 1_790_450_000L,
                HealthCategory.ABNORMAL_ALERT to 1_790_472_120L,
            ),
        )
        val encoded = HealthQueueCodec.encodeWatermarksToString(wm)
        val decoded = HealthQueueCodec.decodeWatermarks(encoded)
        assertEquals(wm, decoded)
    }
}
