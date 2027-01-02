package com.alfred.wearbridge.core.watchlink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WatchRemoteControlProtocolTest {

    private val cert = "a".repeat(64)
    private val authKey = ByteArray(32) { (it + 3).toByte() }
    private val sessionKey = WatchLinkAuth.deriveSessionKey(authKey, cert, "phone-nonce-1234", "watch-nonce-5678")

    @Test
    fun clientHello_formatsAndParsesValidHandshakesAndRejectsBadInputs() {
        val token = WatchLinkAuth.deriveRemoteControlToken(sessionKey, "rc_session_123456")
        assertEquals(64, token.length)

        val line = WatchRemoteControlProtocol.formatClientHello(
            sessionId = "rc_session_123456",
            token = token,
            transport = WatchRemoteControlProtocol.TRANSPORT_LAN_TCP,
        )
        assertTrue(line.endsWith("\n"))
        val parsed = WatchRemoteControlProtocol.parseClientHello(line)
        assertNotNull(parsed)
        assertEquals("rc_session_123456", parsed!!.sessionId)
        assertEquals(token, parsed.token)
        assertEquals(WatchRemoteControlProtocol.TRANSPORT_LAN_TCP, parsed.transport)

        val btLine = WatchRemoteControlProtocol.formatClientHello(
            sessionId = "rc_session_123456",
            token = token,
            transport = WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM,
        )
        val parsedBt = WatchRemoteControlProtocol.parseClientHello(btLine)
        assertNotNull(parsedBt)
        assertEquals(WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM, parsedBt!!.transport)

        assertNull(WatchRemoteControlProtocol.parseClientHello("WBAPK1 rc_session_123456 $token lan_tcp"))
        assertNull(WatchRemoteControlProtocol.parseClientHello("WBRC1 bad $token lan_tcp"))
        assertNull(WatchRemoteControlProtocol.parseClientHello("WBRC1 rc_session_123456 short lan_tcp"))
        assertNull(WatchRemoteControlProtocol.parseClientHello("WBRC1 rc_session_123456 $token usb"))
    }

    @Test
    fun binaryFraming_roundTripsAllPacketTypesCleanly() {
        val out = ByteArrayOutputStream()

        val meta = WatchRemoteControlProtocol.MetaPacket(
            displayWidth = 480,
            displayHeight = 480,
            videoWidth = 384,
            videoHeight = 384,
            rotation = 0,
            isRound = true,
            screenAwake = true,
            fps = 24,
            bitrateKbps = 1100,
        )
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_META,
            seq = 1,
            payload = WatchRemoteControlProtocol.encodeMeta(meta),
        )

        val videoBytes = byteArrayOf(0, 0, 0, 1, 0x65, 0x11, 0x22, 0x33)
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_VIDEO_FRAME,
            flags = WatchRemoteControlProtocol.VIDEO_FLAG_KEY_FRAME,
            seq = 2,
            payload = WatchRemoteControlProtocol.encodeVideoPayload(987_654L, videoBytes),
        )

        val stat = WatchRemoteControlProtocol.StatPacket(
            screenAwake = false,
            encodedFps = 19,
            droppedFrames = 3,
            uptimeMs = 12_345L,
        )
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_STAT,
            seq = 3,
            payload = WatchRemoteControlProtocol.encodeStat(stat),
        )

        val touch = WatchRemoteControlProtocol.TouchPacket(
            action = WatchRemoteControlProtocol.TOUCH_ACTION_MOVE,
            pointerId = 1,
            xNorm = WatchRemoteControlProtocol.encodeNormalizedCoord(0.5f),
            yNorm = WatchRemoteControlProtocol.encodeNormalizedCoord(0.25f),
            actionIndex = 0,
        )
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_TOUCH,
            seq = 4,
            payload = WatchRemoteControlProtocol.encodeTouch(touch),
        )

        val key = WatchRemoteControlProtocol.KeyPacket(
            keyCode = WatchRemoteControlProtocol.KEYCODE_POWER,
            keyAction = WatchRemoteControlProtocol.KEY_ACTION_LONG_PRESS,
            metaState = 0,
        )
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_KEY,
            seq = 5,
            payload = WatchRemoteControlProtocol.encodeKey(key),
        )

        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_ROTARY,
            seq = 6,
            payload = WatchRemoteControlProtocol.encodeRotary(-1.5f),
        )

        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_TEXT,
            seq = 7,
            payload = WatchRemoteControlProtocol.encodeText(
                text = "你好，WearBridge 手表控屏！",
                flags = WatchRemoteControlProtocol.TEXT_FLAG_SUBMIT_ENTER,
            ),
        )

        val cfg = WatchRemoteControlProtocol.StreamConfig(maxSize = 320, fps = 15, bitrateBps = 500_000)
        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_CONFIG,
            seq = 8,
            payload = WatchRemoteControlProtocol.encodeConfig(cfg),
        )

        WatchRemoteControlProtocol.writeFrame(
            output = out,
            type = WatchRemoteControlProtocol.TYPE_PONG,
            seq = 9,
            payload = WatchRemoteControlProtocol.encodeTimestamp(1_700_000_000_123L),
        )

        val input = ByteArrayInputStream(out.toByteArray())

        val f1 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(WatchRemoteControlProtocol.TYPE_META, f1.type)
        assertEquals(meta, WatchRemoteControlProtocol.decodeMeta(f1.payload))

        val f2 = WatchRemoteControlProtocol.readFrame(input)!!
        val decodedVideo = WatchRemoteControlProtocol.decodeVideoFrame(f2)!!
        assertTrue(decodedVideo.isKeyFrame)
        assertFalse(decodedVideo.isCodecConfig)
        assertEquals(987_654L, decodedVideo.ptsUs)
        assertArrayEquals(videoBytes, decodedVideo.data)

        val f3 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(stat, WatchRemoteControlProtocol.decodeStat(f3.payload))

        val f4 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(touch, WatchRemoteControlProtocol.decodeTouch(f4.payload))

        val f5 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(key, WatchRemoteControlProtocol.decodeKey(f5.payload))

        val f6 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(-1.5f, WatchRemoteControlProtocol.decodeRotary(f6.payload)!!, 0.0001f)

        val f7 = WatchRemoteControlProtocol.readFrame(input)!!
        val decodedText = WatchRemoteControlProtocol.decodeText(f7.payload)!!
        assertEquals("你好，WearBridge 手表控屏！", decodedText.text)
        assertTrue(decodedText.submitEnter)
        assertFalse(decodedText.clipboardOnly)

        val f8 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(cfg, WatchRemoteControlProtocol.decodeConfig(f8.payload))

        val f9 = WatchRemoteControlProtocol.readFrame(input)!!
        assertEquals(1_700_000_000_123L, WatchRemoteControlProtocol.decodeTimestamp(f9.payload))

        assertNull(WatchRemoteControlProtocol.readFrame(input))
    }

    @Test
    fun geometryAndTransportClamp_produceEncoderSafeDimensionsAndCoords() {
        val lanHigh = WatchRemoteControlProtocol.clampConfigForTransport(
            WatchRemoteControlProtocol.StreamConfig(480, 30, 2_000_000),
            WatchRemoteControlProtocol.TRANSPORT_LAN_TCP,
        )
        assertEquals(480, lanHigh.maxSize)
        assertEquals(30, lanHigh.fps)
        assertEquals(2_000_000, lanHigh.bitrateBps)

        val btClamped = WatchRemoteControlProtocol.clampConfigForTransport(
            WatchRemoteControlProtocol.StreamConfig(480, 30, 2_000_000),
            WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM,
        )
        assertEquals(368, btClamped.maxSize)
        assertEquals(15, btClamped.fps)
        assertEquals(650_000, btClamped.bitrateBps)

        val enc450 = WatchRemoteControlProtocol.computeEncodedSize(450, 450, 480)
        assertEquals(448, enc450.width)
        assertEquals(448, enc450.height)
        assertEquals(0, enc450.width % 16)
        assertEquals(0, enc450.height % 16)

        val enc384 = WatchRemoteControlProtocol.computeEncodedSize(480, 480, 384)
        assertEquals(384, enc384.width)
        assertEquals(384, enc384.height)

        assertEquals(0, WatchRemoteControlProtocol.encodeNormalizedCoord(-0.5f))
        assertEquals(65_535, WatchRemoteControlProtocol.encodeNormalizedCoord(1.8f))
        assertEquals(0, WatchRemoteControlProtocol.encodeNormalizedCoord(Float.NaN))
        assertEquals(0f, WatchRemoteControlProtocol.decodeNormalizedCoord(0, 480), 0.01f)
        assertEquals(479f, WatchRemoteControlProtocol.decodeNormalizedCoord(65_535, 480), 0.01f)
    }

    @Test
    fun h264Assembler_prependsCachedSpsPpsToKeyframesOnly() {
        val assembler = WatchRemoteControlProtocol.H264AnnexBAssembler()
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1E)
        val pps = byteArrayOf(0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val idr = byteArrayOf(0, 0, 0, 1, 0x65, 0x88.toByte(), 0x84.toByte())
        val pFrame = byteArrayOf(0, 0, 0, 1, 0x41, 0x9A.toByte(), 0x22)

        assertNull(assembler.onEncodedBuffer(sps, isCodecConfig = true, isKeyFlag = false))
        assertNull(assembler.onEncodedBuffer(pps, isCodecConfig = true, isKeyFlag = false))

        val assembledIdr = assembler.onEncodedBuffer(idr, isCodecConfig = false, isKeyFlag = true)
        assertNotNull(assembledIdr)
        assertTrue(assembledIdr!!.isKeyFrame)
        assertEquals(sps.size + pps.size + idr.size, assembledIdr.bytes.size)
        assertEquals(WatchRemoteControlProtocol.VIDEO_FLAG_KEY_FRAME, assembledIdr.wireFlags)

        val assembledP = assembler.onEncodedBuffer(pFrame, isCodecConfig = false, isKeyFlag = false)
        assertNotNull(assembledP)
        assertFalse(assembledP!!.isKeyFrame)
        assertArrayEquals(pFrame, assembledP.bytes)
        assertEquals(0, assembledP.wireFlags)
    }

    @Test
    fun watchLinkRemoteSignaling_encodesSignsAndParsesHelloAckAndStop() {
        val hello = WatchLinkProtocol.parseHello(
            """{"app":"dirtyfrag","v":2,"state":"idle","cmd":"","id":"","model":"SM-L350","sdk":37,"appVer":"2.1.0","appCode":4,"apkProto":2,"remoteProto":1,"cert":"$cert","wn":"wn12345678901234","pn":"pn12345678901234","ts":123,"sig":"deadbeef"}""",
        )
        assertNotNull(hello)
        assertEquals(1, hello!!.remoteProto)

        val sid = "rc_sess_000111222333"
        val token = WatchLinkAuth.deriveRemoteControlToken(sessionKey, sid)
        val offerJson = WatchLinkProtocol.encodeRemoteOffer(
            sessionKey = sessionKey,
            sessionId = sid,
            hosts = listOf("192.168.1.50"),
            port = 45678,
            btReady = true,
            btMac = "AA:BB:CC:DD:EE:FF",
            maxSize = 384,
            fps = 24,
            bitrateBps = 1_100_000,
            token = token,
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_001_000L,
        )
        assertTrue(offerJson.contains("\"sid\":\"$sid\""))
        assertTrue(offerJson.contains("\"port\":45678"))
        assertTrue(offerJson.contains("\"maxSize\":384"))
        assertTrue(offerJson.contains("\"fps\":24"))
        assertTrue(offerJson.contains("\"bitrate\":1100000"))

        val ackSig = WatchLinkAuth.signRemoteOfferAck(
            sessionKey = sessionKey,
            sessionId = sid,
            status = WatchRemoteControlProtocol.ACK_STATUS_CONNECTING,
            transport = WatchRemoteControlProtocol.TRANSPORT_LAN_TCP,
            reason = "",
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            ts = 1_700_000_002_000L,
        )
        val parsedAck = WatchLinkProtocol.parseRemoteOfferAck(
            """{"v":2,"sid":"$sid","status":"connecting","transport":"lan_tcp","reason":"","pn":"phone-nonce-1234","wn":"watch-nonce-5678","ts":1700000002000,"sig":"$ackSig"}""",
        )
        assertNotNull(parsedAck)
        assertEquals(sid, parsedAck!!.sessionId)
        assertEquals(WatchRemoteControlProtocol.ACK_STATUS_CONNECTING, parsedAck.status)
        assertEquals(WatchRemoteControlProtocol.TRANSPORT_LAN_TCP, parsedAck.transport)

        val stopJson = WatchLinkProtocol.encodeRemoteStop(
            sessionKey = sessionKey,
            sessionId = sid,
            reason = "用户断开",
            phoneNonce = "phone-nonce-1234",
            watchNonce = "watch-nonce-5678",
            timestampMs = 1_700_000_003_000L,
        )
        val parsedStop = WatchLinkProtocol.parseRemoteStop(stopJson)
        assertNotNull(parsedStop)
        assertEquals(sid, parsedStop!!.sessionId)
        assertEquals("用户断开", parsedStop.reason)
    }
}
