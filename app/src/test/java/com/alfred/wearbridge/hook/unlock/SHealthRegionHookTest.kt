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
    fun preservesRealChinaApkThroughLsposedApi102AndObfuscatedBridgeFrames() {
        val syncIntegrityCallers = listOf(
            "com.samsung.android.sdk.healthdata.privileged.AccountOperation" to "isValidSync",
            "com.samsung.android.sdk.healthdata.privileged.AccountOperation" to "isGuidChanged",
            "com.samsung.android.sdk.healthdata.privileged.util.RemotePreferencesHelper" to "isShdWithdrawn",
            "com.samsung.android.service.health.server.SyncStatusProvider" to "isWithdrawnToShd",
        )
        for ((cls, method) in syncIntegrityCallers) {
            // Real LSPosed / JingMatrix API 102 stack with org.lsposed.lspd + J.callback (no FlavorUtil frame).
            val lsposedStack = arrayOf(
                frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilManaged\$lambda\$0"),
                frame("com.alfred.wearbridge.core.compat.CircuitBreakerEngine", "executeManaged"),
                frame("com.alfred.wearbridge.hook.compat.XposedHookBackend\$installHook\$handle\$1", "intercept"),
                frame("org.lsposed.lspd.impl.LSPosedHookCallback", "proceed"),
                frame("org.lsposed.lspd.impl.LSPosedBridge\$NativeHooker", "callback"),
                frame("J", "callback"),
                frame(cls, method),
            )
            assertTrue(
                "Expected real FlavorUtil.isChinaApk() preserved through org.lsposed/J.callback for $cls.$method",
                SHealthRegionHook.shouldPreserveRealChinaApk(lsposedStack),
            )

            // Unknown/obfuscated third-party Xposed bridge frame with no LSPHooker_ or FlavorUtil frame.
            val unknownBridgeStack = arrayOf(
                frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilManaged\$lambda\$0"),
                frame("o.x1", "dispatch"),
                frame(cls, method),
            )
            assertTrue(
                "Expected fail-safe sync-integrity scan to preserve real FlavorUtil.isChinaApk() for $cls.$method",
                SHealthRegionHook.shouldPreserveRealChinaApk(unknownBridgeStack),
            )
        }

        // Feature callers behind org.lsposed / obfuscated bridge + J.callback still unlock cleanly.
        val featureBehindLsposed = arrayOf(
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilManaged\$lambda\$0"),
            frame("kotlin.jvm.functions.Function1", "invoke"),
            frame("org.lsposed.lspd.impl.LSPosedBridge", "handleHookedMethod"),
            frame("o.x1", "a"),
            frame("J", "callback"),
            frame("xp80", "q"),
            frame("com.samsung.android.app.shealth.home.HomeDashboardActivity", "onCreate"),
        )
        assertFalse(SHealthRegionHook.shouldPreserveRealChinaApk(featureBehindLsposed))
    }

    @Test
    fun unlocksHealthConnectThroughLsposedApi102FramesWithoutLeakingIntoOuterHook() {
        val hcBehindLsposed = arrayOf(
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installHealthConnectManaged\$lambda\$0"),
            frame("org.lsposed.lspd.impl.LSPosedHookCallback", "proceed"),
            frame("o.x1", "a"),
            frame("J", "callback"),
            frame("cfe", "d"),
            frame("com.samsung.android.app.shealth.home.settings.HomeSettingsMainActivity", "onCreate"),
        )
        assertTrue(SHealthRegionHook.shouldUnlockHealthConnect710(hcBehindLsposed))

        // Nested WearBridge hook: non-HC obfuscated caller (`dod.e`) invokes `s080.n0()` while
        // `DataChangeReceiver` sits behind an outer hook deeper in the stack.
        val nestedOuterHookStack = arrayOf(
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installHealthConnectManaged\$lambda\$0"),
            frame("org.lsposed.lspd.impl.LSPosedBridge", "handleHookedMethod"),
            frame("LSPHooker_2", "n0"),
            frame("dod", "e"),
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installGmsTransportManaged\$lambda\$0"),
            frame("LSPHooker_1", "e"),
            frame("com.samsung.android.app.shealth.hsp.DataChangeReceiver", "onReceive"),
        )
        assertFalse(SHealthRegionHook.shouldUnlockHealthConnect710(nestedOuterHookStack))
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

    @Test
    fun globalApkWithChinaAccountBridgesSyncIntegrityAndCloudEndpointsWithoutTouchingGlobalAccounts() {
        val syncStack = arrayOf(
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilManaged\$lambda\$0"),
            frame("org.lsposed.lspd.impl.LSPosedBridge", "handleHookedMethod"),
            frame("J", "callback"),
            frame("com.samsung.android.sdk.healthdata.privileged.AccountOperation", "isValidSync"),
        )
        val featureStack = arrayOf(
            frame("com.alfred.wearbridge.hook.unlock.SHealthRegionHook", "installFlavorUtilManaged\$lambda\$0"),
            frame("org.lsposed.lspd.impl.LSPosedBridge", "handleHookedMethod"),
            frame("J", "callback"),
            frame("bl80", "q"),
        )

        // Play Store Global APK (realIsChinaApk=false) + CN account -> sync integrity bridged to true, features stay false.
        assertTrue(
            SHealthRegionHook.resolveFlavorIsChinaApk(
                realIsChinaApk = false,
                advancedUnlockEnabled = true,
                regionUnlockEnabled = true,
                isChinaAccount = true,
                stackTrace = syncStack,
            ),
        )
        assertFalse(
            SHealthRegionHook.resolveFlavorIsChinaApk(
                realIsChinaApk = false,
                advancedUnlockEnabled = true,
                regionUnlockEnabled = true,
                isChinaAccount = true,
                stackTrace = featureStack,
            ),
        )
        assertEquals(
            SHealthRegionHook.CHINA_CLOUD_ENDPOINT,
            SHealthRegionHook.resolveChinaCloudEndpoint(
                originalUrl = "https://api.samsungcloud.com",
                realIsChinaApk = false,
                regionUnlockEnabled = true,
                isChinaAccount = true,
            ),
        )
        assertTrue(
            SHealthRegionHook.resolveChinaConsentGranted(
                originalGranted = false,
                realIsChinaApk = false,
                regionUnlockEnabled = true,
                isChinaAccount = true,
            ),
        )

        // Play Store Global APK + non-CN account (HK/US) -> untouched global cloud sync.
        assertFalse(
            SHealthRegionHook.resolveFlavorIsChinaApk(
                realIsChinaApk = false,
                advancedUnlockEnabled = true,
                regionUnlockEnabled = true,
                isChinaAccount = false,
                stackTrace = syncStack,
            ),
        )
        assertEquals(
            "https://api.samsungcloud.com",
            SHealthRegionHook.resolveChinaCloudEndpoint(
                originalUrl = "https://api.samsungcloud.com",
                realIsChinaApk = false,
                regionUnlockEnabled = true,
                isChinaAccount = false,
            ),
        )
        assertFalse(
            SHealthRegionHook.resolveChinaConsentGranted(
                originalGranted = false,
                realIsChinaApk = false,
                regionUnlockEnabled = true,
                isChinaAccount = false,
            ),
        )

        // Region unlock disabled -> always preserves real values.
        assertFalse(
            SHealthRegionHook.resolveFlavorIsChinaApk(
                realIsChinaApk = false,
                advancedUnlockEnabled = false,
                regionUnlockEnabled = false,
                isChinaAccount = true,
                stackTrace = syncStack,
            ),
        )
        assertEquals(
            "https://api.samsungcloud.com",
            SHealthRegionHook.resolveChinaCloudEndpoint(
                originalUrl = "https://api.samsungcloud.com",
                realIsChinaApk = false,
                regionUnlockEnabled = false,
                isChinaAccount = true,
            ),
        )

        // Country code normalization.
        assertTrue(SHealthRegionHook.isChinaAccountCountryCode("CN"))
        assertTrue(SHealthRegionHook.isChinaAccountCountryCode(" cn "))
        assertTrue(SHealthRegionHook.isChinaAccountCountryCode("CHN"))
        assertFalse(SHealthRegionHook.isChinaAccountCountryCode("HK"))
        assertFalse(SHealthRegionHook.isChinaAccountCountryCode("US"))
        assertFalse(SHealthRegionHook.isChinaAccountCountryCode(null))
        assertFalse(SHealthRegionHook.isChinaAccountCountryCode(""))
    }
}
