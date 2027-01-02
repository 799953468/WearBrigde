package com.alfred.wearbridge.data.watchlink

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.watchlink.ApkSignatureVerifier
import com.alfred.wearbridge.core.watchlink.WatchDirectApkProtocol
import com.alfred.wearbridge.core.watchlink.WatchLinkAuth
import com.alfred.wearbridge.core.watchlink.WatchLinkProtocol
import com.alfred.wearbridge.core.watchlink.WatchLogTransferMeta
import com.alfred.wearbridge.core.watchlink.WatchPluginApkPushCallbacks
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginLogExportCallbacks
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

class WatchPluginRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testCert = "97b3d506daaa28d9f74981aa15fc77d5682614cd2c0fc3c513daff43470e0f67"
    private val testAuthKeyHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val testCreds = WatchLinkAuth.Credentials(testCert, testAuthKeyHex)

    private class FakeClock(var now: Long = 100_000L) {
        fun advance(ms: Long) {
            now += ms
        }
    }

    private class FakeDispatcher(private val clock: FakeClock) : WatchLinkDispatcher {
        private data class Scheduled(
            val triggerAt: Long,
            val block: () -> Unit,
            var cancelled: Boolean = false,
        )

        private val timers = mutableListOf<Scheduled>()

        val activeTimerCount: Int
            get() = timers.count { !it.cancelled }

        override fun post(block: () -> Unit) {
            block()
        }

        override fun postDelayed(delayMs: Long, block: () -> Unit): WatchLinkCancellable {
            val item = Scheduled(clock.now + delayMs, block)
            timers.add(item)
            return WatchLinkCancellable { item.cancelled = true }
        }

        fun advanceAndRunDue(ms: Long) {
            val target = clock.now + ms
            while (true) {
                val next = timers
                    .filter { !it.cancelled && it.triggerAt <= target }
                    .minByOrNull { it.triggerAt }
                    ?: break
                timers.remove(next)
                clock.now = next.triggerAt
                next.block()
            }
            clock.now = target
        }
    }

    private data class SentMessage(val nodeId: String, val path: String, val payload: String)

    private data class StreamRequest(
        val nodeId: String,
        val path: String,
        val totalBytes: Long,
        val onProgress: (Float?) -> Unit,
        val onSuccess: (String) -> Unit,
        val onFailure: (Throwable) -> Unit,
        val sha256Hex: String,
    )

    private class FakeTransport : WatchLinkTransport {
        val sent = mutableListOf<SentMessage>()
        val streams = mutableListOf<StreamRequest>()
        var failNextSend: Throwable? = null
        var resolvedNodeId: String? = "watch-node-1"
        var autoCompleteStream: Boolean = true
        var failNextStream: Throwable? = null

        override fun sendMessage(
            nodeId: String,
            path: String,
            payload: ByteArray,
            onSuccess: () -> Unit,
            onFailure: (Throwable) -> Unit,
        ) {
            sent.add(SentMessage(nodeId, path, payload.toString(Charsets.UTF_8)))
            val failure = failNextSend
            if (failure != null) {
                failNextSend = null
                onFailure(failure)
            } else {
                onSuccess()
            }
        }

        override fun resolveWatchNode(onResult: (String?) -> Unit) {
            onResult(resolvedNodeId)
        }

        override fun streamFileToChannel(
            nodeId: String,
            path: String,
            openInputStream: () -> InputStream,
            totalBytes: Long,
            onProgress: (Float?) -> Unit,
            onSuccess: (sha256Hex: String) -> Unit,
            onFailure: (Throwable) -> Unit,
        ) {
            val failure = failNextStream
            if (failure != null) {
                failNextStream = null
                onFailure(failure)
                return
            }
            val bytes = openInputStream().use { it.readBytes() }
            val sha = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
            val req = StreamRequest(
                nodeId = nodeId,
                path = path,
                totalBytes = totalBytes,
                onProgress = onProgress,
                onSuccess = onSuccess,
                onFailure = onFailure,
                sha256Hex = sha,
            )
            streams.add(req)
            if (autoCompleteStream) {
                onProgress(0.5f)
                onProgress(1f)
                onSuccess(sha)
            }
        }
    }

    private fun createRepo(
        clock: FakeClock = FakeClock(),
        dispatcher: FakeDispatcher = FakeDispatcher(clock),
        transport: FakeTransport = FakeTransport(),
        credentials: WatchLinkAuth.Credentials = testCreds,
        integrity: ApkSignatureVerifier.VerificationResult = ApkSignatureVerifier.VerificationResult.Verified(testCert),
        directApkServerFactory: WatchDirectApkServerFactory? = null,
        watchLogStagingStore: WatchLogStagingStore? = null,
        logExportOutputDir: File? = null,
        logTransferIds: List<String> = listOf("log_tx_00000001", "log_tx_00000002"),
        phoneNonces: List<String> = listOf("phone_nonce_0001", "phone_nonce_0002", "phone_nonce_0003"),
        ids: List<String> = listOf("cmd-1", "cmd-2", "cmd-3"),
    ): WatchPluginRepository {
        val idIter = ids.iterator()
        val nonceIter = phoneNonces.iterator()
        val logTxIter = logTransferIds.iterator()
        return WatchPluginRepository(
            eventLogStore = null,
            nowMs = { clock.now },
            transport = transport,
            dispatcher = dispatcher,
            commandIdGenerator = { if (idIter.hasNext()) idIter.next() else "cmd-extra" },
            credentials = credentials,
            selfIntegrityVerifier = { integrity },
            integrityRunner = { it() },
            directApkServerFactory = directApkServerFactory,
            directTransferRunner = { it() },
            watchLogStagingStore = watchLogStagingStore,
            logExportOutputDir = logExportOutputDir,
            logTransferIdGenerator = { if (logTxIter.hasNext()) logTxIter.next() else "log_tx_extra001" },
            logVerificationRunner = { it() },
            nonceGenerator = { if (nonceIter.hasNext()) nonceIter.next() else "phone_nonce_extra" },
            logger = { _, _ -> },
        )
    }

    private fun buildHello(
        creds: WatchLinkAuth.Credentials = testCreds,
        cert: String = creds.normalizedCert,
        wn: String = "watch_nonce_0001",
        pn: String = "",
        state: String = "idle",
        cmd: String = "",
        id: String = "",
        model: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.model,
        sdk: Int = 37,
        apkProto: Int = 0,
        includeDeviceMeta: Boolean = true,
        buildDisplay: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.buildDisplay,
        fingerprint: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.fingerprint,
        androidRelease: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.androidRelease,
        securityPatch: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.securityPatch,
        kernelRelease: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.kernelRelease,
        targetProfile: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.code,
        devSigOverride: String? = null,
        ts: Long,
        version: Int = WatchLinkAuth.PROTOCOL_VERSION,
        sigOverride: String? = null,
    ): ByteArray {
        val sig = sigOverride ?: WatchLinkAuth.signHello(
            authKey = creds.authKeyBytes,
            certSha256 = cert,
            watchNonce = wn,
            phoneNonce = pn,
            state = state,
            cmd = cmd,
            id = id,
            model = model,
            sdk = sdk,
            ts = ts,
        )
        val devSig = if (includeDeviceMeta) {
            devSigOverride ?: WatchLinkAuth.signHelloDeviceMeta(
                authKey = creds.authKeyBytes,
                certSha256 = cert,
                watchNonce = wn,
                phoneNonce = pn,
                model = model,
                sdk = sdk,
                buildDisplay = buildDisplay,
                fingerprint = fingerprint,
                androidRelease = androidRelease,
                securityPatch = securityPatch,
                kernelRelease = kernelRelease,
                targetProfile = targetProfile,
                ts = ts,
            )
        } else {
            devSigOverride.orEmpty()
        }
        return buildString {
            append('{')
            PureJson.appendKey(this, "v", first = true); append(version)
            PureJson.appendKey(this, "state"); PureJson.appendString(this, state)
            PureJson.appendKey(this, "cmd"); PureJson.appendString(this, cmd)
            PureJson.appendKey(this, "id"); PureJson.appendString(this, id)
            PureJson.appendKey(this, "model"); PureJson.appendString(this, model)
            PureJson.appendKey(this, "sdk"); append(sdk)
            if (apkProto > 0) {
                PureJson.appendKey(this, "apkProto"); append(apkProto)
            }
            if (includeDeviceMeta) {
                PureJson.appendKey(this, "buildDisplay"); PureJson.appendString(this, buildDisplay)
                PureJson.appendKey(this, "fingerprint"); PureJson.appendString(this, fingerprint)
                PureJson.appendKey(this, "androidRel"); PureJson.appendString(this, androidRelease)
                PureJson.appendKey(this, "secPatch"); PureJson.appendString(this, securityPatch)
                PureJson.appendKey(this, "kernel"); PureJson.appendString(this, kernelRelease)
                PureJson.appendKey(this, "target"); PureJson.appendString(this, targetProfile)
            }
            if (devSig.isNotEmpty()) {
                PureJson.appendKey(this, "devSig"); PureJson.appendString(this, devSig)
            }
            PureJson.appendKey(this, "cert"); PureJson.appendString(this, cert)
            PureJson.appendKey(this, "wn"); PureJson.appendString(this, wn)
            PureJson.appendKey(this, "pn"); PureJson.appendString(this, pn)
            PureJson.appendKey(this, "ts"); append(ts)
            PureJson.appendKey(this, "sig"); PureJson.appendString(this, sig)
            append('}')
        }.toByteArray(Charsets.UTF_8)
    }

    private fun buildBye(
        creds: WatchLinkAuth.Credentials = testCreds,
        wn: String = "watch_nonce_0001",
        pn: String = "phone_nonce_0001",
        ts: Long,
        sigOverride: String? = null,
    ): ByteArray {
        val sig = sigOverride ?: WatchLinkAuth.signBye(creds.authKeyBytes, creds.normalizedCert, wn, pn, ts)
        return """{"v":2,"cert":"${creds.normalizedCert}","wn":"$wn","pn":"$pn","ts":$ts,"sig":"$sig"}"""
            .toByteArray(Charsets.UTF_8)
    }

    private fun buildProgress(
        sessionKey: ByteArray,
        id: String,
        cmd: WatchPluginCommand,
        seq: Int,
        line: String,
        pn: String,
        wn: String,
        ts: Long,
        sigOverride: String? = null,
    ): ByteArray {
        val sig = sigOverride ?: WatchLinkAuth.signProgress(sessionKey, id, cmd.wire, seq, line, pn, wn, ts)
        return buildString {
            append('{')
            PureJson.appendKey(this, "v", first = true); append(2)
            PureJson.appendKey(this, "id"); PureJson.appendString(this, id)
            PureJson.appendKey(this, "cmd"); PureJson.appendString(this, cmd.wire)
            PureJson.appendKey(this, "seq"); append(seq)
            PureJson.appendKey(this, "line"); PureJson.appendString(this, line)
            PureJson.appendKey(this, "pn"); PureJson.appendString(this, pn)
            PureJson.appendKey(this, "wn"); PureJson.appendString(this, wn)
            PureJson.appendKey(this, "ts"); append(ts)
            PureJson.appendKey(this, "sig"); PureJson.appendString(this, sig)
            append('}')
        }.toByteArray(Charsets.UTF_8)
    }

    private fun buildResult(
        sessionKey: ByteArray,
        id: String,
        cmd: WatchPluginCommand,
        ok: Boolean,
        title: String,
        summary: String,
        text: String,
        pn: String,
        wn: String,
        ts: Long,
        sigOverride: String? = null,
    ): ByteArray {
        val sig = sigOverride ?: WatchLinkAuth.signResult(sessionKey, id, cmd.wire, ok, title, summary, text, pn, wn, ts)
        return buildString {
            append('{')
            PureJson.appendKey(this, "v", first = true); append(2)
            PureJson.appendKey(this, "id"); PureJson.appendString(this, id)
            PureJson.appendKey(this, "cmd"); PureJson.appendString(this, cmd.wire)
            PureJson.appendKey(this, "ok"); append(ok)
            PureJson.appendKey(this, "title"); PureJson.appendString(this, title)
            PureJson.appendKey(this, "summary"); PureJson.appendString(this, summary)
            PureJson.appendKey(this, "text"); PureJson.appendString(this, text)
            PureJson.appendKey(this, "pn"); PureJson.appendString(this, pn)
            PureJson.appendKey(this, "wn"); PureJson.appendString(this, wn)
            PureJson.appendKey(this, "ts"); append(ts)
            PureJson.appendKey(this, "sig"); PureJson.appendString(this, sig)
            append('}')
        }.toByteArray(Charsets.UTF_8)
    }

    private fun completeHandshake(
        repo: WatchPluginRepository,
        clock: FakeClock,
        nodeId: String = "watch-1",
        wn: String = "watch_nonce_0001",
        pn: String = "phone_nonce_0001",
        apkProto: Int = 0,
        model: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.model,
        sdk: Int = 37,
        includeDeviceMeta: Boolean = true,
        buildDisplay: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.buildDisplay,
        fingerprint: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.fingerprint,
        androidRelease: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.androidRelease,
        securityPatch: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.securityPatch,
        kernelRelease: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.kernelRelease,
        targetProfile: String = WatchPluginCapabilityPolicy.PROFILE_AZL2.code,
    ): ByteArray {
        // Step 1: watch sends initial hello without phoneNonce -> phone sends ACK challenge
        repo.onMessage(
            nodeId,
            WatchLinkProtocol.PATH_HELLO,
            buildHello(
                wn = wn,
                pn = "",
                model = model,
                sdk = sdk,
                apkProto = apkProto,
                includeDeviceMeta = includeDeviceMeta,
                buildDisplay = buildDisplay,
                fingerprint = fingerprint,
                androidRelease = androidRelease,
                securityPatch = securityPatch,
                kernelRelease = kernelRelease,
                targetProfile = targetProfile,
                ts = clock.now,
            ),
        )
        assertFalse(repo.state.value.connected)
        // Step 2: watch echoes phoneNonce with valid HMAC -> mutually authenticated!
        repo.onMessage(
            nodeId,
            WatchLinkProtocol.PATH_HELLO,
            buildHello(
                wn = wn,
                pn = pn,
                model = model,
                sdk = sdk,
                apkProto = apkProto,
                includeDeviceMeta = includeDeviceMeta,
                buildDisplay = buildDisplay,
                fingerprint = fingerprint,
                androidRelease = androidRelease,
                securityPatch = securityPatch,
                kernelRelease = kernelRelease,
                targetProfile = targetProfile,
                ts = clock.now,
            ),
        )
        assertTrue(repo.state.value.connected)
        return WatchLinkAuth.deriveSessionKey(testCreds.authKeyBytes, testCreds.normalizedCert, pn, wn)
    }

    @Test
    fun startsIdleWithNoWatchdogScheduled() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val repo = createRepo(clock, dispatcher)

        assertFalse(repo.state.value.connected)
        assertFalse(repo.state.value.executing)
        assertEquals(0, dispatcher.activeTimerCount)
    }

    @Test
    fun mutualHandshakeConnectsSendsAckAndByeDisconnectsImmediatelyPreservingResult() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        val sessionKey = completeHandshake(repo, clock)

        val connectedState = repo.state.value
        assertTrue(connectedState.connected)
        assertEquals("SM-L350", connectedState.model)
        assertEquals(37, connectedState.sdk)
        assertNull(connectedState.securityError)
        assertTrue(connectedState.verifiedCertFingerprint.startsWith("97b3d506"))
        assertEquals(2, transport.sent.count { it.path == WatchLinkProtocol.PATH_ACK && it.nodeId == "watch-1" })
        assertEquals(1, dispatcher.activeTimerCount)

        // Receive signed result, then authenticated bye when watch leaves foreground
        repo.onMessage(
            nodeId = "watch-1",
            path = WatchLinkProtocol.PATH_RESULT,
            data = buildResult(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, true, "睡眠呼吸暂停已解锁", "已写入配置", "details", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertNotNull(repo.state.value.lastResult)

        // Spoofed bye with invalid HMAC is ignored
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_BYE, buildBye(ts = clock.now, sigOverride = "0".repeat(64)))
        assertTrue(repo.state.value.connected)

        // Valid signed bye disconnects immediately and preserves result
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_BYE, buildBye(ts = clock.now))
        assertFalse(repo.state.value.connected)
        assertFalse(repo.state.value.executing)
        assertEquals(0, dispatcher.activeTimerCount)
        assertNotNull(repo.state.value.lastResult)
    }

    @Test
    fun failsClosedWhenLocalApkIntegrityFailsOrCredentialsMissing() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val tamperedRepo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            integrity = ApkSignatureVerifier.VerificationResult.Failed("APK 文件内容摘要校验失败"),
        )

        tamperedRepo.onMessage("watch-1", WatchLinkProtocol.PATH_HELLO, buildHello(ts = clock.now))
        assertFalse(tamperedRepo.state.value.connected)
        assertNotNull(tamperedRepo.state.value.securityError)
        assertEquals(0, transport.sent.size)
        assertNotNull(tamperedRepo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))

        val unconfiguredRepo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            credentials = WatchLinkAuth.Credentials("", ""),
        )
        unconfiguredRepo.refreshConnection()
        assertNotNull(unconfiguredRepo.state.value.securityError)
        assertEquals(0, transport.sent.size)
    }

    @Test
    fun rejectsUnverifiedPeerCertBadHmacLegacyProtocolAndExpiredTimestamp() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        // 1. Legacy v1 unsigned hello
        repo.onMessage("evil", WatchLinkProtocol.PATH_HELLO, """{"state":"idle","model":"Evil"}""".toByteArray())
        assertFalse(repo.state.value.connected)
        assertNotNull(repo.state.value.securityError)
        assertEquals(0, transport.sent.size)

        // 2. Wrong signing cert SHA-256
        val otherCreds = WatchLinkAuth.Credentials("f".repeat(64), testAuthKeyHex)
        repo.onMessage("evil", WatchLinkProtocol.PATH_HELLO, buildHello(creds = otherCreds, ts = clock.now))
        assertFalse(repo.state.value.connected)
        assertTrue(repo.state.value.securityError!!.contains("签名指纹"))

        // 3. Same cert but wrong build-time authKey (repackaged/different private key)
        val wrongKeyCreds = WatchLinkAuth.Credentials(testCert, "f".repeat(64))
        repo.onMessage("evil", WatchLinkProtocol.PATH_HELLO, buildHello(creds = wrongKeyCreds, ts = clock.now))
        assertFalse(repo.state.value.connected)
        assertTrue(repo.state.value.securityError!!.contains("身份签名校验失败"))

        // 4. Stale timestamp (> 5 min old)
        repo.onMessage("evil", WatchLinkProtocol.PATH_HELLO, buildHello(ts = clock.now - WatchLinkAuth.MAX_CLOCK_SKEW_MS - 1_000L))
        assertFalse(repo.state.value.connected)
        assertTrue(repo.state.value.securityError!!.contains("时间戳"))
    }

    @Test
    fun rejectsTamperedProgressAndResultAndBlocksUnauthenticatedCommands() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        // Cannot send commands before mutual handshake completes
        assertNotNull(repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))

        val sessionKey = completeHandshake(repo, clock)
        assertNull(repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))

        // Forged progress with bad MAC is ignored
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_PROGRESS,
            buildProgress(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, 1, "spoofed", "phone_nonce_0001", "watch_nonce_0001", clock.now, sigOverride = "b".repeat(64)),
        )
        assertTrue(repo.state.value.progressLines.isEmpty())

        // Forged result with bad MAC is ignored
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, true, "fake", "fake", "fake", "phone_nonce_0001", "watch_nonce_0001", clock.now, sigOverride = "c".repeat(64)),
        )
        assertNull(repo.state.value.lastResult)
        assertTrue(repo.state.value.executing)

        // Valid signed result completes command, and trailing out-of-order progress is ignored
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, true, "完成", "ok", "report", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertFalse(repo.state.value.executing)
        assertEquals("完成", repo.state.value.lastResult?.title)

        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_PROGRESS,
            buildProgress(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, 2, "迟到的日志", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertFalse(repo.state.value.executing)
        assertNull(repo.state.value.activeCommandId)
    }

    @Test
    fun progressKeepsConnectionAliveAndTimeoutRotatesSession() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        val sessionKey = completeHandshake(repo, clock)
        assertNull(repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))

        dispatcher.advanceAndRunDue(6_000L)
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_PROGRESS,
            buildProgress(sessionKey, "cmd-1", WatchPluginCommand.UNLOCK_SLEEP_APNEA, 1, "步骤 2/5", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        // Executing commands tolerate brief Data Layer stalls longer than the idle timeout.
        dispatcher.advanceAndRunDue(WatchLinkProtocol.OFFLINE_TIMEOUT_MS + 4_000L)

        assertTrue(repo.state.value.connected)
        assertTrue(repo.state.value.executing)
        assertEquals(listOf("步骤 2/5"), repo.state.value.progressLines)

        dispatcher.advanceAndRunDue(WatchLinkProtocol.EXECUTING_OFFLINE_TIMEOUT_MS + 2_000L)
        assertFalse(repo.state.value.connected)
        assertFalse(repo.state.value.executing)
        assertEquals(0, dispatcher.activeTimerCount)

        // Replaying old hello with old phoneNonce after timeout cannot immediately connect
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_HELLO, buildHello(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now))
        assertFalse(repo.state.value.connected)
    }

    @Test
    fun idleConnectionTimesOutAtStandardOfflineWindowAndStep1HelloRefreshesLiveness() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        completeHandshake(repo, clock)
        assertTrue(repo.state.value.connected)

        // Advance near idle timeout, then receive an authenticated Step 1 hello (watch refreshing nonce echo)
        dispatcher.advanceAndRunDue(WatchLinkProtocol.OFFLINE_TIMEOUT_MS - 2_000L)
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_HELLO, buildHello(wn = "watch_nonce_0001", pn = "", ts = clock.now))
        dispatcher.advanceAndRunDue(4_000L)
        assertTrue(repo.state.value.connected)

        // Without further traffic, idle connection still disconnects after OFFLINE_TIMEOUT_MS
        dispatcher.advanceAndRunDue(WatchLinkProtocol.OFFLINE_TIMEOUT_MS + 2_000L)
        assertFalse(repo.state.value.connected)
        assertEquals(0, dispatcher.activeTimerCount)
    }

    @Test
    fun helloGraceWindowMidCommandSyncAndClearLastResultWork() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        val sessionKey = completeHandshake(repo, clock)
        assertNull(repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))

        // In-flight idle heartbeat 1s after sending command should NOT cancel executing
        clock.advance(1_000L)
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_HELLO, buildHello(wn = "watch_nonce_0001", pn = "phone_nonce_0001", state = "idle", ts = clock.now))
        assertTrue(repo.state.value.executing)

        // Idle heartbeat after HELLO_GRACE_MS clears stale executing state
        clock.advance(WatchPluginRepository.HELLO_GRACE_MS + 500L)
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_HELLO, buildHello(wn = "watch_nonce_0001", pn = "phone_nonce_0001", state = "idle", ts = clock.now))
        assertFalse(repo.state.value.executing)

        // Watch reports running a command after reconnect -> phone adopts executing state
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_HELLO,
            buildHello(wn = "watch_nonce_0001", pn = "phone_nonce_0001", state = "running", cmd = "UNLOCK_SLEEP_APNEA", id = "remote-99", ts = clock.now),
        )
        assertTrue(repo.state.value.executing)
        assertEquals(WatchPluginCommand.UNLOCK_SLEEP_APNEA, repo.state.value.activeCommand)
        assertEquals("remote-99", repo.state.value.activeCommandId)

        // Finish and test clearLastResult
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "remote-99", WatchPluginCommand.UNLOCK_SLEEP_APNEA, true, "done", "s", "t", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertNotNull(repo.state.value.lastResult)
        repo.clearLastResult()
        assertNull(repo.state.value.lastResult)
    }

    @Test
    fun silentInstallApkFileStreamsComputesShaAndNotifiesFullLifecycle() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        val apkFile = File(tempFolder.root, "demo.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4))
        }

        // Disconnected watch plugin rejects cleanly with helpful guidance
        assertFalse(repo.isApkChannelReady)
        val disconnectedErr = repo.silentInstallApkFile(apkFile = apkFile, fileName = "demo.apk")
        assertNotNull(disconnectedErr)
        val selfDisconnectedErr = repo.silentInstallApkFile(
            apkFile = apkFile,
            fileName = "WearDirtyFrag.apk",
            targetPackageName = PackageNames.MODULE,
        )
        assertNotNull(selfDisconnectedErr)
        assertTrue(selfDisconnectedErr!!.contains("仅蓝牙通道"))

        val sessionKey = completeHandshake(repo, clock)
        assertTrue(repo.isApkChannelReady)
        val uploadTicks = mutableListOf<Float?>()
        val installLines = mutableListOf<String>()
        var startedCmdId: String? = null
        val finished = mutableListOf<Triple<Boolean, String, String>>()

        val err = repo.silentInstallApkFile(
            apkFile = apkFile,
            fileName = "demo.apk",
            targetPackageName = "com.example.demo",
            callbacks = object : WatchPluginApkPushCallbacks {
                override fun onUploadProgress(progress: Float?, fileName: String) {
                    uploadTicks.add(progress)
                }

                override fun onInstallStarted(commandId: String, fileName: String) {
                    startedCmdId = commandId
                }

                override fun onInstallProgress(line: String) {
                    installLines.add(line)
                }

                override fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {
                    finished.add(Triple(ok, title, summary))
                }
            },
        )
        assertNull(err)
        assertEquals(1, transport.streams.size)
        assertTrue(transport.streams.first().path.startsWith(WatchLinkProtocol.PATH_APK_CHANNEL_PREFIX))
        assertEquals(listOf(0f, 0.5f, 1f), uploadTicks)
        assertEquals("cmd-1", startedCmdId)

        val cmdSent = transport.sent.last { it.path == WatchLinkProtocol.PATH_COMMAND }
        assertTrue(cmdSent.payload.contains("\"cmd\":\"SILENT_INSTALL_APK\""))
        assertTrue(cmdSent.payload.contains(transport.streams.first().sha256Hex))
        assertTrue(cmdSent.payload.contains("demo.apk"))

        // Watch streams progress and final success result
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_PROGRESS,
            buildProgress(sessionKey, "cmd-1", WatchPluginCommand.SILENT_INSTALL_APK, 1, "正在执行静默安装…", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertEquals(listOf("正在执行静默安装…"), installLines)
        assertTrue(finished.isEmpty())

        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.SILENT_INSTALL_APK, true, "静默安装完成", "已安装", "ok", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertEquals(1, finished.size)
        assertEquals(Triple(true, "静默安装完成", "已安装"), finished.first())
    }

    @Test
    fun silentInstallApkFileKeepsSessionAliveDuringLongUploadAndHandlesFailure() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport().apply { autoCompleteStream = false }
        val repo = createRepo(clock, dispatcher, transport)

        val apkFile = File(tempFolder.root, "large.apk").apply {
            writeBytes(ByteArray(256) { it.toByte() })
        }
        completeHandshake(repo, clock)

        var finishResult: Pair<Boolean, String>? = null
        val err = repo.silentInstallApkFile(
            apkFile = apkFile,
            fileName = "large.apk",
            callbacks = object : WatchPluginApkPushCallbacks {
                override fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {
                    finishResult = ok to detail
                }
            },
        )
        assertNull(err)
        assertTrue(repo.state.value.silentApkUploading)

        val stream = transport.streams.single()
        // Advance past standard idle OFFLINE_TIMEOUT_MS (10s) while progress chunks keep arriving.
        dispatcher.advanceAndRunDue(WatchLinkProtocol.OFFLINE_TIMEOUT_MS + 5_000L)
        assertTrue(repo.state.value.connected)
        assertTrue(repo.state.value.silentApkUploading)
        stream.onProgress(0.4f)
        dispatcher.advanceAndRunDue(WatchLinkProtocol.OFFLINE_TIMEOUT_MS + 5_000L)
        assertTrue(repo.state.value.connected)

        // Stream failure finishes callback cleanly once
        stream.onFailure(IllegalStateException("channel closed"))
        assertFalse(repo.state.value.silentApkUploading)
        val finished = requireNotNull(finishResult)
        assertFalse(finished.first)
        assertTrue(finished.second.contains("channel closed"))
    }

    @Test
    fun silentInstallApkFileTreatsByeDuringDeliveredSelfUpdateAsTriggeredAndNormalApkAsFailed() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)
        val apkFile = File(tempFolder.root, "plugin.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 9, 8, 7))
        }

        // Case 1: Normal third-party APK + /bye -> failed
        completeHandshake(repo, clock, wn = "watch_nonce_0001", pn = "phone_nonce_0001")
        val normalFinishes = mutableListOf<Boolean>()
        assertNull(
            repo.silentInstallApkFile(
                apkFile = apkFile,
                fileName = "thirdparty.apk",
                targetPackageName = "com.example.other",
                callbacks = object : WatchPluginApkPushCallbacks {
                    override fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {
                        normalFinishes.add(ok)
                    }
                },
            ),
        )
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_BYE, buildBye(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now))
        assertEquals(listOf(false), normalFinishes)

        // Case 2: Self-update (PackageNames.MODULE) + /bye after command delivery -> triggered success
        completeHandshake(repo, clock, wn = "watch_nonce_0002", pn = "phone_nonce_0002")
        val selfFinishes = mutableListOf<Pair<Boolean, String>>()
        assertNull(
            repo.silentInstallApkFile(
                apkFile = apkFile,
                fileName = "WearDirtyFrag.apk",
                targetPackageName = PackageNames.MODULE,
                callbacks = object : WatchPluginApkPushCallbacks {
                    override fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {
                        selfFinishes.add(ok to detail)
                    }
                },
            ),
        )
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_BYE, buildBye(wn = "watch_nonce_0002", pn = "phone_nonce_0002", ts = clock.now))
        assertEquals(1, selfFinishes.size)
        assertTrue(selfFinishes.first().first)
        assertTrue(selfFinishes.first().second.contains("覆盖安装"))
    }

    @Test
    fun directApkTransferUsesLanTcpWhenWatchAdvertisesProtoV2AndFallsBackCleanlyOnOfferAck() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val apkFile = File(tempFolder.root, "fast.apk").apply {
            writeBytes(ByteArray(512) { (it * 7).toByte() })
        }

        // 1. Direct LAN TCP succeeds -> Data Layer ChannelClient is never touched
        var nextOutcome: WatchDirectTransferOutcome =
            WatchDirectTransferOutcome.Completed(WatchDirectApkProtocol.TRANSPORT_LAN_TCP)
        val directFactory = WatchDirectApkServerFactory { _, _, _, _, _, onConnected, onProgress ->
            object : WatchDirectApkSession {
                override val hosts: List<String> = listOf("192.168.1.42")
                override val tcpPort: Int = 45678
                override val btReady: Boolean = true
                override val btMac: String = ""
                override fun awaitOutcome(acceptTimeoutMs: Long): WatchDirectTransferOutcome {
                    if (nextOutcome is WatchDirectTransferOutcome.Completed) {
                        onConnected(WatchDirectApkProtocol.TRANSPORT_LAN_TCP)
                        onProgress(WatchDirectApkProtocol.TRANSPORT_LAN_TCP, 0.5f, 15L * 1024L * 1024L)
                        onProgress(WatchDirectApkProtocol.TRANSPORT_LAN_TCP, 1f, 15L * 1024L * 1024L)
                    }
                    return nextOutcome
                }

                override fun signalFallback(reason: String) = Unit
                override fun close() = Unit
            }
        }

        val repo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            directApkServerFactory = directFactory,
        )
        val sessionKey = completeHandshake(repo, clock, apkProto = WatchDirectApkProtocol.PROTO_DIRECT_V2)

        val seenTransports = mutableListOf<String>()
        val seenSpeeds = mutableListOf<Long>()
        val err1 = repo.silentInstallApkFile(
            apkFile = apkFile,
            fileName = "fast.apk",
            callbacks = object : WatchPluginApkPushCallbacks {
                override fun onUploadStatus(
                    progress: Float?,
                    fileName: String,
                    transport: String,
                    bytesPerSecond: Long,
                ) {
                    seenTransports.add(transport)
                    if (bytesPerSecond > 0L) {
                        seenSpeeds.add(bytesPerSecond)
                    }
                }
            },
        )
        assertNull(err1)
        assertTrue(transport.sent.any { it.path == WatchLinkProtocol.PATH_APK_OFFER })
        assertTrue(transport.streams.isEmpty())
        assertTrue(WatchDirectApkProtocol.TRANSPORT_LAN_TCP in seenTransports)
        assertTrue(seenSpeeds.any { it >= 15L * 1024L * 1024L })
        assertTrue(transport.sent.last().path == WatchLinkProtocol.PATH_COMMAND)

        // Complete cmd-1 so repo is idle again
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.SILENT_INSTALL_APK, true, "安装成功", "已安装", "ok", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )

        // 2. Direct unavailable -> falls back seamlessly to Data Layer ChannelClient
        nextOutcome = WatchDirectTransferOutcome.FallbackToDataLayer("no shared wifi")
        val err2 = repo.silentInstallApkFile(apkFile = apkFile, fileName = "fast.apk")
        assertNull(err2)
        assertEquals(1, transport.streams.size)
        assertEquals(WatchLinkProtocol.PATH_COMMAND, transport.sent.last().path)
    }

    private class FakeWatchLogStagingStore : WatchLogStagingStore {
        val expectedIds = mutableListOf<String>()
        val clearedIds = mutableListOf<String>()
        val stagedById = mutableMapOf<String, StagedWatchLogZip>()

        override fun expectTransfer(transferId: String) {
            expectedIds.add(transferId)
        }

        override fun awaitStaged(transferId: String, timeoutSec: Long): StagedWatchLogZip? {
            return stagedById[transferId]
        }

        override fun clearStaged(transferId: String) {
            clearedIds.add(transferId)
            stagedById.remove(transferId)?.file?.delete()
        }
    }

    @Test
    fun exportWatchLogsZip_verifiesSha256MovesZipAndRejectsTamperedOrDisconnected() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val staging = FakeWatchLogStagingStore()
        val outDir = tempFolder.newFolder("watch_log_out")

        val repo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            watchLogStagingStore = staging,
            logExportOutputDir = outDir,
            logTransferIds = listOf("log_tx_00000001", "log_tx_00000002", "log_tx_00000003"),
        )
        val sessionKey = completeHandshake(repo, clock)

        // 1. Happy path: valid ZIP header + exact SHA-256 match
        val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        val validSha = MessageDigest.getInstance("SHA-256")
            .digest(zipBytes)
            .joinToString("") { "%02x".format(it) }
        val stagedFile1 = File(tempFolder.root, "staged_1.zip").apply { writeBytes(zipBytes) }
        staging.stagedById["log_tx_00000001"] = StagedWatchLogZip(
            transferId = "log_tx_00000001",
            file = stagedFile1,
            sizeBytes = zipBytes.size.toLong(),
            sha256 = validSha,
            validZipHeader = true,
        )

        var okResultFile: File? = null
        var okFlag: Boolean? = null
        val progressSeen = mutableListOf<String>()
        val startErr = repo.exportWatchLogsZip(
            tryRoot = true,
            callbacks = object : WatchPluginLogExportCallbacks {
                override fun onProgress(line: String) {
                    progressSeen.add(line)
                }

                override fun onFinished(
                    ok: Boolean,
                    title: String,
                    summary: String,
                    detail: String,
                    zipFile: File?,
                    fileName: String,
                    sizeBytes: Long,
                    sha256: String,
                    entryCount: Int,
                    privileged: Boolean,
                ) {
                    okFlag = ok
                    okResultFile = zipFile
                }
            },
        )
        assertNull(startErr)
        assertEquals(listOf("log_tx_00000001"), staging.expectedIds)
        assertTrue(transport.sent.last().payload.contains("export_logs_zip"))
        assertTrue(transport.sent.last().payload.contains("log_tx_00000001"))

        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_PROGRESS,
            buildProgress(sessionKey, "cmd-1", WatchPluginCommand.DIAGNOSTICS, 1, "正在打包 ZIP…", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertEquals(listOf("正在打包 ZIP…"), progressSeen)

        val metaText1 = WatchLogTransferMeta.format(
            WatchLogTransferMeta(
                transferId = "log_tx_00000001",
                fileName = "wearbridge_watch_logs_20270102_010000.zip",
                sizeBytes = zipBytes.size.toLong(),
                sha256 = validSha,
                privileged = true,
                entryCount = 8,
            ),
        )
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.DIAGNOSTICS, true, "手表日志 ZIP 已回传", "ok", metaText1, "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertEquals(true, okFlag)
        assertNotNull(okResultFile)
        assertTrue(okResultFile!!.isFile)
        assertEquals("wearbridge_watch_logs_20270102_010000.zip", okResultFile!!.name)
        assertTrue("log_tx_00000001" in staging.clearedIds)

        // 2. Tampered SHA-256 must fail closed
        val stagedFile2 = File(tempFolder.root, "staged_2.zip").apply { writeBytes(zipBytes) }
        staging.stagedById["log_tx_00000002"] = StagedWatchLogZip(
            transferId = "log_tx_00000002",
            file = stagedFile2,
            sizeBytes = zipBytes.size.toLong(),
            sha256 = validSha,
            validZipHeader = true,
        )
        var tamperedOk: Boolean? = null
        var tamperedTitle = ""
        assertNull(
            repo.exportWatchLogsZip(
                callbacks = object : WatchPluginLogExportCallbacks {
                    override fun onFinished(
                        ok: Boolean,
                        title: String,
                        summary: String,
                        detail: String,
                        zipFile: File?,
                        fileName: String,
                        sizeBytes: Long,
                        sha256: String,
                        entryCount: Int,
                        privileged: Boolean,
                    ) {
                        tamperedOk = ok
                        tamperedTitle = title
                    }
                },
            ),
        )
        val wrongMeta = WatchLogTransferMeta.format(
            WatchLogTransferMeta(
                transferId = "log_tx_00000002",
                fileName = "tampered.zip",
                sizeBytes = zipBytes.size.toLong(),
                sha256 = "f".repeat(64),
                privileged = false,
                entryCount = 3,
            ),
        )
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-2", WatchPluginCommand.DIAGNOSTICS, true, "done", "ok", wrongMeta, "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertEquals(false, tamperedOk)
        assertTrue(tamperedTitle.contains("完整性校验失败"))
        assertTrue("log_tx_00000002" in staging.clearedIds)

        // 3. Watch disconnects cleanly (`bye`) mid-export -> callback notified once & staging cleaned
        var byeFinishes = 0
        var byeOk: Boolean? = null
        assertNull(
            repo.exportWatchLogsZip(
                callbacks = object : WatchPluginLogExportCallbacks {
                    override fun onFinished(
                        ok: Boolean,
                        title: String,
                        summary: String,
                        detail: String,
                        zipFile: File?,
                        fileName: String,
                        sizeBytes: Long,
                        sha256: String,
                        entryCount: Int,
                        privileged: Boolean,
                    ) {
                        byeFinishes += 1
                        byeOk = ok
                    }
                },
            ),
        )
        repo.onMessage("watch-1", WatchLinkProtocol.PATH_BYE, buildBye(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now))
        assertEquals(1, byeFinishes)
        assertEquals(false, byeOk)
        assertTrue("log_tx_00000003" in staging.clearedIds)
    }

    @Test
    fun newUnlockCommands_dispatchSignedArgsAndReceiveAuthenticatedResults() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            ids = listOf("cmd-omc", "cmd-batt", "cmd-bt"),
        )

        val sessionKey = completeHandshake(repo, clock)
        val commandPlan = listOf(
            Triple("cmd-omc", WatchPluginCommand.OMC_UNLOCK, """{"action":"overlays_apply","overlays":"all"}"""),
            Triple("cmd-batt", WatchPluginCommand.BATTERY_CTRL, """{"action":"charge_limit","percent":80}"""),
            Triple("cmd-bt", WatchPluginCommand.BT_AUDIO_TUNE, """{"action":"enable_hd","ldac":true,"maxDevices":2}"""),
        )

        for ((expectedId, command, argsJson) in commandPlan) {
            assertNull(repo.sendCommand(command, argsJson))
            assertTrue(repo.state.value.executing)
            assertEquals(command, repo.state.value.activeCommand)
            assertEquals(expectedId, repo.state.value.activeCommandId)

            val sentCmd = transport.sent.last { it.path == WatchLinkProtocol.PATH_COMMAND }
            assertTrue(sentCmd.payload.contains("\"cmd\":\"${command.wire}\""))
            assertTrue(sentCmd.payload.contains("\"id\":\"$expectedId\""))

            repo.onMessage(
                "watch-1",
                WatchLinkProtocol.PATH_PROGRESS,
                buildProgress(
                    sessionKey = sessionKey,
                    id = expectedId,
                    cmd = command,
                    seq = 1,
                    line = "step 1",
                    pn = "phone_nonce_0001",
                    wn = "watch_nonce_0001",
                    ts = clock.now,
                ),
            )
            assertEquals(listOf("step 1"), repo.state.value.progressLines)

            repo.onMessage(
                "watch-1",
                WatchLinkProtocol.PATH_RESULT,
                buildResult(
                    sessionKey = sessionKey,
                    id = expectedId,
                    cmd = command,
                    ok = true,
                    title = "${command.title}完成",
                    summary = "已生效",
                    text = "ok",
                    pn = "phone_nonce_0001",
                    wn = "watch_nonce_0001",
                    ts = clock.now,
                ),
            )
            assertFalse(repo.state.value.executing)
            assertEquals(command, repo.state.value.lastResult?.command)
            assertEquals(true, repo.state.value.lastResult?.ok)
        }
    }

    @Test
    fun legacyPluginWithoutDeviceMetaBlocksPrivilegedCommandsAndAllowsApkInstallAndLogExport() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val staging = FakeWatchLogStagingStore()
        val outDir = tempFolder.newFolder("legacy_log_out")
        val repo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            watchLogStagingStore = staging,
            logExportOutputDir = outDir,
        )

        completeHandshake(repo, clock, includeDeviceMeta = false)
        assertEquals(
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA,
            WatchPluginCapabilityPolicy.resolveSupport(repo.state.value),
        )

        val sentBefore = transport.sent.size
        val privErr = repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA)
        assertNotNull(privErr)
        assertTrue(privErr!!.contains("更新手表插件"))
        val azl2Err = repo.sendCommand(WatchPluginCommand.OMC_UNLOCK, """{"action":"status"}""")
        assertNotNull(azl2Err)
        val diagSnapErr = repo.sendCommand(WatchPluginCommand.DIAGNOSTICS, """{"action":"snapshot"}""")
        assertNotNull(diagSnapErr)
        assertEquals(sentBefore, transport.sent.size)

        // Non-root APK install and log ZIP export still work so the user can update or diagnose.
        val apkFile = File(tempFolder.root, "update.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3))
        }
        assertNull(repo.silentInstallApkFile(apkFile = apkFile, fileName = "update.apk"))
        assertEquals(1, transport.streams.size)
        assertTrue(transport.sent.last().payload.contains("\"cmd\":\"SILENT_INSTALL_APK\""))
    }

    @Test
    fun unsupportedModelOrFirmwareBlocksPrivilegedCommandsAndAllowsLogExport() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val staging = FakeWatchLogStagingStore()
        val outDir = tempFolder.newFolder("unsupported_log_out")
        val repo = createRepo(
            clock = clock,
            dispatcher = dispatcher,
            transport = transport,
            watchLogStagingStore = staging,
            logExportOutputDir = outDir,
        )

        completeHandshake(
            repo = repo,
            clock = clock,
            model = "SM-L310",
            sdk = 35,
            buildDisplay = "AP3A.250101.001.L310XXU1AYB1",
            fingerprint = "samsung/fresh7/fresh7:15/AP3A/L310XXU1AYB1:user/release-keys",
            androidRelease = "15",
            securityPatch = "2026-02-01",
            kernelRelease = "6.1.99-android14-11",
            targetProfile = "UNSUPPORTED",
        )
        assertEquals(
            WatchTargetSupport.UNSUPPORTED_DEVICE,
            WatchPluginCapabilityPolicy.resolveSupport(repo.state.value),
        )

        val sentBefore = transport.sent.size
        val err = repo.sendCommand(WatchPluginCommand.SHM_TOOLKIT, """{"action":"status"}""")
        assertNotNull(err)
        assertTrue(err!!.contains("SM-L310"))
        assertEquals(sentBefore, transport.sent.size)

        // Non-root Watch -> Phone log export still succeeds on unsupported watches.
        val exportErr = repo.exportWatchLogsZip(
            tryRoot = false,
            callbacks = object : WatchPluginLogExportCallbacks {},
        )
        assertNull(exportErr)
        assertTrue(transport.sent.last().payload.contains("export_logs_zip"))
    }

    @Test
    fun azj3WatchAllowsSharedPrivilegedAndBtStatusButBlocksAzl2OnlyCommands() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)
        val azj3 = WatchPluginCapabilityPolicy.PROFILE_AZJ3

        val sessionKey = completeHandshake(
            repo = repo,
            clock = clock,
            model = azj3.model,
            buildDisplay = azj3.buildDisplay,
            fingerprint = azj3.fingerprint,
            androidRelease = azj3.androidRelease,
            securityPatch = azj3.securityPatch,
            kernelRelease = azj3.kernelRelease,
            targetProfile = azj3.code,
        )
        assertEquals(
            WatchTargetSupport.SUPPORTED_AZJ3,
            WatchPluginCapabilityPolicy.resolveSupport(repo.state.value),
        )

        val sentBeforeBlocked = transport.sent.size
        assertNotNull(repo.sendCommand(WatchPluginCommand.GMS_UNLOCK, """{"action":"status"}"""))
        assertNotNull(repo.sendCommand(WatchPluginCommand.OMC_UNLOCK, """{"action":"patch_csc"}"""))
        assertNotNull(repo.sendCommand(WatchPluginCommand.BT_AUDIO_TUNE, """{"action":"enable_hd","ldac":true}"""))
        assertEquals(sentBeforeBlocked, transport.sent.size)

        // Read-only BT status and shared privileged commands succeed on AZJ3.
        assertNull(repo.sendCommand(WatchPluginCommand.BT_AUDIO_TUNE, """{"action":"status"}"""))
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(sessionKey, "cmd-1", WatchPluginCommand.BT_AUDIO_TUNE, true, "ok", "ok", "ok", "phone_nonce_0001", "watch_nonce_0001", clock.now),
        )
        assertNull(repo.sendCommand(WatchPluginCommand.CSC_SPOOF, """{"action":"status"}"""))
    }

    @Test
    fun tamperedDeviceMetaSignatureRejectsPeerAndReconnectClearsStaleMetadata() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        // 1. Tampered devSig must be rejected fail-closed.
        repo.onMessage(
            "evil",
            WatchLinkProtocol.PATH_HELLO,
            buildHello(ts = clock.now, devSigOverride = "0".repeat(64)),
        )
        assertFalse(repo.state.value.connected)
        assertTrue(repo.state.value.securityError.orEmpty().contains("固件信息签名"))

        // 2. Connect genuine AZL2 watch, then bye, then reconnect legacy watch without metadata ->
        // must NOT retain stale AZL2 metadata.
        completeHandshake(repo, clock, wn = "watch_nonce_0001", pn = "phone_nonce_0001")
        assertEquals(
            WatchTargetSupport.SUPPORTED_AZL2,
            WatchPluginCapabilityPolicy.resolveSupport(repo.state.value),
        )

        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_BYE,
            buildBye(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now),
        )
        assertFalse(repo.state.value.connected)
        assertFalse(repo.state.value.deviceMetaVerified)
        assertEquals("", repo.state.value.buildDisplay)

        completeHandshake(
            repo = repo,
            clock = clock,
            wn = "watch_nonce_0002",
            pn = "phone_nonce_0002",
            includeDeviceMeta = false,
        )
        assertEquals(
            WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA,
            WatchPluginCapabilityPolicy.resolveSupport(repo.state.value),
        )
        assertNotNull(repo.sendCommand(WatchPluginCommand.UNLOCK_SLEEP_APNEA))
    }

    @Test
    fun staleByeFromPreviousWatchNonceDoesNotTearDownNewSession() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        // Session 1 connects with watch_nonce_0001
        completeHandshake(repo, clock, wn = "watch_nonce_0001", pn = "phone_nonce_0001")
        assertTrue(repo.state.value.connected)

        // Watch starts a fresh session (watch_nonce_0002) before old /bye arrives:
        // Step 1 rotates phoneNonce to phone_nonce_0002 while sending ACK challenge
        clock.advance(200L)
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_HELLO,
            buildHello(wn = "watch_nonce_0002", pn = "", ts = clock.now),
        )
        // Step 2 completes mutual handshake on watch_nonce_0002 / phone_nonce_0002
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_HELLO,
            buildHello(wn = "watch_nonce_0002", pn = "phone_nonce_0002", ts = clock.now),
        )
        assertTrue(repo.state.value.connected)

        // Delayed /bye from old session (watch_nonce_0001) arrives out-of-order -> MUST be ignored!
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_BYE,
            buildBye(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now),
        )
        assertTrue(repo.state.value.connected)

        // Genuine /bye for active session (watch_nonce_0002) disconnects cleanly
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_BYE,
            buildBye(wn = "watch_nonce_0002", pn = "phone_nonce_0002", ts = clock.now),
        )
        assertFalse(repo.state.value.connected)
    }

    @Test
    fun silentInstallApkFilePassesSilentRootTrueOnAzl2AndFalseOnUnsupportedWatch() {
        val clock = FakeClock()
        val dispatcher = FakeDispatcher(clock)
        val transport = FakeTransport()
        val repo = createRepo(clock, dispatcher, transport)

        val apkFile = tempFolder.newFile("sample_watch.apk").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x01, 0x02, 0x03, 0x04))
        }

        // 1. On AZL2, silentInstallApkFile sets silentRoot=true & tryRoot=true
        val sessionKeyAzl2 = completeHandshake(repo, clock)
        assertNull(repo.silentInstallApkFile(apkFile = apkFile))
        val azl2CmdPayload = transport.sent.last { it.path == WatchLinkProtocol.PATH_COMMAND }.payload
        assertTrue(azl2CmdPayload.contains("\\\"silentRoot\\\":true"))
        assertTrue(azl2CmdPayload.contains("\\\"tryRoot\\\":true"))
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(
                sessionKeyAzl2,
                "cmd-1",
                WatchPluginCommand.SILENT_INSTALL_APK,
                true,
                "ok",
                "ok",
                "ok",
                "phone_nonce_0001",
                "watch_nonce_0001",
                clock.now,
            ),
        )

        // Disconnect AZL2 session cleanly before connecting unsupported watch
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_BYE,
            buildBye(wn = "watch_nonce_0001", pn = "phone_nonce_0001", ts = clock.now),
        )
        assertFalse(repo.state.value.connected)

        // 2. Connect an unsupported watch -> silentRoot=false & clipboard/ring_watch still allowed
        clock.advance(200L)
        completeHandshake(
            repo = repo,
            clock = clock,
            wn = "watch_nonce_0002",
            pn = "phone_nonce_0002",
            model = "SM-L310",
            sdk = 35,
            buildDisplay = "AP3A.250101.001.L310XXU1AYB1",
            fingerprint = "samsung/fresh7/fresh7:15/AP3A/L310XXU1AYB1:user/release-keys",
            androidRelease = "15",
            securityPatch = "2026-02-01",
            kernelRelease = "6.1.99-android14-11",
            targetProfile = "UNSUPPORTED",
        )
        assertNull(repo.sendCommand(WatchPluginCommand.SYSTEM_TWEAKS, """{"action":"clipboard","mode":"set","text":"hi"}"""))
        val sessionKeyUnsupported = WatchLinkAuth.deriveSessionKey(
            testCreds.authKeyBytes,
            testCreds.normalizedCert,
            "phone_nonce_0002",
            "watch_nonce_0002",
        )
        repo.onMessage(
            "watch-1",
            WatchLinkProtocol.PATH_RESULT,
            buildResult(
                sessionKeyUnsupported,
                "cmd-2",
                WatchPluginCommand.SYSTEM_TWEAKS,
                true,
                "ok",
                "ok",
                "ok",
                "phone_nonce_0002",
                "watch_nonce_0002",
                clock.now,
            ),
        )

        assertNull(repo.silentInstallApkFile(apkFile = apkFile))
        val nonRootCmdPayload = transport.sent.last { it.path == WatchLinkProtocol.PATH_COMMAND }.payload
        assertTrue(nonRootCmdPayload.contains("\\\"silentRoot\\\":false"))
        assertTrue(nonRootCmdPayload.contains("\\\"tryRoot\\\":false"))
    }
}
