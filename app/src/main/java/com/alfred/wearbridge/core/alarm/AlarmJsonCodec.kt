package com.alfred.wearbridge.core.alarm

import org.json.JSONArray
import org.json.JSONObject

/** Android `org.json` codec for [BridgeAlarm] snapshots passed over IPC. */
object AlarmJsonCodec {

    fun encode(alarm: BridgeAlarm): JSONObject = JSONObject().apply {
        put("id", alarm.id)
        put("hour", alarm.hour)
        put("minutes", alarm.minutes)
        put("daysOfWeek", alarm.daysOfWeek)
        put("alertTime", alarm.alertTime)
        put("enabled", alarm.enabled)
        put("label", alarm.label)
        put("vibrate", alarm.vibrate)
        put("silent", alarm.silent)
        put("snoozeMinutes", alarm.snoozeMinutes)
        put("snoozeRepeatCount", alarm.snoozeRepeatCount)
        put("snoozeDoneCount", alarm.snoozeDoneCount)
        put("sortOrder", alarm.sortOrder)
    }

    fun encodeToString(alarm: BridgeAlarm): String = encode(alarm).toString()

    fun encodeList(alarms: List<BridgeAlarm>): String = JSONArray().apply {
        for (alarm in alarms) {
            put(encode(alarm))
        }
    }.toString()

    fun decode(jsonString: String?): BridgeAlarm? {
        if (jsonString.isNullOrBlank()) return null
        return runCatching { decode(JSONObject(jsonString)) }.getOrNull()
    }

    fun decode(o: JSONObject): BridgeAlarm = BridgeAlarm(
        id = o.getInt("id"),
        hour = o.optInt("hour", 0),
        minutes = o.optInt("minutes", 0),
        daysOfWeek = o.optInt("daysOfWeek", 0),
        alertTime = o.optLong("alertTime", -1L),
        enabled = o.optBoolean("enabled", false),
        label = o.optString("label", ""),
        vibrate = o.optBoolean("vibrate", true),
        silent = o.optBoolean("silent", false),
        snoozeMinutes = o.optInt("snoozeMinutes", 10),
        snoozeRepeatCount = o.optInt("snoozeRepeatCount", 3),
        snoozeDoneCount = o.optInt("snoozeDoneCount", 0),
        sortOrder = o.optInt("sortOrder", 0),
    )

    fun decodeList(jsonString: String?): List<BridgeAlarm> {
        if (jsonString.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonString)
            ArrayList<BridgeAlarm>(arr.length()).apply {
                for (i in 0 until arr.length()) {
                    add(decode(arr.getJSONObject(i)))
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Parses the watch `/w_alarm/update` JSON payload (`AlarmItemModel.toJSON()`). */
    fun decodeWatchUpdate(jsonString: String?): WatchAlarmUpdate? {
        if (jsonString.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(jsonString)
            val id = o.getInt("id")
            val (hour, minutes) = AlarmProtocolMapper.fromSamsungAlarmTime(o.getInt("alarmTime"))
            val enabled = o.getInt("active") == 1
            WatchAlarmUpdate(
                alarmId = id,
                hour = hour,
                minutes = minutes,
                enabled = enabled,
            )
        }.getOrNull()
    }
}
