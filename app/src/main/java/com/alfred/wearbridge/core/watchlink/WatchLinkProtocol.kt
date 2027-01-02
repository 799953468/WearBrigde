package com.alfred.wearbridge.core.watchlink

import com.alfred.wearbridge.core.health.PureJson

/**
 * Authenticated v2 wire protocol for the Wear OS Data Layer channel shared with the DirtyFrag
 * watch plugin (`/Users/alfred/Developer/DirtyFragCheck`).
 *
 * Uses [PureJson] so protocol encoding/decoding runs identically on-device and in pure-JVM
 * unit tests without Android `org.json` stubs.
 *
 * Every message carries protocol version (`v=2`), timestamp (`ts`), nonces (`pn`/`wn`), and an
 * HMAC-SHA256 tag (`sig`) verified by [WatchLinkAuth].
 */
object WatchLinkProtocol {
    const val PATH_PREFIX = "/wearbridge/watchplugin"
    const val PATH_HELLO = "$PATH_PREFIX/hello"
    const val PATH_BYE = "$PATH_PREFIX/bye"
    const val PATH_COMMAND = "$PATH_PREFIX/command"
    const val PATH_PROGRESS = "$PATH_PREFIX/progress"
    const val PATH_RESULT = "$PATH_PREFIX/result"
    const val PATH_ACK = "$PATH_PREFIX/ack"
    const val PATH_PING = "$PATH_PREFIX/ping"
    const val PATH_APK_OFFER = "$PATH_PREFIX/apk_offer"
    const val PATH_APK_OFFER_ACK = "$PATH_PREFIX/apk_offer_ack"
    const val PATH_REMOTE_OFFER = "$PATH_PREFIX/remote_offer"
    const val PATH_REMOTE_OFFER_ACK = "$PATH_PREFIX/remote_offer_ack"
    const val PATH_REMOTE_STOP = "$PATH_PREFIX/remote_stop"
    const val PATH_APK_CHANNEL_PREFIX = "$PATH_PREFIX/apk/"
    const val PATH_LOG_CHANNEL_PREFIX = "$PATH_PREFIX/logs/"

    /** Capability declared by the watch plugin in `res/values/wear.xml`. */
    const val CAPABILITY = "wearbridge_watch_plugin"

    /** The watch advertises itself every 3 s while its UI is visible. */
    const val HELLO_INTERVAL_MS = 3_000L

    /** Mark the watch plugin offline when no authenticated message arrives within this window. */
    const val OFFLINE_TIMEOUT_MS = 10_000L

    /** Extended offline tolerance while a privileged watch command is actively executing. */
    const val EXECUTING_OFFLINE_TIMEOUT_MS = 45_000L

    data class Hello(
        val version: Int,
        val state: String,
        val cmd: String,
        val id: String,
        val model: String,
        val sdk: Int,
        val cert: String,
        val watchNonce: String,
        val phoneNonce: String,
        val ts: Long,
        val sig: String,
        val appVersion: String = "",
        val appVersionCode: Int = 0,
        val apkProto: Int = 0,
        val remoteProto: Int = 0,
        val buildDisplay: String = "",
        val fingerprint: String = "",
        val androidRelease: String = "",
        val securityPatch: String = "",
        val kernelRelease: String = "",
        val targetProfile: String = "",
        val devSig: String = "",
    ) {
        val hasDeviceMetaFields: Boolean
            get() {
                return buildDisplay.isNotEmpty() ||
                    fingerprint.isNotEmpty() ||
                    androidRelease.isNotEmpty() ||
                    securityPatch.isNotEmpty() ||
                    kernelRelease.isNotEmpty() ||
                    targetProfile.isNotEmpty()
            }
    }

    data class ApkOfferAck(
        val version: Int,
        val transferId: String,
        val status: String,
        val transport: String,
        val reason: String,
        val phoneNonce: String,
        val watchNonce: String,
        val ts: Long,
        val sig: String,
    )

