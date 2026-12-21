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
    const val PATH_APK_CHANNEL_PREFIX = "$PATH_PREFIX/apk/"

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
