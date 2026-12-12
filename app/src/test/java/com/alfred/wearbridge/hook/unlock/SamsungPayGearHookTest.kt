package com.alfred.wearbridge.hook.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SamsungPayGearHookTest {

    @Test
    fun normalizeHostStripsSchemeAndPath() {
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("https://cn-auth2.samsungosp.com.cn/auth/oauth2/token"),
        )
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("HTTPS://cn-auth2.samsungosp.com.cn/"),
        )
        assertEquals(
            "cn-auth2.samsungosp.com.cn",
            SamsungPayGearHook.normalizeHost("  cn-auth2.samsungosp.com.cn  "),
        )
        assertEquals(
            "eu-auth2.samsungosp.com",
            SamsungPayGearHook.normalizeHost("http://eu-auth2.samsungosp.com"),
        )
    }

    @Test
    fun normalizeHostRejectsBlankInputs() {
        assertNull(SamsungPayGearHook.normalizeHost(null))
        assertNull(SamsungPayGearHook.normalizeHost(""))
        assertNull(SamsungPayGearHook.normalizeHost("   "))
        assertNull(SamsungPayGearHook.normalizeHost("https:///"))
    }
}
