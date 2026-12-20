package com.alfred.wearbridge.core.watchlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchLinkProtocolTest {

    private val cert = "a".repeat(64)
    private val authKey = ByteArray(32) { (it + 1).toByte() }
    private val sessionKey = WatchLinkAuth.deriveSessionKey(authKey, cert, "phone-nonce-1234", "watch-nonce-5678")

    @Test
    fun encodeCommandAndControlMessages_produceValidSignedJson() {
        val cmdJson = WatchLinkProtocol.encodeCommand(
            sessionKey = sessionKey,
            id = "cmd-1\"test",
            command = WatchPluginCommand.EXPLOIT_PROBE,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_000_000L,
        )
        assertTrue(cmdJson.contains("\"v\":2"))
        assertTrue(cmdJson.contains("\"id\":\"cmd-1\\\"test\""))
        assertTrue(cmdJson.contains("\"cmd\":\"EXPLOIT_PROBE\""))
        assertTrue(cmdJson.contains("\"pn\":\"phone-nonce-1234\""))
        assertTrue(cmdJson.contains("\"wn\":\"watch-nonce-5678\""))
        assertTrue(cmdJson.contains("\"sig\":\""))

        val ackJson = WatchLinkProtocol.encodeAck(authKey, cert, "phone-nonce-1234", "watch-nonce-5678", 42L)
        assertTrue(ackJson.contains("\"v\":2"))
        assertTrue(ackJson.contains("\"cert\":\"$cert\""))
        assertTrue(ackJson.contains("\"ts\":42"))

        val pingJson = WatchLinkProtocol.encodePing(authKey, cert, "phone-nonce-1234", 99L)
        assertTrue(pingJson.contains("\"v\":2"))
        assertTrue(pingJson.contains("\"ts\":99"))
    }

    @Test
    fun parseHelloAndBye_decodeAuthFields() {
        val full = WatchLinkProtocol.parseHello(
            """{"app":"dirtyfrag","v":2,"state":"running","cmd":"ROOT","id":"req-7","model":"SM-L350","sdk":37,"appVer":"2.0.0-beta.1","appCode":3,"cert":"$cert","wn":"wn12345678901234","pn":"pn12345678901234","ts":123,"sig":"deadbeef"}""",
        )
        assertNotNull(full)
        assertEquals(2, full!!.version)
        assertEquals("running", full.state)
        assertEquals("ROOT", full.cmd)
        assertEquals("req-7", full.id)
        assertEquals("SM-L350", full.model)
        assertEquals(37, full.sdk)
        assertEquals("2.0.0-beta.1", full.appVersion)
        assertEquals(3, full.appVersionCode)
        assertEquals(cert, full.cert)
        assertEquals("wn12345678901234", full.watchNonce)
        assertEquals("pn12345678901234", full.phoneNonce)
        assertEquals(123L, full.ts)
        assertEquals("deadbeef", full.sig)

        val bye = WatchLinkProtocol.parseBye(
            """{"v":2,"cert":"$cert","wn":"wn1","pn":"pn1","ts":456,"sig":"abcd"}""",
        )
        assertNotNull(bye)
        assertEquals(2, bye!!.version)
        assertEquals(456L, bye.ts)
        assertEquals("abcd", bye.sig)
    }

    @Test
    fun parseProgressAndResult_decodeEscapedCjkContentAndAuthFields() {
        val progress = WatchLinkProtocol.parseProgress(
            """{"v":2,"id":"id-1","cmd":"CHECK","seq":3,"line":"步骤 1/4: 写入 \"bridge\"\n下一行","pn":"pn1","wn":"wn1","ts":1000,"sig":"sig1"}""",
        )
        assertNotNull(progress)
        assertEquals(2, progress!!.version)
        assertEquals(3, progress.seq)
        assertEquals("id-1", progress.id)
        assertEquals(WatchPluginCommand.CHECK, progress.cmd)
        assertEquals("步骤 1/4: 写入 \"bridge\"\n下一行", progress.line)
        assertEquals("sig1", progress.sig)

        val result = WatchLinkProtocol.parseResult(
            """{"v":2,"id":"id-1","cmd":"ROOT","ok":true,"title":"Root 已开启","summary":"uid=0","text":"line1\nline2","pn":"pn1","wn":"wn1","ts":2000,"sig":"sig2"}""",
        )
        assertNotNull(result)
        assertEquals(2, result!!.version)
        assertEquals("id-1", result.id)
        assertEquals(WatchPluginCommand.ROOT, result.cmd)
        assertTrue(result.ok)
        assertEquals("Root 已开启", result.title)
        assertEquals("uid=0", result.summary)
        assertEquals("line1\nline2", result.text)
        assertEquals("sig2", result.sig)
    }

    @Test
    fun parsers_returnNullOnMalformedOrNonObjectInput() {
        assertNull(WatchLinkProtocol.parseHello(""))
        assertNull(WatchLinkProtocol.parseHello("not-json"))
        assertNull(WatchLinkProtocol.parseHello("[]"))
        assertNull(WatchLinkProtocol.parseBye("{broken"))
        assertNull(WatchLinkProtocol.parseProgress("{broken"))
        assertNull(WatchLinkProtocol.parseResult("123"))

        val unknownCmd = WatchLinkProtocol.parseResult("""{"id":"x","cmd":"UNKNOWN","ok":false}""")
        assertNotNull(unknownCmd)
        assertNull(unknownCmd!!.cmd)
        assertFalse(unknownCmd.ok)
    }
}
