package com.alfred.wearbridge.core.watchlink

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Cryptographic mutual authentication & message integrity helper for the Wear OS Data Layer link.
 *
 * Both phone (`WatchSleepDnd`) and watch (`DirtyFragCheck`) derive the exact same
 * `expectedCertSha256` and `authKeyHex` at Gradle build time from the signing keystore's private
 * key (plus optional `WATCHLINK_SECRET`). Neither side accepts a peer until:
 * 1. Its own installed APK passes on-disk v2/v3 cryptographic signature verification.
 * 2. Both sides complete a fresh nonce challenge-response handshake (`hello` <-> `ack` <-> `hello`).
 * 3. Every command, progress line, result, ping, and bye carries a valid HMAC-SHA256 tag bound to
 *    the session nonces and a fresh timestamp.
 */
object WatchLinkAuth {
    const val PROTOCOL_VERSION = 2
    const val MAX_CLOCK_SKEW_MS = 5 * 60 * 1_000L

    private val random = SecureRandom()

    data class Credentials(
        val expectedCertSha256: String,
        val authKeyHex: String,
    ) {
        val normalizedCert: String = expectedCertSha256.trim().lowercase()
        val authKeyBytes: ByteArray = hexToBytes(authKeyHex)

        val isConfigured: Boolean
            get() = normalizedCert.length == 64 && authKeyBytes.size == 32

        val shortCertFingerprint: String
            get() = if (normalizedCert.length >= 12) {
                "${normalizedCert.take(8)}…${normalizedCert.takeLast(4)}"
            } else {
                normalizedCert
            }
    }

