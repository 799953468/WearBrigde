package com.alfred.wearbridge.data.watchlink

import com.alfred.wearbridge.core.watchlink.ApkSignatureVerifier
import com.alfred.wearbridge.core.watchlink.WatchLinkAuth
import com.alfred.wearbridge.core.watchlink.WatchLinkProtocol
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRemoteControlManagerTest {

    private val cert = "b".repeat(64)
    private val authKeyHex = "11".repeat(32)
    private val credentials = WatchLinkAuth.Credentials(cert, authKeyHex)
    private val phoneNonce = "1234567890abcdef1234567890abcdef"
    private val watchNonce = "fedcba0987654321fedcba0987654321"
    private val nodeId = "watch-node-1"
    private val now = 1_700_000_000_000L

    private class ImmediateDispatcher : WatchLinkDispatcher {
        override fun post(block: () -> Unit) {
            block()
        }

        override fun postDelayed(delayMs: Long, block: () -> Unit): WatchLinkCancellable {
            return WatchLinkCancellable { }
        }
    }

    private class FakeWatchLinkTransport : WatchLinkTransport {
        val sentMessages = ArrayList<Pair<String, String>>()

        override fun sendMessage(
            nodeId: String,
            path: String,
            payload: ByteArray,
            onSuccess: () -> Unit,
            onFailure: (Throwable) -> Unit,
        ) {
            sentMessages.add(path to payload.toString(Charsets.UTF_8))
            onSuccess()
        }

        override fun resolveWatchNode(onResult: (String?) -> Unit) {
            onResult("watch-node-1")
        }
    }

    private class FakeRemoteServerSession(
        val callbacks: WatchRemoteServerCallbacks,
    ) : WatchRemoteServerSession {
        override val hosts: List<String> = listOf("192.168.1.99")
        override val tcpPort: Int = 44556
        override val btReady: Boolean = true
        override val btMac: String = "11:22:33:44:55:66"

        val sentFrames = ArrayList<Pair<Int, ByteArray>>()
        var stoppedReason: String? = null
        var closed: Boolean = false

        override fun sendFrame(type: Int, flags: Int, payload: ByteArray) {
            sentFrames.add(type to payload)
        }

        override fun sendStopAndClose(reason: String) {
            stoppedReason = reason
            closed = true
        }

        override fun close() {
            closed = true
        }
    }

    private fun createAuthenticatedRepo(
        remoteProto: Int = 1,
    ): Pair<WatchPluginRepository, FakeWatchLinkTransport> {
        val transport = FakeWatchLinkTransport()
        val repo = WatchPluginRepository(
            nowMs = { now },
            transport = transport,
            dispatcher = ImmediateDispatcher(),
            credentials = credentials,
            selfIntegrityVerifier = { ApkSignatureVerifier.VerificationResult.Verified(cert) },
            integrityRunner = { it() },
            directApkServerFactory = null,
            watchLogStagingStore = null,
            logExportOutputDir = null,
            nonceGenerator = { phoneNonce },
            logger = { _, _ -> },
        )

        val azl2 = WatchPluginCapabilityPolicy.PROFILE_AZL2
        val helloSig = WatchLinkAuth.signHello(
            authKey = credentials.authKeyBytes,
            certSha256 = cert,
            watchNonce = watchNonce,
            phoneNonce = phoneNonce,
            state = "idle",
            cmd = "",
            id = "",
            model = azl2.model,
            sdk = 37,
            ts = now,
        )
        val devSig = WatchLinkAuth.signHelloDeviceMeta(
            authKey = credentials.authKeyBytes,
            certSha256 = cert,
            watchNonce = watchNonce,
            phoneNonce = phoneNonce,
            model = azl2.model,
            sdk = 37,
            buildDisplay = azl2.buildDisplay,
            fingerprint = azl2.fingerprint,
            androidRelease = azl2.androidRelease,
            securityPatch = azl2.securityPatch,
            kernelRelease = azl2.kernelRelease,
            targetProfile = azl2.code,
            ts = now,
        )
        val helloJson = buildString {
            append("""{"app":"dirtyfrag","v":2,"state":"idle","cmd":"","id":"","model":"${azl2.model}","sdk":37,"appVer":"2.1.0","appCode":4,"apkProto":2,"remoteProto":$remoteProto,""")
            append(""" "buildDisplay":"${azl2.buildDisplay}","fingerprint":"${azl2.fingerprint}","androidRel":"${azl2.androidRelease}","secPatch":"${azl2.securityPatch}","kernel":"${azl2.kernelRelease}","target":"${azl2.code}","devSig":"$devSig",""")
            append(""" "cert":"$cert","wn":"$watchNonce","pn":"$phoneNonce","ts":$now,"sig":"$helloSig"}""")
        }
        repo.onMessage(nodeId, WatchLinkProtocol.PATH_HELLO, helloJson.toByteArray(Charsets.UTF_8))
        return repo to transport
    }

    @Test
    fun checkAvailabilityError_rejectsLegacyWatchPluginWithoutRemoteProto() {
        val (repo, _) = createAuthenticatedRepo(remoteProto = 0)
        val manager = WatchRemoteControlManager(
            watchPluginRepository = repo,
            serverFactory = { _, _, cb -> FakeRemoteServerSession(cb) },
        )
        val err = manager.checkAvailabilityError()
        assertNotNull(err)
        assertTrue(err!!.contains("暂不支持远程控屏"))
    }

    @Test
    fun fullSessionLifecycle_negotiatesConnectsForwardsInputAndStopsCleanly() {
        val (repo, transport) = createAuthenticatedRepo(remoteProto = 1)
        var capturedServer: FakeRemoteServerSession? = null
        val manager = WatchRemoteControlManager(
            watchPluginRepository = repo,
            serverFactory = { _, _, cb ->
                FakeRemoteServerSession(cb).also { capturedServer = it }
            },
            sessionIdGenerator = { "rc_test_session_0001" },
        )

        assertNull(manager.checkAvailabilityError())
        val startErr = manager.startSession(WatchRemoteControlProtocol.QualityPreset.BALANCED)
        assertNull(startErr)
        assertEquals(WatchRemoteSessionPhase.CONNECTING, manager.state.value.phase)
        assertTrue(transport.sentMessages.any { it.first == WatchLinkProtocol.PATH_REMOTE_OFFER })

        val server = capturedServer!!
        server.callbacks.onConnected(WatchRemoteControlProtocol.TRANSPORT_LAN_TCP)
        assertEquals(WatchRemoteSessionPhase.CONNECTED, manager.state.value.phase)
        assertEquals(WatchRemoteControlProtocol.TRANSPORT_LAN_TCP, manager.state.value.transport)

        server.callbacks.onMeta(
            WatchRemoteControlProtocol.MetaPacket(
                displayWidth = 480,
                displayHeight = 480,
                videoWidth = 384,
                videoHeight = 384,
                rotation = 0,
                isRound = true,
                screenAwake = true,
                fps = 24,
                bitrateKbps = 1100,
            ),
        )
        assertEquals(480, manager.state.value.displayWidth)
        assertEquals(384, manager.state.value.videoWidth)
        assertTrue(manager.state.value.isRound)

        server.callbacks.onStat(
            WatchRemoteControlProtocol.StatPacket(
                screenAwake = false,
                encodedFps = 22,
                droppedFrames = 0,
                uptimeMs = 5_000L,
            ),
        )
        assertFalse(manager.state.value.screenAwake)
        assertEquals(22, manager.state.value.encodedFps)

        manager.sendTouch(WatchRemoteControlProtocol.TOUCH_ACTION_DOWN, 0, 0.5f, 0.5f)
        manager.sendKey(WatchRemoteControlProtocol.KEYCODE_HOME)
        manager.sendRotary(-1.0f)
        assertTrue(manager.sendText("测试输入", submitEnter = true))
        manager.setQualityPreset(WatchRemoteControlProtocol.QualityPreset.HIGH)

        assertTrue(server.sentFrames.any { it.first == WatchRemoteControlProtocol.TYPE_TOUCH })
        assertTrue(server.sentFrames.any { it.first == WatchRemoteControlProtocol.TYPE_KEY })
        assertTrue(server.sentFrames.any { it.first == WatchRemoteControlProtocol.TYPE_ROTARY })
        assertTrue(server.sentFrames.any { it.first == WatchRemoteControlProtocol.TYPE_TEXT })
        assertTrue(server.sentFrames.any { it.first == WatchRemoteControlProtocol.TYPE_CONFIG })

        manager.stopSession("完成测试")
        assertEquals(WatchRemoteSessionPhase.ENDED, manager.state.value.phase)
        assertEquals("完成测试", server.stoppedReason)
        assertTrue(transport.sentMessages.any { it.first == WatchLinkProtocol.PATH_REMOTE_STOP })
    }

    @Test
    fun rejectedOfferAck_transitionsSessionToErrorImmediately() {
        val (repo, _) = createAuthenticatedRepo(remoteProto = 1)
        var capturedServer: FakeRemoteServerSession? = null
        val manager = WatchRemoteControlManager(
            watchPluginRepository = repo,
            serverFactory = { _, _, cb ->
                FakeRemoteServerSession(cb).also { capturedServer = it }
            },
            sessionIdGenerator = { "rc_test_session_0002" },
        )

        assertNull(manager.startSession())
        val sessionKey = WatchLinkAuth.deriveSessionKey(credentials.authKeyBytes, cert, phoneNonce, watchNonce)
        val sig = WatchLinkAuth.signRemoteOfferAck(
            sessionKey = sessionKey,
            sessionId = "rc_test_session_0002",
            status = WatchRemoteControlProtocol.ACK_STATUS_REJECTED,
            transport = WatchRemoteControlProtocol.TRANSPORT_NONE,
            reason = "提权失败",
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = now,
        )
        val ackJson = """{"v":2,"sid":"rc_test_session_0002","status":"rejected","transport":"none","reason":"提权失败","pn":"$phoneNonce","wn":"$watchNonce","ts":$now,"sig":"$sig"}"""
        repo.onMessage(nodeId, WatchLinkProtocol.PATH_REMOTE_OFFER_ACK, ackJson.toByteArray(Charsets.UTF_8))

        assertEquals(WatchRemoteSessionPhase.ERROR, manager.state.value.phase)
        assertEquals("提权失败", manager.state.value.errorMessage)
        assertTrue(capturedServer!!.closed)
    }
}
