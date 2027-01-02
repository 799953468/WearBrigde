package com.alfred.wearbridge.data.watchlink

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Log
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.apk.WifiDirectTransferPolicy
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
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
import com.alfred.wearbridge.core.watchlink.WatchPluginResult
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.core.diagnostics.LogRedactor
import com.alfred.wearbridge.core.diagnostics.LogZipWriter
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Abstraction over Play Services Wear OS Data Layer APIs for testability. */
interface WatchLinkTransport {
    fun sendMessage(
        nodeId: String,
        path: String,
        payload: ByteArray,
        onSuccess: () -> Unit = {},
        onFailure: (Throwable) -> Unit = {},
    )

    fun resolveWatchNode(onResult: (String?) -> Unit)

    fun streamFileToChannel(
        nodeId: String,
        path: String,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        onProgress: (Float?) -> Unit = {},
        onSuccess: (sha256Hex: String) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        onFailure(UnsupportedOperationException("Channel streaming not supported"))
    }

    fun streamFileToChannel(
        nodeId: String,
        path: String,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float?) -> Unit = {},
        onSuccess: (sha256Hex: String) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        if (isCancelled()) {
            onFailure(java.util.concurrent.CancellationException("已取消安装包传输"))
            return
        }
        streamFileToChannel(
            nodeId = nodeId,
            path = path,
            openInputStream = openInputStream,
            totalBytes = totalBytes,
            onProgress = onProgress,
            onSuccess = onSuccess,
            onFailure = onFailure,
        )
    }
}

/** Cancellable handle returned by [WatchLinkDispatcher.postDelayed]. */
fun interface WatchLinkCancellable {
    fun cancel()
}

/** Serial execution & delayed timer abstraction (defaults to main looper). */
interface WatchLinkDispatcher {
    fun post(block: () -> Unit)
    fun postDelayed(delayMs: Long, block: () -> Unit): WatchLinkCancellable
}

/**
 * Authenticated phone-side half of the Wear OS Data Layer link to the DirtyFrag watch plugin.
 *
 * Security model (fail-closed):
 * 1. Local APK integrity check ([ApkSignatureVerifier.verifySelf]) verifies both PackageManager
 *    signing info and the on-disk APK Signature Scheme v2/v3 block + full-file digest.
 * 2. Mutual HMAC-SHA256 challenge-response handshake (`hello` -> `ack` -> `hello`) verifies that
 *    the watch app was built with the exact same signing keystore & build-time derived key.
 * 3. Every `/command`, `/progress`, and `/result` carries a per-session HMAC-SHA256 tag bound to
 *    both sides' fresh nonces and a fresh timestamp.
 */
