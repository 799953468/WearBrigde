package com.alfred.wearbridge.core.health

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlin.math.roundToInt

/** Target Mi Health sport type (`SportBasicReport.sportType`) and FDS protocol type (`FitnessDataId.sportType`). */
data class MiSportMapping(
    val sportType: Int,
    val protoType: Int,
)

/** Optional swimming metadata parsed from Samsung Health's `exercise.additional` gzip JSON blob. */
data class SwimmingMeta(
    val poolWidthMeters: Int? = null,
    val strokeCount: Int? = null,
    val turnCount: Int? = null,
)

/**
 * Pure JVM-testable mapper from Samsung Health `com_samsung_health_exercise` rows to Mi Health
 * [WorkoutRecord]s and GPS FDS binary payloads (`HMSportGpsParser` / `SportGpsParser` v1 format).
 */
object WorkoutMapper {
    private const val SEC_MS = 1000L
    const val DEFAULT_MAX_GPS_POINTS = 500

    // Samsung Health count_type constants
    const val SAMSUNG_COUNT_STEPS = 30001
    const val SAMSUNG_COUNT_STROKES = 30002

    // Mi Health SportBasicReport.sportType constants (verified via HMParseUtilKt & SchemaFilesUtilsKt)
    const val MI_SPORT_OUTDOOR_RUN = 1
    const val MI_SPORT_WALKING = 2
    const val MI_SPORT_INDOOR_RUN = 3
    const val MI_SPORT_MOUNTAINEERING = 4
    const val MI_SPORT_TRAIL_RUN = 5
    const val MI_SPORT_OUTDOOR_CYCLING = 6
    const val MI_SPORT_INDOOR_CYCLING = 7
    const val MI_SPORT_FREE_TRAINING = 8
    const val MI_SPORT_POOL_SWIMMING = 9
    const val MI_SPORT_OPEN_WATER_SWIMMING = 10
    const val MI_SPORT_ELLIPTICAL = 11
    const val MI_SPORT_YOGA = 12
    const val MI_SPORT_ROWING = 13
    const val MI_SPORT_ROPE_SKIPPING = 14
    const val MI_SPORT_HIKING = 15
    const val MI_SPORT_HIIT = 16
    const val MI_SPORT_TRIATHLON = 17
    const val MI_SPORT_SKIING = 21
    const val MI_SPORT_PILATES = 303
    const val MI_SPORT_AEROBICS = 304
    const val MI_SPORT_STRENGTH = 307
    const val MI_SPORT_STRETCHING = 308
    const val MI_SPORT_SOCCER = 601
    const val MI_SPORT_BASKETBALL = 602
    const val MI_SPORT_TENNIS = 603
    const val MI_SPORT_BADMINTON = 604
    const val MI_SPORT_TABLE_TENNIS = 605
    const val MI_SPORT_VOLLEYBALL = 607
    const val MI_SPORT_BASEBALL = 609
    const val MI_SPORT_GOLF = 610

    // Mi Health FitnessDataId.sportType (protoType) constants
    const val MI_PROTO_INDOOR_RUN = 3
    const val MI_PROTO_INDOOR_CYCLING = 7
    const val MI_PROTO_FREE_TRAINING = 8
    const val MI_PROTO_POOL_SWIMMING = 9
    const val MI_PROTO_OPEN_WATER_SWIMMING = 10
    const val MI_PROTO_ELLIPTICAL = 11
    const val MI_PROTO_YOGA = 12
    const val MI_PROTO_ROWING = 13
    const val MI_PROTO_ROPE_SKIPPING = 14
    const val MI_PROTO_HIIT = 16
    const val MI_PROTO_TRIATHLON = 17
    const val MI_PROTO_BALL_GAMES = 18
    const val MI_PROTO_BASKETBALL = 19
    const val MI_PROTO_GOLF = 20
    const val MI_PROTO_SKIING = 21
    const val MI_PROTO_OUTDOOR_FOOT = 22
    const val MI_PROTO_OUTDOOR_NON_FOOT = 23

    /** Valid-bitmask header byte for Mi Health GPS v1 (`time` + `longitude` + `latitude` = 0xE0 = -32). */
    val GPS_DATA_VALID_BYTES: ByteArray = byteArrayOf(-32)

