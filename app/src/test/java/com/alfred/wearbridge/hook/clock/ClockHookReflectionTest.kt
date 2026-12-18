package com.alfred.wearbridge.hook.clock

import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test

class ClockHookReflectionTest {

    @Suppress("unused")
    private class FakeCompanionAndSingleton {
        companion object {
            @JvmField
            val INSTANCE: FakeCompanionAndSingleton = FakeCompanionAndSingleton()
        }
    }

    @Test
    fun bridgeMethodPrefixes_doNotCollideWithAlarmBridgeContract() {
        assertFalse(ClockBridgeContract.METHOD_TIMER_DISMISS.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_TIMER_RESTART.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_TIMER_PAUSE.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_TIMER_RESUME.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_TIMER_CANCEL.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_TIMER_STATE.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertFalse(ClockBridgeContract.METHOD_WORLDCLOCK_LIST.startsWith(AlarmBridgeContract.METHOD_PREFIX))
        assertEquals(AlarmBridgeContract.DESKCLOCK_BRIDGE_URI, ClockBridgeContract.DESKCLOCK_BRIDGE_URI)
    }

    @Test
    fun configKeys_matchCoordinatedContract() {
        assertEquals("timer_sync_enabled", ClockBridgeContract.KEY_TIMER_SYNC_ENABLED)
        assertEquals("world_clock_sync_enabled", ClockBridgeContract.KEY_WORLD_CLOCK_SYNC_ENABLED)
        assertEquals("calendar_enhance_enabled", ClockBridgeContract.KEY_CALENDAR_ENHANCE_ENABLED)
    }

    @Test
    fun staticFieldByType_resolvesCompanionNotSingletonInstance() {
        val resolved = Reflect.getStaticFieldByType(
            FakeCompanionAndSingleton::class.java,
            setOf(FakeCompanionAndSingleton.Companion::class.java.name),
        )
        assertNotNull(resolved)
        assertSame(FakeCompanionAndSingleton.Companion, resolved)
    }

    @Test
    fun hookEntrypoints_acceptHookTargetAndIgnoreUnrelatedPackages() {
        val entrypoints: List<(HookTarget) -> Unit> = listOf(
            DeskClockTimerHook::installEarly,
            WatchTimerHook::installEarly,
            WatchWorldClockHook::install,
            WatchCalendarHook::install,
        )
        val unrelatedTarget = HookTarget(
            packageName = "com.example.unrelated",
            processName = "com.example.unrelated",
            classLoader = ClockHookReflectionTest::class.java.classLoader!!,
        )
        for (install in entrypoints) {
            install(unrelatedTarget)
        }
    }
}
