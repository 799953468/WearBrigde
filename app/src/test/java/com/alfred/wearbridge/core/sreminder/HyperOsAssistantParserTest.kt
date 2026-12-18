package com.alfred.wearbridge.core.sreminder

import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.live.RawNotificationInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsAssistantParserTest {

    private val fixedNowMs = 1_766_060_400_000L // 2025-12-18 20:20 GMT+8

    @Test
    fun parsesCainiaoPickupCodeToPkgTrackingWearJson() {
        val input = RawNotificationInput(
            key = "0|com.cainiao.wireless|101",
            packageName = "com.cainiao.wireless",
            postTimeMs = fixedNowMs,
            title = "菜鸟驿站待取件",
            text = "您的顺丰包裹 SF1234567890123 已到达小区东门菜鸟驿站，取件码 12-3-4567，请及时领取。",
        )

        val entry = HyperOsAssistantParser.parse(input, fixedNowMs)
        assertNotNull(entry)
        assertEquals(SReminderBridgeContract.FEATURE_EXPRESS, entry!!.featureName)
        assertEquals("SF1234567890123", entry.key)

        @Suppress("UNCHECKED_CAST")
        val json = PureJson.parse(entry.contentJson) as Map<String, Any?>
        assertEquals("SF1234567890123", json["pkgNumber"])
        assertEquals("顺丰速运", json["companyName"])
        assertEquals(SReminderBridgeContract.PKG_STATUS_PICKUP_READY, (json["pkgStatus"] as Number).toInt())
        @Suppress("UNCHECKED_CAST")
        val pickUp = json["pickUpInfo"] as Map<String, Any?>
        assertEquals("12-3-4567", pickUp["code"])
        assertTrue((pickUp["address"] as String).contains("菜鸟驿站"))
    }

    @Test
    fun parsesHyperOsFocusExpressNotification() {
        val focusJson = """
            {
              "business": "express",
              "baseInfo": {
                "title": "顺丰快递派送中",
                "content": "快递员正在为您派送，运单号 SF987654321098"
              }
            }
        """.trimIndent()
        val input = RawNotificationInput(
            key = "0|com.miui.personalassistant|202",
            packageName = "com.miui.personalassistant",
            postTimeMs = fixedNowMs,
            miuiFocusEnable = true,
            miuiFocusParamJson = focusJson,
        )

        val entry = HyperOsAssistantParser.parse(input, fixedNowMs)
        assertNotNull(entry)
        assertEquals(SReminderBridgeContract.FEATURE_EXPRESS, entry!!.featureName)
        assertEquals("SF987654321098", entry.key)
        @Suppress("UNCHECKED_CAST")
        val json = PureJson.parse(entry.contentJson) as Map<String, Any?>
        assertEquals(SReminderBridgeContract.PKG_STATUS_DELIVERING, (json["pkgStatus"] as Number).toInt())
    }

    @Test
    fun ignoresFoodDeliveryNotification() {
        val input = RawNotificationInput(
            key = "0|com.sankuai.meituan|303",
            packageName = "com.sankuai.meituan",
            postTimeMs = fixedNowMs,
            isOngoing = true,
            title = "外卖骑手正在配送",
            text = "您的奶茶已出餐，预计15分钟送达",
        )
        assertNull(HyperOsAssistantParser.parse(input, fixedNowMs))
    }

    @Test
    fun parsesTrainTripFrom12306ToTrainWearJson() {
        val input = RawNotificationInput(
            key = "0|com.MobileTicket|404",
            packageName = "com.MobileTicket",
            postTimeMs = fixedNowMs,
            miuiFocusEnable = true,
            title = "G1234 北京南→上海虹桥",
            text = "12月19日 08:30开，检票口 12A，候车厅二楼，05车03A号，订单号 E123456789",
        )

        val entry = HyperOsAssistantParser.parse(input, fixedNowMs)
        assertNotNull(entry)
        assertEquals(SReminderBridgeContract.FEATURE_TRAIN, entry!!.featureName)
        @Suppress("UNCHECKED_CAST")
        val json = PureJson.parse(entry.contentJson) as Map<String, Any?>
        assertEquals("G1234", json["trainNo"])
        assertEquals("北京南", json["departureStationName"])
        assertEquals("上海虹桥", json["arrivalStationName"])
        assertEquals("12A", json["ticketGate"])
        assertEquals("05车03A号", json["seatNumber"])
        assertEquals("E123456789", json["reservationNumber"])
    }

    @Test
    fun parsesFlightTripFromUmetripToFlightWearJson() {
        val input = RawNotificationInput(
            key = "0|com.umetrip.android.msky.app|505",
            packageName = "com.umetrip.android.msky.app",
            postTimeMs = fixedNowMs,
            miuiFocusEnable = true,
            title = "CA1501 北京首都 - 上海虹桥",
            text = "T3航站楼，值机柜台 K12，登机口 C35，正在登机 21:00",
        )

        val entry = HyperOsAssistantParser.parse(input, fixedNowMs)
        assertNotNull(entry)
        assertEquals(SReminderBridgeContract.FEATURE_FLIGHT, entry!!.featureName)
        @Suppress("UNCHECKED_CAST")
        val json = PureJson.parse(entry.contentJson) as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val flights = json["flights"] as List<Map<String, Any?>>
        assertEquals(1, flights.size)
        assertEquals("CA1501", flights[0]["flightNum"])
        assertEquals("中国国航", flights[0]["flightCompany"])
        assertEquals("K12", flights[0]["checkDesk"])
        assertEquals("C35", flights[0]["boardingGate"])
        assertEquals("T3", flights[0]["depAirportTerminal"])
        assertEquals("登机", flights[0]["flightStatus"])
    }

    @Test
    fun parsesOngoingRideHailingCardToTaxiWearJson() {
        val input = RawNotificationInput(
            key = "0|com.sdu.didi.psnger|606",
            packageName = "com.sdu.didi.psnger",
            postTimeMs = fixedNowMs,
            isOngoing = true,
            miuiFocusEnable = true,
            title = "司机已到达上车点",
            text = "白色比亚迪汉 京A·88888 正在等待上车",
        )

        val entry = HyperOsAssistantParser.parse(input, fixedNowMs)
        assertNotNull(entry)
        assertEquals(SReminderBridgeContract.FEATURE_TAXI, entry!!.featureName)
        assertEquals("京A·88888", entry.key)
        @Suppress("UNCHECKED_CAST")
        val json = PureJson.parse(entry.contentJson) as Map<String, Any?>
        assertEquals("京A·88888", json["carNumber"])
        assertEquals("白色", json["carColor"])
        assertEquals(1, (json["orderStatus"] as Number).toInt())
    }

    @Test
    fun excludesSelfAndSReminderLoopbackNotifications() {
        val fromSReminder = RawNotificationInput(
            key = "0|com.samsung.android.app.sreminder|1",
            packageName = "com.samsung.android.app.sreminder",
            postTimeMs = fixedNowMs,
            title = "顺丰快递待取件",
            text = "取件码 12-3-4567",
        )
        assertNull(HyperOsAssistantParser.parse(fromSReminder, fixedNowMs))
    }

    @Test
    fun codecRoundTripsEntries() {
        val samples = listOf(
            HyperOsAssistantParser.buildSampleExpressEntry(fixedNowMs),
            HyperOsAssistantParser.buildSampleTrainEntry(fixedNowMs),
        )
        val encoded = SReminderEntryCodec.encodeList(samples)
        val decoded = SReminderEntryCodec.decodeList(encoded)
        assertEquals(samples, decoded)
    }
}
