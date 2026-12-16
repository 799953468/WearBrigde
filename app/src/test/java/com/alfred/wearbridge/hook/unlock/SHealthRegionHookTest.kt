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
}
