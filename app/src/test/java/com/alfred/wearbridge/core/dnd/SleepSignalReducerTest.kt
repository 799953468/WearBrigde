package com.alfred.wearbridge.core.dnd

import com.alfred.wearbridge.core.config.SyncConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSignalReducerTest {

    @Test
    fun resolvesKnownWatchChannelPaths() {
        assertEquals(
            WatchChannel.BEDTIME,
            WatchChannel.fromPath("/w_module_sec_watch_setting/bedtime/turn_on_now"),
        )
        assertEquals(
            WatchChannel.WATCH_DND,
            WatchChannel.fromPath("/w_module_sec_watch_setting/phone/dnd/dnd_turn_on_now"),
        )
        assertNull(WatchChannel.fromPath("/other/path"))
    }

    @Test
    fun duplicateRawValueIsIgnored() {
        val reducer = SleepSignalReducer()
        val config = SyncConfig()

        val first = reducer.onChannelUpdate(WatchChannel.BEDTIME, true, config)
        assertTrue(first.rawStateChanged)
        assertEquals(ApplyDirective(sleeping = true, wasSleeping = false), first.applyNow)

        val duplicate = reducer.onChannelUpdate(WatchChannel.BEDTIME, true, config)
        assertFalse(duplicate.rawStateChanged)
        assertNull(duplicate.applyNow)
        assertNull(duplicate.scheduleOffDelayMs)
    }

    @Test
    fun channelsRespectIndividualSwitchesAndOrCombination() {
        val reducer = SleepSignalReducer()
        val bedtimeOnly = SyncConfig(sleepToDnd = true, watchDndToDnd = false)

        val dndOn = reducer.onChannelUpdate(WatchChannel.WATCH_DND, true, bedtimeOnly)
        assertTrue(dndOn.rawStateChanged)
        assertNull(dndOn.applyNow)
        assertFalse(reducer.isEffectiveSleeping(bedtimeOnly))

        val bothEnabled = SyncConfig(sleepToDnd = true, watchDndToDnd = true)
        assertTrue(reducer.isEffectiveSleeping(bothEnabled))

        val bedOn = reducer.onChannelUpdate(WatchChannel.BEDTIME, true, bothEnabled)
        assertEquals(ApplyDirective(sleeping = true, wasSleeping = false), bedOn.applyNow)

        // Turning bedtime off while watch DND is still on keeps effectiveSleeping = true
        val bedOff = reducer.onChannelUpdate(WatchChannel.BEDTIME, false, bothEnabled)
        assertTrue(bedOff.rawStateChanged)
        assertNull(bedOff.applyNow)
        assertNull(bedOff.scheduleOffDelayMs)
        assertTrue(reducer.isEffectiveSleeping(bothEnabled))
    }

    @Test
    fun flappingBackToSleepCancelsPendingOffAndInvalidatesOldToken() {
        val reducer = SleepSignalReducer()
        val config = SyncConfig(offDelayMs = 3_000L)

        reducer.onChannelUpdate(WatchChannel.BEDTIME, true, config)
        val offScheduled = reducer.onChannelUpdate(WatchChannel.BEDTIME, false, config)
        assertEquals(3_000L, offScheduled.scheduleOffDelayMs)
        assertTrue(offScheduled.offToken > 0L)
        assertNull(offScheduled.applyNow)

        val backOn = reducer.onChannelUpdate(WatchChannel.BEDTIME, true, config)
        assertTrue(backOn.cancelPendingOff)
        // Already lastSent == true, so no redundant ApplyImmediate
        assertNull(backOn.applyNow)

        // Old token firing after cancellation must be ignored
        assertNull(reducer.onOffTimerFired(offScheduled.offToken, config))
    }

    @Test
    fun offTimerFiresWithWasSleepingFlagAfterTrueSleep() {
        val reducer = SleepSignalReducer()
        val config = SyncConfig(offDelayMs = 1_500L)

        reducer.onChannelUpdate(WatchChannel.BEDTIME, true, config)
        val scheduled = reducer.onChannelUpdate(WatchChannel.BEDTIME, false, config)
        val directive = reducer.onOffTimerFired(scheduled.offToken, config)

        assertNotNull(directive)
        assertEquals(ApplyDirective(sleeping = false, wasSleeping = true), directive)
    }

    @Test
    fun initialAwakeEventAfterProcessRestartMarksWasSleepingFalse() {
        val reducer = SleepSignalReducer()
        val config = SyncConfig(offDelayMs = 1_500L)

        val scheduled = reducer.onChannelUpdate(WatchChannel.BEDTIME, false, config)
        val directive = reducer.onOffTimerFired(scheduled.offToken, config)

        assertEquals(ApplyDirective(sleeping = false, wasSleeping = false), directive)
        assertFalse(
            SleepSignalReducer.shouldReportWatchToPhone(
                sleeping = false,
                wasSleeping = false,
                result = DndApplyResult.UNCHANGED,
            ),
        )
        assertTrue(
            SleepSignalReducer.shouldReportWatchToPhone(
                sleeping = false,
                wasSleeping = false,
                result = DndApplyResult.TURNED_OFF,
            ),
        )
    }
}
