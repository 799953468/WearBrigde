package com.alfred.wearbridge.core.health

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HealthConnectMapperTest {

    @Test
    fun mapQueue_mapsAllSupportedCategoriesWithDeterministicWatchMetadata() {
        val baseSec = 1_760_000_000L
        val queue = HealthQueueData(
            generatedAtSec = baseSec,
            tzOffsetSec = 8 * 3600,
            sleep = listOf(
                SleepRecord(
                    id = "sleep-01",
                    bedSec = baseSec - 28_800L,
                    wakeSec = baseSec,
                    tzOffsetSec = 8 * 3600L,
                    deepMin = 90,
                    lightMin = 240,
                    remMin = 100,
                    wakeMin = 20,
                    sleepMin = 430,
                    wakeCount = 1,
                    efficiency = 95,
                    stages = listOf(
                        // Intentionally slightly out of bounds and overlapping to verify clamping
                        MiSleepStage(baseSec - 30_000L, baseSec - 20_000L, SleepAggregator.MI_DEEP),
                        MiSleepStage(baseSec - 21_000L, baseSec - 10_000L, SleepAggregator.MI_LIGHT),
                        MiSleepStage(baseSec - 10_000L, baseSec + 100L, SleepAggregator.MI_REM),
                    ),
                    breathAvg = 15,
                    hrv = HrvStats(avg = 58, max = 72, min = 42, std = 8, timeSec = baseSec - 1000L),
                ),
            ),
            daytimeSleep = listOf(
                DaytimeSleepRecord(
                    bedSec = baseSec + 3600L,
                    wakeSec = baseSec + 5400L,
                    durationMin = 30,
                    tzOffsetSec = 8 * 3600L,
                ),
            ),
            hr = listOf(
                SamplePoint(baseSec + 10L, 72.4),
                SamplePoint(baseSec + 70L, 78.6),
                SamplePoint(baseSec + 7200L, 64.0),
                SamplePoint(baseSec + 7260L, 999.0), // invalid BPM filtered out
            ),
            spo2 = listOf(SamplePoint(baseSec + 100L, 98.0)),
            steps = listOf(StepRecord(baseSec + 120L, 250, 180, 10.5)),
            calories = listOf(CalorieRecord(baseSec + 120L, 12.5)),
            floors = listOf(FloorRecord(baseSec + 180L, 3)),
            workouts = listOf(
                WorkoutRecord(
                    id = "run-01",
                    startSec = baseSec + 10_000L,
                    endSec = baseSec + 11_800L,
                    durationSec = 1800,
                    tzOffsetSec = 8 * 3600L,
                    samsungExerciseType = 1002,
                    miSportType = WorkoutMapper.MI_SPORT_OUTDOOR_RUN,
                    miProtoType = WorkoutMapper.MI_PROTO_OUTDOOR_FOOT,
                    distanceMeters = 5000,
                    caloriesKcal = 350,
                    totalCaloriesKcal = 380,
                    gpsPoints = listOf(
                        GpsPoint(baseSec + 10_005L, 31.2304f, 121.4737f),
                        GpsPoint(baseSec + 10_500L, 31.2350f, 121.4780f),
                    ),
                ),
            ),
            weight = listOf(
                WeightRecord(
                    timeSec = baseSec + 20_000L,
                    weightKg = 70.5f,
                    bodyFatRate = 18.2f,
                    fatFreeMassKg = 57.6f,
                    bodyWaterMassKg = 42.1f,
                    basalMetabolism = 1680,
                ),
            ),
            bloodPressure = listOf(
                BloodPressureRecord(timeSec = baseSec + 21_000L, systolic = 118, diastolic = 76, pulse = 65),
            ),
            skinTemp = listOf(
                SkinTempRecord(timeSec = baseSec + 22_000L, skinTempC = 33.4f, bodyTempC = 36.5f),
            ),
            restHr = listOf(RestHrRecord(timeSec = baseSec + 23_000L, bpm = 56)),
            vo2Max = listOf(Vo2MaxRecord(timeSec = baseSec + 24_000L, vo2Max = 49)),
        )

        val groups = HealthConnectMapper.mapQueue(queue, includeExerciseRoute = true)
        val byPerm = groups.associateBy { it.permission }

        // Steps
        val steps = byPerm[HealthConnectMapper.PERM_WRITE_STEPS]?.records.orEmpty()
        assertEquals(1, steps.size)
        val stepRecord = steps.first() as StepsRecord
        assertEquals(250L, stepRecord.count)
        assertEquals("wb_steps_${baseSec + 120L}", stepRecord.metadata.clientRecordId)
        assertEquals(Device.TYPE_WATCH, stepRecord.metadata.device?.type)

        // Heart rate hourly bucketing (2 distinct hour buckets, invalid 999 BPM skipped)
        val hrRecords = byPerm[HealthConnectMapper.PERM_WRITE_HEART_RATE]?.records.orEmpty()
        assertEquals(2, hrRecords.size)
        val firstHrBucket = hrRecords.first() as HeartRateRecord
        assertEquals(2, firstHrBucket.samples.size)

        // Sleep + daytime nap + stage clamping
        val sleepRecords = byPerm[HealthConnectMapper.PERM_WRITE_SLEEP]?.records.orEmpty()
        assertEquals(2, sleepRecords.size)
        val nightSleep = sleepRecords.first() as SleepSessionRecord
        assertEquals(3, nightSleep.stages.size)
        assertEquals(SleepSessionRecord.STAGE_TYPE_DEEP, nightSleep.stages[0].stage)
        assertEquals(SleepSessionRecord.STAGE_TYPE_LIGHT, nightSleep.stages[1].stage)
        assertEquals(SleepSessionRecord.STAGE_TYPE_REM, nightSleep.stages[2].stage)
        assertEquals(nightSleep.startTime, nightSleep.stages.first().startTime)
        assertEquals(nightSleep.endTime, nightSleep.stages.last().endTime)
        assertTrue(!nightSleep.stages[1].startTime.isBefore(nightSleep.stages[0].endTime))

        // Workout with GPS route + companion distance & total calories
        val exerciseRecords = byPerm[HealthConnectMapper.PERM_WRITE_EXERCISE]?.records.orEmpty()
        assertEquals(1, exerciseRecords.size)
        val run = exerciseRecords.first() as ExerciseSessionRecord
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, run.exerciseType)
        assertNotNull(run.exerciseRouteResult)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_DISTANCE]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_TOTAL_CALORIES]?.records?.size)

        // Body composition, vitals, temperatures, VO2 max
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_WEIGHT]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_BODY_FAT]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_LEAN_BODY_MASS]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_BODY_WATER_MASS]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_BMR]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_BLOOD_PRESSURE]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_SKIN_TEMP]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_BODY_TEMP]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_VO2_MAX]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_RESTING_HR]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_SPO2]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_HRV]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_RESPIRATORY]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_ACTIVE_CALORIES]?.records?.size)
        assertEquals(1, byPerm[HealthConnectMapper.PERM_WRITE_FLOORS]?.records?.size)

        // Without exercise route permission, route is omitted cleanly
        val noRouteGroups = HealthConnectMapper.mapQueue(queue, includeExerciseRoute = false)
            .associateBy { it.permission }
        val runNoRoute = noRouteGroups[HealthConnectMapper.PERM_WRITE_EXERCISE]!!.records.first() as ExerciseSessionRecord
        assertNull((runNoRoute.exerciseRouteResult as? androidx.health.connect.client.records.ExerciseRouteResult.Data)?.exerciseRoute)
    }

    @Test
    fun manifestDeclaresEveryHealthConnectWritePermission() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        )
        val manifest = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate AndroidManifest.xml")
        val text = manifest.readText(Charsets.UTF_8)
        for (perm in HealthConnectMapper.ALL_WRITE_PERMISSIONS) {
            assertTrue(
                "AndroidManifest.xml missing Health Connect permission $perm",
                text.contains("""android:name="$perm""""),
            )
        }
    }
}
