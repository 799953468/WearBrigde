package com.alfred.wearbridge.core.alarm

/**
 * Platform-neutral alarm snapshot read from Xiaomi DeskClock (`com.android.deskclock`)
 * and transferred across the DeskClock <-> Watch plugin bridge.
 */
data class BridgeAlarm(
    val id: Int,
    val hour: Int,
    val minutes: Int,
    /** Xiaomi DeskClock `daysofweek` bitmask (0=once, bits 0..6=Mon..Sun, 128=workday, 256=offday, 512=shift). */
    val daysOfWeek: Int,
    /** Next ring timestamp in epoch milliseconds, or -1 if unknown. */
    val alertTime: Long,
    val enabled: Boolean,
    val label: String = "",
    val vibrate: Boolean = true,
    val silent: Boolean = false,
    val snoozeMinutes: Int = 10,
    val snoozeRepeatCount: Int = 3,
    val snoozeDoneCount: Int = 0,
    val sortOrder: Int = 0,
)

/**
 * Exact 16-field wire payload matching Samsung `watchuniteplugin`'s
 * `com.samsung.android.companionapps.alarm.model.AlarmItemModel` constructor.
 */
data class SamsungAlarmPayload(
    val alarmId: Int,
    val alarmName: String,
    /** HHMM integer (e.g. 8:20 -> 820, 23:05 -> 2305). */
    val alarmTime: Int,
    val bedtimeAlarmTime: Int,
    val enable: Int,
    val snoozeActive: Int,
    val alertTime: Long,
    val snoozeDuration: Int,
    val snoozeRepeat: Int,
    val snoozeDoneCount: Int,
    val alarmSoundType: Int,
    val dailyBriefing: Int,
    val repeatType: Int,
    val sortOrder: Int,
    val currentTime: Long,
    val groupId: Int,
)

/** Parsed update request sent by the Galaxy Watch via `/w_alarm/update`. */
data class WatchAlarmUpdate(
    val alarmId: Int,
    val hour: Int,
    val minutes: Int,
    val enabled: Boolean,
)
