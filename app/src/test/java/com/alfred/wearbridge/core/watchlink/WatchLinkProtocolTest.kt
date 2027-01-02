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
            command = WatchPluginCommand.UNLOCK_SLEEP_APNEA,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_000_000L,
        )
        assertTrue(cmdJson.contains("\"v\":2"))
        assertTrue(cmdJson.contains("\"id\":\"cmd-1\\\"test\""))
        assertTrue(cmdJson.contains("\"cmd\":\"UNLOCK_SLEEP_APNEA\""))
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
            """{"app":"dirtyfrag","v":2,"state":"running","cmd":"UNLOCK_SLEEP_APNEA","id":"req-7","model":"SM-L350","sdk":37,"appVer":"2.0.0-beta.1","appCode":3,"apkProto":2,"cert":"$cert","wn":"wn12345678901234","pn":"pn12345678901234","ts":123,"sig":"deadbeef"}""",
        )
        assertNotNull(full)
        assertEquals(2, full!!.version)
        assertEquals("running", full.state)
        assertEquals("UNLOCK_SLEEP_APNEA", full.cmd)
        assertEquals("req-7", full.id)
        assertEquals("SM-L350", full.model)
        assertEquals(37, full.sdk)
        assertEquals("2.0.0-beta.1", full.appVersion)
        assertEquals(3, full.appVersionCode)
        assertEquals(2, full.apkProto)
        assertEquals(cert, full.cert)
        assertEquals("wn12345678901234", full.watchNonce)
        assertEquals("pn12345678901234", full.phoneNonce)
        assertEquals(123L, full.ts)
        assertEquals("deadbeef", full.sig)
        assertFalse(full.hasDeviceMetaFields)
        assertEquals("", full.devSig)

        val azl2 = WatchPluginCapabilityPolicy.PROFILE_AZL2
        val devSig = WatchLinkAuth.signHelloDeviceMeta(
            authKey = authKey,
            certSha256 = cert,
            watchNonce = "wn12345678901234",
            phoneNonce = "pn12345678901234",
            model = azl2.model,
            sdk = 37,
            buildDisplay = azl2.buildDisplay,
            fingerprint = azl2.fingerprint,
            androidRelease = azl2.androidRelease,
            securityPatch = azl2.securityPatch,
            kernelRelease = azl2.kernelRelease,
            targetProfile = azl2.code,
            ts = 123L,
        )
        val withMeta = WatchLinkProtocol.parseHello(
            """{"app":"dirtyfrag","v":2,"state":"idle","cmd":"","id":"","model":"${azl2.model}","sdk":37,"appVer":"2.1.0","appCode":4,"apkProto":2,"buildDisplay":"${azl2.buildDisplay}","fingerprint":"${azl2.fingerprint}","androidRel":"${azl2.androidRelease}","secPatch":"${azl2.securityPatch}","kernel":"${azl2.kernelRelease}","target":"${azl2.code}","devSig":"$devSig","cert":"$cert","wn":"wn12345678901234","pn":"pn12345678901234","ts":123,"sig":"deadbeef"}""",
        )
        assertNotNull(withMeta)
        assertTrue(withMeta!!.hasDeviceMetaFields)
        assertEquals(azl2.buildDisplay, withMeta.buildDisplay)
        assertEquals(azl2.fingerprint, withMeta.fingerprint)
        assertEquals(azl2.androidRelease, withMeta.androidRelease)
        assertEquals(azl2.securityPatch, withMeta.securityPatch)
        assertEquals(azl2.kernelRelease, withMeta.kernelRelease)
        assertEquals(azl2.code, withMeta.targetProfile)
        assertEquals(devSig, withMeta.devSig)

        val tamperedDevSig = WatchLinkAuth.signHelloDeviceMeta(
            authKey = authKey,
            certSha256 = cert,
            watchNonce = "wn12345678901234",
            phoneNonce = "pn12345678901234",
            model = azl2.model,
            sdk = 37,
            buildDisplay = "CP2A.260330.023.L350ZCU1AZM1",
            fingerprint = azl2.fingerprint,
            androidRelease = azl2.androidRelease,
            securityPatch = azl2.securityPatch,
            kernelRelease = azl2.kernelRelease,
            targetProfile = azl2.code,
            ts = 123L,
        )
        assertTrue(devSig != tamperedDevSig)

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
            """{"v":2,"id":"id-1","cmd":"UNLOCK_SLEEP_APNEA","seq":3,"line":"步骤 1/5: 写入 \"ApneaSharedPreference.xml\"\n下一行","pn":"pn1","wn":"wn1","ts":1000,"sig":"sig1"}""",
        )
        assertNotNull(progress)
        assertEquals(2, progress!!.version)
        assertEquals(3, progress.seq)
        assertEquals("id-1", progress.id)
        assertEquals(WatchPluginCommand.UNLOCK_SLEEP_APNEA, progress.cmd)
        assertEquals("步骤 1/5: 写入 \"ApneaSharedPreference.xml\"\n下一行", progress.line)
        assertEquals("sig1", progress.sig)

        val result = WatchLinkProtocol.parseResult(
            """{"v":2,"id":"id-1","cmd":"UNLOCK_SLEEP_APNEA","ok":true,"title":"睡眠呼吸暂停已解锁","summary":"VERSION_1_AND_2","text":"line1\nline2","pn":"pn1","wn":"wn1","ts":2000,"sig":"sig2"}""",
        )
        assertNotNull(result)
        assertEquals(2, result!!.version)
        assertEquals("id-1", result.id)
        assertEquals(WatchPluginCommand.UNLOCK_SLEEP_APNEA, result.cmd)
        assertTrue(result.ok)
        assertEquals("睡眠呼吸暂停已解锁", result.title)
        assertEquals("VERSION_1_AND_2", result.summary)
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

    @Test
    fun encodeCommandWithArgs_bindsArgsIntoSignatureAndPreservesLegacyEmptyArgs() {
        val noArgsJson = WatchLinkProtocol.encodeCommand(
            sessionKey = sessionKey,
            id = "cmd-args-1",
            command = WatchPluginCommand.FOTA_GUARD,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_000_000L,
        )
        assertFalse(noArgsJson.contains("\"args\""))

        val withArgsJson = WatchLinkProtocol.encodeCommand(
            sessionKey = sessionKey,
            id = "cmd-args-1",
            command = WatchPluginCommand.FOTA_GUARD,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_000_000L,
            args = """{"action":"freeze"}""",
        )
        assertTrue(withArgsJson.contains("\"args\":\"{\\\"action\\\":\\\"freeze\\\"}\""))

        val sigNoArgs = WatchLinkAuth.signCommand(
            sessionKey = sessionKey,
            id = "cmd-args-1",
            cmd = WatchPluginCommand.FOTA_GUARD.wire,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            ts = 1_700_000_000_000L,
        )
        val sigWithArgs = WatchLinkAuth.signCommand(
            sessionKey = sessionKey,
            id = "cmd-args-1",
            cmd = WatchPluginCommand.FOTA_GUARD.wire,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            ts = 1_700_000_000_000L,
            args = """{"action":"freeze"}""",
        )
        assertTrue(sigNoArgs != sigWithArgs)
        assertTrue(withArgsJson.contains("\"sig\":\"$sigWithArgs\""))

        // Every defined command round-trips cleanly via fromWire.
        for (cmd in WatchPluginCommand.entries) {
            assertEquals(cmd, WatchPluginCommand.fromWire(cmd.wire))
            assertTrue(cmd.title.isNotBlank())
            assertTrue(cmd.description.isNotBlank())
        }
        assertEquals(WatchPluginCommand.GMS_UNLOCK, WatchPluginCommand.fromWire("GMS_UNLOCK"))
        assertEquals(WatchPluginCommand.OMC_UNLOCK, WatchPluginCommand.fromWire("OMC_UNLOCK"))
        assertEquals(WatchPluginCommand.POWER_OPTIMIZE, WatchPluginCommand.fromWire("POWER_OPTIMIZE"))
        assertEquals(WatchPluginCommand.BATTERY_CTRL, WatchPluginCommand.fromWire("BATTERY_CTRL"))
        assertEquals(WatchPluginCommand.BT_AUDIO_TUNE, WatchPluginCommand.fromWire("BT_AUDIO_TUNE"))
    }

    @Test
    fun newUnlockCommands_encodeSignAndDecodeProgressAndResult() {
        val cases = listOf(
            Triple(
                WatchPluginCommand.OMC_UNLOCK,
                """{"action":"patch_csc","enableGoogle":true,"removeChinaNal":true,"restart":true}""",
                "OMC_UNLOCK",
            ),
            Triple(
                WatchPluginCommand.BATTERY_CTRL,
                """{"action":"charge_limit","percent":85}""",
                "BATTERY_CTRL",
            ),
            Triple(
                WatchPluginCommand.BT_AUDIO_TUNE,
                """{"action":"enable_hd","ldac":true,"aptxHd":true,"maxDevices":2}""",
                "BT_AUDIO_TUNE",
            ),
        )

        cases.forEachIndexed { idx, (cmd, args, wire) ->
            val id = "cmd-new-$idx"
            val ts = 1_700_000_010_000L + idx
            val encoded = WatchLinkProtocol.encodeCommand(
                sessionKey = sessionKey,
                id = id,
                command = cmd,
                phoneNonce = "phone-nonce-1234",
                watchNonce = "watch-nonce-5678",
                timestampMs = ts,
                args = args,
            )
            val expectedSig = WatchLinkAuth.signCommand(
                sessionKey = sessionKey,
                id = id,
                cmd = wire,
                phoneNonce = "phone-nonce-1234",
                watchNonce = "watch-nonce-5678",
                ts = ts,
                args = args,
            )
            assertTrue(encoded.contains("\"cmd\":\"$wire\""))
            assertTrue(encoded.contains("\"sig\":\"$expectedSig\""))

            val progress = WatchLinkProtocol.parseProgress(
                """{"v":2,"id":"$id","cmd":"$wire","seq":1,"line":"running $wire","pn":"phone-nonce-1234","wn":"watch-nonce-5678","ts":$ts,"sig":"s1"}""",
            )
            assertNotNull(progress)
            assertEquals(cmd, progress!!.cmd)

            val result = WatchLinkProtocol.parseResult(
                """{"v":2,"id":"$id","cmd":"$wire","ok":true,"title":"ok","summary":"done","text":"log","pn":"phone-nonce-1234","wn":"watch-nonce-5678","ts":$ts,"sig":"s2"}""",
            )
            assertNotNull(result)
            assertEquals(cmd, result!!.cmd)
            assertTrue(result.ok)
        }
    }

    @Test
    fun encodeApkOfferAndParseAck_signAndDecodeDirectTransferFields() {
        val sha = "c".repeat(64)
        val token = WatchLinkAuth.deriveDirectTransferToken(sessionKey, "tid-12345678", sha, 4096L)
        assertEquals(64, token.length)

        val offerJson = WatchLinkProtocol.encodeApkOffer(
            sessionKey = sessionKey,
            transferId = "tid-12345678",
            fileName = "demo.apk",
            sizeBytes = 4096L,
            sha256 = sha,
            hosts = listOf("192.168.1.42", "192.168.43.1"),
            port = 43210,
            btReady = true,
            btMac = "AA:BB:CC:DD:EE:FF",
            token = token,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_001_000L,
        )
        assertTrue(offerJson.contains("\"tid\":\"tid-12345678\""))
        assertTrue(offerJson.contains("\"hosts\":\"192.168.1.42,192.168.43.1\""))
        assertTrue(offerJson.contains("\"port\":43210"))
        assertTrue(offerJson.contains("\"btReady\":true"))
        assertTrue(offerJson.contains("\"token\":\"$token\""))

        val ackSig = WatchLinkAuth.signApkOfferAck(
            sessionKey = sessionKey,
            transferId = "tid-12345678",
            status = WatchDirectApkProtocol.ACK_STATUS_FALLBACK_DATALAYER,
            transport = WatchDirectApkProtocol.TRANSPORT_NONE,
            reason = "no wifi",
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            ts = 1_700_000_002_000L,
        )
        val parsedAck = WatchLinkProtocol.parseApkOfferAck(
            """{"v":2,"tid":"tid-12345678","status":"fallback_datalayer","transport":"none","reason":"no wifi","pn":"phone-nonce-1234","wn":"watch-nonce-5678","ts":1700000002000,"sig":"$ackSig"}""",
        )
        assertNotNull(parsedAck)
        assertEquals("tid-12345678", parsedAck!!.transferId)
        assertEquals("fallback_datalayer", parsedAck.status)
        assertEquals("no wifi", parsedAck.reason)
        assertEquals(ackSig, parsedAck.sig)
    }
}
