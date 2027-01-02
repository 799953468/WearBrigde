package com.alfred.wearbridge.data.watchlink

import android.content.Context
import android.util.Log
import android.view.Surface
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.watchlink.WatchLinkAuth
import com.alfred.wearbridge.core.watchlink.WatchLinkProtocol
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import com.alfred.wearbridge.data.telemetry.EventLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Lifecycle phase of a phone -> watch remote screen control session. */
enum class WatchRemoteSessionPhase {
    IDLE,
    CONNECTING,
    CONNECTED,
    ENDED,
    ERROR,
}

/** Live UI telemetry and stream state rendered by `WatchRemoteControlActivity`. */
data class WatchRemoteSessionState(
    val phase: WatchRemoteSessionPhase = WatchRemoteSessionPhase.IDLE,
    val sessionId: String = "",
    val watchModel: String = "Galaxy Watch",
    val transport: String = WatchRemoteControlProtocol.TRANSPORT_NONE,
    val qualityPreset: WatchRemoteControlProtocol.QualityPreset = WatchRemoteControlProtocol.QualityPreset.BALANCED,
    val displayWidth: Int = 450,
    val displayHeight: Int = 450,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isRound: Boolean = true,
    val screenAwake: Boolean = true,
    val hasVideoFrame: Boolean = false,
    val decodedFps: Int = 0,
    val encodedFps: Int = 0,
    val rttMs: Long? = null,
    val statusText: String = "准备建立远程控屏连接…",
    val errorMessage: String? = null,
) {
    val isActive: Boolean
        get() {
            return phase == WatchRemoteSessionPhase.CONNECTING ||
                phase == WatchRemoteSessionPhase.CONNECTED
        }

    val transportLabel: String
        get() {
            return WatchRemoteControlProtocol.transportDisplayName(transport)
        }
}

/**
 * Coordinates WatchLink v2 remote screen control sessions on the phone side:
 * - Validates WatchLink mutual authentication, firmware capability (`AZJ3` / `AZL2`), and watch
 *   `remoteProto >= 1`
 * - Starts dual-tier direct TCP/RFCOMM listener ([WatchRemoteControlServerFactory])
 * - Dispatches signed `PATH_REMOTE_OFFER` and handles `PATH_REMOTE_OFFER_ACK` / `PATH_REMOTE_STOP`
 * - Feeds incoming H.264 frames into [WatchRemoteVideoDecoder] and forwards touch/key/rotary/text
 *   inputs to the watch
 */
