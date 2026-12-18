package com.alfred.wearbridge.hook.unlock

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class SHealthRegionHookTest {

    private class FakeChannel

    @Suppress("unused")
    private class FakeGmsHelper {
        @JvmField
        var label: String = ""

        @JvmField
        var hostContext: Context? = null

        fun sendMessage(payload: String): Boolean = payload.isNotEmpty()

        fun readSummary(): String = label

        fun isUnavailable(): Boolean = true

        companion object {
            @JvmField
            var staticContext: Context? = null

            @JvmStatic
            fun staticFlag(): Boolean = true
        }
    }

    @Suppress("unused")
    private class EmptyHelper {
        @JvmField
        var count: Int = 0

        fun readCount(): Int = count
    }

    @Suppress("unused")
    private class FakeListener {
        fun mismatchedMethod(stream: InputStream, tag: String, helper: FakeGmsHelper) = Unit

        fun closeChannel(stream: InputStream, channel: FakeChannel, helper: FakeGmsHelper) = Unit
    }

    @Suppress("unused")
    private class ListenerWithoutCloseChannel {
        fun onMessage(payload: String) = Unit
    }

    @Suppress("unused")
    private class FakeFlavorUtil {
        companion object {
            @JvmStatic
            fun isChinaApk(): Boolean = true
        }
    }

    @Suppress("unused")
    private class FakeCscChinaRepository {
        fun isChinaDevice(): Boolean = true
    }

    private fun frame(className: String, methodName: String): StackTraceElement =
        StackTraceElement(className, methodName, "Source.java", 1)

    private fun stackWithCallers(
        hookedClass: String,
        hookedMethod: String,
        vararg callers: Pair<String, String>,
    ): Array<StackTraceElement> = buildList {
        add(frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilBypass"))
        add(frame("LSPHooker_77", hookedMethod))
        add(frame("io.github.libxposed.service.XposedHooker", "beforeHookedMethod"))
        add(frame(hookedClass, hookedMethod))
        for ((cls, method) in callers) {
            add(frame(cls, method))
        }
    }.toTypedArray()

    @Test
    fun resolvesGmsWearableHelperFromListenerMethodSignature() {
        val resolved = SHealthRegionHook.resolveGmsWearableHelper(
            listenerClass = FakeListener::class.java,
            channelTypeName = FakeChannel::class.java.name,
        )
        assertEquals(FakeGmsHelper::class.java, resolved)

        assertNull(
            SHealthRegionHook.resolveGmsWearableHelper(
                listenerClass = ListenerWithoutCloseChannel::class.java,
                channelTypeName = FakeChannel::class.java.name,
            ),
        )
    }

    @Test
    fun findsInstanceNoArgBooleanTransportCheckMethod() {
        val method = SHealthRegionHook.findTransportUnavailableMethod(FakeGmsHelper::class.java)
        assertEquals("isUnavailable", method?.name)
        assertNull(SHealthRegionHook.findTransportUnavailableMethod(EmptyHelper::class.java))
    }

    @Test
    fun findsInstanceContextFieldAndIgnoresStaticOrOtherFields() {
        val field = SHealthRegionHook.findContextField(FakeGmsHelper::class.java)
        assertNotNull(field)
        assertEquals("hostContext", field!!.name)
        assertNull(field.get(FakeGmsHelper()))
        assertNull(SHealthRegionHook.findContextField(EmptyHelper::class.java))
    }

    @Test
    fun unblocksOnlyWhenBlockedByRegionAndGmsIsEnabled() {
        assertFalse(
            SHealthRegionHook.shouldReportTransportUnavailable(
                originalBlocked = false,
                gmsEnabled = false,
            ),
        )
        assertFalse(
            SHealthRegionHook.shouldReportTransportUnavailable(
                originalBlocked = false,
                gmsEnabled = true,
            ),
        )
        assertFalse(
            SHealthRegionHook.shouldReportTransportUnavailable(
                originalBlocked = true,
                gmsEnabled = true,
            ),
        )
        assertTrue(
            SHealthRegionHook.shouldReportTransportUnavailable(
                originalBlocked = true,
                gmsEnabled = false,
            ),
        )
    }

    @Test
    fun preservesRealChinaApkForSyncIntegrityCallersAndUnlocksFeatureCallers() {
        val syncIntegrityCallers = listOf(
            "com.samsung.android.sdk.healthdata.privileged.AccountOperation" to "isValidSync",
            "com.samsung.android.sdk.healthdata.privileged.AccountOperation" to "isGuidChanged",
            "com.samsung.android.sdk.healthdata.privileged.util.RemotePreferencesHelper" to "isShdWithdrawn",
            "com.samsung.android.service.health.server.SyncStatusProvider" to "isWithdrawnToShd",
        )
        for ((cls, method) in syncIntegrityCallers) {
            assertTrue(
                "Expected real FlavorUtil.isChinaApk() preserved for $cls.$method",
                SHealthRegionHook.shouldPreserveRealChinaApk(
                    stackWithCallers(SHealthRegionHook.FLAVOR_UTIL_CLASS, "isChinaApk", cls to method),
                ),
            )
        }

        val featureCallers = listOf(
            "xp80" to "q",
            "si3" to "e",
            "zsk" to "e",
            "zsk" to "f",
            "ysq" to "a",
            "v0f" to "<init>",
            "com.samsung.android.app.shealth.tracker.sleepcoachingplus.ui.coachingroom.view.DailyHabitsRoomView" to "d",
            "com.samsung.android.app.shealth.tracker.hearthealth.ui.activity.HeartHealthMainActivity" to "G1",
        )
        for ((cls, method) in featureCallers) {
            assertFalse(
                "Expected FlavorUtil.isChinaApk() spoofed false for $cls.$method",
                SHealthRegionHook.shouldPreserveRealChinaApk(
                    stackWithCallers(SHealthRegionHook.FLAVOR_UTIL_CLASS, "isChinaApk", cls to method),
                ),
            )
        }

        // Empty or framework-only stack defaults safely to preserving real value.
        assertTrue(SHealthRegionHook.shouldPreserveRealChinaApk(emptyArray()))
    }

    @Test
    fun unlocksHealthConnect710OnlyForHealthConnectCallers() {
        val hcCallers = listOf(
            "cfe" to "d",
            "com.samsung.android.app.shealth.hsp.DataChangeReceiver" to "onReceive",
        )
        for ((cls, method) in hcCallers) {
            assertTrue(
                "Expected Health Connect unlock for $cls.$method",
                SHealthRegionHook.shouldUnlockHealthConnect710(
                    stackWithCallers("s080", "n0", cls to method),
                ),
            )
        }

        val nonHcCallers = listOf(
            "com.samsung.android.app.shealth.home.oobe2.view.HomeOobeWelcomeFragment" to "q0",
            "com.samsung.android.app.shealth.home.settings.account.HomeAccountActivity" to "onResume",
            "com.samsung.android.app.shealth.tracker.sport.workout.result.main.ExerciseWorkoutResultMainActivity" to "onCreate",
            "com.samsung.android.app.shealth.tracker.food.ui.activity.scanfood.TrackerFoodScanHostActivity" to "G1",
        )
        for ((cls, method) in nonHcCallers) {
            assertFalse(
                "Expected passthrough for non-HealthConnect caller $cls.$method",
                SHealthRegionHook.shouldUnlockHealthConnect710(
                    stackWithCallers("s080", "n0", cls to method),
                ),
            )
        }
        assertFalse(SHealthRegionHook.shouldUnlockHealthConnect710(emptyArray()))
    }

    @Test
    fun findsFlavorUtilAndCscChinaRepositoryMethods() {
        val flavorMethod = SHealthRegionHook.findFlavorIsChinaApkMethod(FakeFlavorUtil::class.java)
        assertNotNull(flavorMethod)
        assertEquals("isChinaApk", flavorMethod!!.name)
        assertNull(SHealthRegionHook.findFlavorIsChinaApkMethod(EmptyHelper::class.java))

        val cscMethod = SHealthRegionHook.findCscChinaDeviceMethod(FakeCscChinaRepository::class.java)
        assertNotNull(cscMethod)
        assertEquals("isChinaDevice", cscMethod!!.name)
        assertNull(SHealthRegionHook.findCscChinaDeviceMethod(EmptyHelper::class.java))
    }
}