    fun mapExerciseType(samsungType: Int): MiSportMapping = when (samsungType) {
        1001 -> MiSportMapping(MI_SPORT_WALKING, MI_PROTO_OUTDOOR_FOOT)
        1002 -> MiSportMapping(MI_SPORT_OUTDOOR_RUN, MI_PROTO_OUTDOOR_FOOT)
        1003, 15005 -> MiSportMapping(MI_SPORT_INDOOR_RUN, MI_PROTO_INDOOR_RUN)
        1004, 15006 -> MiSportMapping(MI_SPORT_TRAIL_RUN, MI_PROTO_OUTDOOR_FOOT)
        11007, 11008 -> MiSportMapping(MI_SPORT_OUTDOOR_CYCLING, MI_PROTO_OUTDOOR_NON_FOOT)
        11009, 15002 -> MiSportMapping(MI_SPORT_INDOOR_CYCLING, MI_PROTO_INDOOR_CYCLING)
        13001 -> MiSportMapping(MI_SPORT_HIKING, MI_PROTO_OUTDOOR_FOOT)
        13002, 13003 -> MiSportMapping(MI_SPORT_MOUNTAINEERING, MI_PROTO_OUTDOOR_FOOT)
        14001 -> MiSportMapping(MI_SPORT_POOL_SWIMMING, MI_PROTO_POOL_SWIMMING)
        14002 -> MiSportMapping(MI_SPORT_OPEN_WATER_SWIMMING, MI_PROTO_OPEN_WATER_SWIMMING)
        15001 -> MiSportMapping(MI_SPORT_ELLIPTICAL, MI_PROTO_ELLIPTICAL)
        15003 -> MiSportMapping(MI_SPORT_ROWING, MI_PROTO_ROWING)
        10008, 15007 -> MiSportMapping(MI_SPORT_ROPE_SKIPPING, MI_PROTO_ROPE_SKIPPING)
        9001 -> MiSportMapping(MI_SPORT_YOGA, MI_PROTO_YOGA)
        9002 -> MiSportMapping(MI_SPORT_PILATES, MI_PROTO_FREE_TRAINING)
        9003 -> MiSportMapping(MI_SPORT_AEROBICS, MI_PROTO_FREE_TRAINING)
        10004 -> MiSportMapping(MI_SPORT_STRETCHING, MI_PROTO_FREE_TRAINING)
        10006, 10007 -> MiSportMapping(MI_SPORT_HIIT, MI_PROTO_HIIT)
        in 10001..10022 -> MiSportMapping(MI_SPORT_STRENGTH, MI_PROTO_FREE_TRAINING)
        12001, 12002, 12003 -> MiSportMapping(MI_SPORT_SKIING, MI_PROTO_SKIING)
        2001 -> MiSportMapping(MI_SPORT_BASEBALL, MI_PROTO_BALL_GAMES)
        2002 -> MiSportMapping(MI_SPORT_BASKETBALL, MI_PROTO_BASKETBALL)
        2003 -> MiSportMapping(MI_SPORT_SOCCER, MI_PROTO_BALL_GAMES)
        2004 -> MiSportMapping(MI_SPORT_TENNIS, MI_PROTO_BALL_GAMES)
        2005 -> MiSportMapping(MI_SPORT_BADMINTON, MI_PROTO_BALL_GAMES)
        2006 -> MiSportMapping(MI_SPORT_TABLE_TENNIS, MI_PROTO_BALL_GAMES)
        2007 -> MiSportMapping(MI_SPORT_VOLLEYBALL, MI_PROTO_BALL_GAMES)
        2008 -> MiSportMapping(MI_SPORT_GOLF, MI_PROTO_GOLF)
        else -> MiSportMapping(MI_SPORT_FREE_TRAINING, MI_PROTO_FREE_TRAINING)
    }

    fun isSwimming(miSportType: Int): Boolean =
        miSportType == MI_SPORT_POOL_SWIMMING || miSportType == MI_SPORT_OPEN_WATER_SWIMMING

    fun hasDistance(miProtoType: Int): Boolean = miProtoType !in setOf(
        MI_PROTO_FREE_TRAINING,
        MI_PROTO_ELLIPTICAL,
        MI_PROTO_YOGA,
        MI_PROTO_ROWING,
        MI_PROTO_ROPE_SKIPPING,
        MI_PROTO_HIIT,
    )

    fun speedMpsToKmh(speedMps: Double?): Float? {
        if (speedMps == null || speedMps <= 0.0 || speedMps.isNaN() || speedMps.isInfinite()) return null
        val kmh = (speedMps * 3.6).toFloat()
        return if (kmh in 0.1f..200f) round1(kmh) else null
    }

    /**
     * Converts speed (m/s) to Mi Health pace in integer seconds:
     * - Swimming (`sportType == 9 || 10`): seconds per 100m
     * - All other distance sports: seconds per 1000m (km)
     */
    fun speedMpsToPaceSec(speedMps: Double?, miSportType: Int): Int? {
        if (speedMps == null || speedMps <= 0.05 || speedMps.isNaN() || speedMps.isInfinite()) return null
        val unitMeters = if (isSwimming(miSportType)) 100.0 else 1000.0
        val pace = (unitMeters / speedMps).roundToInt()
        return if (pace in 30..7200) pace else null
    }

