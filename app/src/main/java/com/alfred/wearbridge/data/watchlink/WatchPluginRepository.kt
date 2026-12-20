package com.alfred.wearbridge.data.watchlink

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.watchlink.WatchLinkProtocol
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginResult
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Phone-side half of the Wear OS Data Layer link to the DirtyFrag watch plugin.
 *
 * The watch app advertises itself with a periodic `hello` heartbeat while its UI is open.
 * Receiving a hello marks the watch online and sends back an `ack` so the watch can show
 * "已连接". Commands issued here are delivered as Wear Data Layer messages; the watch runs
 * Checker / ExploitProbe / RootExploit locally and streams progress + results back.
 */
class WatchPluginRepository(
    context: Context,
    private val eventLogStore: EventLogStore? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(WatchPluginUiState())
    val state: StateFlow<WatchPluginUiState> = _state.asStateFlow()

    @Volatile
    private var lastNodeId: String? = null

    @Volatile
    private var lastHelloAtMs: Long = 0L

    @Volatile
    private var commandSentAtMs: Long = 0L

    private val watchdog = object : Runnable {
        override fun run() {
            checkOfflineTimeout()
            mainHandler.postDelayed(this, 2_000L)
        }
    }

    init {
        mainHandler.postDelayed(watchdog, 2_000L)
    }

    /** Called by [com.alfred.wearbridge.WatchPluginListenerService] on Data Layer messages. */
    fun onMessage(nodeId: String?, path: String?, data: ByteArray?) {
        if (path == null || !path.startsWith(WatchLinkProtocol.PATH_PREFIX)) return
        val raw = data?.toString(Charsets.UTF_8).orEmpty()
        mainHandler.post {
            when (path) {
                WatchLinkProtocol.PATH_HELLO -> handleHello(nodeId, raw)
                WatchLinkProtocol.PATH_PROGRESS -> handleProgress(raw)
                WatchLinkProtocol.PATH_RESULT -> handleResult(raw)
            }
        }
    }

    /**
     * Sends [command] to the connected watch node. Returns a user-facing error when the command
     * could not even be queued; async discovery/send failures are reflected in [state].
     */
    fun sendCommand(command: WatchPluginCommand): String? {
        val current = _state.value
        if (current.executing) {
            return "手表端正在执行「${current.activeCommand?.title ?: "任务"}」，请等待完成"
        }
        val id = UUID.randomUUID().toString()
        val payload = WatchLinkProtocol.encodeCommand(id, command)
        val knownNode = lastNodeId
        if (!knownNode.isNullOrBlank()) {
            dispatchCommand(knownNode, id, command, payload)
            return null
        }
        _state.update {
            it.copy(statusText = "正在查找手表端插件…")
        }
        resolveWatchNode { nodeId ->
            if (nodeId == null) {
                _state.update {
                    it.copy(
                        connected = false,
                        statusText = "未找到手表端插件，请先在手表上打开 DirtyFrag 插件",
                    )
                }
            } else {
                dispatchCommand(nodeId, id, command, payload)
            }
        }
        return null
    }

    /** Sends a ping to prompt the watch plugin to reply with an immediate hello. */
    fun refreshConnection() {
        val knownNode = lastNodeId
        if (!knownNode.isNullOrBlank()) {
            sendPing(knownNode)
            return
        }
        resolveWatchNode { nodeId ->
            if (nodeId == null) {
                _state.update {
                    if (!it.connected) {
                        it.copy(statusText = "等待手表端打开 DirtyFrag 插件…")
                    } else {
                        it
                    }
                }
            } else {
                lastNodeId = nodeId
                sendPing(nodeId)
            }
        }
    }

    private fun handleHello(nodeId: String?, raw: String) {
        val hello = WatchLinkProtocol.parseHello(raw) ?: return
        if (!nodeId.isNullOrBlank()) lastNodeId = nodeId
        lastHelloAtMs = nowMs()
        if (!nodeId.isNullOrBlank()) sendAck(nodeId)

        val model = hello.model.trim().ifBlank { "Galaxy Watch" }
        val wasConnected = _state.value.connected
        if (!wasConnected) {
            Log.i(PackageNames.LOG_TAG, "watch plugin connected: node=$nodeId model=$model sdk=${hello.sdk}")
        }
        _state.update { state ->
            var next = state.copy(
                connected = true,
                model = model,
                statusText = if (state.executing) {
                    "正在执行「${state.activeCommand?.title ?: "任务"}」…"
                } else {
                    "已连接手表端 · 等待下发指令"
                },
            )
            // The watch says it is idle while the phone still thinks a command is running:
            // the watch UI was likely closed/reopened, so drop the stale in-flight state.
            // Allow a short grace window because a heartbeat already in flight when the
            // command was dispatched can still carry the pre-command "idle" state.
            val commandAgeMs = nowMs() - commandSentAtMs
            if (state.executing &&
                hello.state == "idle" &&
                state.activeCommandId != hello.id &&
                commandAgeMs > HELLO_GRACE_MS
            ) {
                next = next.copy(
                    executing = false,
                    activeCommand = null,
                    activeCommandId = null,
                    statusText = "手表端已空闲（上一次任务可能已中断）",
                )
            }
            next
        }
    }

    private fun handleProgress(raw: String) {
        val progress = WatchLinkProtocol.parseProgress(raw) ?: return
        val line = progress.line.trim()
        if (line.isEmpty()) return
        _state.update { state ->
            val command = progress.cmd ?: state.activeCommand
            state.copy(
                connected = true,
                executing = true,
                activeCommand = command,
                activeCommandId = progress.id.takeIf { it.isNotBlank() } ?: state.activeCommandId,
                progressLines = (state.progressLines + line).takeLast(MAX_PROGRESS_LINES),
                statusText = "正在执行「${command?.title ?: "任务"}」…",
            )
        }
    }

    private fun handleResult(raw: String) {
        val result = WatchLinkProtocol.parseResult(raw) ?: return
        val now = nowMs()
        val command = result.cmd ?: _state.value.activeCommand
        val stored = WatchPluginResult(
            command = command,
            ok = result.ok,
            title = result.title,
            summary = result.summary,
            text = result.text,
            receivedAtMs = now,
        )
        _state.update { state ->
            state.copy(
                connected = true,
                executing = false,
                activeCommand = null,
                activeCommandId = null,
                statusText = if (result.ok) {
                    "已完成：${result.title.ifBlank { command?.title ?: "任务" }}"
                } else {
                    "执行失败：${result.summary.ifBlank { result.title.ifBlank { "未知错误" } }}"
                },
                lastResult = stored,
            )
        }
        eventLogStore?.add(
            message = "手表插件「${command?.title ?: "任务"}」${if (result.ok) "完成" else "失败"}：" +
                result.title.ifBlank { result.summary },
            direction = SyncDirection.WATCH_TO_PHONE,
            time = now,
        )
        Log.i(
            PackageNames.LOG_TAG,
            "watch plugin result cmd=${command?.wire} ok=${result.ok} title=${result.title}",
        )
    }

    private fun dispatchCommand(
        nodeId: String,
        id: String,
        command: WatchPluginCommand,
        payload: String,
    ) {
        lastNodeId = nodeId
        commandSentAtMs = nowMs()
        _state.update {
            it.copy(
                executing = true,
                activeCommand = command,
                activeCommandId = id,
                progressLines = emptyList(),
                lastResult = null,
                statusText = "正在向手表下发「${command.title}」…",
            )
        }
        Log.i(PackageNames.LOG_TAG, "watch plugin command ${command.wire} -> node=$nodeId id=$id")
        Wearable.getMessageClient(appContext)
            .sendMessage(nodeId, WatchLinkProtocol.PATH_COMMAND, payload.toByteArray(Charsets.UTF_8))
            .addOnSuccessListener {
                _state.update { state ->
                    if (state.activeCommandId == id) {
                        state.copy(statusText = "已下发「${command.title}」，等待手表执行…")
                    } else {
                        state
                    }
                }
            }
            .addOnFailureListener { error ->
                Log.w(PackageNames.LOG_TAG, "watch plugin command send failed: ${error.message}")
                _state.update { state ->
                    if (state.activeCommandId == id) {
                        state.copy(
                            connected = false,
                            executing = false,
                            activeCommand = null,
                            activeCommandId = null,
                            statusText = "下发指令失败：${error.message ?: error.javaClass.simpleName}",
                        )
                    } else {
                        state
                    }
                }
            }
    }

    private fun sendAck(nodeId: String) {
        Wearable.getMessageClient(appContext)
            .sendMessage(nodeId, WatchLinkProtocol.PATH_ACK, WatchLinkProtocol.encodeAck().toByteArray(Charsets.UTF_8))
    }

    private fun sendPing(nodeId: String) {
        Wearable.getMessageClient(appContext)
            .sendMessage(nodeId, WatchLinkProtocol.PATH_PING, WatchLinkProtocol.encodePing().toByteArray(Charsets.UTF_8))
    }

    private fun resolveWatchNode(onResult: (String?) -> Unit) {
        Wearable.getCapabilityClient(appContext)
            .getCapability(WatchLinkProtocol.CAPABILITY, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { capability ->
                val node = capability.nodes.firstOrNull()?.id
                if (!node.isNullOrBlank()) {
                    onResult(node)
                } else {
                    resolveFallbackNode(onResult)
                }
            }
            .addOnFailureListener {
                resolveFallbackNode(onResult)
            }
    }

    private fun resolveFallbackNode(onResult: (String?) -> Unit) {
        Wearable.getNodeClient(appContext).connectedNodes
            .addOnSuccessListener { nodes ->
                onResult(nodes.firstOrNull { it.isNearby }?.id ?: nodes.firstOrNull()?.id)
            }
            .addOnFailureListener { error ->
                Log.w(PackageNames.LOG_TAG, "watch plugin resolve nodes failed: ${error.message}")
                onResult(null)
            }
    }

    private fun checkOfflineTimeout() {
        val current = _state.value
        if (!current.connected) return
        if (nowMs() - lastHelloAtMs <= WatchLinkProtocol.OFFLINE_TIMEOUT_MS) return
        Log.i(PackageNames.LOG_TAG, "watch plugin offline (hello timeout)")
        _state.update { state ->
            state.copy(
                connected = false,
                executing = false,
                activeCommand = null,
                activeCommandId = null,
                statusText = if (state.executing) {
                    "与手表端插件的连接已断开，任务可能已中断"
                } else {
                    "等待手表端打开 DirtyFrag 插件…"
                },
            )
        }
    }

    companion object {
        private const val MAX_PROGRESS_LINES = 200
        private const val HELLO_GRACE_MS = 5_000L
    }
}
