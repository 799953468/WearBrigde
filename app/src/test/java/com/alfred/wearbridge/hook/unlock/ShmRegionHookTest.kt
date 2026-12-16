package com.alfred.wearbridge.hook.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

class ShmRegionHookTest {

    @Suppress("unused")
    private class FakeOnboardingUtil152 {
        companion object {
            @JvmStatic
            fun D(): String = "CN"

            @JvmStatic
            fun n(): String = ""
        }
    }

    @Suppress("unused")
    private class FakeOnboardingUtilLegacy {
        companion object {
            @JvmStatic
            fun h(): String = "CN"
        }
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
        val matched = ShmRegionHook.matchRootCheckMethod(FakeRootCheckUtil::class.java, "j")
        assertNotNull(matched)
        assertEquals("j", matched!!.name)

        assertNull(ShmRegionHook.matchRootCheckMethod(FakeRootCheckUtil::class.java, "e"))
        assertNull(ShmRegionHook.matchRootCheckMethod(UnrelatedTinyClass::class.java, "j"))
    }
}