    @Suppress("LongParameterList")
    fun buildWorkoutRecord(
        id: String,
        startMs: Long,
        endMs: Long,
        durationMs: Long?,
        tzOffsetSec: Long,
        samsungExerciseType: Int,
        distanceMeters: Double?,
        caloriesKcal: Double?,
        totalCaloriesKcal: Double?,
        count: Int?,
        countType: Int?,
        meanHr: Double?,
        maxHr: Double?,
        minHr: Double?,
        meanSpeedMps: Double?,
        maxSpeedMps: Double?,
        meanCadence: Double?,
        maxCadence: Double?,
        altitudeGain: Double?,
        altitudeLoss: Double?,
        maxAltitude: Double?,
        minAltitude: Double?,
        vo2Max: Double?,
        swimmingMeta: SwimmingMeta? = null,
        gpsPoints: List<GpsPoint> = emptyList(),
    ): WorkoutRecord? {
        if (startMs <= 0L) return null
        val startSec = startMs / SEC_MS
        val computedEndMs = if (endMs > startMs) {
            endMs
        } else if (durationMs != null && durationMs > 0L) {
            startMs + durationMs
        } else {
            return null
        }
        val endSec = computedEndMs / SEC_MS
        val durSec = ((durationMs?.takeIf { it > 0L } ?: (computedEndMs - startMs)) / SEC_MS).toInt()
        if (durSec < 10) return null

        val mapping = mapExerciseType(samsungExerciseType)
        val distInt = distanceMeters?.takeIf { it > 0.0 && !it.isNaN() }?.roundToInt()
            ?.takeIf { hasDistance(mapping.protoType) }
        val calInt = caloriesKcal?.takeIf { it > 0.0 && !it.isNaN() }?.roundToInt()
        val totalCalInt = totalCaloriesKcal?.takeIf { it > 0.0 && !it.isNaN() }?.roundToInt() ?: calInt

        val steps = if (count != null && count > 0 && countType == SAMSUNG_COUNT_STEPS) count else null
        val strokeCount = swimmingMeta?.strokeCount
            ?: if (count != null && count > 0 && countType == SAMSUNG_COUNT_STROKES) count else null

        val effectiveMeanSpeed = meanSpeedMps?.takeIf { it > 0.0 }
            ?: if (distInt != null && distInt > 0 && durSec > 0) distInt.toDouble() / durSec else null

        return WorkoutRecord(
            id = id.ifBlank { "ex_$startSec" },
            startSec = startSec,
            endSec = endSec,
            durationSec = durSec,
            tzOffsetSec = tzOffsetSec,
            samsungExerciseType = samsungExerciseType,
            miSportType = mapping.sportType,
            miProtoType = mapping.protoType,
            distanceMeters = distInt,
            caloriesKcal = calInt,
            totalCaloriesKcal = totalCalInt,
            steps = steps,
            avgHr = validHr(meanHr),
            maxHr = validHr(maxHr),
            minHr = validHr(minHr),
            avgSpeedKmh = speedMpsToKmh(effectiveMeanSpeed),
            maxSpeedKmh = speedMpsToKmh(maxSpeedMps),
            avgPaceSec = speedMpsToPaceSec(effectiveMeanSpeed, mapping.sportType),
            maxPaceSec = speedMpsToPaceSec(maxSpeedMps, mapping.sportType),
            avgCadence = validCadence(meanCadence),
            maxCadence = validCadence(maxCadence),
            riseHeightMeters = validElevationDelta(altitudeGain),
            fallHeightMeters = validElevationDelta(altitudeLoss),
            maxHeightMeters = validAltitude(maxAltitude),
            minHeightMeters = validAltitude(minAltitude),
            vo2Max = vo2Max?.takeIf { it in 10.0..100.0 }?.roundToInt(),
            poolWidthMeters = swimmingMeta?.poolWidthMeters?.takeIf { it in 5..500 },
            strokeCount = strokeCount?.takeIf { it > 0 },
            turnCount = swimmingMeta?.turnCount?.takeIf { it > 0 },
            gpsPoints = gpsPoints,
        )
    }

    fun decodeGpsBase64(base64: String?, maxPoints: Int = DEFAULT_MAX_GPS_POINTS): List<GpsPoint> {
        if (base64.isNullOrBlank()) return emptyList()
        val gz = try {
            Base64.getMimeDecoder().decode(base64)
        } catch (_: Throwable) {
            return emptyList()
        }
        return decodeGpsBlob(gz, maxPoints)
    }

    fun decodeGpsBlob(gz: ByteArray?, maxPoints: Int = DEFAULT_MAX_GPS_POINTS): List<GpsPoint> {
        val text = gunzipUtf8(gz) ?: return emptyList()
        return decodeGpsJson(text, maxPoints)
    }

