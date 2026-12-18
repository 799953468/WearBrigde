package com.alfred.wearbridge.core.clock

import com.alfred.wearbridge.core.health.PureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldClockCodecTest {

    @Test
    fun encodeAndDecodeBridgeList_roundTripsUnicodeCities() {
        val cities = listOf(
            BridgeWorldClockCity(
                rowId = 1,
                cityCode = "C236",
                cityName = "东京",
                countryName = "日本",
                timeZoneId = "Asia/Tokyo",
                latitude = 35.6762,
                longitude = 139.6503,
            ),
            BridgeWorldClockCity(
                rowId = 2,
                cityCode = "C100",
                cityName = "New York",
                countryName = "United States",
                timeZoneId = "America/New_York",
            ),
        )
        val encoded = WorldClockCodec.encodeBridgeList(cities)
        val decoded = WorldClockCodec.decodeBridgeList(encoded)
        assertEquals(cities, decoded)
    }

    @Test
    fun decodeBridgeList_handlesMalformedOrEmptyGracefully() {
        assertTrue(WorldClockCodec.decodeBridgeList(null).isEmpty())
        assertTrue(WorldClockCodec.decodeBridgeList("").isEmpty())
        assertTrue(WorldClockCodec.decodeBridgeList("bad-json").isEmpty())
        assertTrue(WorldClockCodec.decodeBridgeList("{}").isEmpty())
    }

    @Test
    fun computeStableCityUniqueId_isDeterministicAndOutsideSamsungStaticRange() {
        val tokyo = BridgeWorldClockCity(1, "C236", "Tokyo", "Japan", "Asia/Tokyo")
        val tokyoReordered = BridgeWorldClockCity(99, "C236", "东京", "日本", "Asia/Tokyo")
        val london = BridgeWorldClockCity(2, "C044", "London", "UK", "Europe/London")

        val id1 = WorldClockCodec.computeStableCityUniqueId(tokyo)
        val id2 = WorldClockCodec.computeStableCityUniqueId(tokyoReordered)
        val id3 = WorldClockCodec.computeStableCityUniqueId(london)

        assertEquals(id1, id2)
        assertNotEquals(id1, id3)
        assertTrue("Expected SSE ID >= 100_000, got $id1", id1 >= 100_000)
        assertTrue("Expected SSE ID >= 100_000, got $id3", id3 >= 100_000)
    }

    @Test
    fun toSamsungPayload_buildsMatchingCitySyncItemsAndSseJson() {
        val cities = listOf(
            BridgeWorldClockCity(1, "C236", "Tokyo", "Japan", "Asia/Tokyo", 35.68, 139.65),
            BridgeWorldClockCity(2, "", "", "United Kingdom", "Europe/London", Double.NaN, 0.0),
            BridgeWorldClockCity(3, "INVALID", "Broken", "Nowhere", "   "),
        )
        val payload = WorldClockCodec.toSamsungPayload(cities, baseTimestampMs = 1_760_000_000_000L)

        assertEquals(2, payload.items.size)
        assertEquals(1_760_000_000_001L, payload.items[0].timestamp)
        assertEquals(1_760_000_000_002L, payload.items[1].timestamp)

        val sseList = PureJson.parse(payload.sseCityJson) as List<*>
        assertEquals(2, sseList.size)

        val first = sseList[0] as Map<*, *>
        assertEquals(payload.items[0].cityUniqueId, (first["id"] as Number).toInt())
        assertEquals("Tokyo", first["name"])
        assertEquals("Japan", first["country"])
        assertEquals("Asia/Tokyo", first["tz"])
        assertEquals(35.68, (first["lat"] as Number).toDouble(), 1e-6)
        assertEquals(139.65, (first["lon"] as Number).toDouble(), 1e-6)

        val second = sseList[1] as Map<*, *>
        assertEquals(payload.items[1].cityUniqueId, (second["id"] as Number).toInt())
        assertEquals("London", second["name"])
        assertEquals("Europe/London", second["tz"])
        assertEquals(0.0, (second["lat"] as Number).toDouble(), 1e-6)

        val addList = WorldClockCodec.formatAddList(payload.items)
        assertEquals(
            "${payload.items[0].cityUniqueId}#1760000000001,${payload.items[1].cityUniqueId}#1760000000002,",
            addList,
        )
    }

    @Test
    fun toSamsungPayload_emptyInputProducesEmptySseJson() {
        val payload = WorldClockCodec.toSamsungPayload(emptyList(), baseTimestampMs = 1000L)
        assertTrue(payload.items.isEmpty())
        assertEquals("", payload.sseCityJson)
        assertEquals("", WorldClockCodec.formatAddList(payload.items))
    }
}
