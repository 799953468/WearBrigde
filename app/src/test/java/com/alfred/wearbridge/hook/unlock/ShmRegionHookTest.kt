package com.alfred.wearbridge.hook.unlock

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class ShmRegionHookTest {

    private enum class FakeActionType {
        DO_REMOVE_NOTIFICATION,
        DO_DEEPLINK_LAUNCHER_LOGGING,
    }

    @Suppress("unused")
    private class FakeOnboardingUtil154 {
        companion object {
            @JvmStatic
            fun E(): String = "CN"

            @JvmStatic
            fun B(context: Context): String = "CN"

            @JvmStatic
            fun A(): String = "1.5.4.004"

            @JvmStatic
            fun o(): String = "EU"

            @JvmStatic
            fun p(): String = "CN"

            @JvmStatic
            fun c0(minAge: Int): Boolean = minAge >= 22

            @JvmStatic
            fun n0(context: Context) = Unit
        }
    }

    @Suppress("unused")
    private class FakeOnboardingUtil152 {
        companion object {
            @JvmStatic
            fun D(): String = "CN"

            @JvmStatic
            fun A(context: Context): String = "CN"

            @JvmStatic
            fun F(context: Context): String = "46000"

            @JvmStatic
            fun o(): String = "CN"

            @JvmStatic
            fun n(): String = ""

            @JvmStatic
            fun X(minAge: Int): Boolean = minAge >= 22

            @JvmStatic
            fun h0(context: Context) = Unit
        }
    }

    @Suppress("unused")
    private class FakeOnboardingUtilLegacy {
        companion object {
            @JvmStatic
            fun h(): String = "CN"

            @JvmStatic
            fun g(context: Context): String = "CN"

            @JvmStatic
            fun d(): String = "CN"

            @JvmStatic
            fun A(context: Context): String = "NOT_COUNTRY_IN_LEGACY"

            @JvmStatic
            fun o(): String = "NOT_CSC_IN_LEGACY"
        }
    }

    @Suppress("unused")
    private class FakeAmbiguousIntBoolUtil {
        companion object {
            @JvmStatic
            fun a(x: Int): Boolean = x > 0

            @JvmStatic
            fun b(x: Int): Boolean = x < 0
        }
    }

    @Suppress("unused")
    private class FakeContactUsUtil154 {
        companion object {
            @JvmStatic
            fun k(context: Context): Map<String, String> = mapOf("countryCd" to "CN", "lang" to "zh")
        }
    }

    @Suppress("unused")
    private class FakeContactUsUtil152 {
        companion object {
            @JvmStatic
            fun C(context: Context): Map<String, String> = mapOf("countryCd" to "CN", "lang" to "zh")
        }
    }

    @Suppress("unused")
    private class FakeControlManager154 {
        fun g(action: FakeActionType, target: Any?) = Unit

        companion object {
            @JvmStatic
            fun h(): FakeControlManager154 = FakeControlManager154()
        }
    }

    @Suppress("unused")
    private class FakeControlManager152 {
        fun t0(action: FakeActionType, target: Any?) = Unit

        companion object {
            @JvmStatic
            fun w0(): FakeControlManager152 = FakeControlManager152()
        }
    }

    @Suppress("unused")
    private class FakeRootCheckUtil154 {
        private var b: Array<ByteArray>? = null
        private var c: Array<ByteArray>? = null
        private var f: SecretKeySpec? = null
        private var g: Cipher? = null

        fun k(): Boolean = true
    }

    @Suppress("unused")
    private class FakeRootCheckUtil {
        private var c: Array<ByteArray>? = null
        private var d: ByteArray? = null
        private var f: SecretKeySpec? = null
        private var g: Cipher? = null

        fun j(): Boolean = true
    }

    @Suppress("unused")
    private class UnrelatedTinyClass {
        private var count: Int = 0

        fun j(): Boolean = false
    }

    @Test
    fun findsSavedCountryMethodAcrossShmVersions() {
        val m154 = ShmRegionHook.findSavedCountryMethod(FakeOnboardingUtil154::class.java)
        assertNotNull(m154)
        assertEquals("E", m154!!.name)

        val m152 = ShmRegionHook.findSavedCountryMethod(FakeOnboardingUtil152::class.java)
        assertNotNull(m152)
        assertEquals("D", m152!!.name)

        val mLegacy = ShmRegionHook.findSavedCountryMethod(FakeOnboardingUtilLegacy::class.java)
        assertNotNull(mLegacy)
        assertEquals("h", mLegacy!!.name)

        assertNull(ShmRegionHook.findSavedCountryMethod(UnrelatedTinyClass::class.java))
    }

    @Test
    fun matchesRootCheckUtilOnlyWhenSignatureAndFieldsMatch() {
        val matched154 = ShmRegionHook.matchRootCheckMethod(FakeRootCheckUtil154::class.java, "k")
        assertNotNull(matched154)
        assertEquals("k", matched154!!.name)

        val matched = ShmRegionHook.matchRootCheckMethod(FakeRootCheckUtil::class.java, "j")
        assertNotNull(matched)
        assertEquals("j", matched!!.name)

        assertNull(ShmRegionHook.matchRootCheckMethod(FakeRootCheckUtil::class.java, "e"))
        assertNull(ShmRegionHook.matchRootCheckMethod(UnrelatedTinyClass::class.java, "j"))
    }

    @Test
    fun plansDeepLinksForBpSleepAndIhrnEcgRoutes() {
        val bpDetail = ShmRegionHook.planDeepLink(
            type = "BP",
            target = "SHealthMonitorBpHowToUseDetailActivity",
            action = null,
            uuid = null,
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.BP_DETAIL, bpDetail.route)
        assertEquals("SHealthMonitorBpHowToUseDetailActivity", bpDetail.target)

        val bpMain = ShmRegionHook.planDeepLink(
            type = "BP",
            target = "bp_home",
            action = null,
            uuid = null,
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.NONE, bpMain.route)

        val sleepResult = ShmRegionHook.planDeepLink(
            type = "SLEEP",
            target = null,
            action = "RESULT",
            uuid = "sleep-uuid-123",
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.SLEEP_BROADCAST, sleepResult.route)
        assertEquals("sleep-uuid-123", sleepResult.uuid)

        val sleepOther = ShmRegionHook.planDeepLink(
            type = "SLEEP",
            target = null,
            action = "OPEN",
            uuid = "ignored-uuid",
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.SLEEP_BROADCAST, sleepOther.route)
        assertEquals("", sleepOther.uuid)

        val ihrn = ShmRegionHook.planDeepLink(
            type = "IHRN",
            target = "ecg",
            action = null,
            uuid = null,
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.MAIN_TARGET_TAB, ihrn.route)
        assertEquals("ecg", ihrn.target)

        val ecgNoType = ShmRegionHook.planDeepLink(
            type = null,
            target = "ECG",
            action = null,
            uuid = null,
        )
        assertEquals(ShmRegionHook.DeepLinkRoute.MAIN_TARGET_TAB, ecgNoType.route)
        assertEquals("ECG", ecgNoType.target)
    }

    @Test
    fun matchesControlManagerSingletonAndActionMethod() {
        val binding154 = ShmRegionHook.matchControlManagerBinding(
            FakeControlManager154::class.java,
            FakeActionType::class.java,
        )
        assertNotNull(binding154)
        assertEquals("h", binding154!!.singletonMethod.name)
        assertEquals("g", binding154.actionMethod.name)

        val binding = ShmRegionHook.matchControlManagerBinding(
            FakeControlManager152::class.java,
            FakeActionType::class.java,
        )
        assertNotNull(binding)
        assertEquals("w0", binding!!.singletonMethod.name)
        assertEquals("t0", binding.actionMethod.name)

        assertNull(
            ShmRegionHook.matchControlManagerBinding(
                UnrelatedTinyClass::class.java,
                FakeActionType::class.java,
            ),
        )
    }

    @Test
    fun findsDirectSimAndCscCountryMethodsKeyedByLayout() {
        // 1.5.4 layout must resolve B()/p() and never collide with region-group o().
        val sim154 = ShmRegionHook.findDirectSimCountryMethod(FakeOnboardingUtil154::class.java, "E")
        val csc154 = ShmRegionHook.findDirectCscCountryMethod(FakeOnboardingUtil154::class.java, "E")
        assertEquals("B", sim154?.name)
        assertEquals("p", csc154?.name)

        val sim152 = ShmRegionHook.findDirectSimCountryMethod(FakeOnboardingUtil152::class.java, "D")
        val csc152 = ShmRegionHook.findDirectCscCountryMethod(FakeOnboardingUtil152::class.java, "D")
        assertEquals("A", sim152?.name)
        assertEquals("o", csc152?.name)

        // Legacy layout must resolve g()/d() and never collide with 1.5.2 single-letter A()/o().
        val simLegacy = ShmRegionHook.findDirectSimCountryMethod(FakeOnboardingUtilLegacy::class.java, "h")
        val cscLegacy = ShmRegionHook.findDirectCscCountryMethod(FakeOnboardingUtilLegacy::class.java, "h")
        assertEquals("g", simLegacy?.name)
        assertEquals("d", cscLegacy?.name)

        // Unknown layout must not guess obfuscated single-letter methods.
        assertNull(ShmRegionHook.findDirectSimCountryMethod(FakeOnboardingUtil152::class.java, "unknown"))
        assertNull(ShmRegionHook.findDirectCscCountryMethod(FakeOnboardingUtil152::class.java, "unknown"))
    }

    @Test
    fun rewritesContactUsCountryCodeMapOnlyWhenCountryCdPresent() {
        val method154 = ShmRegionHook.findContactUsCountryMapMethod(FakeContactUsUtil154::class.java, "k")
        assertNotNull(method154)
        assertEquals("k", method154!!.name)

        val method = ShmRegionHook.findContactUsCountryMapMethod(FakeContactUsUtil152::class.java)
        assertNotNull(method)
        assertEquals("C", method!!.name)
        assertNull(ShmRegionHook.findContactUsCountryMapMethod(UnrelatedTinyClass::class.java))

        val rewritten = ShmRegionHook.rewriteCountryCodeMap(
            mapOf("countryCd" to "CN", "lang" to "zh"),
            ShmRegionHook.SPOOFED_SIM_COUNTRY,
        )
        assertEquals(mapOf("countryCd" to "HK", "lang" to "zh"), rewritten)

        assertNull(ShmRegionHook.rewriteCountryCodeMap(mapOf("other" to "value"), "HK"))
        assertNull(ShmRegionHook.rewriteCountryCodeMap("not-a-map", "HK"))
    }

    @Test
    fun findsAgeGateAndCancelNotificationMethodsSafely() {
        val age154 = ShmRegionHook.findAgeGateMethod(FakeOnboardingUtil154::class.java, "E")
        assertNotNull(age154)
        assertEquals("c0", age154!!.name)

        val cancel154 = ShmRegionHook.findCancelNotificationMethod(FakeOnboardingUtil154::class.java)
        assertNotNull(cancel154)
        assertEquals("n0", cancel154!!.name)

        val age152 = ShmRegionHook.findAgeGateMethod(FakeOnboardingUtil152::class.java, "D")
        assertNotNull(age152)
        assertEquals("X", age152!!.name)

        // Unique static (int) -> boolean fallback still finds X even when savedName is null.
        val ageFallback = ShmRegionHook.findAgeGateMethod(FakeOnboardingUtil152::class.java, null)
        assertEquals("X", ageFallback?.name)

        // Ambiguous classes with multiple (int) -> boolean methods must not be guessed.
        assertNull(ShmRegionHook.findAgeGateMethod(FakeAmbiguousIntBoolUtil::class.java, null))

        val cancel152 = ShmRegionHook.findCancelNotificationMethod(FakeOnboardingUtil152::class.java)
        assertNotNull(cancel152)
        assertEquals("h0", cancel152!!.name)
        assertNull(ShmRegionHook.findCancelNotificationMethod(UnrelatedTinyClass::class.java))
    }
}