    /**
     * Parses Samsung Health `location__data` JSON array:
     * `[{"start_time":1700000000000,"latitude":31.23,"longitude":121.47}, ...]`
     */
    fun decodeGpsJson(json: String, maxPoints: Int = DEFAULT_MAX_GPS_POINTS): List<GpsPoint> {
        if (json.isBlank()) return emptyList()
        val parsed = try {
            val raw = PureJson.parse(json) as? List<*> ?: return emptyList()
            val out = ArrayList<GpsPoint>(raw.size)
            for (entry in raw) {
                val obj = entry as? Map<*, *> ?: continue
                val lat = (obj["latitude"] as? Number)?.toDouble() ?: continue
                val lon = (obj["longitude"] as? Number)?.toDouble() ?: continue
                if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
                if (lat == 0.0 && lon == 0.0) continue
                val tsRaw = (obj["start_time"] as? Number)?.toLong()
                    ?: (obj["time"] as? Number)?.toLong()
                    ?: continue
                val tsSec = if (tsRaw > 10_000_000_000L) tsRaw / SEC_MS else tsRaw
                if (tsSec <= 0L) continue
                out.add(GpsPoint(tsSec, lat.toFloat(), lon.toFloat()))
            }
            out
        } catch (_: Throwable) {
            return emptyList()
        }
        return downsampleGps(parsed, maxPoints)
    }

    fun downsampleGps(points: List<GpsPoint>, maxPoints: Int = DEFAULT_MAX_GPS_POINTS): List<GpsPoint> {
        if (maxPoints <= 0 || points.size <= maxPoints) return points
        if (maxPoints == 1) return listOf(points.first())
        val out = ArrayList<GpsPoint>(maxPoints)
        val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints) {
            val idx = (i * step).roundToInt().coerceIn(0, points.lastIndex)
            out.add(points[idx])
        }
        return out
    }

    fun decodeSwimmingAdditional(gz: ByteArray?): SwimmingMeta? {
        val text = gunzipUtf8(gz) ?: return null
        return decodeSwimmingAdditionalJson(text)
    }

    fun decodeSwimmingAdditionalBase64(base64: String?): SwimmingMeta? {
        if (base64.isNullOrBlank()) return null
        val gz = try {
            Base64.getMimeDecoder().decode(base64)
        } catch (_: Throwable) {
            return null
        }
        return decodeSwimmingAdditional(gz)
    }

    fun decodeSwimmingAdditionalJson(json: String): SwimmingMeta? {
        if (json.isBlank()) return null
        return try {
            val obj = PureJson.parse(json) as? Map<*, *> ?: return null
            val pool = (obj["pool_length"] as? Number)?.toInt()
                ?: (obj["swim_pool_length"] as? Number)?.toInt()
            val strokes = (obj["total_stroke"] as? Number)?.toInt()
                ?: (obj["total_strokes"] as? Number)?.toInt()
            val laps = (obj["lap_count"] as? Number)?.toInt()
                ?: (obj["total_lengths"] as? Number)?.toInt()
                ?: (obj["total_trips"] as? Number)?.toInt()
            if (pool == null && strokes == null && laps == null) {
                null
            } else {
                SwimmingMeta(
                    poolWidthMeters = pool?.takeIf { it in 5..500 },
                    strokeCount = strokes?.takeIf { it > 0 },
                    turnCount = laps?.takeIf { it > 0 },
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Encodes Mi Health GPS FDS binary payload (header + little-endian `(int tsSec, float lon, float lat)`
     * tuples, 12 bytes per GPS point), matching `HMSportGpsParser.parseAndSaveGps`.
     */
    fun encodeGpsFdsPayload(headerBytes: ByteArray, points: List<GpsPoint>): ByteArray {
        val buf = ByteBuffer.allocate(headerBytes.size + points.size * 12)
            .order(ByteOrder.LITTLE_ENDIAN)
        buf.put(headerBytes)
        for (p in points) {
            buf.putInt(p.timeSec.toInt())
            buf.putFloat(p.lon)
            buf.putFloat(p.lat)
        }
        return buf.array()
    }

    private fun gunzipUtf8(gz: ByteArray?): String? {
        if (gz == null || gz.isEmpty()) return null
        return try {
            GZIPInputStream(ByteArrayInputStream(gz))
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun validHr(v: Double?): Int? =
        v?.takeIf { !it.isNaN() && it in 20.0..250.0 }?.roundToInt()

    private fun validCadence(v: Double?): Int? =
        v?.takeIf { !it.isNaN() && it in 1.0..350.0 }?.roundToInt()

    private fun validElevationDelta(v: Double?): Float? =
        v?.takeIf { !it.isNaN() && it in 0.0..20_000.0 }?.toFloat()?.let(::round1)

    private fun validAltitude(v: Double?): Float? =
        v?.takeIf { !it.isNaN() && it in -500.0..10_000.0 }?.toFloat()?.let(::round1)

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f
}
