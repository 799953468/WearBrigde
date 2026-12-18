package com.alfred.wearbridge.core.alarm

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmProtocolMapperTest {

    @Test
    fun mapsOnceAndShiftToOneTimeRepeatType() {
        assertEquals(0x1, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_NO_DAY))
        assertEquals(0x1, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_SHIFT_DAY))
    }

    @Test
    fun mapsIndividualWeekdaysToSamsungNibbles() {
        // Xiaomi bits: 0=Mon, 1=Tue, 2=Wed, 3=Thu, 4=Fri, 5=Sat, 6=Sun
        // Samsung nibbles: Sun=0x10000000 .. Sat=0x00000010, low nibble=0x5
        assertEquals(0x01000005, AlarmProtocolMapper.toSamsungRepeatType(1 shl 0)) // Mon
        assertEquals(0x00100005, AlarmProtocolMapper.toSamsungRepeatType(1 shl 1)) // Tue
        assertEquals(0x00010005, AlarmProtocolMapper.toSamsungRepeatType(1 shl 2)) // Wed
        assertEquals(0x00001005, AlarmProtocolMapper.toSamsungRepeatType(1 shl 3)) // Thu
        assertEquals(0x00000105, AlarmProtocolMapper.toSamsungRepeatType(1 shl 4)) // Fri
        assertEquals(0x00000015, AlarmProtocolMapper.toSamsungRepeatType(1 shl 5)) // Sat
        assertEquals(0x10000005, AlarmProtocolMapper.toSamsungRepeatType(1 shl 6)) // Sun
    }

    @Test
    fun mapsPresetsAndChinaLegalDays() {
        assertEquals(0x01111105, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_MONDAY_TO_FRIDAY))
        assertEquals(0x01111105, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_LEGAL_WORK_DAY))
        assertEquals(0x10000015, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_WEEKENDS))
        assertEquals(0x10000015, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_LEGAL_OFF_DAY))
        assertEquals(0x11111115, AlarmProtocolMapper.toSamsungRepeatType(AlarmProtocolMapper.XIAOMI_EVERY_DAY))
    }

    @Test
    fun alarmTimeRoundTripsAndClamps() {
        assertEquals(820, AlarmProtocolMapper.toSamsungAlarmTime(8, 20))
        assertEquals(2359, AlarmProtocolMapper.toSamsungAlarmTime(23, 59))
        assertEquals(0, AlarmProtocolMapper.toSamsungAlarmTime(0, 0))
        assertEquals(8 to 20, AlarmProtocolMapper.fromSamsungAlarmTime(820))
        assertEquals(23 to 59, AlarmProtocolMapper.fromSamsungAlarmTime(2359))
        assertEquals(0 to 5, AlarmProtocolMapper.fromSamsungAlarmTime(5))
    }

    @Test
    fun mapsFullBridgeAlarmToSamsungPayload() {
        val alarm = BridgeAlarm(
            id = 2,
            hour = 8,
            minutes = 20,
            daysOfWeek = AlarmProtocolMapper.XIAOMI_LEGAL_WORK_DAY,
            alertTime = 1_797_380_400_000L,
            enabled = true,
            label = "",
            vibrate = true,
            silent = false,
            snoozeMinutes = 10,
            snoozeRepeatCount = 3,
            sortOrder = 1,
        )
        val payload = AlarmProtocolMapper.toSamsung(alarm, nowMs = 1_797_300_000_000L)

        assertEquals(2, payload.alarmId)
        assertEquals("法定工作日", payload.alarmName)
        assertEquals(820, payload.alarmTime)
        assertEquals(-1, payload.bedtimeAlarmTime)
        assertEquals(1, payload.enable)
        assertEquals(1, payload.snoozeActive)
        assertEquals(1_797_380_400_000L, payload.alertTime)
        assertEquals(1, payload.snoozeDuration)
        assertEquals(0, payload.snoozeRepeat)
        assertEquals(2, payload.alarmSoundType)
        assertEquals(0, payload.dailyBriefing)
        assertEquals(0x01111105, payload.repeatType)
        assertEquals(1, payload.sortOrder)
        assertEquals(1_797_300_000_000L, payload.currentTime)
        assertEquals(0, payload.groupId)
    }

    @Test
    fun preservesExplicitLabelAndSilentSoundType() {
        val alarm = BridgeAlarm(
            id = 5,
            hour = 6,
            minutes = 5,
            daysOfWeek = AlarmProtocolMapper.XIAOMI_LEGAL_WORK_DAY,
            alertTime = 0L,
            enabled = false,
            label = "早起跑步",
            vibrate = false,
            silent = true,
            snoozeMinutes = 5,
            snoozeRepeatCount = 5,
        )
        val payload = AlarmProtocolMapper.toSamsung(alarm, nowMs = 100L)
        assertEquals("早起跑步", payload.alarmName)
        assertEquals(0, payload.enable)
        assertEquals(-1L, payload.alertTime)
        assertEquals(0, payload.alarmSoundType)
        assertEquals(0, payload.snoozeDuration)
        assertEquals(1, payload.snoozeRepeat)
    }

    @Test
    fun mapsRingingOneTimeAlarmWithActiveStateAndTriggerTimestamp() {
        val triggerMs = 1_797_400_200_000L
        val alarm = BridgeAlarm(
            id = 9,
            hour = 7,
            minutes = 30,
            daysOfWeek = AlarmProtocolMapper.XIAOMI_NO_DAY,
            alertTime = triggerMs,
            enabled = true,
            label = "晨会",
            vibrate = true,
            silent = false,
            snoozeMinutes = 10,
            snoozeRepeatCount = 3,
        )
        val payload = AlarmProtocolMapper.toSamsung(alarm, nowMs = triggerMs)
        assertEquals(9, payload.alarmId)
        assertEquals("晨会", payload.alarmName)
        assertEquals(730, payload.alarmTime)
        assertEquals(1, payload.enable)
        assertEquals(triggerMs, payload.alertTime)
        assertEquals(AlarmProtocolMapper.SAMSUNG_REPEAT_ONCE, payload.repeatType)
        assertEquals(triggerMs, payload.currentTime)
    }
}
