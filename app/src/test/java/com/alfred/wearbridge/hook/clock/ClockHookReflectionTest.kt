package com.alfred.wearbridge.hook.clock

import com.alfred.wearbridge.core.clock.BridgeWorldClockCity
import com.alfred.wearbridge.core.clock.ClockBridgeContract
import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.hook.alarm.DeskClockAlarmHook
import com.alfred.wearbridge.hook.runtime.HookCapabilities
import com.alfred.wearbridge.hook.runtime.HookTarget
import com.alfred.wearbridge.hook.runtime.Reflect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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

    @Suppress("unused")
    private class FakeCitySyncItem(
        val id: Int,
        val ts: Long,
    )

    @Suppress("unused")
    private class FakeClockSyncData(
        val items: ArrayList<*>,
        val sseJson: String,
    )

    @Test
    fun buildWorldClockReturnValue_supportsWatch7ArrayListAndWatchUniteClockSyncData() {
        val cl = ClockHookReflectionTest::class.java.classLoader!!
        val cities = listOf(
            BridgeWorldClockCity(
                rowId = 1,
                cityCode = "CN-BJ",
                cityName = "Beijing",
                countryName = "China",
                timeZoneId = "Asia/Shanghai",
            ),
        )

        // Watch7 plugin returns ArrayList<CitySyncItem> directly (no ClockSyncData class in APK).
        val watch7Result = WatchWorldClockHook.buildWorldClockReturnValue(
            cl = cl,
            returnType = ArrayList::class.java,
            cities = cities,
            timestampMs = 1_760_000_000_000L,
            citySyncItemClassName = FakeCitySyncItem::class.java.name,
            clockSyncDataClassName = "com.example.NonExistentClockSyncData",
        )
        assertTrue(watch7Result is ArrayList<*>)
        val items = watch7Result as ArrayList<*>
        assertEquals(1, items.size)
        assertTrue(items[0] is FakeCitySyncItem)

        // WatchUnite plugin returns ClockSyncData(ArrayList<CitySyncItem>, String sseCityJson).
        val watchUniteResult = WatchWorldClockHook.buildWorldClockReturnValue(
            cl = cl,
            returnType = FakeClockSyncData::class.java,
            cities = cities,
            timestampMs = 1_760_000_000_000L,
            citySyncItemClassName = FakeCitySyncItem::class.java.name,
            clockSyncDataClassName = FakeClockSyncData::class.java.name,
        )
        assertTrue(watchUniteResult is FakeClockSyncData)
        val syncData = watchUniteResult as FakeClockSyncData
        assertEquals(1, syncData.items.size)
        assertTrue(syncData.sseJson.contains("Asia/Shanghai"))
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

    @Test
    fun deskClockHooks_bailOutWhenAdditionProviderIsAbsent() {
        val cl = ClockHookReflectionTest::class.java.classLoader!!
        assertFalse(HookCapabilities.isAdaptedXiaomiDeskClock(cl))

        val aospDeskClockTarget = HookTarget(
            packageName = PackageNames.DESKCLOCK,
            processName = PackageNames.DESKCLOCK,
            classLoader = cl,
        )
        // Must return immediately without touching AlarmProvider/AlarmService or libxposed.
        DeskClockAlarmHook.installEarly(aospDeskClockTarget)
        DeskClockTimerHook.installEarly(aospDeskClockTarget)
    }
}