class WatchPluginRepository(
    context: Context? = null,
    private val eventLogStore: EventLogStore? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val transport: WatchLinkTransport = PlayServicesWatchLinkTransport(
        requireNotNull(context) { "Context is required when using default WatchLinkTransport" }.applicationContext,
    ),
    private val dispatcher: WatchLinkDispatcher = MainLooperWatchLinkDispatcher(),
    private val commandIdGenerator: () -> String = { UUID.randomUUID().toString() },
    private val credentials: WatchLinkAuth.Credentials = WatchLinkAuth.Credentials(
        expectedCertSha256 = BuildConfig.WATCHLINK_CERT_SHA256,
        authKeyHex = BuildConfig.WATCHLINK_AUTH_KEY,
    ),
    private val selfIntegrityVerifier: () -> ApkSignatureVerifier.VerificationResult = {
        val ctx = context?.applicationContext
        if (ctx == null) {
            ApkSignatureVerifier.VerificationResult.Failed("缺少应用上下文，无法校验 APK 签名")
        } else {
            ApkSignatureVerifier.verifySelf(ctx, credentials.normalizedCert)
        }
    },
    private val integrityRunner: (() -> Unit) -> Unit = defaultIntegrityRunner,
    private val directApkServerFactory: WatchDirectApkServerFactory? = context?.applicationContext?.let {
        AndroidWatchDirectApkServerFactory(it)
    },
    private val directTransferRunner: (() -> Unit) -> Unit = defaultDirectTransferRunner,
    private val directAcceptTimeoutMs: Long = DIRECT_ACCEPT_TIMEOUT_MS,
    private val watchLogStagingStore: WatchLogStagingStore? = context?.applicationContext?.let {
        AndroidWatchLogStagingStore(it)
    },
    private val logExportOutputDir: File? = context?.applicationContext?.let {
        File(it.cacheDir, LOG_EXPORTS_SUBDIR)
    },
    private val logTransferIdGenerator: () -> String = { UUID.randomUUID().toString().replace("-", "").take(24) },
    private val logVerificationRunner: (() -> Unit) -> Unit = defaultDirectTransferRunner,
    private val nonceGenerator: () -> String = { WatchLinkAuth.generateNonce() },
    private val logger: (level: Char, message: String) -> Unit = defaultLogger,
) {
    private data class ActiveLogExport(
        val transferId: String,
        val callbacks: WatchPluginLogExportCallbacks,
        @Volatile var commandId: String? = null,
        @Volatile var awaitingVerifiedChannel: Boolean = false,
        @Volatile var finished: Boolean = false,
    )

    private data class ActiveApkPush(
        val transferId: String,
        @Volatile var fileName: String,
        val targetPackageName: String,
        val callbacks: WatchPluginApkPushCallbacks?,
        @Volatile var commandId: String? = null,
        @Volatile var commandDelivered: Boolean = false,
        @Volatile var finished: Boolean = false,
        @Volatile var directSession: WatchDirectApkSession? = null,
    ) {
        val isSelfPackageUpdate: Boolean
            get() = targetPackageName == PackageNames.MODULE
    }

    private val appContext: Context? = context?.applicationContext
    private val _state = MutableStateFlow(WatchPluginUiState())
    val state: StateFlow<WatchPluginUiState> = _state.asStateFlow()

    /** True when the watch plugin is mutually authenticated and ready to accept APK pushes. */
    val isApkChannelReady: Boolean
        get() {
            val current = _state.value
            return current.connected &&
                current.securityError == null &&
                sessionKey != null &&
                sessionWatchNonce.isNotBlank() &&
                !lastNodeId.isNullOrBlank()
        }

    /** Authenticated WatchLink session metadata required to negotiate direct remote control. */
    data class RemoteControlAuthContext(
        val nodeId: String,
        val sessionKey: ByteArray,
        val phoneNonce: String,
        val watchNonce: String,
    )

    /** Signal listener invoked when authenticated `remote_offer_ack` / `remote_stop` arrives. */
    interface RemoteControlSignalListener {
        fun onRemoteOfferAck(ack: WatchLinkProtocol.RemoteOfferAck)
        fun onRemoteStop(stop: WatchLinkProtocol.RemoteStop)
    }

    private val operationStartLock = Any()
    private val apkPushLock = Any()
    private val activeApkPush = AtomicReference<ActiveApkPush?>(null)
    private val logExportLock = Any()
    private val activeLogExport = AtomicReference<ActiveLogExport?>(null)
    private val remoteControlSignalListenerRef = AtomicReference<RemoteControlSignalListener?>(null)

    private var integrityCheckStarted = false
    private var localIntegrity: ApkSignatureVerifier.VerificationResult? = null
    private val pendingAfterIntegrity = ArrayList<() -> Unit>()

    @Volatile
    private var lastNodeId: String? = null

    @Volatile
    private var lastSeenAtMs: Long = 0L

    @Volatile
    private var commandSentAtMs: Long = 0L

    @Volatile
    private var uploadActivityAtMs: Long = 0L

    @Volatile
    private var phoneNonce: String = nonceGenerator()

    @Volatile
    private var sessionWatchNonce: String = ""

    @Volatile
    private var sessionKey: ByteArray? = null

    @Volatile
    private var peerApkProto: Int = 0

    @Volatile
    private var peerRemoteProto: Int = 0

    fun setRemoteControlSignalListener(listener: RemoteControlSignalListener?) {
        remoteControlSignalListenerRef.set(listener)
    }

    fun currentRemoteAuthContext(): RemoteControlAuthContext? {
        val current = _state.value
        val key = sessionKey
        val watchNonce = sessionWatchNonce
        val nodeId = lastNodeId
        if (!current.connected || current.securityError != null || key == null || watchNonce.isBlank() || nodeId.isNullOrBlank()) {
            return null
        }
        return RemoteControlAuthContext(
            nodeId = nodeId,
            sessionKey = key.copyOf(),
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
        )
    }

    fun sendRemoteOffer(
        sessionId: String,
        hosts: List<String>,
        port: Int,
        btReady: Boolean,
        btMac: String,
        maxSize: Int,
        fps: Int,
        bitrateBps: Int,
        token: String,
    ): String? {
        val ctx = currentRemoteAuthContext()
            ?: return "尚未与手表端完成安全握手，请先在手表上打开手表插件"
        val payload = WatchLinkProtocol.encodeRemoteOffer(
            sessionKey = ctx.sessionKey,
            sessionId = sessionId,
            hosts = hosts,
            port = port,
            btReady = btReady,
            btMac = btMac,
            maxSize = maxSize,
            fps = fps,
            bitrateBps = bitrateBps,
            token = token,
            phoneNonce = ctx.phoneNonce,
            watchNonce = ctx.watchNonce,
            timestampMs = nowMs(),
        )
        transport.sendMessage(
            nodeId = ctx.nodeId,
            path = WatchLinkProtocol.PATH_REMOTE_OFFER,
            payload = payload.toByteArray(Charsets.UTF_8),
            onFailure = { error ->
                logger('W', "watch plugin remote_offer send failed: ${error.message}")
            },
        )
        return null
    }

    fun sendRemoteStop(sessionId: String, reason: String) {
        val ctx = currentRemoteAuthContext() ?: return
        val payload = WatchLinkProtocol.encodeRemoteStop(
            sessionKey = ctx.sessionKey,
            sessionId = sessionId,
            reason = reason,
            phoneNonce = ctx.phoneNonce,
            watchNonce = ctx.watchNonce,
            timestampMs = nowMs(),
        )
        transport.sendMessage(
            nodeId = ctx.nodeId,
            path = WatchLinkProtocol.PATH_REMOTE_STOP,
            payload = payload.toByteArray(Charsets.UTF_8),
            onFailure = { error ->
                logger('W', "watch plugin remote_stop send failed: ${error.message}")
            },
        )
    }

    private val completedCommandIds = ArrayDeque<String>()
    private var watchdogHandle: WatchLinkCancellable? = null
    private var refreshTimeoutHandle: WatchLinkCancellable? = null

    /** Called by [com.alfred.wearbridge.WatchPluginListenerService] on Data Layer messages. */
    fun onMessage(nodeId: String?, path: String?, data: ByteArray?) {
        if (path == null || !path.startsWith(WatchLinkProtocol.PATH_PREFIX)) return
        val raw = data?.toString(Charsets.UTF_8).orEmpty()
        withVerifiedLocalIntegrity {
            when (path) {
                WatchLinkProtocol.PATH_HELLO -> handleHello(nodeId, raw)
                WatchLinkProtocol.PATH_BYE -> handleBye(nodeId, raw)
                WatchLinkProtocol.PATH_PROGRESS -> handleProgress(nodeId, raw)
                WatchLinkProtocol.PATH_RESULT -> handleResult(nodeId, raw)
                WatchLinkProtocol.PATH_APK_OFFER_ACK -> handleApkOfferAck(nodeId, raw)
                WatchLinkProtocol.PATH_REMOTE_OFFER_ACK -> handleRemoteOfferAck(nodeId, raw)
                WatchLinkProtocol.PATH_REMOTE_STOP -> handleRemoteStop(nodeId, raw)
            }
        }
    }

    /** Called by [com.alfred.wearbridge.WatchPluginListenerService] on incoming Data Layer channels. */
    fun onChannelOpened(channel: ChannelClient.Channel) {
        if (channel.path.startsWith(WatchLinkProtocol.PATH_LOG_CHANNEL_PREFIX)) {
            watchLogStagingStore?.onChannelOpened(channel)
        } else {
            logger('W', "watch plugin closed unexpected incoming channel path=${channel.path}")
            val ctx = appContext
            if (ctx != null) {
                try {
                    Wearable.getChannelClient(ctx).close(channel)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Cancels an in-flight APK upload (before the watch install command has been dispatched).
     * Closes any direct TCP/RFCOMM session and aborts Data Layer channel streaming cleanly.
     */
    fun cancelActiveApkUpload(reason: String = "已取消安装包传输"): Boolean {
        val push = activeApkPush.get() ?: return false
        if (push.finished || push.commandId != null) {
            return false
        }
        dispatcher.post {
            _state.update { state ->
                if (!state.silentApkUploading) {
                    state
                } else {
                    state.copy(
                        silentApkUploading = false,
                        silentApkUploadProgress = null,
                        statusText = reason,
                    )
                }
            }
        }
        finishActiveApkPush(
            push = push,
            ok = false,
            title = "已取消传输",
            summary = reason,
            detail = reason,
        )
        return true
    }

    /**
     * Triggers watch-side log collection into a ZIP, streams the ZIP back over Wear OS Data Layer
     * `ChannelClient`, verifies its SHA-256 against the HMAC-signed result, and writes the verified
     * archive into `<cacheDir>/log_exports/`.
     */
    fun exportWatchLogsZip(
        tryRoot: Boolean = true,
        logcatLines: Int = 6000,
        callbacks: WatchPluginLogExportCallbacks,
    ): String? {
        val staging = watchLogStagingStore ?: return "缺少日志接收通道上下文"
        val outDir = logExportOutputDir ?: return "缺少日志导出目录"
        val transferId = logTransferIdGenerator()

        val export = synchronized(operationStartLock) {
            synchronized(logExportLock) {
                val current = _state.value
                if (current.securityError != null) {
                    return@synchronized null to current.securityError
                }
                if (current.executing || current.silentApkUploading || activeApkPush.get() != null || activeLogExport.get() != null) {
                    val activeTitle = current.activeCommand?.title ?: "任务"
                    return@synchronized null to "手表端正在执行「$activeTitle」，请等待完成"
                }
                if (!current.connected || sessionKey == null || sessionWatchNonce.isBlank() || lastNodeId.isNullOrBlank()) {
                    return@synchronized null to "尚未与手表端插件完成安全握手，请先在手表上打开手表插件"
                }
                if (!WatchLogTransferMeta.isSafeTransferId(transferId)) {
                    return@synchronized null to "日志传输标识生成失败"
                }
                staging.expectTransfer(transferId)
                val created = ActiveLogExport(
                    transferId = transferId,
                    callbacks = callbacks,
                )
                activeLogExport.set(created)
                created to null
            }
        }

        val createdExport = export.first
        if (createdExport == null) {
            return export.second ?: "无法启动手表日志导出"
        }

        val argsJson = buildString(128) {
            append('{')
            PureJson.appendKey(this, "action", first = true)
            PureJson.appendString(this, "export_logs_zip")
            PureJson.appendKey(this, "transferId")
            PureJson.appendString(this, transferId)
            PureJson.appendKey(this, "tryRoot")
            append(tryRoot)
            PureJson.appendKey(this, "lines")
            append(logcatLines.coerceIn(200, 15000))
            append('}')
        }
        val err = sendCommandInternal(
            command = WatchPluginCommand.DIAGNOSTICS,
            args = argsJson,
            linkedLogExport = createdExport,
        )
        if (err != null) {
            synchronized(logExportLock) {
                createdExport.finished = true
                if (activeLogExport.get() === createdExport) {
                    activeLogExport.set(null)
                }
            }
            staging.clearStaged(transferId)
            return err
        }
        if (!outDir.exists()) {
            outDir.mkdirs()
        }
        return null
    }

    /**
     * Sends [command] to the mutually authenticated watch node.
     *
     * Refuses to send if local APK integrity failed, if the peer is not mutually authenticated,
     * or if another command is already running.
     */
    fun sendCommand(command: WatchPluginCommand, args: String = ""): String? {
        return sendCommandInternal(command = command, args = args, linkedApkPush = null, linkedLogExport = null)
    }

    private fun sendCommandInternal(
        command: WatchPluginCommand,
        args: String = "",
        linkedApkPush: ActiveApkPush? = null,
        linkedLogExport: ActiveLogExport? = null,
    ): String? {
        val dispatched: Triple<String, String, String> = synchronized(operationStartLock) {
            val current = _state.value
            if (current.securityError != null) {
                return current.securityError
            }
            if (current.executing || current.silentApkUploading) {
                return "手表端正在执行「${current.activeCommand?.title ?: "任务"}」，请等待完成"
            }
            if (linkedApkPush == null && activeApkPush.get() != null) {
                return "手表端正在传输安装包，请等待完成"
            }
            if (linkedLogExport == null && activeLogExport.get() != null) {
                return "手表端正在导出手表日志，请等待完成"
            }
            val activeSessionKey = sessionKey
            val activeWatchNonce = sessionWatchNonce
            val knownNode = lastNodeId
            if (!current.connected || activeSessionKey == null || activeWatchNonce.isBlank() || knownNode.isNullOrBlank()) {
                return "尚未与已校验的手表端插件完成安全握手，请先在手表上打开手表插件"
            }
            val capabilityDecision = WatchPluginCapabilityPolicy.evaluateCommand(
                state = current,
                command = command,
                args = args,
            )
            if (!capabilityDecision.allowed) {
                return capabilityDecision.reason ?: "当前手表型号或固件版本不支持「${command.title}」"
            }

            val id = commandIdGenerator()
            val now = nowMs()
            val payload = WatchLinkProtocol.encodeCommand(
                sessionKey = activeSessionKey,
                id = id,
                command = command,
                phoneNonce = phoneNonce,
                watchNonce = activeWatchNonce,
                timestampMs = now,
                args = args,
            )
            commandSentAtMs = now
            if (linkedApkPush != null) {
                linkedApkPush.commandId = id
            }
            if (linkedLogExport != null) {
                linkedLogExport.commandId = id
            }

            _state.update {
                it.copy(
                    executing = true,
                    isRefreshing = false,
                    activeCommand = command,
                    activeCommandId = id,
                    progressLines = emptyList(),
                    lastResult = null,
                    statusText = "正在向手表下发「${command.title}」…",
                )
            }
            Triple(knownNode, id, payload)
        }

        dispatcher.post {
            cancelRefreshTimeout()
            ensureWatchdog()
            dispatchCommand(dispatched.first, dispatched.second, command, dispatched.third)
        }
        return null
    }

    /**
     * Streams a local APK [uri] directly to the mutually authenticated watch plugin over Wear OS
     * `ChannelClient`, then sends a signed [WatchPluginCommand.SILENT_INSTALL_APK] command with
     * the computed SHA-256 digest for zero-tap silent installation.
     */
    fun silentInstallApk(
        uri: Uri,
        downgrade: Boolean = true,
        grantAll: Boolean = false,
        callbacks: WatchPluginApkPushCallbacks? = null,
    ): String? {
        val ctx = appContext ?: return "缺少应用上下文，无法读取安装包"
        val started = beginSilentApkPush(
            initialFileName = "app.apk",
            initialProgressLine = "正在读取安装包元数据…",
            initialStatusText = "正在准备向手表传输 APK…",
            targetPackageName = "",
            callbacks = callbacks,
        )
        if (started.error != null) {
            return started.error
        }
        val knownNode = started.nodeId!!
        val push = started.push!!

        // Resolve ContentResolver metadata off the caller/UI thread before opening Data Layer channel.
        integrityRunner {
            val (fileName, fileSize) = queryUriMeta(ctx, uri)
            if (push.finished) {
                return@integrityRunner
            }
            if (!hasZipHeader(ctx, uri)) {
                failApkUpload(
                    push,
                    IllegalArgumentException("所选文件不是有效的 .apk / .apkm / .apks / .xapk 安装包"),
                )
                return@integrityRunner
            }
            push.fileName = fileName
            dispatcher.post {
                _state.update { state ->
                    if (!state.silentApkUploading) {
                        state
                    } else {
                        state.copy(
                            silentApkFileName = fileName,
                            progressLines = listOf("正在通过 Data Layer 传输 $fileName 到手表…"),
                            statusText = "正在传输安装包到手表：$fileName",
                        )
                    }
                }
                if (!push.finished) {
                    push.callbacks?.onUploadProgress(0f, fileName)
                }
            }
            streamAndTriggerSilentInstall(
                knownNode = knownNode,
                push = push,
                openInputStream = {
                    ctx.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("无法读取所选安装包文件")
                },
                totalBytes = fileSize,
                downgrade = downgrade,
                grantAll = grantAll,
            )
        }
        return null
    }

    /**
     * Streams a locally staged APK [apkFile] directly to the mutually authenticated watch plugin
     * over Wear OS `ChannelClient` and invokes [WatchPluginCommand.SILENT_INSTALL_APK].
     *
     * Thread-safe and callable from any dispatcher (including `Dispatchers.IO`).
     */
    fun silentInstallApkFile(
        apkFile: File,
        fileName: String = apkFile.name,
        targetPackageName: String = "",
        downgrade: Boolean = true,
        grantAll: Boolean = false,
        callbacks: WatchPluginApkPushCallbacks? = null,
    ): String? {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return "暂存的安装包已失效，请重新选择 APK 文件"
        }
        val resolvedName = fileName.trim().ifBlank { apkFile.name.ifBlank { "watch_app.apk" } }
        val started = beginSilentApkPush(
            initialFileName = resolvedName,
            initialProgressLine = "正在准备向手表传输 $resolvedName…",
            initialStatusText = "正在传输 APK 到手表：$resolvedName",
            targetPackageName = targetPackageName,
            callbacks = callbacks,
        )
        if (started.error != null) {
            return started.error
        }
        val knownNode = started.nodeId!!
        val push = started.push!!
        dispatcher.post {
            if (!push.finished) {
                push.callbacks?.onUploadStatus(
                    progress = 0f,
                    fileName = resolvedName,
                    transport = WatchDirectApkProtocol.TRANSPORT_NONE,
                    bytesPerSecond = 0L,
                )
            }
        }
        streamAndTriggerSilentInstall(
            knownNode = knownNode,
            push = push,
            openInputStream = { FileInputStream(apkFile) },
            totalBytes = apkFile.length(),
            downgrade = downgrade,
            grantAll = grantAll,
        )
        return null
    }

    private data class SilentPushStartResult(
        val nodeId: String? = null,
        val push: ActiveApkPush? = null,
        val error: String? = null,
    )

    private fun beginSilentApkPush(
        initialFileName: String,
        initialProgressLine: String,
        initialStatusText: String,
        targetPackageName: String,
        callbacks: WatchPluginApkPushCallbacks?,
    ): SilentPushStartResult {
        val started = synchronized(operationStartLock) {
            synchronized(apkPushLock) {
                val current = _state.value
                if (current.securityError != null) {
                    return@synchronized SilentPushStartResult(error = current.securityError)
                }
                if (current.executing || current.silentApkUploading || activeApkPush.get() != null || activeLogExport.get() != null) {
                    val activeTitle = current.activeCommand?.title ?: "APK 传输"
                    return@synchronized SilentPushStartResult(error = "手表端正在执行「$activeTitle」，请等待完成")
                }
                val knownNode = lastNodeId
                if (!current.connected || sessionKey == null || sessionWatchNonce.isBlank() || knownNode.isNullOrBlank()) {
                    val disconnectedMsg = if (targetPackageName == PackageNames.MODULE) {
                        "手表插件尚未连接，请先在手表端打开手表插件；若手表尚未安装插件，请切换回「智能（优先 Wi-Fi）」或「仅蓝牙通道」"
                    } else {
                        "请先在手表上打开手表插件并完成连接"
                    }
                    return@synchronized SilentPushStartResult(error = disconnectedMsg)
                }

                val transferId = UUID.randomUUID().toString().replace("-", "").take(24)
                val push = ActiveApkPush(
                    transferId = transferId,
                    fileName = initialFileName,
                    targetPackageName = targetPackageName,
                    callbacks = callbacks,
                )
                activeApkPush.set(push)
                uploadActivityAtMs = nowMs()
                _state.update {
                    it.copy(
                        silentApkUploading = true,
                        silentApkUploadProgress = 0f,
                        silentApkFileName = initialFileName,
                        progressLines = listOf(initialProgressLine),
                        lastResult = null,
                        statusText = initialStatusText,
                    )
                }
                SilentPushStartResult(nodeId = knownNode, push = push)
            }
        }
        if (started.error == null) {
            dispatcher.post { ensureWatchdog() }
        }
        return started
    }

    private fun streamAndTriggerSilentInstall(
        knownNode: String,
        push: ActiveApkPush,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        downgrade: Boolean,
        grantAll: Boolean,
    ) {
        val factory = directApkServerFactory
        if (factory != null && peerApkProto >= WatchDirectApkProtocol.PROTO_DIRECT_V2) {
            directTransferRunner {
                runDirectOrFallbackTransfer(
                    factory = factory,
                    knownNode = knownNode,
                    push = push,
                    openInputStream = openInputStream,
                    totalBytes = totalBytes,
                    downgrade = downgrade,
                    grantAll = grantAll,
                )
            }
            return
        }
        streamViaDataLayerChannel(
            knownNode = knownNode,
            push = push,
            openInputStream = openInputStream,
            totalBytes = totalBytes,
            downgrade = downgrade,
            grantAll = grantAll,
        )
    }

    private fun runDirectOrFallbackTransfer(
        factory: WatchDirectApkServerFactory,
        knownNode: String,
        push: ActiveApkPush,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        downgrade: Boolean,
        grantAll: Boolean,
    ) {
        if (push.finished) {
            return
        }

        val (computedSize, sha256) = try {
            computeSizeAndSha256(openInputStream)
        } catch (t: Throwable) {
            failApkUpload(push, t)
            return
        }
        if (computedSize <= 0L) {
            failApkUpload(push, IllegalStateException("所选 APK 文件为空"))
            return
        }
        uploadActivityAtMs = nowMs()

        val activeKey = sessionKey
        val activePhoneNonce = phoneNonce
        val activeWatchNonce = sessionWatchNonce
        if (activeKey == null || activeWatchNonce.isBlank() || push.finished) {
            failApkUpload(push, IllegalStateException("手表插件连接已断开，请重新连接后重试"))
            return
        }

        val token = WatchLinkAuth.deriveDirectTransferToken(
            sessionKey = activeKey,
            transferId = push.transferId,
            sha256 = sha256,
            sizeBytes = computedSize,
        )
        val session = factory.startSession(
            transferId = push.transferId,
            token = token,
            sizeBytes = computedSize,
            sha256 = sha256,
            openPayload = openInputStream,
            onConnected = { usedTransport ->
                uploadActivityAtMs = nowMs()
                val label = WatchDirectApkProtocol.transportDisplayName(usedTransport)
                dispatcher.post {
                    _state.update { state ->
                        if (!state.silentApkUploading) {
                            state
                        } else {
                            state.copy(
                                progressLines = (state.progressLines + "已建立$label，开始高速传输 ${push.fileName}…")
                                    .takeLast(MAX_PROGRESS_LINES),
                                statusText = "正在通过$label 传输 APK：${push.fileName}",
                            )
                        }
                    }
                    if (!push.finished) {
                        push.callbacks?.onUploadStatus(
                            progress = 0f,
                            fileName = push.fileName,
                            transport = usedTransport,
                            bytesPerSecond = 0L,
                        )
                    }
                }
            },
            onProgress = { usedTransport, fraction, bytesPerSecond ->
                uploadActivityAtMs = nowMs()
                dispatcher.post {
                    _state.update { state ->
                        if (!state.silentApkUploading) {
                            state
                        } else {
                            state.copy(silentApkUploadProgress = fraction)
                        }
                    }
                    if (!push.finished) {
                        push.callbacks?.onUploadStatus(
                            progress = fraction,
                            fileName = push.fileName,
                            transport = usedTransport,
                            bytesPerSecond = bytesPerSecond,
                        )
                    }
                }
            },
        )

        if (session == null) {
            logger('I', "direct apk server unavailable (no LAN/BT), falling back to Data Layer")
            streamViaDataLayerChannel(
                knownNode = knownNode,
                push = push,
                openInputStream = openInputStream,
                totalBytes = computedSize,
                downgrade = downgrade,
                grantAll = grantAll,
            )
            return
        }

        push.directSession = session
        if (push.finished) {
            try {
                session.close()
            } catch (_: Throwable) {
            }
            return
        }

        val offerPayload = WatchLinkProtocol.encodeApkOffer(
            sessionKey = activeKey,
            transferId = push.transferId,
            fileName = push.fileName,
            sizeBytes = computedSize,
            sha256 = sha256,
            hosts = session.hosts,
            port = session.tcpPort,
            btReady = session.btReady,
            btMac = session.btMac,
            token = token,
            phoneNonce = activePhoneNonce,
            watchNonce = activeWatchNonce,
            timestampMs = nowMs(),
        )
        dispatcher.post {
            _state.update { state ->
                if (!state.silentApkUploading) {
                    state
                } else {
                    state.copy(
                        progressLines = (state.progressLines + "正在协商手表直连通道（优先局域网 TCP / 蓝牙 RFCOMM）…")
                            .takeLast(MAX_PROGRESS_LINES),
                        statusText = "正在建立手表直连通道…",
                    )
                }
            }
        }
        transport.sendMessage(
            nodeId = knownNode,
            path = WatchLinkProtocol.PATH_APK_OFFER,
            payload = offerPayload.toByteArray(Charsets.UTF_8),
            onFailure = { error ->
                session.signalFallback("直连协商发送失败：${error.message ?: error.javaClass.simpleName}")
            },
        )

        val outcome = try {
            session.awaitOutcome(directAcceptTimeoutMs)
        } finally {
            try {
                session.close()
            } catch (_: Throwable) {
            }
            if (push.directSession === session) {
                push.directSession = null
            }
        }

        if (push.finished) {
            return
        }

        when (outcome) {
            is WatchDirectTransferOutcome.Completed -> {
                val label = WatchDirectApkProtocol.transportDisplayName(outcome.transport)
                logger('I', "direct apk transfer succeeded via ${outcome.transport} id=${push.transferId}")
                dispatcher.post {
                    _state.update { state ->
                        state.copy(
                            progressLines = (state.progressLines + "已通过$label 传输完成，正在呼起手表系统安装…")
                                .takeLast(MAX_PROGRESS_LINES),
                        )
                    }
                }
                onStreamCompletedAndTriggerInstall(
                    push = push,
                    sha256 = sha256,
                    downgrade = downgrade,
                    grantAll = grantAll,
                )
            }

            is WatchDirectTransferOutcome.FallbackToDataLayer -> {
                logger('I', "direct apk fallback to Data Layer id=${push.transferId}: ${outcome.reason}")
                dispatcher.post {
                    _state.update { state ->
                        if (!state.silentApkUploading) {
                            state
                        } else {
                            state.copy(
                                silentApkUploadProgress = 0f,
                                progressLines = (state.progressLines + "直连不可用（${outcome.reason}），自动回退 Data Layer 传输…")
                                    .takeLast(MAX_PROGRESS_LINES),
                                statusText = "已回退 Data Layer 传输：${push.fileName}",
                            )
                        }
                    }
                    if (!push.finished) {
                        push.callbacks?.onUploadStatus(
                            progress = 0f,
                            fileName = push.fileName,
                            transport = WatchDirectApkProtocol.TRANSPORT_DATA_LAYER,
                            bytesPerSecond = 0L,
                        )
                    }
                }
                streamViaDataLayerChannel(
                    knownNode = knownNode,
                    push = push,
                    openInputStream = openInputStream,
                    totalBytes = computedSize,
                    downgrade = downgrade,
                    grantAll = grantAll,
                )
            }
        }
    }

    private fun streamViaDataLayerChannel(
        knownNode: String,
        push: ActiveApkPush,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        downgrade: Boolean,
        grantAll: Boolean,
    ) {
        val channelPath = WatchLinkProtocol.PATH_APK_CHANNEL_PREFIX + push.transferId
        transport.streamFileToChannel(
            nodeId = knownNode,
            path = channelPath,
            openInputStream = openInputStream,
            totalBytes = totalBytes,
            isCancelled = { push.finished },
            onProgress = { progress ->
                uploadActivityAtMs = nowMs()
                dispatcher.post {
                    _state.update { state ->
                        if (!state.silentApkUploading) {
                            state
                        } else {
                            state.copy(silentApkUploadProgress = progress)
                        }
                    }
                    if (!push.finished) {
                        push.callbacks?.onUploadStatus(
                            progress = progress,
                            fileName = push.fileName,
                            transport = WatchDirectApkProtocol.TRANSPORT_DATA_LAYER,
                            bytesPerSecond = 0L,
                        )
                    }
                }
            },
            onSuccess = { sha256 ->
                onStreamCompletedAndTriggerInstall(
                    push = push,
                    sha256 = sha256,
                    downgrade = downgrade,
                    grantAll = grantAll,
                )
            },
            onFailure = { error ->
                failApkUpload(push, error)
            },
        )
    }

    private fun onStreamCompletedAndTriggerInstall(
        push: ActiveApkPush,
        sha256: String,
        downgrade: Boolean,
        grantAll: Boolean,
    ) {
        uploadActivityAtMs = nowMs()
        dispatcher.post {
            _state.update {
                it.copy(
                    silentApkUploading = false,
                    silentApkUploadProgress = null,
                )
            }
            if (push.finished) {
                return@post
            }
            val argsJson = buildSilentInstallArgsJson(
                transferId = push.transferId,
                sha256 = sha256,
                fileName = push.fileName,
                downgrade = downgrade,
                grantAll = grantAll,
            )
            val err = sendCommandInternal(
                command = WatchPluginCommand.SILENT_INSTALL_APK,
                args = argsJson,
                linkedApkPush = push,
            )
            if (err != null) {
                _state.update {
                    it.copy(
                        statusText = err,
                        lastResult = WatchPluginResult(
                            command = WatchPluginCommand.SILENT_INSTALL_APK,
                            ok = false,
                            title = "安装启动失败",
                            summary = err,
                            text = err,
                            receivedAtMs = nowMs(),
                        ),
                    )
                }
                finishActiveApkPush(
                    push = push,
                    ok = false,
                    title = "安装启动失败",
                    summary = err,
                    detail = err,
                )
            }
        }
    }

    private fun failApkUpload(push: ActiveApkPush, error: Throwable) {
        dispatcher.post {
            val msg = error.message ?: error.javaClass.simpleName
            _state.update {
                it.copy(
                    silentApkUploading = false,
                    silentApkUploadProgress = null,
                    statusText = "APK 传输失败：$msg",
                    lastResult = WatchPluginResult(
                        command = WatchPluginCommand.SILENT_INSTALL_APK,
                        ok = false,
                        title = "APK 传输失败",
                        summary = msg,
                        text = msg,
                        receivedAtMs = nowMs(),
                    ),
                )
            }
            finishActiveApkPush(
                push = push,
                ok = false,
                title = "APK 传输失败",
                summary = msg,
                detail = "通过手表插件传输 APK 失败：$msg",
            )
        }
    }

    private fun computeSizeAndSha256(openInputStream: () -> InputStream): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buf = ByteArray(WatchDirectApkProtocol.TCP_BUFFER_BYTES)
        openInputStream().use { raw ->
            BufferedInputStream(raw, WatchDirectApkProtocol.TCP_BUFFER_BYTES).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read < 0) {
                        break
                    }
                    if (read == 0) {
                        continue
                    }
                    digest.update(buf, 0, read)
                    total += read
                }
            }
        }
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        return total to sha
    }

    private fun buildSilentInstallArgsJson(
        transferId: String,
        sha256: String,
        fileName: String,
        downgrade: Boolean,
        grantAll: Boolean,
    ): String {
        val useSilentRoot = WatchPluginCapabilityPolicy.snapshot(_state.value).supportsPrivileged
        return buildString(240) {
            append('{')
            PureJson.appendKey(this, "transferId", first = true)
            PureJson.appendString(this, transferId)
            PureJson.appendKey(this, "sha256")
            PureJson.appendString(this, sha256)
            PureJson.appendKey(this, "fileName")
            PureJson.appendString(this, fileName)
            PureJson.appendKey(this, "downgrade")
            append(downgrade)
            PureJson.appendKey(this, "grantAll")
            append(grantAll)
            PureJson.appendKey(this, "silentRoot")
            append(useSilentRoot)
            PureJson.appendKey(this, "tryRoot")
            append(useSilentRoot)
            append('}')
        }
    }

    private fun finishActiveApkPush(
        push: ActiveApkPush?,
        ok: Boolean,
        title: String,
        summary: String,
        detail: String,
    ) {
        if (push == null) {
            return
        }
        val shouldNotify = synchronized(apkPushLock) {
            if (push.finished) {
                false
            } else {
                push.finished = true
                if (activeApkPush.get() === push) {
                    activeApkPush.set(null)
                }
                true
            }
        }
        try {
            push.directSession?.close()
        } catch (_: Throwable) {
        }
        push.directSession = null
        if (shouldNotify) {
            push.callbacks?.onFinished(
                ok = ok,
                title = title,
                summary = summary,
                detail = detail,
            )
        }
    }

    private fun finishActiveLogExport(
        export: ActiveLogExport?,
        ok: Boolean,
        title: String,
        summary: String,
        detail: String,
        zipFile: File? = null,
        fileName: String = "",
        sizeBytes: Long = 0L,
        sha256: String = "",
        entryCount: Int = 0,
        privileged: Boolean = false,
    ) {
        if (export == null) {
            return
        }
        val shouldNotify = synchronized(logExportLock) {
            if (export.finished) {
                false
            } else {
                export.finished = true
                if (activeLogExport.get() === export) {
                    activeLogExport.set(null)
                }
                true
            }
        }
        watchLogStagingStore?.clearStaged(export.transferId)
        if (shouldNotify) {
            export.callbacks.onFinished(
                ok = ok,
                title = title,
                summary = summary,
                detail = detail,
                zipFile = zipFile,
                fileName = fileName,
                sizeBytes = sizeBytes,
                sha256 = sha256,
                entryCount = entryCount,
                privileged = privileged,
            )
        }
    }

    private fun verifyAndCompleteWatchLogExport(
        export: ActiveLogExport,
        result: WatchLinkProtocol.Result,
    ) {
        if (!result.ok) {
            finishActiveLogExport(
                export = export,
                ok = false,
                title = result.title.ifBlank { "手表日志收集失败" },
                summary = result.summary.ifBlank { "手表端未能生成日志 ZIP" },
                detail = result.text,
            )
            return
        }

        val meta = WatchLogTransferMeta.parse(result.text)
        if (meta == null || meta.transferId != export.transferId) {
            finishActiveLogExport(
                export = export,
                ok = false,
                title = "手表日志元数据无效",
                summary = "手表端返回的日志校验信息不完整或标识不匹配（请确认手表插件已更新到最新版本）",
                detail = result.text,
            )
            return
        }

        val staging = watchLogStagingStore
        val outDir = logExportOutputDir
        if (staging == null || outDir == null) {
            finishActiveLogExport(
                export = export,
                ok = false,
                title = "手机端导出目录不可用",
                summary = "缺少日志接收通道或导出目录",
                detail = result.text,
            )
            return
        }

        export.awaitingVerifiedChannel = true
        logVerificationRunner {
            val staged = staging.awaitStaged(export.transferId, timeoutSec = 25L)
            if (staged == null || staged.error != null || !staged.file.isFile) {
                val errMsg = staged?.error ?: "未在手机端接收到手表回传的日志 ZIP 数据流"
                dispatcher.post {
                    finishActiveLogExport(
                        export = export,
                        ok = false,
                        title = "手表日志接收失败",
                        summary = errMsg,
                        detail = result.text,
                    )
                }
                return@logVerificationRunner
            }

            if (!staged.validZipHeader) {
                dispatcher.post {
                    finishActiveLogExport(
                        export = export,
                        ok = false,
                        title = "手表日志校验失败",
                        summary = "接收的文件不是合法的 ZIP 压缩包",
                        detail = result.text,
                    )
                }
                return@logVerificationRunner
            }

            if (staged.sizeBytes != meta.sizeBytes ||
                !WatchLinkAuth.constantTimeEquals(staged.sha256, meta.sha256)
            ) {
                dispatcher.post {
                    finishActiveLogExport(
                        export = export,
                        ok = false,
                        title = "手表日志完整性校验失败",
                        summary = "回传的日志 ZIP SHA-256 或字节数与签名结果不匹配，已拒绝导出",
                        detail = result.text,
                    )
                }
                return@logVerificationRunner
            }

            val destFile = try {
                if (!outDir.exists()) {
                    outDir.mkdirs()
                }
                val safeName = LogRedactor.sanitizeZipFileName(meta.fileName, "wearbridge_watch_logs.zip")
                val target = File(outDir, safeName)
                if (target.exists()) {
                    target.delete()
                }
                if (!staged.file.renameTo(target)) {
                    staged.file.copyTo(target, overwrite = true)
                    staged.file.delete()
                }
                LogZipWriter.pruneOldArchives(outDir, "wearbridge_watch_logs_", LogZipWriter.DEFAULT_MAX_STORED_ARCHIVES)
                target
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                dispatcher.post {
                    finishActiveLogExport(
                        export = export,
                        ok = false,
                        title = "保存手表日志失败",
                        summary = msg,
                        detail = result.text,
                    )
                }
                return@logVerificationRunner
            }

            dispatcher.post {
                finishActiveLogExport(
                    export = export,
                    ok = true,
                    title = result.title.ifBlank { "手表日志 ZIP 已就绪" },
                    summary = result.summary.ifBlank {
                        "${destFile.name} · ${LogZipWriter.formatByteSize(meta.sizeBytes)}"
                    },
                    detail = result.text,
                    zipFile = destFile,
                    fileName = destFile.name,
                    sizeBytes = meta.sizeBytes,
                    sha256 = meta.sha256,
                    entryCount = meta.entryCount,
                    privileged = meta.privileged,
                )
            }
        }
    }

    private fun hasZipHeader(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(4)
                var offset = 0
                while (offset < 4) {
                    val read = input.read(header, offset, 4 - offset)
                    if (read < 0) {
                        break
                    }
                    offset += read
                }
                offset == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun queryUriMeta(context: Context, uri: Uri): Pair<String, Long> {
        var name = "watch_app.apk"
        var size = -1L
        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return name to size
    }

    /** Sends an authenticated ping to prompt the watch plugin to initiate/refresh handshake. */
    fun refreshConnection() {
        withVerifiedLocalIntegrity {
            _state.update { it.copy(isRefreshing = true) }
            scheduleRefreshTimeout()

            val knownNode = lastNodeId
            if (_state.value.connected && !knownNode.isNullOrBlank()) {
                sendPing(knownNode) {
                    dispatcher.post {
                        if (lastNodeId == knownNode) lastNodeId = null
                        discoverAndPing()
                    }
                }
            } else {
                discoverAndPing()
            }
        }
    }

    /** Clears the last displayed result card when no command is running. */
    fun clearLastResult() {
        dispatcher.post {
            _state.update { state ->
                if (state.executing) {
                    state
                } else {
                    state.copy(lastResult = null, progressLines = emptyList())
                }
            }
        }
    }

    private fun withVerifiedLocalIntegrity(action: () -> Unit) {
        dispatcher.post {
            when (val existing = localIntegrity) {
                is ApkSignatureVerifier.VerificationResult.Verified -> {
                    action()
                    return@post
                }
                is ApkSignatureVerifier.VerificationResult.Failed -> {
                    applyLocalIntegrityFailure(existing.reason)
                    return@post
                }
                null -> {
                    pendingAfterIntegrity.add(action)
                    if (integrityCheckStarted) return@post
                    integrityCheckStarted = true
                }
            }

            integrityRunner {
                val result = if (!credentials.isConfigured) {
                    ApkSignatureVerifier.VerificationResult.Failed("未嵌入签名密钥凭据（请使用同一签名密钥重新编译）")
                } else {
                    selfIntegrityVerifier()
                }
                dispatcher.post {
                    localIntegrity = result
                    val queued = pendingAfterIntegrity.toList()
                    pendingAfterIntegrity.clear()
                    when (result) {
                        is ApkSignatureVerifier.VerificationResult.Verified -> {
                            logger('I', "phone APK integrity verified: cert=${credentials.shortCertFingerprint}")
                            _state.update {
                                it.copy(
                                    securityError = null,
                                    verifiedCertFingerprint = credentials.shortCertFingerprint,
                                )
                            }
                            queued.forEach { it() }
                        }
                        is ApkSignatureVerifier.VerificationResult.Failed -> {
                            logger('W', "phone APK integrity verification FAILED: ${result.reason}")
                            applyLocalIntegrityFailure(result.reason)
                        }
                    }
                }
            }
        }
    }

    private fun applyLocalIntegrityFailure(reason: String) {
        cancelRefreshTimeout()
        stopWatchdog()
        sessionKey = null
        sessionWatchNonce = ""
        _state.update {
            it.copy(
                connected = false,
                buildDisplay = "",
                fingerprint = "",
                androidRelease = "",
                securityPatch = "",
                kernelRelease = "",
                reportedTargetProfile = "",
                deviceMetaVerified = false,
                executing = false,
                isRefreshing = false,
                activeCommand = null,
                activeCommandId = null,
                silentApkUploading = false,
                silentApkUploadProgress = null,
                securityError = "本机 APK 校验未通过：$reason",
                statusText = "安全校验未通过，已禁止连接",
            )
        }
        finishActiveApkPush(
            push = activeApkPush.get(),
            ok = false,
            title = "安全校验未通过",
            summary = reason,
            detail = "本机 APK 校验未通过：$reason",
        )
        finishActiveLogExport(
            export = activeLogExport.get(),
            ok = false,
            title = "安全校验未通过",
            summary = reason,
            detail = "本机 APK 校验未通过：$reason",
        )
    }

    private fun discoverAndPing() {
        transport.resolveWatchNode { nodeId ->
            dispatcher.post {
                if (nodeId.isNullOrBlank()) {
                    cancelRefreshTimeout()
                    _state.update { state ->
                        state.copy(
                            isRefreshing = false,
                            statusText = if (!state.connected) {
                                "未发现已连接的手表，请先在手表上打开 DirtyFrag 插件"
                            } else {
                                state.statusText
                            },
                        )
                    }
                } else {
                    lastNodeId = nodeId
                    sendPing(nodeId) {
                        dispatcher.post {
                            if (lastNodeId == nodeId) lastNodeId = null
                            cancelRefreshTimeout()
                            _state.update { state ->
                                state.copy(
                                    isRefreshing = false,
                                    statusText = if (!state.connected) {
                                        "探测手表连接失败，请确认手表已配对并打开 DirtyFrag 插件"
                                    } else {
                                        state.statusText
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handleHello(nodeId: String?, raw: String) {
        val hello = WatchLinkProtocol.parseHello(raw) ?: return
        val now = nowMs()
        if (hello.version != WatchLinkAuth.PROTOCOL_VERSION) {
            rejectUnverifiedPeer("手表端插件协议版本不匹配（需重新编译最新版本）")
            return
        }
        if (!WatchLinkAuth.isTimestampFresh(hello.ts, now)) {
            rejectUnverifiedPeer("手表端握手时间戳异常（请检查手机与手表时间）")
            return
        }
        if (!WatchLinkAuth.constantTimeEquals(hello.cert, credentials.normalizedCert)) {
            rejectUnverifiedPeer("手表端 APK 签名指纹与本机不一致，已拒绝连接")
            return
        }
        if (hello.watchNonce.length < 16) {
            rejectUnverifiedPeer("手表端握手随机数无效，已拒绝连接")
            return
        }
        val expectedSig = WatchLinkAuth.signHello(
            authKey = credentials.authKeyBytes,
            certSha256 = credentials.normalizedCert,
            watchNonce = hello.watchNonce,
            phoneNonce = hello.phoneNonce,
            state = hello.state,
            cmd = hello.cmd,
            id = hello.id,
            model = hello.model,
            sdk = hello.sdk,
            ts = hello.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(hello.sig, expectedSig)) {
            rejectUnverifiedPeer("手表端身份签名校验失败（APK 非本人编译或已被修改）")
            return
        }
        val hasDeviceMetaOrSig = hello.hasDeviceMetaFields || hello.devSig.isNotEmpty()
        val deviceMetaVerified = if (hasDeviceMetaOrSig) {
            val expectedDevSig = WatchLinkAuth.signHelloDeviceMeta(
                authKey = credentials.authKeyBytes,
                certSha256 = credentials.normalizedCert,
                watchNonce = hello.watchNonce,
                phoneNonce = hello.phoneNonce,
                model = hello.model,
                sdk = hello.sdk,
                buildDisplay = hello.buildDisplay,
                fingerprint = hello.fingerprint,
                androidRelease = hello.androidRelease,
                securityPatch = hello.securityPatch,
                kernelRelease = hello.kernelRelease,
                targetProfile = hello.targetProfile,
                ts = hello.ts,
            )
            if (!WatchLinkAuth.constantTimeEquals(hello.devSig, expectedDevSig)) {
                rejectUnverifiedPeer("手表端固件信息签名校验失败，已拒绝连接")
                return
            }
            true
        } else {
            false
        }

        if (!nodeId.isNullOrBlank()) lastNodeId = nodeId

        // Step 1 of 1-RTT mutual handshake: if watch hasn't echoed our current phoneNonce yet,
        // challenge it with a signed ACK and wait for its signed echo.
        if (!WatchLinkAuth.constantTimeEquals(hello.phoneNonce, phoneNonce)) {
            recordSeen(nodeId)
            if (sessionWatchNonce.isNotEmpty() && hello.watchNonce != sessionWatchNonce) {
                // Watch started a new session -> rotate phoneNonce too for a fresh session key.
                phoneNonce = nonceGenerator()
                sessionKey = null
                sessionWatchNonce = ""
            }
            if (!nodeId.isNullOrBlank()) {
                sendAck(nodeId, hello.watchNonce)
            }
            _state.update { state ->
                state.copy(
                    securityError = null,
                    statusText = if (!state.connected) "正在与手表端进行双向签名校验…" else state.statusText,
                )
            }
            return
        }

        // Step 2: Watch echoed our exact phoneNonce with a valid HMAC -> mutually authenticated!
        recordSeen(nodeId)
        cancelRefreshTimeout()
        if (!nodeId.isNullOrBlank()) {
            sendAck(nodeId, hello.watchNonce)
        }

        if (sessionKey == null || sessionWatchNonce != hello.watchNonce) {
            sessionWatchNonce = hello.watchNonce
            sessionKey = WatchLinkAuth.deriveSessionKey(
                authKey = credentials.authKeyBytes,
                certSha256 = credentials.normalizedCert,
                phoneNonce = phoneNonce,
                watchNonce = hello.watchNonce,
            )
        }
        peerApkProto = hello.apkProto
        peerRemoteProto = hello.remoteProto

        val model = hello.model.trim().ifBlank { "Galaxy Watch" }
        val wasConnected = _state.value.connected
        if (!wasConnected) {
            logger(
                'I',
                "watch plugin mutually authenticated: node=$nodeId model=$model sdk=${hello.sdk} " +
                    "display=${hello.buildDisplay.ifBlank { "none" }} target=${hello.targetProfile.ifBlank { "legacy" }} " +
                    "metaVerified=$deviceMetaVerified cert=${credentials.shortCertFingerprint}",
            )
        }

        var clearedStaleCommandId: String? = null
        _state.update { state ->
            var next = state.copy(
                connected = true,
                isRefreshing = false,
                securityError = null,
                verifiedCertFingerprint = credentials.shortCertFingerprint,
                model = model,
                sdk = if (hello.sdk > 0) hello.sdk else state.sdk,
                appVersion = hello.appVersion.trim().ifBlank { state.appVersion },
                appVersionCode = if (hello.appVersionCode > 0) hello.appVersionCode else state.appVersionCode,
                remoteProto = hello.remoteProto,
                buildDisplay = if (deviceMetaVerified) hello.buildDisplay else "",
                fingerprint = if (deviceMetaVerified) hello.fingerprint else "",
                androidRelease = if (deviceMetaVerified) hello.androidRelease else "",
                securityPatch = if (deviceMetaVerified) hello.securityPatch else "",
                kernelRelease = if (deviceMetaVerified) hello.kernelRelease else "",
                reportedTargetProfile = if (deviceMetaVerified) hello.targetProfile else "",
                deviceMetaVerified = deviceMetaVerified,
                statusText = if (state.executing) {
                    "正在执行「${state.activeCommand?.title ?: "任务"}」…"
                } else {
                    "已通过签名校验 · 等待下发指令"
                },
            )

            // Sync running state if phone reconnected/restarted while watch is mid-command.
            if (!state.executing &&
                hello.state == "running" &&
                (hello.id.isBlank() || !completedCommandIds.contains(hello.id))
            ) {
                val runningCmd = WatchPluginCommand.fromWire(hello.cmd)
                next = next.copy(
                    executing = true,
                    activeCommand = runningCmd,
                    activeCommandId = hello.id.takeIf { it.isNotBlank() },
                    statusText = "手表端正在执行「${runningCmd?.title ?: "任务"}」…",
                )
            }

            // Drop stale in-flight state if watch reports idle after grace period.
            val commandAgeMs = now - commandSentAtMs
            if (state.executing &&
                hello.state == "idle" &&
                state.activeCommandId != hello.id &&
                commandAgeMs > HELLO_GRACE_MS
            ) {
                clearedStaleCommandId = state.activeCommandId
                next = next.copy(
                    executing = false,
                    activeCommand = null,
                    activeCommandId = null,
                    statusText = "手表端已空闲（上一次任务可能已中断）",
                )
            }
            next
        }
        if (clearedStaleCommandId != null) {
            val push = activeApkPush.get()
            if (push != null && push.commandId == clearedStaleCommandId) {
                if (push.isSelfPackageUpdate && push.commandDelivered) {
                    val verSuffix = hello.appVersion.trim()
                        .takeIf { it.isNotEmpty() }
                        ?.let { "（当前手表插件 v$it）" }
                        .orEmpty()
                    finishActiveApkPush(
                        push = push,
                        ok = true,
                        title = "手表插件已更新",
                        summary = "手表插件已重新连接$verSuffix",
                        detail = "手表插件更新包已下发并重新连接$verSuffix",
                    )
                } else {
                    finishActiveApkPush(
                        push = push,
                        ok = false,
                        title = "安装任务已中断",
                        summary = "手表端已恢复空闲，未收到安装完成回报",
                        detail = "手表端已恢复空闲，静默安装可能已中断，请查看手表插件终端日志确认",
                    )
                }
            }
            val logExport = activeLogExport.get()
            if (logExport != null && logExport.commandId == clearedStaleCommandId) {
                finishActiveLogExport(
                    export = logExport,
                    ok = false,
                    title = "日志导出已中断",
                    summary = "手表端已恢复空闲，未收到日志回传结果",
                    detail = "手表端已恢复空闲，日志收集可能已中断，请重试",
                )
            }
        }
        ensureWatchdog()
    }

    private fun handleBye(nodeId: String?, raw: String) {
        val bye = WatchLinkProtocol.parseBye(raw) ?: return
        val now = nowMs()
        if (bye.version != WatchLinkAuth.PROTOCOL_VERSION) return
        if (!WatchLinkAuth.isTimestampFresh(bye.ts, now)) return
        if (!WatchLinkAuth.constantTimeEquals(bye.cert, credentials.normalizedCert)) return
        val expectedSig = WatchLinkAuth.signBye(
            authKey = credentials.authKeyBytes,
            certSha256 = credentials.normalizedCert,
            watchNonce = bye.watchNonce,
            phoneNonce = bye.phoneNonce,
            ts = bye.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(bye.sig, expectedSig)) {
            logger('W', "watch plugin ignored unauthenticated bye from node=$nodeId")
            return
        }
        if (!nodeId.isNullOrBlank() && lastNodeId != null && lastNodeId != nodeId) {
            return
        }
        if (sessionWatchNonce.isNotEmpty() &&
            !WatchLinkAuth.constantTimeEquals(bye.watchNonce, sessionWatchNonce)
        ) {
            logger('I', "watch plugin ignored stale bye for previous watchNonce from node=$nodeId")
            return
        }
        if (bye.phoneNonce.isNotEmpty() &&
            !WatchLinkAuth.constantTimeEquals(bye.phoneNonce, phoneNonce)
        ) {
            logger('I', "watch plugin ignored stale bye for previous phoneNonce from node=$nodeId")
            return
        }

        cancelRefreshTimeout()
        stopWatchdog()
        sessionKey = null
        sessionWatchNonce = ""
        peerApkProto = 0
        peerRemoteProto = 0
        phoneNonce = nonceGenerator()
        if (_state.value.connected || _state.value.executing) {
            logger('I', "watch plugin disconnected cleanly (authenticated bye from node=$nodeId)")
        }
        _state.update { state ->
            state.copy(
                connected = false,
                remoteProto = 0,
                buildDisplay = "",
                fingerprint = "",
                androidRelease = "",
                securityPatch = "",
                kernelRelease = "",
                reportedTargetProfile = "",
                deviceMetaVerified = false,
                isRefreshing = false,
                executing = false,
                activeCommand = null,
                activeCommandId = null,
                silentApkUploading = false,
                silentApkUploadProgress = null,
                statusText = if (state.executing) {
                    "手表端插件已关闭，任务可能已中断"
                } else {
                    "等待手表端打开 DirtyFrag 插件…"
                },
            )
        }
        val push = activeApkPush.get()
        if (push != null) {
            if (push.isSelfPackageUpdate && push.commandDelivered) {
                finishActiveApkPush(
                    push = push,
                    ok = true,
                    title = "已触发手表插件覆盖安装",
                    summary = "手表插件覆盖安装中，连接已短暂断开",
                    detail = "手表插件更新包已送达并触发静默覆盖安装（覆盖期间手表端连接会断开，请稍后在手表重新打开插件确认版本）",
                )
            } else {
                finishActiveApkPush(
                    push = push,
                    ok = false,
                    title = "手表插件已关闭",
                    summary = "安装过程中手表插件已退出",
                    detail = "手表端插件已关闭，静默安装结果未回传，请在手表重新打开插件确认",
                )
            }
        }
        val logExport = activeLogExport.get()
        if (logExport != null && !logExport.awaitingVerifiedChannel) {
            finishActiveLogExport(
                export = logExport,
                ok = false,
                title = "手表插件已关闭",
                summary = "收集日志过程中手表插件已退出",
                detail = "手表端插件已关闭，请保持手表插件在前台后重试",
            )
        }
    }

    private fun handleApkOfferAck(nodeId: String?, raw: String) {
        val ack = WatchLinkProtocol.parseApkOfferAck(raw) ?: return
        val activeKey = sessionKey ?: return
        val now = nowMs()
        if (ack.version != WatchLinkAuth.PROTOCOL_VERSION) {
            return
        }
        if (!WatchLinkAuth.isTimestampFresh(ack.ts, now)) {
            return
        }
        if (!WatchLinkAuth.constantTimeEquals(ack.phoneNonce, phoneNonce) ||
            !WatchLinkAuth.constantTimeEquals(ack.watchNonce, sessionWatchNonce)
        ) {
            return
        }
        val expectedSig = WatchLinkAuth.signApkOfferAck(
            sessionKey = activeKey,
            transferId = ack.transferId,
            status = ack.status,
            transport = ack.transport,
            reason = ack.reason,
            phoneNonce = ack.phoneNonce,
            watchNonce = ack.watchNonce,
            ts = ack.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(ack.sig, expectedSig)) {
            logger('W', "watch plugin ignored apk_offer_ack with invalid HMAC")
            return
        }

        recordSeen(nodeId)
        uploadActivityAtMs = now
        val push = activeApkPush.get()
        if (push != null && push.transferId == ack.transferId) {
            if (ack.status == WatchDirectApkProtocol.ACK_STATUS_FALLBACK_DATALAYER ||
                ack.status == WatchDirectApkProtocol.ACK_STATUS_FAILED
            ) {
                push.directSession?.signalFallback(ack.reason.ifBlank { "手表端请求回退 Data Layer" })
            }
        }
    }

    private fun handleRemoteOfferAck(nodeId: String?, raw: String) {
        val ack = WatchLinkProtocol.parseRemoteOfferAck(raw) ?: return
        val activeKey = sessionKey ?: return
        val now = nowMs()
        if (ack.version != WatchLinkAuth.PROTOCOL_VERSION) {
            return
        }
        if (!WatchLinkAuth.isTimestampFresh(ack.ts, now)) {
            return
        }
        if (!WatchLinkAuth.constantTimeEquals(ack.phoneNonce, phoneNonce) ||
            !WatchLinkAuth.constantTimeEquals(ack.watchNonce, sessionWatchNonce)
        ) {
            return
        }
        val expectedSig = WatchLinkAuth.signRemoteOfferAck(
            sessionKey = activeKey,
            sessionId = ack.sessionId,
            status = ack.status,
            transport = ack.transport,
            reason = ack.reason,
            phoneNonce = ack.phoneNonce,
            watchNonce = ack.watchNonce,
            ts = ack.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(ack.sig, expectedSig)) {
            logger('W', "watch plugin ignored remote_offer_ack with invalid HMAC")
            return
        }
        recordSeen(nodeId)
        remoteControlSignalListenerRef.get()?.onRemoteOfferAck(ack)
    }

    private fun handleRemoteStop(nodeId: String?, raw: String) {
        val stop = WatchLinkProtocol.parseRemoteStop(raw) ?: return
        val activeKey = sessionKey ?: return
        val now = nowMs()
        if (stop.version != WatchLinkAuth.PROTOCOL_VERSION) {
            return
        }
        if (!WatchLinkAuth.isTimestampFresh(stop.ts, now)) {
            return
        }
        if (!WatchLinkAuth.constantTimeEquals(stop.phoneNonce, phoneNonce) ||
            !WatchLinkAuth.constantTimeEquals(stop.watchNonce, sessionWatchNonce)
        ) {
            return
        }
        val expectedSig = WatchLinkAuth.signRemoteStop(
            sessionKey = activeKey,
            sessionId = stop.sessionId,
            reason = stop.reason,
            phoneNonce = stop.phoneNonce,
            watchNonce = stop.watchNonce,
            ts = stop.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(stop.sig, expectedSig)) {
            logger('W', "watch plugin ignored remote_stop with invalid HMAC")
            return
        }
        recordSeen(nodeId)
        remoteControlSignalListenerRef.get()?.onRemoteStop(stop)
    }

    private fun handleProgress(nodeId: String?, raw: String) {
        val progress = WatchLinkProtocol.parseProgress(raw) ?: return
        val activeKey = sessionKey ?: return
        val now = nowMs()
        if (progress.version != WatchLinkAuth.PROTOCOL_VERSION) return
        if (!WatchLinkAuth.isTimestampFresh(progress.ts, now)) return
        if (!WatchLinkAuth.constantTimeEquals(progress.phoneNonce, phoneNonce) ||
            !WatchLinkAuth.constantTimeEquals(progress.watchNonce, sessionWatchNonce)
        ) {
            return
        }
        val cmdWire = progress.cmd?.wire ?: return
        val expectedSig = WatchLinkAuth.signProgress(
            sessionKey = activeKey,
            id = progress.id,
            cmd = cmdWire,
            seq = progress.seq,
            line = progress.line,
            phoneNonce = progress.phoneNonce,
            watchNonce = progress.watchNonce,
            ts = progress.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(progress.sig, expectedSig)) {
            logger('W', "watch plugin ignored progress with invalid HMAC")
            return
        }

        val line = progress.line.trim()
        if (line.isEmpty()) return
        recordSeen(nodeId)

        if (progress.id.isNotBlank() && completedCommandIds.contains(progress.id)) {
            return
        }

        _state.update { state ->
            if (state.activeCommandId != null &&
                progress.id.isNotBlank() &&
                progress.id != state.activeCommandId
            ) {
                return@update state
            }
            val command = progress.cmd
            state.copy(
                connected = true,
                isRefreshing = false,
                executing = true,
                activeCommand = command,
                activeCommandId = progress.id.takeIf { it.isNotBlank() } ?: state.activeCommandId,
                progressLines = (state.progressLines + line).takeLast(MAX_PROGRESS_LINES),
                statusText = "正在执行「${command.title}」…",
            )
        }
        val push = activeApkPush.get()
        if (push != null &&
            push.commandId != null &&
            (progress.id.isBlank() || progress.id == push.commandId)
        ) {
            push.commandDelivered = true
            if (!push.finished) {
                push.callbacks?.onInstallProgress(line)
            }
        }
        val logExport = activeLogExport.get()
        if (logExport != null &&
            logExport.commandId != null &&
            (progress.id.isBlank() || progress.id == logExport.commandId) &&
            !logExport.finished
        ) {
            logExport.callbacks.onProgress(line)
        }
        ensureWatchdog()
    }

    private fun handleResult(nodeId: String?, raw: String) {
        val result = WatchLinkProtocol.parseResult(raw) ?: return
        val activeKey = sessionKey ?: return
        val now = nowMs()
        if (result.version != WatchLinkAuth.PROTOCOL_VERSION) return
        if (!WatchLinkAuth.isTimestampFresh(result.ts, now)) return
        if (!WatchLinkAuth.constantTimeEquals(result.phoneNonce, phoneNonce) ||
            !WatchLinkAuth.constantTimeEquals(result.watchNonce, sessionWatchNonce)
        ) {
            return
        }
        val expectedSig = WatchLinkAuth.signResult(
            sessionKey = activeKey,
            id = result.id,
            cmd = result.cmd?.wire ?: "",
            ok = result.ok,
            title = result.title,
            summary = result.summary,
            text = result.text,
            phoneNonce = result.phoneNonce,
            watchNonce = result.watchNonce,
            ts = result.ts,
        )
        if (!WatchLinkAuth.constantTimeEquals(result.sig, expectedSig)) {
            logger('W', "watch plugin ignored result with invalid HMAC")
            return
        }

        recordSeen(nodeId)

        if (result.id.isNotBlank() && completedCommandIds.contains(result.id)) {
            return
        }
        val currentState = _state.value
        if (currentState.activeCommandId != null &&
            result.id.isNotBlank() &&
            result.id != currentState.activeCommandId
        ) {
            return
        }

        if (result.id.isNotBlank()) {
            rememberCompletedCommand(result.id)
        }

        val command = result.cmd ?: currentState.activeCommand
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
                isRefreshing = false,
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
        val push = activeApkPush.get()
        if (push != null &&
            push.commandId != null &&
            (result.id.isBlank() || result.id == push.commandId)
        ) {
            finishActiveApkPush(
                push = push,
                ok = result.ok,
                title = result.title,
                summary = result.summary,
                detail = "",
            )
        }
        val logExport = activeLogExport.get()
        if (logExport != null &&
            logExport.commandId != null &&
            (result.id.isBlank() || result.id == logExport.commandId)
        ) {
            verifyAndCompleteWatchLogExport(logExport, result)
        }
        ensureWatchdog()

        eventLogStore?.add(
            message = "手表插件「${command?.title ?: "任务"}」已返回结果",
            direction = SyncDirection.WATCH_TO_PHONE,
            time = now,
        )
        logger('I', "watch plugin result received cmd=${command?.wire} id=${result.id} chars=${result.text.length}")
    }

    private fun rejectUnverifiedPeer(reason: String) {
        logger('W', "watch plugin security reject: $reason")
        cancelRefreshTimeout()
        stopWatchdog()
        sessionKey = null
        sessionWatchNonce = ""
        peerApkProto = 0
        peerRemoteProto = 0
        _state.update { state ->
            state.copy(
                connected = false,
                remoteProto = 0,
                buildDisplay = "",
                fingerprint = "",
                androidRelease = "",
                securityPatch = "",
                kernelRelease = "",
                reportedTargetProfile = "",
                deviceMetaVerified = false,
                isRefreshing = false,
                executing = false,
                activeCommand = null,
                activeCommandId = null,
                silentApkUploading = false,
                silentApkUploadProgress = null,
                securityError = reason,
                statusText = "对端校验未通过，已拒绝连接",
            )
        }
        finishActiveApkPush(
            push = activeApkPush.get(),
            ok = false,
            title = "对端校验未通过",
            summary = reason,
            detail = reason,
        )
        finishActiveLogExport(
            export = activeLogExport.get(),
            ok = false,
            title = "对端校验未通过",
            summary = reason,
            detail = reason,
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
        logger('I', "watch plugin command ${command.wire} -> node=$nodeId id=$id")
        transport.sendMessage(
            nodeId = nodeId,
            path = WatchLinkProtocol.PATH_COMMAND,
            payload = payload.toByteArray(Charsets.UTF_8),
            onSuccess = {
                dispatcher.post {
                    _state.update { state ->
                        if (state.activeCommandId == id) {
                            state.copy(statusText = "已下发「${command.title}」，等待手表执行…")
                        } else {
                            state
                        }
                    }
                    val push = activeApkPush.get()
                    if (push != null && push.commandId == id && !push.finished) {
                        push.commandDelivered = true
                        push.callbacks?.onInstallStarted(id, push.fileName)
                    }
                }
            },
            onFailure = { error ->
                dispatcher.post {
                    val errorMsg = error.message ?: error.javaClass.simpleName
                    logger('W', "watch plugin command send failed: ${error.message}")
                    val isCurrentCommand = _state.value.activeCommandId == id
                    if (isCurrentCommand) {
                        if (lastNodeId == nodeId) {
                            lastNodeId = null
                        }
                        sessionKey = null
                        sessionWatchNonce = ""
                        _state.update { state ->
                            if (state.activeCommandId == id) {
                                state.copy(
                                    connected = false,
                                    executing = false,
                                    activeCommand = null,
                                    activeCommandId = null,
                                    statusText = "下发指令失败：$errorMsg",
                                )
                            } else {
                                state
                            }
                        }
                    }
                    val push = activeApkPush.get()
                    if (push != null && push.commandId == id) {
                        finishActiveApkPush(
                            push = push,
                            ok = false,
                            title = "下发安装指令失败",
                            summary = errorMsg,
                            detail = "向手表插件下发静默安装指令失败：$errorMsg",
                        )
                    }
                    val logExport = activeLogExport.get()
                    if (logExport != null && logExport.commandId == id) {
                        finishActiveLogExport(
                            export = logExport,
                            ok = false,
                            title = "下发日志收集指令失败",
                            summary = errorMsg,
                            detail = "向手表插件下发日志导出指令失败：$errorMsg",
                        )
                    }
                    if (!_state.value.connected && !_state.value.executing && !_state.value.silentApkUploading) {
                        stopWatchdog()
                    }
                }
            },
        )
    }

    private fun sendAck(nodeId: String, watchNonce: String) {
        val payload = WatchLinkProtocol.encodeAck(
            authKey = credentials.authKeyBytes,
            certSha256 = credentials.normalizedCert,
            phoneNonce = phoneNonce,
            watchNonce = watchNonce,
            timestampMs = nowMs(),
        )
        transport.sendMessage(
            nodeId = nodeId,
            path = WatchLinkProtocol.PATH_ACK,
            payload = payload.toByteArray(Charsets.UTF_8),
            onFailure = { error ->
                logger('W', "watch plugin ack send failed: ${error.message}")
            },
        )
    }

    private fun sendPing(nodeId: String, onFailure: () -> Unit = {}) {
        val payload = WatchLinkProtocol.encodePing(
            authKey = credentials.authKeyBytes,
            certSha256 = credentials.normalizedCert,
            phoneNonce = phoneNonce,
            timestampMs = nowMs(),
        )
        transport.sendMessage(
            nodeId = nodeId,
            path = WatchLinkProtocol.PATH_PING,
            payload = payload.toByteArray(Charsets.UTF_8),
            onFailure = { error ->
                logger('W', "watch plugin ping send failed: ${error.message}")
                onFailure()
            },
        )
    }

    private fun recordSeen(nodeId: String?) {
        if (!nodeId.isNullOrBlank()) lastNodeId = nodeId
        lastSeenAtMs = nowMs()
    }

    private fun rememberCompletedCommand(id: String) {
        completedCommandIds.addLast(id)
        while (completedCommandIds.size > MAX_COMPLETED_IDS) {
            completedCommandIds.removeFirst()
        }
    }

    private fun ensureWatchdog() {
        val current = _state.value
        if (!current.connected && !current.executing && !current.silentApkUploading) {
            stopWatchdog()
            return
        }
        if (watchdogHandle != null) {
            return
        }
        watchdogHandle = dispatcher.postDelayed(WATCHDOG_INTERVAL_MS) {
            watchdogHandle = null
            checkOfflineTimeout()
            val after = _state.value
            if (after.connected || after.executing || after.silentApkUploading) {
                ensureWatchdog()
            }
        }
    }

    private fun stopWatchdog() {
        watchdogHandle?.cancel()
        watchdogHandle = null
    }

    private fun scheduleRefreshTimeout() {
        cancelRefreshTimeout()
        refreshTimeoutHandle = dispatcher.postDelayed(REFRESH_TIMEOUT_MS) {
            refreshTimeoutHandle = null
            _state.update { state ->
                if (!state.isRefreshing) {
                    state
                } else {
                    state.copy(
                        isRefreshing = false,
                        statusText = if (!state.connected) {
                            "未收到手表端回应，请先在手表上打开 DirtyFrag 插件"
                        } else {
                            state.statusText
                        },
                    )
                }
            }
        }
    }

    private fun cancelRefreshTimeout() {
        refreshTimeoutHandle?.cancel()
        refreshTimeoutHandle = null
    }

    private fun checkOfflineTimeout() {
        val current = _state.value
        if (!current.connected && !current.executing && !current.silentApkUploading) {
            return
        }
        val lastActivityAt = maxOf(lastSeenAtMs, commandSentAtMs, uploadActivityAtMs)
        val timeoutMs = if (current.executing || current.silentApkUploading) {
            WatchLinkProtocol.EXECUTING_OFFLINE_TIMEOUT_MS
        } else {
            WatchLinkProtocol.OFFLINE_TIMEOUT_MS
        }
        if (nowMs() - lastActivityAt <= timeoutMs) {
            return
        }

        logger('I', "watch plugin offline (timeout after ${nowMs() - lastActivityAt}ms, executing=${current.executing})")
        sessionKey = null
        sessionWatchNonce = ""
        peerApkProto = 0
        peerRemoteProto = 0
        phoneNonce = nonceGenerator()
        _state.update { state ->
            state.copy(
                connected = false,
                remoteProto = 0,
                buildDisplay = "",
                fingerprint = "",
                androidRelease = "",
                securityPatch = "",
                kernelRelease = "",
                reportedTargetProfile = "",
                deviceMetaVerified = false,
                isRefreshing = false,
                executing = false,
                activeCommand = null,
                activeCommandId = null,
                silentApkUploading = false,
                silentApkUploadProgress = null,
                statusText = if (state.executing || state.silentApkUploading) {
                    "与手表端插件的连接已断开，任务可能已中断"
                } else {
                    "等待手表端打开 DirtyFrag 插件…"
                },
            )
        }
        val push = activeApkPush.get()
        if (push != null) {
            if (push.isSelfPackageUpdate && push.commandDelivered) {
                finishActiveApkPush(
                    push = push,
                    ok = true,
                    title = "已触发手表插件覆盖安装",
                    summary = "手表插件覆盖安装中，连接已短暂断开",
                    detail = "手表插件更新包已送达并触发静默覆盖安装（覆盖期间手表端连接会断开，请稍后在手表重新打开插件确认版本）",
                )
            } else {
                finishActiveApkPush(
                    push = push,
                    ok = false,
                    title = "手表插件连接超时",
                    summary = "等待静默安装结果超时",
                    detail = "与手表端插件的连接已断开，静默安装可能已中断，请重新打开手表插件确认",
                )
            }
        }
        val logExport = activeLogExport.get()
        if (logExport != null && !logExport.awaitingVerifiedChannel) {
            finishActiveLogExport(
                export = logExport,
                ok = false,
                title = "手表插件连接超时",
                summary = "等待手表日志回传超时",
                detail = "与手表端插件的连接已断开，请保持手表插件在前台后重试",
            )
        }
    }

    companion object {
        private const val MAX_PROGRESS_LINES = 200
        private const val MAX_COMPLETED_IDS = 16
        private const val LOG_EXPORTS_SUBDIR = "log_exports"
        internal const val WATCHDOG_INTERVAL_MS = 2_000L
        internal const val HELLO_GRACE_MS = 5_000L
        internal const val REFRESH_TIMEOUT_MS = 3_000L
        internal const val DIRECT_ACCEPT_TIMEOUT_MS = 22_000L

        private val integrityExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-ApkVerify").apply { isDaemon = true }
        }

        private val defaultIntegrityRunner: (() -> Unit) -> Unit = { task ->
            integrityExecutor.execute(task)
        }

        private val directTransferExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "WearBridge-DirectApk").apply { isDaemon = true }
        }

        private val defaultDirectTransferRunner: (() -> Unit) -> Unit = { task ->
            directTransferExecutor.execute(task)
        }

        private val defaultLogger: (Char, String) -> Unit = { level, message ->
            try {
                when (level) {
                    'W' -> Log.w(PackageNames.LOG_TAG, message)
                    else -> Log.i(PackageNames.LOG_TAG, message)
                }
            } catch (_: Throwable) {
            }
        }
    }
}

private class MainLooperWatchLinkDispatcher : WatchLinkDispatcher {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    override fun postDelayed(delayMs: Long, block: () -> Unit): WatchLinkCancellable {
        val runnable = Runnable(block)
        mainHandler.postDelayed(runnable, delayMs)
        return WatchLinkCancellable { mainHandler.removeCallbacks(runnable) }
    }
}

private class PlayServicesWatchLinkTransport(
    private val appContext: Context,
) : WatchLinkTransport {

    private val channelExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WearBridge-ApkChannel").apply { isDaemon = true }
    }

    override fun sendMessage(
        nodeId: String,
        path: String,
        payload: ByteArray,
        onSuccess: () -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        runCatching {
            Wearable.getMessageClient(appContext)
                .sendMessage(nodeId, path, payload)
                .addOnSuccessListener { onSuccess() }
                .addOnFailureListener { error -> onFailure(error) }
        }.onFailure { error ->
            onFailure(error)
        }
    }

    override fun resolveWatchNode(onResult: (String?) -> Unit) {
        runCatching {
            Wearable.getCapabilityClient(appContext)
                .getCapability(WatchLinkProtocol.CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { capability ->
                    val node = capability.nodes.firstOrNull { it.isNearby }?.id
                        ?: capability.nodes.firstOrNull()?.id
                    if (!node.isNullOrBlank()) {
                        onResult(node)
                    } else {
                        resolveFallbackNode(onResult)
                    }
                }
                .addOnFailureListener {
                    resolveFallbackNode(onResult)
                }
        }.onFailure {
            resolveFallbackNode(onResult)
        }
    }

    private fun resolveFallbackNode(onResult: (String?) -> Unit) {
        runCatching {
            Wearable.getNodeClient(appContext).connectedNodes
                .addOnSuccessListener { nodes ->
                    onResult(nodes.firstOrNull { it.isNearby }?.id ?: nodes.firstOrNull()?.id)
                }
                .addOnFailureListener { error ->
                    Log.w(PackageNames.LOG_TAG, "watch plugin resolve nodes failed: ${error.message}")
                    onResult(null)
                }
        }.onFailure { error ->
            Log.w(PackageNames.LOG_TAG, "watch plugin resolve nodes threw: ${error.message}")
            onResult(null)
        }
    }

    override fun streamFileToChannel(
        nodeId: String,
        path: String,
        openInputStream: () -> InputStream,
        totalBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float?) -> Unit,
        onSuccess: (sha256Hex: String) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        channelExecutor.execute {
            val client = Wearable.getChannelClient(appContext)
            var openedChannel: com.google.android.gms.wearable.ChannelClient.Channel? = null
            try {
                if (isCancelled()) {
                    throw java.util.concurrent.CancellationException("已取消安装包传输")
                }
                val channel = Tasks.await(client.openChannel(nodeId, path), 30L, TimeUnit.SECONDS)
                openedChannel = channel
                val outputStream = Tasks.await(client.getOutputStream(channel), 30L, TimeUnit.SECONDS)
                val digest = MessageDigest.getInstance("SHA-256")
                var sent = 0L
                var lastEmitAt = 0L
                openInputStream().use { rawInput ->
                    BufferedInputStream(
                        rawInput,
                        WifiDirectTransferPolicy.WATCHLINK_CHANNEL_BUFFER_BYTES,
                    ).use { input ->
                        BufferedOutputStream(
                            outputStream,
                            WifiDirectTransferPolicy.WATCHLINK_CHANNEL_BUFFER_BYTES,
                        ).use { output ->
                            val buf = ByteArray(WifiDirectTransferPolicy.WATCHLINK_CHANNEL_BUFFER_BYTES)
                            while (true) {
                                if (isCancelled()) {
                                    throw java.util.concurrent.CancellationException("已取消安装包传输")
                                }
                                val read = input.read(buf)
                                if (read < 0) {
                                    break
                                }
                                if (read == 0) {
                                    continue
                                }
                                digest.update(buf, 0, read)
                                output.write(buf, 0, read)
                                sent += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitAt >= 150L) {
                                    lastEmitAt = now
                                    val frac = if (totalBytes > 0L) {
                                        (sent.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        null
                                    }
                                    onProgress(frac)
                                }
                            }
                            output.flush()
                        }
                    }
                }
                onProgress(1f)
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                onSuccess(sha)
            } catch (t: Throwable) {
                onFailure(t)
            } finally {
                openedChannel?.let { ch ->
                    try {
                        Tasks.await(client.close(ch), 5L, TimeUnit.SECONDS)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }
}
