package com.alfred.wearbridge.core.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPOutputStream

class WorkoutMapperTest {

    private fun gzip(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).bufferedWriter(Charsets.UTF_8).use { it.write(text) }
        return bos.toByteArray()
    }

    @Test
    fun mapsCommonSamsungExerciseTypesToMiHealthSportAndProtoTypes() {
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_WALKING, WorkoutMapper.MI_PROTO_OUTDOOR_FOOT),
            WorkoutMapper.mapExerciseType(1001),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_OUTDOOR_RUN, WorkoutMapper.MI_PROTO_OUTDOOR_FOOT),
            WorkoutMapper.mapExerciseType(1002),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_INDOOR_RUN, WorkoutMapper.MI_PROTO_INDOOR_RUN),
            WorkoutMapper.mapExerciseType(15005),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_OUTDOOR_CYCLING, WorkoutMapper.MI_PROTO_OUTDOOR_NON_FOOT),
            WorkoutMapper.mapExerciseType(11007),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_INDOOR_CYCLING, WorkoutMapper.MI_PROTO_INDOOR_CYCLING),
            WorkoutMapper.mapExerciseType(11009),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_POOL_SWIMMING, WorkoutMapper.MI_PROTO_POOL_SWIMMING),
            WorkoutMapper.mapExerciseType(14001),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_OPEN_WATER_SWIMMING, WorkoutMapper.MI_PROTO_OPEN_WATER_SWIMMING),
            WorkoutMapper.mapExerciseType(14002),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_YOGA, WorkoutMapper.MI_PROTO_YOGA),
            WorkoutMapper.mapExerciseType(9001),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_STRENGTH, WorkoutMapper.MI_PROTO_FREE_TRAINING),
            WorkoutMapper.mapExerciseType(10002),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_FREE_TRAINING, WorkoutMapper.MI_PROTO_FREE_TRAINING),
            WorkoutMapper.mapExerciseType(0),
        )
        assertEquals(
            MiSportMapping(WorkoutMapper.MI_SPORT_FREE_TRAINING, WorkoutMapper.MI_PROTO_FREE_TRAINING),
            WorkoutMapper.mapExerciseType(999999),
        )
    }

    @Test
    fun buildsTreadmillAndSwimmingWorkoutsWithAccuratePaceSpeedAndMeta() {
        // Real dump treadmill sample (type=15005)
        val treadmill = WorkoutMapper.buildWorkoutRecord(
            id = "run-1",
            startMs = 1_787_830_326_613L,
            endMs = 1_787_832_175_881L,
            durationMs = 1_849_268L,
            tzOffsetSec = 28_800L,
            samsungExerciseType = 15005,
            distanceMeters = 3350.0,
            caloriesKcal = 314.0,
            totalCaloriesKcal = 314.0,
            count = 3889,
            countType = WorkoutMapper.SAMSUNG_COUNT_STEPS,
            meanHr = 160.0,
            maxHr = 182.0,
            minHr = 110.0,
            meanSpeedMps = 1.8115,
            maxSpeedMps = 3.417,
            meanCadence = 126.18,
            maxCadence = 175.84,
            altitudeGain = null,
            altitudeLoss = null,
            maxAltitude = null,
            minAltitude = null,
            vo2Max = 50.78,
        )
        assertNotNull(treadmill)
        treadmill!!
        assertEquals(WorkoutMapper.MI_SPORT_INDOOR_RUN, treadmill.miSportType)
        assertEquals(WorkoutMapper.MI_PROTO_INDOOR_RUN, treadmill.miProtoType)
        assertEquals(1849, treadmill.durationSec)
        assertEquals(3350, treadmill.distanceMeters)
        assertEquals(3889, treadmill.steps)
        assertEquals(51, treadmill.vo2Max)
        assertEquals(6.5f, treadmill.avgSpeedKmh)
        assertEquals(552, treadmill.avgPaceSec) // 1000 / 1.8115 = 552 s/km
        assertEquals(293, treadmill.maxPaceSec) // 1000 / 3.417 = 293 s/km

        // Swimming workout uses sec/100m pace and swimming meta
        val swimMeta = WorkoutMapper.decodeSwimmingAdditional(
            gzip("""{"pool_length":25,"total_stroke":420,"lap_count":20}"""),
        )
        val swim = WorkoutMapper.buildWorkoutRecord(
            id = "swim-1",
            startMs = 1_790_000_000_000L,
            endMs = 1_790_000_600_000L,
            durationMs = 600_000L,
            tzOffsetSec = 28_800L,
            samsungExerciseType = 14001,
            distanceMeters = 500.0,
            caloriesKcal = 180.0,
            totalCaloriesKcal = 180.0,
            count = null,
            countType = null,
            meanHr = 138.0,
            maxHr = 155.0,
            minHr = 105.0,
            meanSpeedMps = 1.0, // 1 m/s => 100 s/100m
            maxSpeedMps = null,
            meanCadence = null,
            maxCadence = null,
            altitudeGain = null,
            altitudeLoss = null,
            maxAltitude = null,
            minAltitude = null,
            vo2Max = null,
            swimmingMeta = swimMeta,
        )
        assertNotNull(swim)
        swim!!
        assertEquals(WorkoutMapper.MI_SPORT_POOL_SWIMMING, swim.miSportType)
        assertEquals(100, swim.avgPaceSec) // 100m / 1.0 m/s = 100s
        assertEquals(25, swim.poolWidthMeters)
        assertEquals(420, swim.strokeCount)
        assertEquals(20, swim.turnCount)

        // Too-short workout (< 10s) rejected
        val tooShort = WorkoutMapper.buildWorkoutRecord(
            id = "short",
            startMs = 1_790_000_000_000L,
            endMs = 1_790_000_005_000L,
            durationMs = 5_000L,
            tzOffsetSec = 0L,
            samsungExerciseType = 1001,
            distanceMeters = 5.0,
            caloriesKcal = 1.0,
            totalCaloriesKcal = 1.0,
            count = 5,
            countType = WorkoutMapper.SAMSUNG_COUNT_STEPS,
            meanHr = null,
            maxHr = null,
            minHr = null,
            meanSpeedMps = null,
            maxSpeedMps = null,
            meanCadence = null,
            maxCadence = null,
            altitudeGain = null,
            altitudeLoss = null,
            maxAltitude = null,
            minAltitude = null,
            vo2Max = null,
        )
        assertNull(tooShort)
    }

    @Test
    fun decodesGpsBlobDownsamplesAndEncodesLittleEndianFdsPayload() {
        val pointsJson = buildString {
            append('[')
            append("""{"start_time":1790000000000,"latitude":0.0,"longitude":0.0},""") // invalid 0,0 skipped
            for (i in 0 until 20) {
                if (i > 0) append(',')
                val ts = 1_790_000_000_000L + i * 5_000L
                append("""{"start_time":$ts,"latitude":${31.23 + i * 0.0001},"longitude":${121.47 + i * 0.0001}}""")
            }
            append(']')
        }
        val b64 = Base64.getEncoder().encodeToString(gzip(pointsJson))
        val decoded = WorkoutMapper.decodeGpsBase64(b64, maxPoints = 5)
        assertEquals(5, decoded.size)
        assertEquals(1_790_000_000L, decoded.first().timeSec)
        assertEquals(1_790_000_095L, decoded.last().timeSec)

        // Verify FDS binary layout: header + little-endian (int tsSec, float lon, float lat)
        val fakeHeader = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val payload = WorkoutMapper.encodeGpsFdsPayload(fakeHeader, decoded.take(2))
        assertEquals(4 + 2 * 12, payload.size)

        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x01.toByte(), buf.get())
        assertEquals(0x02.toByte(), buf.get())
        assertEquals(0x03.toByte(), buf.get())
        assertEquals(0x04.toByte(), buf.get())
        assertEquals(decoded[0].timeSec.toInt(), buf.int)
        assertEquals(decoded[0].lon, buf.float, 0.00001f)
        assertEquals(decoded[0].lat, buf.float, 0.00001f)
        assertEquals(decoded[1].timeSec.toInt(), buf.int)
        assertEquals(decoded[1].lon, buf.float, 0.00001f)
        assertEquals(decoded[1].lat, buf.float, 0.00001f)
        assertTrue(!buf.hasRemaining())
    }
}
