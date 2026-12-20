package com.alfred.wearbridge.hook.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Collections

class WatchVendorSpoofHookTest {

    private class FakeCapabilityMessage(var data: Map<String, String>?)

    @Test
    fun mutatesMutableCapabilityMapInPlace() {
        val backing = linkedMapOf("vender" to "xiaomi", "model" to "2501")
        val msg = FakeCapabilityMessage(backing)

        val keys = WatchVendorSpoofHook.rewriteCapabilityVendor(msg)

        assertSame(backing, msg.data)
        assertEquals("samsung", msg.data?.get("vender"))
        assertEquals("2501", msg.data?.get("model"))
        assertEquals(setOf("vender", "model"), keys)
    }

    @Test
    fun replacesUnmodifiableCapabilityMapWithMutableCopy() {
        val original = Collections.unmodifiableMap(linkedMapOf("vender" to "xiaomi", "os" to "15"))
        val msg = FakeCapabilityMessage(original)

        val keys = WatchVendorSpoofHook.rewriteCapabilityVendor(msg)

        assertEquals("samsung", msg.data?.get("vender"))
        assertEquals("15", msg.data?.get("os"))
        assertEquals(setOf("vender", "os"), keys)
        assertEquals("xiaomi", original["vender"])
    }

    @Test
    fun replacesEmptyUnmodifiableMapAndHandlesNullData() {
        val emptyMsg = FakeCapabilityMessage(emptyMap())
        val keys = WatchVendorSpoofHook.rewriteCapabilityVendor(emptyMsg)
        assertEquals("samsung", emptyMsg.data?.get("vender"))
        assertEquals(setOf("vender"), keys)

        val nullMsg = FakeCapabilityMessage(null)
        assertNull(WatchVendorSpoofHook.rewriteCapabilityVendor(nullMsg))
    }
}
