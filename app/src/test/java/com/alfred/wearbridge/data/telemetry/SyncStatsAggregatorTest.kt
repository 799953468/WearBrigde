package com.alfred.wearbridge.data.telemetry

import com.alfred.wearbridge.core.contract.SyncDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SyncStatsAggregatorTest {

    @Test
    fun buildWeeklyTrendCoversSevenDaysEndingToday() {
        // 2026-12-12 is a Saturday
        val today = LocalDate.of(2026, 12, 12)
        val buckets = mapOf(
            today to DailySyncBucket(today, watchToPhone = 3, phoneToWatch = 1),
            today.minusDays(2) to DailySyncBucket(today.minusDays(2), watchToPhone = 2, phoneToWatch = 4),
            today.minusDays(8) to DailySyncBucket(today.minusDays(8), watchToPhone = 9, phoneToWatch = 9),
        )

        val trend = SyncStatsAggregator.buildWeeklyTrend(buckets, today)
        assertEquals(7, trend.size)

        // Expected weekday sequence: Sun..Fri + "今天"
        assertEquals(listOf("周日", "周一", "周二", "周三", "周四", "周五", "今天"), trend.map { it.label })
        assertTrue(trend.last().isToday)
        assertTrue(trend.dropLast(1).none { it.isToday })

        assertEquals(3, trend.last().watchToPhone)
        assertEquals(1, trend.last().phoneToWatch)
        assertEquals(4, trend.last().total)

        // 2 days ago = index 4 (Thursday)
        assertEquals(2, trend[4].watchToPhone)
        assertEquals(4, trend[4].phoneToWatch)
        assertEquals(6, trend[4].total)

        // Days without data default to 0, and 8-day-old bucket is excluded
        assertEquals(0, trend[0].total)
    }

    @Test
    fun incrementUpdatesDirectionsIgnoresSystemAndPrunesStaleBuckets() {
        val today = LocalDate.of(2026, 12, 12)
        val staleDate = today.minusDays(20)
        val initial = mapOf(
            staleDate to DailySyncBucket(staleDate, watchToPhone = 5, phoneToWatch = 5),
        )

        val afterW2p = SyncStatsAggregator.increment(initial, today, SyncDirection.WATCH_TO_PHONE)
        assertFalse(staleDate in afterW2p)
        assertEquals(DailySyncBucket(today, watchToPhone = 1, phoneToWatch = 0), afterW2p[today])

        val afterP2w = SyncStatsAggregator.increment(afterW2p, today, SyncDirection.PHONE_TO_WATCH)
        assertEquals(DailySyncBucket(today, watchToPhone = 1, phoneToWatch = 1), afterP2w[today])

        val afterSystem = SyncStatsAggregator.increment(afterP2w, today, SyncDirection.SYSTEM)
        assertEquals(afterP2w, afterSystem)
    }

    @Test
    fun encodeAndDecodeBucketsRoundTripsAndSkipsCorruptEntries() {
        val d1 = LocalDate.of(2026, 12, 10)
        val d2 = LocalDate.of(2026, 12, 12)
        val original = mapOf(
            d2 to DailySyncBucket(d2, watchToPhone = 4, phoneToWatch = 2),
            d1 to DailySyncBucket(d1, watchToPhone = 1, phoneToWatch = 0),
        )

        val encoded = SyncStatsAggregator.encodeBuckets(original)
        assertEquals("2026-12-10:1,0;2026-12-12:4,2", encoded)
        assertEquals(original, SyncStatsAggregator.decodeBuckets(encoded))

        val decodedWithGarbage = SyncStatsAggregator.decodeBuckets(
            "bad-entry;2026-12-10:3,5;not-a-date:1,1;2026-12-11:oops,2",
        )
        assertEquals(
            mapOf(d1 to DailySyncBucket(d1, watchToPhone = 3, phoneToWatch = 5)),
            decodedWithGarbage,
        )
        assertTrue(SyncStatsAggregator.decodeBuckets(null).isEmpty())
        assertTrue(SyncStatsAggregator.decodeBuckets("").isEmpty())
    }

    @Test
    fun inferLegacyDirectionHandlesKnownMessagePrefixes() {
        assertEquals(
            SyncDirection.PHONE_TO_WATCH,
            SyncStatsAggregator.inferLegacyDirection("手机勿扰变化，已推送到手表"),
        )
        assertEquals(
            SyncDirection.WATCH_TO_PHONE,
            SyncStatsAggregator.inferLegacyDirection("手表进入睡眠，已开启手机勿扰（仅限优先打扰）"),
        )
        assertEquals(
            SyncDirection.WATCH_TO_PHONE,
            SyncStatsAggregator.inferLegacyDirection("备用链路：已关闭手机勿扰"),
        )
    }
}
