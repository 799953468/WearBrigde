package com.alfred.wearbridge.core.clock

import com.alfred.wearbridge.core.health.PureJson
import java.util.Locale

/**
 * Xiaomi DeskClock world clock entry extracted from `worldclocks` + `CityZoneHelper`.
 */
data class BridgeWorldClockCity(
    val rowId: Int,
    val cityCode: String,
    val cityName: String,
    val countryName: String,
    val timeZoneId: String,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
)

/**
 * Pure-JVM mirror of Samsung's `com.samsung.android.companionapps.worldclock.sync.CitySyncItem`.
 */
data class SamsungWorldClockCityItem(
    val cityUniqueId: Int,
    val timestamp: Long,
) {
    fun wireToken(): String = "$cityUniqueId#$timestamp"
}

/**
 * Pure-JVM mirror of Samsung's `com.samsung.android.companionapps.worldclock.sync.ClockSyncData`.
 */
data class SamsungWorldClockPayload(
    val items: List<SamsungWorldClockCityItem>,
    val sseCityJson: String,
)

/**
 * Pure-JVM codec & protocol mapper between Xiaomi DeskClock world clock cities and
 * Samsung's `WCDataHelper` / `WCSynchronizer` `/c_worldclock` DataLayer payload.
 *
 * Uses Samsung's native `"SSE"` custom city JSON schema (`id`, `name`, `country`, `tz`,
 * `lat`, `lon`) so every Xiaomi city maps cleanly with its exact IANA timezone ID and
 * display name without depending on Samsung's proprietary numeric city database.
 */
object WorldClockCodec {
    /**
     * Base offset for synthetic SSE city IDs so they never collide with Samsung's built-in
     * static city IDs (which occupy low positive integers).
     */
    private const val SSE_ID_BASE = 100_000
    private const val SSE_ID_SPAN = 899_999_000

    fun encodeBridgeList(cities: List<BridgeWorldClockCity>): String {
        val sb = StringBuilder(cities.size * 96 + 2)
        sb.append('[')
        cities.forEachIndexed { index, city ->
            if (index > 0) sb.append(',')
            sb.append('{')
            PureJson.appendKey(sb, "rowId", first = true)
            sb.append(city.rowId)
            PureJson.appendKey(sb, "cityCode")
            PureJson.appendString(sb, city.cityCode)
            PureJson.appendKey(sb, "cityName")
            PureJson.appendString(sb, city.cityName)
            PureJson.appendKey(sb, "countryName")
            PureJson.appendString(sb, city.countryName)
            PureJson.appendKey(sb, "timeZoneId")
            PureJson.appendString(sb, city.timeZoneId)
            PureJson.appendKey(sb, "lat")
            sb.append(city.latitude)
            PureJson.appendKey(sb, "lon")
            sb.append(city.longitude)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeBridgeList(json: String?): List<BridgeWorldClockCity> {
        if (json.isNullOrBlank()) return emptyList()
        val parsed = try {
            PureJson.parse(json) as? List<*>
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val out = ArrayList<BridgeWorldClockCity>(parsed.size)
        for (entry in parsed) {
            val map = entry as? Map<*, *> ?: continue
            val timeZoneId = (map["timeZoneId"] as? String)?.trim().orEmpty()
            val cityName = (map["cityName"] as? String)?.trim().orEmpty()
            if (timeZoneId.isEmpty() && cityName.isEmpty()) continue
            out.add(
                BridgeWorldClockCity(
                    rowId = (map["rowId"] as? Number)?.toInt() ?: 0,
                    cityCode = (map["cityCode"] as? String)?.trim().orEmpty(),
                    cityName = cityName,
                    countryName = (map["countryName"] as? String)?.trim().orEmpty(),
                    timeZoneId = timeZoneId,
                    latitude = (map["lat"] as? Number)?.toDouble() ?: 0.0,
                    longitude = (map["lon"] as? Number)?.toDouble() ?: 0.0,
                ),
            )
        }
        return out
    }

    /**
     * Computes a stable positive integer ID in `[SSE_ID_BASE, SSE_ID_BASE + SSE_ID_SPAN)`
     * using FNV-1a 32-bit hashing so reordering or adding cities preserves existing IDs.
     */
    fun computeStableCityUniqueId(city: BridgeWorldClockCity): Int {
        val key = buildString {
            val code = city.cityCode.trim()
            if (code.isNotEmpty()) {
                append(code)
            } else {
                append(city.timeZoneId.trim())
                append('|')
                append(city.cityName.trim().lowercase(Locale.ROOT))
            }
        }
        var hash = 0x811c9dc5.toInt()
        for (ch in key) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        val positive = hash and 0x7fffffff
        return SSE_ID_BASE + (positive % SSE_ID_SPAN)
    }

    /**
     * Maps Xiaomi DeskClock world clock cities into Samsung's `ClockSyncData` representation
     * (`cities` + `sseCityJson`) as consumed by `WCDataHelper.getClockData` and `WCSynchronizer`.
     */
    fun toSamsungPayload(
        cities: List<BridgeWorldClockCity>,
        baseTimestampMs: Long,
    ): SamsungWorldClockPayload {
        if (cities.isEmpty()) {
            return SamsungWorldClockPayload(items = emptyList(), sseCityJson = "")
        }
        val items = ArrayList<SamsungWorldClockCityItem>(cities.size)
        val seenIds = HashSet<Int>(cities.size)
        val sse = StringBuilder(cities.size * 96 + 2)
        sse.append('[')
        var written = 0

        for (city in cities) {
            val tz = city.timeZoneId.trim()
            if (tz.isEmpty()) continue
            val name = city.cityName.trim().ifEmpty { deriveCityNameFromTimeZone(tz) }
            val country = city.countryName.trim()
            var uniqueId = computeStableCityUniqueId(city)
            while (!seenIds.add(uniqueId)) {
                uniqueId = SSE_ID_BASE + ((uniqueId - SSE_ID_BASE + 1) % SSE_ID_SPAN)
            }
            written++
            items.add(
                SamsungWorldClockCityItem(
                    cityUniqueId = uniqueId,
                    timestamp = baseTimestampMs + written.toLong(),
                ),
            )
            if (written > 1) sse.append(',')
            sse.append('{')
            PureJson.appendKey(sse, "id", first = true)
            sse.append(uniqueId)
            PureJson.appendKey(sse, "name")
            PureJson.appendString(sse, name)
            PureJson.appendKey(sse, "country")
            PureJson.appendString(sse, country)
            PureJson.appendKey(sse, "tz")
            PureJson.appendString(sse, tz)
            PureJson.appendKey(sse, "lat")
            sse.append(sanitizeCoord(city.latitude))
            PureJson.appendKey(sse, "lon")
            sse.append(sanitizeCoord(city.longitude))
            sse.append('}')
        }
        sse.append(']')

        return SamsungWorldClockPayload(
            items = items,
            sseCityJson = if (written > 0) sse.toString() else "",
        )
    }

    /** Matches `WCUtil.Companion.toString`: comma-terminated `id#timestamp,` list. */
    fun formatAddList(items: List<SamsungWorldClockCityItem>): String {
        if (items.isEmpty()) return ""
        val sb = StringBuilder(items.size * 24)
        for (item in items) {
            sb.append(item.wireToken()).append(',')
        }
        return sb.toString()
    }

    private fun deriveCityNameFromTimeZone(tz: String): String =
        tz.substringAfterLast('/').replace('_', ' ')

    private fun sanitizeCoord(value: Double): Double =
        if (value.isFinite()) value else 0.0
}
