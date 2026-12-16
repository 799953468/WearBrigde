package com.alfred.wearbridge.core.alarm

/**
 * Pure JVM bidirectional protocol mapper between Xiaomi DeskClock alarms and Samsung Galaxy Watch
 * `AlarmItemModel` wire payloads.
 *
 * Samsung `mRepeatType` encoding (32-bit hex nibbles, 4 bits per day + 4-bit repeat mode):
 * - Low nibble (`& 0xF`): `0x1` = one-time (`ALARM_AT_ONCE`), `0x5` = weekly repeat.
 * - Upper 7 nibbles: Sun=`0x10000000`, Mon=`0x01000000`, Tue=`0x00100000`,
 *   Wed=`0x00010000`, Thu=`0x00001000`, Fri=`0x00000100`, Sat=`0x00000010`.
 *
 * Xiaomi DeskClock `daysofweek` encoding:
 * - `0` = once
 * - bit 0..6 = Mon..Sun (`1, 2, 4, 8, 16, 32, 64`)
 * - `128` = China legal workday (mapped to Mon–Fri on watch for display; phone still executes legal workday)
 * - `256` = China legal off-day (mapped to Sat–Sun on watch for display; phone still executes legal off-day)
 * - `512` = Shift alarm (mapped to one-time with the phone's next computed `alertTime`)
 */
object AlarmProtocolMapper {
    const val XIAOMI_NO_DAY = 0
    const val XIAOMI_MONDAY_TO_FRIDAY = 31
    const val XIAOMI_WEEKENDS = 96
    const val XIAOMI_EVERY_DAY = 127
    const val XIAOMI_LEGAL_WORK_DAY = 128
    const val XIAOMI_LEGAL_OFF_DAY = 256
    const val XIAOMI_SHIFT_DAY = 512

    const val SAMSUNG_REPEAT_ONCE = 0x1
    const val SAMSUNG_REPEAT_WEEKLY = 0x5

    private const val SAMSUNG_SUN = 0x10000000
    private const val SAMSUNG_MON = 0x01000000
    private const val SAMSUNG_TUE = 0x00100000
    private const val SAMSUNG_WED = 0x00010000
    private const val SAMSUNG_THU = 0x00001000
    private const val SAMSUNG_FRI = 0x00000100
    private const val SAMSUNG_SAT = 0x00000010

    /** Maps Xiaomi bit index (0=Mon .. 6=Sun) to its Samsung nibble mask. */
    private val XIAOMI_BIT_TO_SAMSUNG = intArrayOf(
        SAMSUNG_MON, // bit 0: Mon
        SAMSUNG_TUE, // bit 1: Tue
        SAMSUNG_WED, // bit 2: Wed
        SAMSUNG_THU, // bit 3: Thu
        SAMSUNG_FRI, // bit 4: Fri
        SAMSUNG_SAT, // bit 5: Sat
        SAMSUNG_SUN, // bit 6: Sun
    )

    fun toSamsungRepeatType(xiaomiDaysOfWeek: Int): Int {
        val effectiveDays = when (xiaomiDaysOfWeek) {
            XIAOMI_NO_DAY, XIAOMI_SHIFT_DAY -> return SAMSUNG_REPEAT_ONCE
            XIAOMI_LEGAL_WORK_DAY -> XIAOMI_MONDAY_TO_FRIDAY
            XIAOMI_LEGAL_OFF_DAY -> XIAOMI_WEEKENDS
            else -> xiaomiDaysOfWeek and 0x7F
        }
        if (effectiveDays == 0) return SAMSUNG_REPEAT_ONCE

        var mask = SAMSUNG_REPEAT_WEEKLY
        for (bit in 0 until 7) {
            if ((effectiveDays and (1 shl bit)) != 0) {
                mask = mask or XIAOMI_BIT_TO_SAMSUNG[bit]
            }
        }
        return mask
    }

    /** Encodes hour (0..23) and minutes (0..59) into Samsung's HHMM integer format. */
    fun toSamsungAlarmTime(hour: Int, minutes: Int): Int =
        hour.coerceIn(0, 23) * 100 + minutes.coerceIn(0, 59)

    /** Decodes Samsung's HHMM integer into `(hour, minutes)`. */
    fun fromSamsungAlarmTime(alarmTime: Int): Pair<Int, Int> {
        val hour = (alarmTime / 100).coerceIn(0, 23)
        val minutes = (alarmTime % 100).coerceIn(0, 59)
        return hour to minutes
    }

    /**
     * Maps snooze duration in minutes to Samsung's `snzDuration` index:
     * 0 = 5 min, 1 = 10 min, 2 = 15 min, 3 = 30 min.
     */
    fun toSamsungSnoozeDurationIndex(snoozeMinutes: Int): Int = when {
        snoozeMinutes <= 5 -> 0
        snoozeMinutes <= 10 -> 1
        snoozeMinutes <= 15 -> 2
        else -> 3
    }

    /**
     * Maps snooze repeat count to Samsung's `snzRepeat` index:
     * 0 = 3 times, 1 = 5 times, 2 = continuously.
     */
    fun toSamsungSnoozeRepeatIndex(repeatCount: Int): Int = when {
        repeatCount <= 3 -> 0
        repeatCount <= 5 -> 1
        else -> 2
    }

    fun toSamsung(alarm: BridgeAlarm, nowMs: Long): SamsungAlarmPayload {
        val repeatType = toSamsungRepeatType(alarm.daysOfWeek)
        val alertTime = if (alarm.alertTime > 0L) alarm.alertTime else -1L
        val soundType = when {
            alarm.silent -> 0
            alarm.vibrate -> 2
            else -> 1
        }
        val displayLabel = alarm.label.ifBlank {
            when (alarm.daysOfWeek) {
                XIAOMI_LEGAL_WORK_DAY -> "法定工作日"
                XIAOMI_LEGAL_OFF_DAY -> "法定节假日"
                else -> ""
            }
        }
        return SamsungAlarmPayload(
            alarmId = alarm.id,
            alarmName = displayLabel,
            alarmTime = toSamsungAlarmTime(alarm.hour, alarm.minutes),
            bedtimeAlarmTime = -1,
            enable = if (alarm.enabled) 1 else 0,
            snoozeActive = 1,
            alertTime = alertTime,
            snoozeDuration = toSamsungSnoozeDurationIndex(alarm.snoozeMinutes),
            snoozeRepeat = toSamsungSnoozeRepeatIndex(alarm.snoozeRepeatCount),
            snoozeDoneCount = alarm.snoozeDoneCount.coerceAtLeast(0),
            alarmSoundType = soundType,
            dailyBriefing = 0,
            repeatType = repeatType,
            sortOrder = alarm.sortOrder.coerceAtLeast(0),
            currentTime = nowMs,
            groupId = 0,
        )
    }

    fun formatTime(hour: Int, minutes: Int): String =
        "%02d:%02d".format(hour.coerceIn(0, 23), minutes.coerceIn(0, 59))
}