    data class RemoteOfferAck(
        val version: Int,
        val sessionId: String,
        val status: String,
        val transport: String,
        val reason: String,
        val phoneNonce: String,
        val watchNonce: String,
        val ts: Long,
        val sig: String,
    )

    data class RemoteStop(
        val version: Int,
        val sessionId: String,
        val reason: String,
        val phoneNonce: String,
        val watchNonce: String,
        val ts: Long,
        val sig: String,
    )

    data class Bye(
        val version: Int,
        val cert: String,
        val watchNonce: String,
        val phoneNonce: String,
        val ts: Long,
        val sig: String,
    )

    data class Progress(
        val version: Int,
        val id: String,
        val cmd: WatchPluginCommand?,
        val seq: Int,
        val line: String,
        val phoneNonce: String,
        val watchNonce: String,
        val ts: Long,
        val sig: String,
    )

    data class Result(
        val version: Int,
        val id: String,
        val cmd: WatchPluginCommand?,
        val ok: Boolean,
        val title: String,
        val summary: String,
        val text: String,
        val phoneNonce: String,
        val watchNonce: String,
        val ts: Long,
        val sig: String,
    )

    fun encodeCommand(
        sessionKey: ByteArray,
        id: String,
        command: WatchPluginCommand,
        phoneNonce: String,
        watchNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
        args: String = "",
    ): String {
        val sig = WatchLinkAuth.signCommand(
            sessionKey = sessionKey,
            id = id,
            cmd = command.wire,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = timestampMs,
            args = args,
        )
        return buildString(256) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "id")
            PureJson.appendString(this, id)
            PureJson.appendKey(this, "cmd")
            PureJson.appendString(this, command.wire)
            if (args.isNotEmpty()) {
                PureJson.appendKey(this, "args")
                PureJson.appendString(this, args)
            }
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "wn")
            PureJson.appendString(this, watchNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun encodeAck(
        authKey: ByteArray,
        certSha256: String,
        phoneNonce: String,
        watchNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val normalizedCert = certSha256.lowercase()
        val sig = WatchLinkAuth.signAck(
            authKey = authKey,
            certSha256 = normalizedCert,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = timestampMs,
        )
        return buildString(256) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "cert")
            PureJson.appendString(this, normalizedCert)
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "wn")
            PureJson.appendString(this, watchNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun encodePing(
        authKey: ByteArray,
        certSha256: String,
        phoneNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val normalizedCert = certSha256.lowercase()
        val sig = WatchLinkAuth.signPing(
            authKey = authKey,
            certSha256 = normalizedCert,
            phoneNonce = phoneNonce,
            ts = timestampMs,
        )
        return buildString(256) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "cert")
            PureJson.appendString(this, normalizedCert)
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun encodeApkOffer(
        sessionKey: ByteArray,
        transferId: String,
        fileName: String,
        sizeBytes: Long,
        sha256: String,
        hosts: List<String>,
        port: Int,
        btReady: Boolean,
        btMac: String,
        token: String,
        phoneNonce: String,
        watchNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val normalizedSha = sha256.lowercase()
        val normalizedToken = token.lowercase()
        val cleanHosts = hosts.map { it.trim() }.filter { it.isNotEmpty() }
        val hostsCsv = cleanHosts.joinToString(",")
        val normalizedMac = btMac.trim()
        val sig = WatchLinkAuth.signApkOffer(
            sessionKey = sessionKey,
            transferId = transferId,
            fileName = fileName,
            sizeBytes = sizeBytes,
            sha256 = normalizedSha,
            hostsCsv = hostsCsv,
            port = port,
            btReady = btReady,
            btMac = normalizedMac,
            token = normalizedToken,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = timestampMs,
        )
        return buildString(384) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "tid")
            PureJson.appendString(this, transferId)
            PureJson.appendKey(this, "file")
            PureJson.appendString(this, fileName)
            PureJson.appendKey(this, "size")
            append(sizeBytes)
            PureJson.appendKey(this, "sha256")
            PureJson.appendString(this, normalizedSha)
            PureJson.appendKey(this, "hosts")
            PureJson.appendString(this, hostsCsv)
            PureJson.appendKey(this, "port")
            append(port)
            PureJson.appendKey(this, "btReady")
            append(btReady)
            PureJson.appendKey(this, "btMac")
            PureJson.appendString(this, normalizedMac)
            PureJson.appendKey(this, "token")
            PureJson.appendString(this, normalizedToken)
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "wn")
            PureJson.appendString(this, watchNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun encodeRemoteOffer(
        sessionKey: ByteArray,
        sessionId: String,
        hosts: List<String>,
        port: Int,
        btReady: Boolean,
        btMac: String,
        maxSize: Int,
        fps: Int,
        bitrateBps: Int,
        token: String,
        phoneNonce: String,
        watchNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val cleanHosts = hosts.map { it.trim() }.filter { it.isNotEmpty() }
        val hostsCsv = cleanHosts.joinToString(",")
        val normalizedMac = btMac.trim()
        val normalizedToken = token.lowercase()
        val sig = WatchLinkAuth.signRemoteOffer(
            sessionKey = sessionKey,
            sessionId = sessionId,
            hostsCsv = hostsCsv,
            port = port,
            btReady = btReady,
            btMac = normalizedMac,
            maxSize = maxSize,
            fps = fps,
            bitrateBps = bitrateBps,
            token = normalizedToken,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = timestampMs,
        )
        return buildString(384) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "sid")
            PureJson.appendString(this, sessionId)
            PureJson.appendKey(this, "hosts")
            PureJson.appendString(this, hostsCsv)
            PureJson.appendKey(this, "port")
            append(port)
            PureJson.appendKey(this, "btReady")
            append(btReady)
            PureJson.appendKey(this, "btMac")
            PureJson.appendString(this, normalizedMac)
            PureJson.appendKey(this, "maxSize")
            append(maxSize)
            PureJson.appendKey(this, "fps")
            append(fps)
            PureJson.appendKey(this, "bitrate")
            append(bitrateBps)
            PureJson.appendKey(this, "token")
            PureJson.appendString(this, normalizedToken)
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "wn")
            PureJson.appendString(this, watchNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun encodeRemoteStop(
        sessionKey: ByteArray,
        sessionId: String,
        reason: String,
        phoneNonce: String,
        watchNonce: String,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val cleanReason = reason.trim().take(200)
        val sig = WatchLinkAuth.signRemoteStop(
            sessionKey = sessionKey,
            sessionId = sessionId,
            reason = cleanReason,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            ts = timestampMs,
        )
        return buildString(256) {
            append('{')
            PureJson.appendKey(this, "v", first = true)
            append(WatchLinkAuth.PROTOCOL_VERSION)
            PureJson.appendKey(this, "sid")
            PureJson.appendString(this, sessionId)
            PureJson.appendKey(this, "reason")
            PureJson.appendString(this, cleanReason)
            PureJson.appendKey(this, "pn")
            PureJson.appendString(this, phoneNonce)
            PureJson.appendKey(this, "wn")
            PureJson.appendString(this, watchNonce)
            PureJson.appendKey(this, "ts")
            append(timestampMs)
            PureJson.appendKey(this, "sig")
            PureJson.appendString(this, sig)
            append('}')
        }
    }

    fun parseHello(raw: String): Hello? {
        val obj = parseObject(raw) ?: return null
        return Hello(
            version = obj.int("v", 0),
            state = obj.string("state", "idle"),
            cmd = obj.string("cmd", ""),
            id = obj.string("id", ""),
            model = obj.string("model", ""),
            sdk = obj.int("sdk", 0),
            cert = obj.string("cert", ""),
            watchNonce = obj.string("wn", ""),
            phoneNonce = obj.string("pn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
            appVersion = obj.string("appVer", "").trim(),
            appVersionCode = obj.int("appCode", 0),
            apkProto = obj.int("apkProto", 0),
            remoteProto = obj.int("remoteProto", 0),
            buildDisplay = obj.string("buildDisplay", "").trim(),
            fingerprint = obj.string("fingerprint", "").trim(),
            androidRelease = obj.string("androidRel", "").trim(),
            securityPatch = obj.string("secPatch", "").trim(),
            kernelRelease = obj.string("kernel", "").trim(),
            targetProfile = obj.string("target", "").trim(),
            devSig = obj.string("devSig", "").trim(),
        )
    }

    fun parseApkOfferAck(raw: String): ApkOfferAck? {
        val obj = parseObject(raw) ?: return null
        val transferId = obj.string("tid", "").trim()
        if (transferId.isEmpty()) {
            return null
        }
        return ApkOfferAck(
            version = obj.int("v", 0),
            transferId = transferId,
            status = obj.string("status", "").trim(),
            transport = obj.string("transport", "").trim(),
            reason = obj.string("reason", "").trim(),
            phoneNonce = obj.string("pn", ""),
            watchNonce = obj.string("wn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    fun parseRemoteOfferAck(raw: String): RemoteOfferAck? {
        val obj = parseObject(raw) ?: return null
        val sessionId = obj.string("sid", "").trim()
        if (sessionId.isEmpty()) {
            return null
        }
        return RemoteOfferAck(
            version = obj.int("v", 0),
            sessionId = sessionId,
            status = obj.string("status", "").trim(),
            transport = obj.string("transport", "").trim(),
            reason = obj.string("reason", "").trim(),
            phoneNonce = obj.string("pn", ""),
            watchNonce = obj.string("wn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    fun parseRemoteStop(raw: String): RemoteStop? {
        val obj = parseObject(raw) ?: return null
        val sessionId = obj.string("sid", "").trim()
        if (sessionId.isEmpty()) {
            return null
        }
        return RemoteStop(
            version = obj.int("v", 0),
            sessionId = sessionId,
            reason = obj.string("reason", "").trim(),
            phoneNonce = obj.string("pn", ""),
            watchNonce = obj.string("wn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    fun parseBye(raw: String): Bye? {
        val obj = parseObject(raw) ?: return null
        return Bye(
            version = obj.int("v", 0),
            cert = obj.string("cert", ""),
            watchNonce = obj.string("wn", ""),
            phoneNonce = obj.string("pn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    fun parseProgress(raw: String): Progress? {
        val obj = parseObject(raw) ?: return null
        return Progress(
            version = obj.int("v", 0),
            id = obj.string("id", ""),
            cmd = WatchPluginCommand.fromWire(obj.string("cmd", "")),
            seq = obj.int("seq", 0),
            line = obj.string("line", ""),
            phoneNonce = obj.string("pn", ""),
            watchNonce = obj.string("wn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    fun parseResult(raw: String): Result? {
        val obj = parseObject(raw) ?: return null
        return Result(
            version = obj.int("v", 0),
            id = obj.string("id", ""),
            cmd = WatchPluginCommand.fromWire(obj.string("cmd", "")),
            ok = obj.bool("ok", false),
            title = obj.string("title", ""),
            summary = obj.string("summary", ""),
            text = obj.string("text", ""),
            phoneNonce = obj.string("pn", ""),
            watchNonce = obj.string("wn", ""),
            ts = obj.long("ts", 0L),
            sig = obj.string("sig", ""),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseObject(raw: String): Map<String, Any?>? {
        if (raw.isBlank()) return null
        return runCatching { PureJson.parse(raw) as? Map<String, Any?> }.getOrNull()
    }

    private fun Map<String, Any?>.string(key: String, default: String): String =
        when (val v = this[key]) {
            is String -> v
            null -> default
            else -> v.toString()
        }

    private fun Map<String, Any?>.int(key: String, default: Int): Int =
        when (val v = this[key]) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }

    private fun Map<String, Any?>.long(key: String, default: Long): Long =
        when (val v = this[key]) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: default
            else -> default
        }

    private fun Map<String, Any?>.bool(key: String, default: Boolean): Boolean =
        when (val v = this[key]) {
            is Boolean -> v
            is String -> v.toBooleanStrictOrNull() ?: default
            else -> default
        }
}