class WatchRemoteControlManager(
    context: Context? = null,
    private val watchPluginRepository: WatchPluginRepository,
    private val eventLogStore: EventLogStore? = null,
    private val serverFactory: WatchRemoteControlServerFactory? = context?.applicationContext?.let {
        AndroidWatchRemoteControlServerFactory(it)
    },
    private val sessionIdGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "").take(24) },
    private val connectTimeoutMs: Long = CONNECT_TIMEOUT_MS,
) {
    private val _state = MutableStateFlow(WatchRemoteSessionState())
    val state: StateFlow<WatchRemoteSessionState> = _state.asStateFlow()

    private val sessionLock = Any()
    private val activeServerRef = AtomicReference<WatchRemoteServerSession?>(null)
    private val activeSessionIdRef = AtomicReference<String?>(null)
    private var connectTimeoutFuture: ScheduledFuture<*>? = null

    private val scheduler: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "WearBridge-RcMgr").apply { isDaemon = true }
        }

    private val decoder = WatchRemoteVideoDecoder(
        onFirstFrameDecoded = {
            _state.update { current ->
                if (current.phase == WatchRemoteSessionPhase.CONNECTED) {
                    current.copy(
                        hasVideoFrame = true,
                        statusText = "${current.transportLabel} · 实时控屏中",
                    )
                } else {
                    current
                }
            }
        },
        onDecodedFps = { fps ->
            _state.update { current ->
                if (current.phase == WatchRemoteSessionPhase.CONNECTED) {
                    current.copy(decodedFps = fps)
                } else {
                    current
                }
            }
        },
        onNeedKeyFrame = {
            requestIdr()
        },
        onDecoderError = { message ->
            _state.update { current ->
                current.copy(
                    statusText = message,
                    errorMessage = message,
                )
            }
        },
    )

    init {
        watchPluginRepository.setRemoteControlSignalListener(
            object : WatchPluginRepository.RemoteControlSignalListener {
                override fun onRemoteOfferAck(ack: WatchLinkProtocol.RemoteOfferAck) {
                    handleOfferAck(ack)
                }

                override fun onRemoteStop(stop: WatchLinkProtocol.RemoteStop) {
                    handleRemoteStop(stop)
                }
            },
        )
    }

    /** Evaluates whether the currently connected watch plugin can start a remote control session. */
    fun checkAvailabilityError(): String? {
        val plugin = watchPluginRepository.state.value
        if (plugin.securityError != null) {
            return plugin.securityError
        }
        if (!plugin.connected) {
            return "请先在手表上打开 WearBridge 手表端插件并完成安全连接"
        }
        if (plugin.remoteProto < WatchRemoteControlProtocol.PROTO_VERSION) {
            return "当前手表端插件版本暂不支持远程控屏，请先更新并安装新版手表端插件"
        }
        val support = WatchPluginCapabilityPolicy.resolveSupport(plugin)
        if (support != WatchTargetSupport.SUPPORTED_AZJ3 && support != WatchTargetSupport.SUPPORTED_AZL2) {
            return "当前手表（${WatchPluginCapabilityPolicy.describeWatchDevice(plugin)}）暂不支持特权无弹窗远程控屏（仅支持 SM-L350 AZJ3 / AZL2）"
        }
        if (serverFactory == null) {
            return "手机端控屏直连服务不可用"
        }
        return null
    }

    /**
     * Starts a new remote screen control session.
     * Returns `null` when session negotiation was launched, or an immediate user-facing error.
     */
    fun startSession(
        preset: WatchRemoteControlProtocol.QualityPreset = _state.value.qualityPreset,
    ): String? {
        val availabilityErr = checkAvailabilityError()
        if (availabilityErr != null) {
            _state.update {
                it.copy(
                    phase = WatchRemoteSessionPhase.ERROR,
                    statusText = availabilityErr,
                    errorMessage = availabilityErr,
                )
            }
            return availabilityErr
        }

        val authContext = watchPluginRepository.currentRemoteAuthContext()
        if (authContext == null) {
            val err = "尚未与手表端完成安全握手，请先在手表上打开手表插件"
            _state.update {
                it.copy(
                    phase = WatchRemoteSessionPhase.ERROR,
                    statusText = err,
                    errorMessage = err,
                )
            }
            return err
        }

        stopSessionInternal(reason = "重新发起控屏连接", sendStopSignal = false, markEnded = false)

        val sessionId = sessionIdGenerator()
        val token = WatchLinkAuth.deriveRemoteControlToken(
            sessionKey = authContext.sessionKey,
            sessionId = sessionId,
        )
        val factory = serverFactory ?: return "手机端控屏直连服务不可用"
        val watchModel = watchPluginRepository.state.value.model.ifBlank { "Galaxy Watch" }

        val callbacks = object : WatchRemoteServerCallbacks {
            override fun onConnected(transport: String) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                cancelConnectTimeout()
                val label = WatchRemoteControlProtocol.transportDisplayName(transport)
                eventLogStore?.add(
                    message = "手表远程控屏已连接（$label）",
                    direction = SyncDirection.PHONE_TO_WATCH,
                )
                _state.update { current ->
                    val effectivePreset = if (transport == WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM &&
                        current.qualityPreset == WatchRemoteControlProtocol.QualityPreset.HIGH
                    ) {
                        WatchRemoteControlProtocol.QualityPreset.BALANCED
                    } else {
                        current.qualityPreset
                    }
                    current.copy(
                        phase = WatchRemoteSessionPhase.CONNECTED,
                        transport = transport,
                        qualityPreset = effectivePreset,
                        statusText = "$label · 等待首帧画面…",
                        errorMessage = null,
                    )
                }
            }

            override fun onMeta(meta: WatchRemoteControlProtocol.MetaPacket) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                decoder.onVideoMeta(meta.videoWidth, meta.videoHeight)
                _state.update { current ->
                    current.copy(
                        displayWidth = meta.displayWidth.coerceAtLeast(160),
                        displayHeight = meta.displayHeight.coerceAtLeast(160),
                        videoWidth = meta.videoWidth,
                        videoHeight = meta.videoHeight,
                        isRound = meta.isRound,
                        screenAwake = meta.screenAwake,
                    )
                }
            }

            override fun onVideoFrame(frame: WatchRemoteControlProtocol.VideoFramePacket) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                decoder.feedFrame(frame)
            }

            override fun onStat(stat: WatchRemoteControlProtocol.StatPacket) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                _state.update { current ->
                    current.copy(
                        screenAwake = stat.screenAwake,
                        encodedFps = stat.encodedFps,
                    )
                }
            }

            override fun onPong(clientTimestampMs: Long) {
                if (activeSessionIdRef.get() != sessionId || clientTimestampMs <= 0L) {
                    return
                }
                val rtt = (System.currentTimeMillis() - clientTimestampMs).coerceIn(0L, 9_999L)
                _state.update { current ->
                    current.copy(rttMs = rtt)
                }
            }

            override fun onRemoteError(message: String) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                Log.w(PackageNames.LOG_TAG, "watch remote error sid=$sessionId: $message")
                _state.update { current ->
                    current.copy(
                        statusText = message,
                        errorMessage = message,
                    )
                }
            }

            override fun onDisconnected(reason: String) {
                if (activeSessionIdRef.get() != sessionId) {
                    return
                }
                synchronized(sessionLock) {
                    if (activeSessionIdRef.get() != sessionId) {
                        return
                    }
                    cancelConnectTimeoutLocked()
                    activeSessionIdRef.set(null)
                    activeServerRef.getAndSet(null)?.close()
                }
                decoder.reset()
                _state.update { current ->
                    val hasErr = !current.errorMessage.isNullOrBlank()
                    current.copy(
                        phase = if (hasErr) WatchRemoteSessionPhase.ERROR else WatchRemoteSessionPhase.ENDED,
                        hasVideoFrame = false,
                        decodedFps = 0,
                        encodedFps = 0,
                        rttMs = null,
                        statusText = current.errorMessage ?: reason.ifBlank { "远程控屏已断开" },
                    )
                }
            }
        }

        val server = factory.startSession(
            sessionId = sessionId,
            token = token,
            callbacks = callbacks,
        )
        if (server == null) {
            val err = "手机端无法开启局域网或蓝牙监听（请检查 Wi-Fi / 蓝牙及附近设备权限）"
            _state.update {
                it.copy(
                    phase = WatchRemoteSessionPhase.ERROR,
                    statusText = err,
                    errorMessage = err,
                )
            }
            return err
        }

        synchronized(sessionLock) {
            activeSessionIdRef.set(sessionId)
            activeServerRef.set(server)
            decoder.reset()
            scheduleConnectTimeoutLocked(sessionId)
        }

        _state.value = WatchRemoteSessionState(
            phase = WatchRemoteSessionPhase.CONNECTING,
            sessionId = sessionId,
            watchModel = watchModel,
            transport = WatchRemoteControlProtocol.TRANSPORT_NONE,
            qualityPreset = preset,
            statusText = "正在通知手表建立直连（优先局域网 / 自动降级蓝牙）…",
            errorMessage = null,
        )

        val offerErr = watchPluginRepository.sendRemoteOffer(
            sessionId = sessionId,
            hosts = server.hosts,
            port = server.tcpPort,
            btReady = server.btReady,
            btMac = server.btMac,
            maxSize = preset.maxSize,
            fps = preset.fps,
            bitrateBps = preset.bitrateBps,
            token = token,
        )
        if (offerErr != null) {
            stopSessionInternal(reason = offerErr, sendStopSignal = false, markEnded = false)
            _state.update {
                it.copy(
                    phase = WatchRemoteSessionPhase.ERROR,
                    statusText = offerErr,
                    errorMessage = offerErr,
                )
            }
            return offerErr
        }
        return null
    }

    fun stopSession(reason: String = "手机端已退出控屏") {
        stopSessionInternal(reason = reason, sendStopSignal = true, markEnded = true)
    }

    fun attachSurface(surface: Surface) {
        decoder.attachSurface(surface)
    }

    fun detachSurface(surface: Surface?) {
        decoder.detachSurface(surface)
    }

    fun sendTouch(
        action: Int,
        pointerId: Int,
        xFraction: Float,
        yFraction: Float,
        actionIndex: Int = 0,
    ) {
        val server = activeServerRef.get() ?: return
        val packet = WatchRemoteControlProtocol.TouchPacket(
            action = action,
            pointerId = pointerId,
            xNorm = WatchRemoteControlProtocol.encodeNormalizedCoord(xFraction),
            yNorm = WatchRemoteControlProtocol.encodeNormalizedCoord(yFraction),
            actionIndex = actionIndex,
        )
        server.sendFrame(
            type = WatchRemoteControlProtocol.TYPE_TOUCH,
            payload = WatchRemoteControlProtocol.encodeTouch(packet),
        )
    }

    fun sendKey(
        keyCode: Int,
        keyAction: Int = WatchRemoteControlProtocol.KEY_ACTION_CLICK,
        metaState: Int = 0,
    ) {
        val server = activeServerRef.get() ?: return
        val packet = WatchRemoteControlProtocol.KeyPacket(
            keyCode = keyCode,
            keyAction = keyAction,
            metaState = metaState,
        )
        server.sendFrame(
            type = WatchRemoteControlProtocol.TYPE_KEY,
            payload = WatchRemoteControlProtocol.encodeKey(packet),
        )
    }

    fun sendRotary(scrollDelta: Float) {
        val server = activeServerRef.get() ?: return
        if (!scrollDelta.isFinite() || scrollDelta == 0f) {
            return
        }
        server.sendFrame(
            type = WatchRemoteControlProtocol.TYPE_ROTARY,
            payload = WatchRemoteControlProtocol.encodeRotary(scrollDelta),
        )
    }

    fun sendText(
        text: String,
        submitEnter: Boolean = false,
        clipboardOnly: Boolean = false,
    ): Boolean {
        val server = activeServerRef.get() ?: return false
        if (text.isEmpty()) {
            return false
        }
        var flags = 0
        if (submitEnter) {
            flags = flags or WatchRemoteControlProtocol.TEXT_FLAG_SUBMIT_ENTER
        }
        if (clipboardOnly) {
            flags = flags or WatchRemoteControlProtocol.TEXT_FLAG_CLIPBOARD_ONLY
        }
        server.sendFrame(
            type = WatchRemoteControlProtocol.TYPE_TEXT,
            payload = WatchRemoteControlProtocol.encodeText(text, flags),
        )
        return true
    }

    fun setQualityPreset(preset: WatchRemoteControlProtocol.QualityPreset) {
        val currentTransport = _state.value.transport
        val resolvedPreset = if (currentTransport == WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM &&
            preset == WatchRemoteControlProtocol.QualityPreset.HIGH
        ) {
            WatchRemoteControlProtocol.QualityPreset.BALANCED
        } else {
            preset
        }
        _state.update { it.copy(qualityPreset = resolvedPreset) }
        val server = activeServerRef.get() ?: return
        val effective = WatchRemoteControlProtocol.clampConfigForTransport(
            config = WatchRemoteControlProtocol.StreamConfig(
                maxSize = resolvedPreset.maxSize,
                fps = resolvedPreset.fps,
                bitrateBps = resolvedPreset.bitrateBps,
            ),
            transport = currentTransport,
        )
        server.sendFrame(
            type = WatchRemoteControlProtocol.TYPE_CONFIG,
            payload = WatchRemoteControlProtocol.encodeConfig(effective),
        )
    }

    fun requestIdr() {
        activeServerRef.get()?.sendFrame(WatchRemoteControlProtocol.TYPE_REQUEST_IDR)
    }

    fun wakeWatch() {
        activeServerRef.get()?.sendFrame(WatchRemoteControlProtocol.TYPE_WAKE)
    }

    private fun handleOfferAck(ack: WatchLinkProtocol.RemoteOfferAck) {
        if (activeSessionIdRef.get() != ack.sessionId) {
            return
        }
        when (ack.status) {
            WatchRemoteControlProtocol.ACK_STATUS_CONNECTING -> {
                val label = WatchRemoteControlProtocol.transportDisplayName(ack.transport)
                _state.update { current ->
                    if (current.phase == WatchRemoteSessionPhase.CONNECTING) {
                        current.copy(statusText = "手表已接受请求，正在通过$label 建立通道…")
                    } else {
                        current
                    }
                }
            }

            WatchRemoteControlProtocol.ACK_STATUS_REJECTED,
            WatchRemoteControlProtocol.ACK_STATUS_FAILED,
            -> {
                val reason = ack.reason.ifBlank { "手表端未能启动远程控屏" }
                stopSessionInternal(reason = reason, sendStopSignal = false, markEnded = false)
                _state.update {
                    it.copy(
                        phase = WatchRemoteSessionPhase.ERROR,
                        statusText = reason,
                        errorMessage = reason,
                    )
                }
            }
        }
    }

    private fun handleRemoteStop(stop: WatchLinkProtocol.RemoteStop) {
        if (activeSessionIdRef.get() != stop.sessionId) {
            return
        }
        val reason = stop.reason.ifBlank { "手表端已结束远程控屏" }
        stopSessionInternal(reason = reason, sendStopSignal = false, markEnded = true)
    }

    private fun stopSessionInternal(reason: String, sendStopSignal: Boolean, markEnded: Boolean) {
        val oldSessionId: String?
        val oldServer: WatchRemoteServerSession?
        synchronized(sessionLock) {
            cancelConnectTimeoutLocked()
            oldSessionId = activeSessionIdRef.getAndSet(null)
            oldServer = activeServerRef.getAndSet(null)
        }
        if (oldServer != null) {
            if (sendStopSignal) {
                oldServer.sendStopAndClose(reason)
            } else {
                oldServer.close()
            }
        }
        if (sendStopSignal && !oldSessionId.isNullOrBlank()) {
            watchPluginRepository.sendRemoteStop(oldSessionId, reason)
        }
        decoder.reset()
        if (markEnded) {
            _state.update { current ->
                current.copy(
                    phase = WatchRemoteSessionPhase.ENDED,
                    hasVideoFrame = false,
                    decodedFps = 0,
                    encodedFps = 0,
                    rttMs = null,
                    statusText = reason,
                )
            }
        }
    }

    private fun scheduleConnectTimeoutLocked(sessionId: String) {
        cancelConnectTimeoutLocked()
        connectTimeoutFuture = scheduler.schedule(
            {
                if (activeSessionIdRef.get() != sessionId) {
                    return@schedule
                }
                if (_state.value.phase != WatchRemoteSessionPhase.CONNECTING) {
                    return@schedule
                }
                val timeoutMsg = "等待手表建立控屏直连超时，请确认手表端插件处于打开状态且在同一 Wi-Fi 或蓝牙已连接"
                stopSessionInternal(reason = timeoutMsg, sendStopSignal = true, markEnded = false)
                _state.update {
                    it.copy(
                        phase = WatchRemoteSessionPhase.ERROR,
                        statusText = timeoutMsg,
                        errorMessage = timeoutMsg,
                    )
                }
            },
            connectTimeoutMs,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun cancelConnectTimeout() {
        synchronized(sessionLock) {
            cancelConnectTimeoutLocked()
        }
    }

    private fun cancelConnectTimeoutLocked() {
        connectTimeoutFuture?.cancel(false)
        connectTimeoutFuture = null
    }

    companion object {
        internal const val CONNECT_TIMEOUT_MS = 25_000L
    }
}