    fun generateNonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytesToHex(bytes)
    }

    fun isTimestampFresh(ts: Long, nowMs: Long): Boolean =
        ts > 0L && abs(nowMs - ts) <= MAX_CLOCK_SKEW_MS

    fun deriveSessionKey(
        authKey: ByteArray,
        certSha256: String,
        phoneNonce: String,
        watchNonce: String,
    ): ByteArray = hmacBytes(
        authKey,
        "session|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$phoneNonce|$watchNonce",
    )

    fun signHello(
        authKey: ByteArray,
        certSha256: String,
        watchNonce: String,
        phoneNonce: String,
        state: String,
        cmd: String,
        id: String,
        model: String,
        sdk: Int,
        ts: Long,
    ): String = hmacHex(
        authKey,
        "hello|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$watchNonce|$phoneNonce|$state|$cmd|$id|$model|$sdk|$ts",
    )

    fun signHelloDeviceMeta(
        authKey: ByteArray,
        certSha256: String,
        watchNonce: String,
        phoneNonce: String,
        model: String,
        sdk: Int,
        buildDisplay: String,
        fingerprint: String,
        androidRelease: String,
        securityPatch: String,
        kernelRelease: String,
        targetProfile: String,
        ts: Long,
    ): String {
        val fingerprintHash = sha256Hex(fingerprint.toByteArray(Charsets.UTF_8))
        return hmacHex(
            authKey,
            "hello_meta|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$watchNonce|$phoneNonce|" +
                "$model|$sdk|$buildDisplay|$fingerprintHash|$androidRelease|$securityPatch|$kernelRelease|$targetProfile|$ts",
        )
    }

    fun signAck(
        authKey: ByteArray,
        certSha256: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String = hmacHex(
        authKey,
        "ack|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$phoneNonce|$watchNonce|$ts",
    )

    fun signPing(
        authKey: ByteArray,
        certSha256: String,
        phoneNonce: String,
        ts: Long,
    ): String = hmacHex(
        authKey,
        "ping|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$phoneNonce|$ts",
    )

    fun signBye(
        authKey: ByteArray,
        certSha256: String,
        watchNonce: String,
        phoneNonce: String,
        ts: Long,
    ): String = hmacHex(
        authKey,
        "bye|v$PROTOCOL_VERSION|${certSha256.lowercase()}|$watchNonce|$phoneNonce|$ts",
    )

    fun signCommand(
        sessionKey: ByteArray,
        id: String,
        cmd: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
        args: String = "",
    ): String {
        val base = "cmd|v$PROTOCOL_VERSION|$id|$cmd|$phoneNonce|$watchNonce|$ts"
        val message = if (args.isEmpty()) {
            base
        } else {
            "$base|${sha256Hex(args.toByteArray(Charsets.UTF_8))}"
        }
        return hmacHex(sessionKey, message)
    }

    fun signProgress(
        sessionKey: ByteArray,
        id: String,
        cmd: String,
        seq: Int,
        line: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String = hmacHex(
        sessionKey,
        "progress|v$PROTOCOL_VERSION|$id|$cmd|$seq|$line|$phoneNonce|$watchNonce|$ts",
    )

    fun signResult(
        sessionKey: ByteArray,
        id: String,
        cmd: String,
        ok: Boolean,
        title: String,
        summary: String,
        text: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        val textHash = sha256Hex(text.toByteArray(Charsets.UTF_8))
        return hmacHex(
            sessionKey,
            "result|v$PROTOCOL_VERSION|$id|$cmd|$ok|$title|$summary|$textHash|$phoneNonce|$watchNonce|$ts",
        )
    }

    /** Derives a per-transfer one-time authentication token for direct TCP / RFCOMM APK streams. */
    fun deriveDirectTransferToken(
        sessionKey: ByteArray,
        transferId: String,
        sha256: String,
        sizeBytes: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "apk_direct_tok|v$PROTOCOL_VERSION|$transferId|${sha256.lowercase()}|$sizeBytes",
        )
    }

    fun signApkOffer(
        sessionKey: ByteArray,
        transferId: String,
        fileName: String,
        sizeBytes: Long,
        sha256: String,
        hostsCsv: String,
        port: Int,
        btReady: Boolean,
        btMac: String,
        token: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "apk_offer|v$PROTOCOL_VERSION|$transferId|$fileName|$sizeBytes|${sha256.lowercase()}|$hostsCsv|$port|$btReady|${btMac.lowercase()}|${token.lowercase()}|$phoneNonce|$watchNonce|$ts",
        )
    }

    fun signApkOfferAck(
        sessionKey: ByteArray,
        transferId: String,
        status: String,
        transport: String,
        reason: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "apk_offer_ack|v$PROTOCOL_VERSION|$transferId|$status|$transport|$reason|$phoneNonce|$watchNonce|$ts",
        )
    }

    /** Derives a per-session one-time authentication token for direct TCP / RFCOMM remote control. */
    fun deriveRemoteControlToken(
        sessionKey: ByteArray,
        sessionId: String,
    ): String {
        return hmacHex(
            sessionKey,
            "remote_tok|v$PROTOCOL_VERSION|$sessionId",
        )
    }

    fun signRemoteOffer(
        sessionKey: ByteArray,
        sessionId: String,
        hostsCsv: String,
        port: Int,
        btReady: Boolean,
        btMac: String,
        maxSize: Int,
        fps: Int,
        bitrateBps: Int,
        token: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "remote_offer|v$PROTOCOL_VERSION|$sessionId|$hostsCsv|$port|$btReady|${btMac.lowercase()}|$maxSize|$fps|$bitrateBps|${token.lowercase()}|$phoneNonce|$watchNonce|$ts",
        )
    }

    fun signRemoteOfferAck(
        sessionKey: ByteArray,
        sessionId: String,
        status: String,
        transport: String,
        reason: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "remote_offer_ack|v$PROTOCOL_VERSION|$sessionId|$status|$transport|$reason|$phoneNonce|$watchNonce|$ts",
        )
    }

    fun signRemoteStop(
        sessionKey: ByteArray,
        sessionId: String,
        reason: String,
        phoneNonce: String,
        watchNonce: String,
        ts: Long,
    ): String {
        return hmacHex(
            sessionKey,
            "remote_stop|v$PROTOCOL_VERSION|$sessionId|$reason|$phoneNonce|$watchNonce|$ts",
        )
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return MessageDigest.isEqual(
            a.lowercase().toByteArray(Charsets.UTF_8),
            b.lowercase().toByteArray(Charsets.UTF_8),
        )
    }

    private fun hmacHex(key: ByteArray, message: String): String =
        bytesToHex(hmacBytes(key, message))

    private fun hmacBytes(key: ByteArray, message: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        bytesToHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        if (clean.length % 2 != 0 || clean.isEmpty()) return ByteArray(0)
        return runCatching {
            ByteArray(clean.length / 2) { i ->
                clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }.getOrElse { ByteArray(0) }
    }
}
