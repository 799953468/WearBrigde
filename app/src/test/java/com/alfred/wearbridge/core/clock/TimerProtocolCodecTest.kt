package com.alfred.wearbridge.core.clock

import com.alfred.wearbridge.core.health.PureJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TimerProtocolCodecTest {

    @Test
    fun toSamsungTimerStartedJson_matchesSamsungWireSchema() {
        val alert = BridgeTimerAlert(
            inputTimerMillis = 300_000L,
            label = "煮鸡蛋 \"软心\"",
            alertStartedAtMs = 1_760_000_000_000L,
            completedTimers = 2,
        )
        val json = TimerProtocolCodec.toSamsungTimerStartedJson(alert)
        val parsed = PureJson.parse(json) as Map<*, *>

        assertEquals(300_000L, (parsed["inputTimerMillis"] as Number).toLong())
        assertEquals("煮鸡蛋 \"软心\"", parsed["onGoingTimerName"])
        assertEquals(1_760_000_000_000L, (parsed["currentTime"] as Number).toLong())
        assertEquals(2, (parsed["completedTimers"] as Number).toInt())
    }

    @Test
    fun encodeAndDecodeBridgeAlert_roundTripsAndClampsNegatives() {
        val original = BridgeTimerAlert(
            inputTimerMillis = -50L,
            label = "Pasta",
            alertStartedAtMs = -1L,
            completedTimers = 0,
        )
        val decoded = TimerProtocolCodec.decodeBridgeAlert(
            TimerProtocolCodec.encodeBridgeAlert(original),
        )
        assertNotNull(decoded)
        assertEquals(0L, decoded!!.inputTimerMillis)
        assertEquals("Pasta", decoded.label)
        assertEquals(0L, decoded.alertStartedAtMs)
        assertEquals(1, decoded.completedTimers)
    }

    @Test
    fun decodeBridgeAlert_returnsNullOnBlankOrMalformedJson() {
        assertNull(TimerProtocolCodec.decodeBridgeAlert(null))
        assertNull(TimerProtocolCodec.decodeBridgeAlert("   "))
        assertNull(TimerProtocolCodec.decodeBridgeAlert("{not-valid"))
        assertNull(TimerProtocolCodec.decodeBridgeAlert("[1,2,3]"))
    }

    @Test
    fun encodeAndDecodeTimerState_roundTrips() {
        val state = BridgeTimerState(
            state = BridgeTimerState.STATE_RUNNING,
            durationMs = 600_000L,
            remainMs = 420_000L,
            endTimeMs = 1_760_000_420_000L,
            label = "Coffee",
        )
        val decoded = TimerProtocolCodec.decodeTimerState(TimerProtocolCodec.encodeTimerState(state))
        assertEquals(state, decoded)
    }

    @Test
    fun parseWatchPath_mapsKnownPathsOnly() {
        assertEquals(WatchTimerCommand.DISMISS, TimerProtocolCodec.parseWatchPath("/w_timer/dismiss"))
        assertEquals(WatchTimerCommand.RESTART, TimerProtocolCodec.parseWatchPath("/w_timer/restart"))
        assertEquals(
            WatchTimerCommand.FORWARD_TO_PHONE,
            TimerProtocolCodec.parseWatchPath("/w_timer/for_phone"),
        )
        assertNull(TimerProtocolCodec.parseWatchPath("/w_alarm/dismiss"))
        assertNull(TimerProtocolCodec.parseWatchPath(null))
    }

    @Test
    fun sanitizeRestartDurationMs_enforcesDeskClockBounds() {
        assertEquals(60_000L, TimerProtocolCodec.sanitizeRestartDurationMs(60_000L, 300_000L))
        assertEquals(300_000L, TimerProtocolCodec.sanitizeRestartDurationMs(0L, 300_000L))
        assertEquals(300_000L, TimerProtocolCodec.sanitizeRestartDurationMs(500L, 300_000L))
        assertEquals(300_000L, TimerProtocolCodec.sanitizeRestartDurationMs(90_000_000L, 300_000L))
        assertNull(TimerProtocolCodec.sanitizeRestartDurationMs(0L, 0L))
        assertNull(TimerProtocolCodec.sanitizeRestartDurationMs(999L, 86_400_001L))
        assertEquals(1_000L, TimerProtocolCodec.sanitizeRestartDurationMs(1_000L))
        assertEquals(86_400_000L, TimerProtocolCodec.sanitizeRestartDurationMs(86_400_000L))
    }

    @Test
    fun formatDurationLabel_formatsMinutesAndHours() {
        assertEquals("00:00", TimerProtocolCodec.formatDurationLabel(0L))
        assertEquals("00:45", TimerProtocolCodec.formatDurationLabel(45_000L))
        assertEquals("05:00", TimerProtocolCodec.formatDurationLabel(300_000L))
        assertEquals("1:05:09", TimerProtocolCodec.formatDurationLabel(3_909_000L))
    }

    @Test
    fun toSamsungTimerStartedJson_preservesRequiredExactKeysForEmptyLabel() {
        val alert = BridgeTimerAlert(
            inputTimerMillis = 60_000L,
            label = "",
            alertStartedAtMs = 1_766_055_000_000L,
        )
        val json = TimerProtocolCodec.toSamsungTimerStartedJson(alert)
        val parsed = PureJson.parse(json) as Map<*, *>

        assertEquals(
            setOf("inputTimerMillis", "onGoingTimerName", "currentTime", "completedTimers"),
            parsed.keys,
        )
        assertEquals(60_000L, (parsed["inputTimerMillis"] as Number).toLong())
        assertEquals("", parsed["onGoingTimerName"])
        assertEquals(1_766_055_000_000L, (parsed["currentTime"] as Number).toLong())
        assertEquals(1, (parsed["completedTimers"] as Number).toInt())
    }

    @Test
    fun buildLiveCardSpec_formatsRunningPausedAndStoppedStates() {
        val nowMs = 1_766_055_000_000L

        val running = TimerProtocolCodec.buildLiveCardSpec(
            BridgeTimerState(
                state = BridgeTimerState.STATE_RUNNING,
                durationMs = 300_000L,
                remainMs = 299_500L,
                endTimeMs = nowMs + 299_500L,
                label = "煮面",
            ),
            nowMs = nowMs,
        )
        assertNotNull(running)
        assertEquals("煮面", running!!.title)
        assertEquals("计时中 · 共 05:00", running.text)
        // >= 65s leaves shortCriticalText blank so Watch Now Bar activates its live ticking chronometer.
        assertEquals("", running.shortCriticalText)
        assertEquals(true, running.showChronometer)
        assertEquals(true, running.chronometerCountDown)
        assertEquals(nowMs + 299_500L, running.whenMs)
        assertEquals(false, running.isPaused)
        assertEquals(false, running.needsShortCountdownTicker)
        assertEquals(ClockBridgeContract.CMD_TIMER_PAUSE, running.primaryActionCmd)
        assertEquals("暂停", running.primaryActionTitle)
        assertEquals(ClockBridgeContract.CMD_TIMER_CANCEL, running.secondaryActionCmd)
        assertEquals("取消", running.secondaryActionTitle)

        // Running <= 60s (e.g. a 1-minute timer after BLE transit latency) enables the live short-text ticker.
        val runningOneMin = TimerProtocolCodec.buildLiveCardSpec(
            BridgeTimerState(
                state = BridgeTimerState.STATE_RUNNING,
                durationMs = 60_000L,
                remainMs = 59_800L,
                endTimeMs = nowMs + 59_800L,
                label = "   ",
            ),
            nowMs = nowMs,
        )
        assertNotNull(runningOneMin)
        assertEquals("倒计时", runningOneMin!!.title)
        assertEquals("01:00", runningOneMin.shortCriticalText)
        assertEquals(true, runningOneMin.needsShortCountdownTicker)
        assertEquals(nowMs + 59_800L, runningOneMin.whenMs)

        // Paused card disables chronometer and switches primary action to Resume.
        val paused = TimerProtocolCodec.buildLiveCardSpec(
            BridgeTimerState(
                state = BridgeTimerState.STATE_PAUSE,
                durationMs = 300_000L,
                remainMs = 125_000L,
                endTimeMs = 0L,
                label = "煮面",
            ),
            nowMs = nowMs,
        )
        assertNotNull(paused)
        assertEquals("煮面", paused!!.title)
        assertEquals("已暂停 · 剩余 02:05 / 05:00", paused.text)
        assertEquals("暂停 02:05", paused.shortCriticalText)
        assertEquals(false, paused.showChronometer)
        assertEquals(false, paused.chronometerCountDown)
        assertEquals(0L, paused.whenMs)
        assertEquals(true, paused.isPaused)
        assertEquals(ClockBridgeContract.CMD_TIMER_RESUME, paused.primaryActionCmd)
        assertEquals("继续", paused.primaryActionTitle)

        // Stopped and expired states clear the live card.
        assertNull(
            TimerProtocolCodec.buildLiveCardSpec(
                BridgeTimerState(BridgeTimerState.STATE_STOP, 60_000L, 0L, 0L, ""),
                nowMs = nowMs,
            ),
        )
        assertNull(
            TimerProtocolCodec.buildLiveCardSpec(
                BridgeTimerState(BridgeTimerState.STATE_TIME_OFF, 60_000L, 0L, 0L, ""),
                nowMs = nowMs,
            ),
        )
    }
}
