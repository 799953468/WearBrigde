package com.alfred.wearbridge.core.live

import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdateClassifierTest {

    @Test
    fun extractsHyperOsFocusRideCardFromMiuiFocusParam() {
        val paramJson = """
            {
              "param_v2": {
                "business": "didi_ride",
                "ticker": "司机距您 3 分钟",
                "baseInfo": {
                  "title": "快车已接单 · 京A·88888",
                  "content": "预计 3 分钟后到达上车点",
                  "extraTitle": "滴滴出行"
                },
                "progressInfo": {
                  "progress": 65
                },
                "param_island": {
                  "smallIslandArea": {
                    "combinePicInfo": {
                      "title": "3分钟"
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val input = RawNotificationInput(
            key = "0|com.sdu.didi.psnger|1001|null|10200",
            packageName = "com.sdu.didi.psnger",
            postTimeMs = 1_700_000_000_000L,
            isOngoing = true,
            miuiFocusEnable = true,
            miuiFocusTicker = "司机距您 3 分钟",
            miuiFocusParamJson = paramJson,
            hasMiuiFocusExtra = true,
        )

        val payload = LiveUpdateClassifier.classify(input, nowMs = 1_700_000_001_000L)
        assertNotNull(payload)
        payload!!
        assertEquals(LiveUpdateCategory.RIDE, payload.category)
        assertEquals(LiveUpdateSourceKind.HYPEROS_FOCUS, payload.sourceKind)
        assertEquals("快车已接单 · 京A·88888", payload.title)
        assertEquals("预计 3 分钟后到达上车点", payload.text)
        assertEquals("滴滴出行", payload.subText)
        assertEquals("3分钟", payload.shortCriticalText)
        assertEquals(65, payload.progress)
        assertEquals(100, payload.progressMax)
        assertEquals(65, payload.progressPercent)
        assertEquals(1_700_000_001_000L, payload.updatedAtMs)
    }

    @Test
    fun classifiesAndroid16PromotedOngoingDeliveryCard() {
        val input = RawNotificationInput(
            key = "0|com.sankuai.meituan.takeoutnew|2002|order|10201",
            packageName = "com.sankuai.meituan.takeoutnew",
            isOngoing = true,
            flags = LiveBridgeContract.FLAG_PROMOTED_ONGOING,
            title = "骑手正在配送中",
            text = "距您 450 米，预计 6 分钟送达",
            shortCriticalText = "6分钟送达",
            progress = 72,
            progressMax = 100,
            requestPromotedOngoing = true,
        )

        val payload = LiveUpdateClassifier.classify(input, nowMs = 10_000L)
        assertNotNull(payload)
        payload!!
        assertEquals(LiveUpdateCategory.DELIVERY, payload.category)
        assertEquals(LiveUpdateSourceKind.PROMOTED_ONGOING, payload.sourceKind)
        assertEquals("6分钟送达", payload.shortCriticalText)
        assertEquals(72, payload.progressPercent)
    }

    @Test
    fun classifiesNavigationFlightAndTimerLiveCards() {
        val nav = LiveUpdateClassifier.classify(
            RawNotificationInput(
                key = "nav-1",
                packageName = "com.autonavi.minimap",
                isOngoing = true,
                notificationCategory = "navigation",
                title = "前方 200 米右转",
                text = "进入长安街 · 剩余 12 分钟",
            ),
            nowMs = 1_000L,
        )
        assertEquals(LiveUpdateCategory.NAVIGATION, nav?.category)
        assertEquals(LiveUpdateSourceKind.ONGOING_LIVE_CARD, nav?.sourceKind)

        val flight = LiveUpdateClassifier.classify(
            RawNotificationInput(
                key = "flight-1",
                packageName = "com.umetrip.android.msky.app",
                isOngoing = true,
                miuiFocusEnable = true,
                title = "CA1831 正在登机",
                text = "登机口 C24 · 北京首都T3",
            ),
            nowMs = 2_000L,
        )
        assertEquals(LiveUpdateCategory.FLIGHT_TRAIN, flight?.category)

        val timer = LiveUpdateClassifier.classify(
            RawNotificationInput(
                key = "timer-1",
                packageName = PackageNames.DESKCLOCK,
                isOngoing = true,
                showChronometer = true,
                chronometerCountDown = true,
                whenMs = 90_000L,
                title = "倒计时",
                text = "煮面计时",
            ),
            nowMs = 3_000L,
        )
        assertEquals(LiveUpdateCategory.TIMER, timer?.category)
        assertTrue(timer?.showChronometer == true)
        assertTrue(timer?.chronometerCountDown == true)
    }

    @Test
    fun excludesWearBridgePluginsAndMarkerToPreventInfiniteLoops() {
        val selfNotif = RawNotificationInput(
            key = "self-1",
            packageName = PackageNames.MODULE,
            isOngoing = true,
            miuiFocusEnable = true,
            title = "手表正在充电 · 80%",
            text = "Galaxy Watch 电量实时同步中",
        )
        assertTrue(LiveUpdateClassifier.isLoopbackOrExcluded(selfNotif))
        assertNull(LiveUpdateClassifier.classify(selfNotif))

        for (pluginPkg in PackageNames.PLUGIN_PACKAGES) {
            val pluginNotif = RawNotificationInput(
                key = "plugin-$pluginPkg",
                packageName = pluginPkg,
                tag = LiveBridgeContract.LIVE_NOTIFICATION_TAG,
                isOngoing = true,
                miuiFocusEnable = true,
                title = "快车已接单",
                text = "3分钟到达",
            )
            assertTrue(LiveUpdateClassifier.isLoopbackOrExcluded(pluginNotif))
            assertNull(LiveUpdateClassifier.classify(pluginNotif))
        }

        val markedNotif = RawNotificationInput(
            key = "marked-1",
            packageName = "com.sdu.didi.psnger",
            isOngoing = true,
            miuiFocusEnable = true,
            title = "快车已接单",
            isWearBridgeMarker = true,
        )
        assertTrue(LiveUpdateClassifier.isLoopbackOrExcluded(markedNotif))
        assertNull(LiveUpdateClassifier.classify(markedNotif))
    }

    @Test
    fun ignoresPlainNonLiveNotificationsAndMediaTransport() {
        val plainChat = RawNotificationInput(
            key = "chat-1",
            packageName = "com.tencent.mm",
            isOngoing = false,
            title = "张三",
            text = "晚上一起吃饭吗",
        )
        assertNull(LiveUpdateClassifier.classify(plainChat))

        val mediaPlayer = RawNotificationInput(
            key = "media-1",
            packageName = "com.netease.cloudmusic",
            isOngoing = true,
            notificationCategory = "transport",
            title = "稻香",
            text = "周杰伦",
        )
        assertNull(LiveUpdateClassifier.classify(mediaPlayer))
    }

    @Test
    fun bridgeGateDeduplicatesRateLimitsAndAllowsSignificantJumps() {
        val gate = LiveUpdateBridgeGate(minIntervalMs = 2_500L, significantProgressDelta = 5)
        val base = LiveUpdatePayload(
            key = "ride-1",
            sourcePackage = "com.sdu.didi.psnger",
            category = LiveUpdateCategory.RIDE,
            sourceKind = LiveUpdateSourceKind.HYPEROS_FOCUS,
            title = "司机正在赶来",
            text = "距您 1.2 公里",
            progress = 20,
            progressMax = 100,
            updatedAtMs = 10_000L,
        )

        // First push always dispatches.
        assertTrue(gate.shouldDispatch(base, nowMs = 10_000L))
        assertEquals(1, gate.activeCount())

        // Identical content dropped even after interval.
        assertFalse(gate.shouldDispatch(base.copy(updatedAtMs = 20_000L), nowMs = 20_000L))

        // Minor progress update (+2%) within rate-limit window dropped.
        assertFalse(
            gate.shouldDispatch(
                base.copy(text = "距您 1.1 公里", progress = 22, updatedAtMs = 11_000L),
                nowMs = 11_000L,
            ),
        )

        // Significant progress jump (+10%) bypasses rate-limit window immediately.
        assertTrue(
            gate.shouldDispatch(
                base.copy(text = "距您 0.8 公里", progress = 30, updatedAtMs = 11_500L),
                nowMs = 11_500L,
            ),
        )

        // Title change bypasses rate-limit window immediately.
        assertTrue(
            gate.shouldDispatch(
                base.copy(title = "司机已到达上车点", text = "请尽快上车", progress = 30, updatedAtMs = 12_000L),
                nowMs = 12_000L,
            ),
        )

        // Minor text update after minIntervalMs dispatches.
        assertTrue(
            gate.shouldDispatch(
                base.copy(title = "司机已到达上车点", text = "等待 1 分钟", progress = 30, updatedAtMs = 15_000L),
                nowMs = 15_000L,
            ),
        )

        // Removal only returns true once for bridged keys.
        assertFalse(gate.onRemoved("unknown-key"))
        assertTrue(gate.onRemoved("ride-1"))
        assertFalse(gate.onRemoved("ride-1"))
        assertEquals(0, gate.activeCount())
    }

    @Test
    fun serializesDataLayerJsonWithEscaping() {
        val payload = LiveUpdatePayload(
            key = "k\"1",
            sourcePackage = "com.autonavi.minimap",
            category = LiveUpdateCategory.NAVIGATION,
            sourceKind = LiveUpdateSourceKind.HYPEROS_FOCUS,
            title = "前方\"左转\"",
            text = "进入\\主路",
            shortCriticalText = "200m",
            progress = 50,
            progressMax = 100,
            updatedAtMs = 42L,
        )
        val json = payload.toDataLayerJson("upsert")
        assertTrue(json.contains("\"action\":\"upsert\""))
        assertTrue(json.contains("\"key\":\"k\\\"1\""))
        assertTrue(json.contains("\"title\":\"前方\\\"左转\\\"\""))
        assertTrue(json.contains("\"text\":\"进入\\\\主路\""))
        assertTrue(json.contains("\"shortCriticalText\":\"200m\""))

        val removal = LiveUpdatePayload.buildRemovalJson("k\"1", 99L)
        assertEquals("{\"action\":\"remove\",\"key\":\"k\\\"1\",\"updatedAtMs\":99}", removal)
    }

    @Test
    fun excludesDeskClockTimerNotificationsWhenTimerSyncEnabled_andBridgesWhenDisabled() {
        val expiryFocusParam = """
            {
              "param_v2": {
                "business": "countdown",
                "highlightInfo": {
                  "title": "00:00",
                  "subContent": "计时结束"
                }
              }
            }
        """.trimIndent()

        // DeskClock AlarmService.startForeground(-2, ...) ringing alert.
        val expiryById = RawNotificationInput(
            key = "0|com.android.deskclock|-2|null|10050",
            packageName = PackageNames.DESKCLOCK,
            id = LiveUpdateClassifier.DESKCLOCK_TIMER_ALERT_NOTIFICATION_ID,
            isOngoing = true,
            title = "计时结束",
            text = "01:00",
            miuiFocusParamJson = expiryFocusParam,
            hasMiuiFocusExtra = true,
        )
        assertNull(LiveUpdateClassifier.classify(expiryById, nowMs = 5_000L, timerSyncEnabled = true))
        // Still classified if native timer sync is disabled.
        assertNotNull(LiveUpdateClassifier.classify(expiryById, nowMs = 5_000L, timerSyncEnabled = false))

        // DeskClock ringing alert matched by 00:00 / expiry text even without id == -2.
        val expiryByTitle = expiryById.copy(
            key = "0|com.android.deskclock|99|null|10050",
            id = 99,
        )
        assertNull(LiveUpdateClassifier.classify(expiryByTitle, nowMs = 5_000L, timerSyncEnabled = true))

        // Active running countdown (id == -4) is excluded when timerSyncEnabled == true because
        // WatchTimerHook already bridges it directly with pause/resume/cancel controls.
        val activeCountdown = RawNotificationInput(
            key = "0|com.android.deskclock|-4|null|10050",
            packageName = PackageNames.DESKCLOCK,
            id = LiveUpdateClassifier.DESKCLOCK_TIMER_RUNNING_NOTIFICATION_ID,
            isOngoing = true,
            showChronometer = true,
            chronometerCountDown = true,
            whenMs = 65_000L,
            title = "计时器",
            text = "正在计时",
            miuiFocusParamJson = """{"scene":"timer","ticker":"计时器","content":"计时中","param_v2":{"business":"countdown"}}""",
            hasMiuiFocusExtra = true,
        )
        assertNull(LiveUpdateClassifier.classify(activeCountdown, nowMs = 5_000L, timerSyncEnabled = true))

        // When dedicated timer sync is disabled, the generic live-update bridge still handles it.
        val bridged = LiveUpdateClassifier.classify(activeCountdown, nowMs = 5_000L, timerSyncEnabled = false)
        assertNotNull(bridged)
        assertEquals(LiveUpdateCategory.TIMER, bridged!!.category)
        assertTrue(bridged.showChronometer)
        assertTrue(bridged.chronometerCountDown)
    }
}
