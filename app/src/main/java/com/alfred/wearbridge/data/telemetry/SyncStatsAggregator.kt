package com.alfred.wearbridge.data.telemetry

import com.alfred.wearbridge.core.contract.SyncDirection
import java.time.DayOfWeek
import java.time.LocalDate

/** Persisted per-day directional sync counters. */
data class DailySyncBucket(
    val date: LocalDate,
    val watchToPhone: Int = 0,
    val phoneToWatch: Int = 0,
) {
    val total: Int
        get() = watchToPhone + phoneToWatch
}

/** UI-ready daily bar model for the 7-day sync trend chart. */
data class DailySyncStat(
    val label: String,
    val isToday: Boolean,
    val watchToPhone: Int,
    val phoneToWatch: Int,
) {
    val total: Int
        get() = watchToPhone + phoneToWatch
}

/**
 * Pure JVM-testable 7-day sync trend builder and compact bucket serializer.
 *
 * Keeps trend statistics accurate independent of event-log truncation or message wording changes.
 */
object SyncStatsAggregator {
    const val TREND_DAYS = 7
    const val DEFAULT_RETENTION_DAYS = 14

    fun buildWeeklyTrend(
        buckets: Map<LocalDate, DailySyncBucket>,
        today: LocalDate = LocalDate.now(),
    ): List<DailySyncStat> {
        val result = ArrayList<DailySyncStat>(TREND_DAYS)
        for (offset in (TREND_DAYS - 1) downTo 0) {
            val date = today.minusDays(offset.toLong())
            val bucket = buckets[date]
            val isToday = offset == 0
            result.add(
                DailySyncStat(
                    label = if (isToday) "今天" else weekdayLabel(date.dayOfWeek),
                    isToday = isToday,
                    watchToPhone = bucket?.watchToPhone ?: 0,
                    phoneToWatch = bucket?.phoneToWatch ?: 0,
                ),
            )
        }
        return result
    }

    fun increment(
        buckets: Map<LocalDate, DailySyncBucket>,
        date: LocalDate,
        direction: SyncDirection,
        retainDays: Int = DEFAULT_RETENTION_DAYS,
    ): Map<LocalDate, DailySyncBucket> {
        if (direction == SyncDirection.SYSTEM) return buckets
        val cutoff = date.minusDays(retainDays.toLong().coerceAtLeast(TREND_DAYS.toLong()))
        val next = LinkedHashMap<LocalDate, DailySyncBucket>()
        for ((d, b) in buckets) {
            if (!d.isBefore(cutoff)) next[d] = b
        }
        val current = next[date] ?: DailySyncBucket(date)
        next[date] = when (direction) {
            SyncDirection.WATCH_TO_PHONE -> current.copy(watchToPhone = current.watchToPhone + 1)
            SyncDirection.PHONE_TO_WATCH -> current.copy(phoneToWatch = current.phoneToWatch + 1)
            SyncDirection.SYSTEM -> current
        }
        return next
    }

    /** Encodes daily buckets into a compact delimiter string: `yyyy-MM-dd:w2p,p2w;...`. */
    fun encodeBuckets(buckets: Map<LocalDate, DailySyncBucket>): String =
        buckets.values
            .sortedBy { it.date }
            .joinToString(";") { "${it.date}:${it.watchToPhone},${it.phoneToWatch}" }

    /** Decodes compact bucket string safely, ignoring malformed entries. */
    fun decodeBuckets(encoded: String?): Map<LocalDate, DailySyncBucket> {
        if (encoded.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<LocalDate, DailySyncBucket>()
        for (entry in encoded.split(';')) {
            val colon = entry.indexOf(':')
            if (colon <= 0) continue
            val dateStr = entry.substring(0, colon).trim()
            val counts = entry.substring(colon + 1).split(',')
            if (counts.size != 2) continue
            val date = try {
                LocalDate.parse(dateStr)
            } catch (_: Throwable) {
                continue
            }
            val w2p = counts[0].trim().toIntOrNull()?.coerceAtLeast(0) ?: continue
            val p2w = counts[1].trim().toIntOrNull()?.coerceAtLeast(0) ?: continue
            out[date] = DailySyncBucket(date = date, watchToPhone = w2p, phoneToWatch = p2w)
        }
        return out
    }

    /** Backward-compatible fallback for inferring direction on legacy log rows lacking `d`. */
    fun inferLegacyDirection(message: String): SyncDirection =
        if (message.startsWith("手机勿扰")) SyncDirection.PHONE_TO_WATCH
        else SyncDirection.WATCH_TO_PHONE

    private fun weekdayLabel(dayOfWeek: DayOfWeek): String = when (dayOfWeek) {
        DayOfWeek.MONDAY -> "周一"
        DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"
        DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"
        DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }
}
