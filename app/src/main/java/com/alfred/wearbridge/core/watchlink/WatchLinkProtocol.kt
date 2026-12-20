package com.alfred.wearbridge.core.watchlink

import org.json.JSONObject

/**
 * Wire protocol for the Wear OS Data Layer channel shared with the DirtyFrag watch plugin
 * (`/Users/alfred/Developer/DirtyFragCheck`). Both apps use applicationId
 * `cn.com.nameidi.wearbridge` and the same signing certificate so Data Layer messages are
 * routed between the phone node and the watch node.
 *
 * Keep paths and JSON keys in sync with the watch app's `WatchLinkProtocol`.
 */
object WatchLinkProtocol {
    const val PATH_PREFIX = "/wearbridge/watchplugin"
    const val PATH_HELLO = "$PATH_PREFIX/hello"
    const val PATH_COMMAND = "$PATH_PREFIX/command"
    const val PATH_PROGRESS = "$PATH_PREFIX/progress"
    const val PATH_RESULT = "$PATH_PREFIX/result"
    const val PATH_ACK = "$PATH_PREFIX/ack"
    const val PATH_PING = "$PATH_PREFIX/ping"

    /** Optional capability name kept in sync with the watch discovery path. */
    const val CAPABILITY = "wearbridge_watch_plugin"

    /** The watch advertises itself every 3 s while its UI is visible. */
    const val HELLO_INTERVAL_MS = 3_000L

    /** Mark the watch plugin offline when no hello arrives within this window. */
    const val OFFLINE_TIMEOUT_MS = 10_000L

    data class Hello(
        val state: String,
        val cmd: String,
        val id: String,
        val model: String,
        val sdk: Int,
    )

    data class Progress(
        val id: String,
        val cmd: WatchPluginCommand?,
        val line: String,
    )

    data class Result(
        val id: String,
        val cmd: WatchPluginCommand?,
        val ok: Boolean,
        val title: String,
        val summary: String,
        val text: String,
    )

    fun encodeCommand(id: String, command: WatchPluginCommand): String =
        JSONObject()
            .put("id", id)
            .put("cmd", command.wire)
            .put("ts", System.currentTimeMillis())
            .toString()

    fun encodeAck(): String =
        JSONObject()
            .put("ts", System.currentTimeMillis())
            .toString()

    fun encodePing(): String =
        JSONObject()
            .put("ts", System.currentTimeMillis())
            .toString()

    fun parseHello(raw: String): Hello? = try {
        val obj = JSONObject(raw)
        Hello(
            state = obj.optString("state", "idle"),
            cmd = obj.optString("cmd", ""),
            id = obj.optString("id", ""),
            model = obj.optString("model", ""),
            sdk = obj.optInt("sdk", 0),
        )
    } catch (_: Throwable) {
        null
    }

    fun parseProgress(raw: String): Progress? = try {
        val obj = JSONObject(raw)
        Progress(
            id = obj.optString("id", ""),
            cmd = WatchPluginCommand.fromWire(obj.optString("cmd", "")),
            line = obj.optString("line", ""),
        )
    } catch (_: Throwable) {
        null
    }

    fun parseResult(raw: String): Result? = try {
        val obj = JSONObject(raw)
        Result(
            id = obj.optString("id", ""),
            cmd = WatchPluginCommand.fromWire(obj.optString("cmd", "")),
            ok = obj.optBoolean("ok", false),
            title = obj.optString("title", ""),
            summary = obj.optString("summary", ""),
            text = obj.optString("text", ""),
        )
    } catch (_: Throwable) {
        null
    }
}
