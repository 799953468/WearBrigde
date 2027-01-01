package com.alfred.wearbridge.data.apk

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkFileNamePolicy
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkPushStatus
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.apk.WatchPackageBundleInspector
import com.alfred.wearbridge.core.apk.WifiDirectTransferPolicy
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.ipc.BridgeBroadcasts
import com.alfred.wearbridge.core.watchlink.WatchDirectApkProtocol
import com.alfred.wearbridge.core.watchlink.WatchPluginApkPushCallbacks
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.alfred.wearbridge.data.update.UpdateDownloader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong

/** Outcome of staging a user-selected APK URI into WearBridge's FileProvider cache. */
sealed interface WatchApkStageResult {
    data class Ready(val apk: StagedWatchApk) : WatchApkStageResult
    data class Invalid(val reason: String) : WatchApkStageResult
}

/** Outcome of dispatching a staged APK to the watch via the selected transport channel. */
data class WatchApkPushTriggerResult(
    val ok: Boolean,
    val message: String,
    val needsHookAckTimeout: Boolean = true,
)

/**
 * Delegate that pushes a staged local APK through WearBridge's authenticated watch plugin
 * over Wear OS Data Layer (`WatchPluginCommand.SILENT_INSTALL_APK`).
 */
fun interface WatchPluginApkPusher {
    /**
     * Starts streaming and silently installing [staged] via the watch plugin.
     *
     * @return `null` if accepted and started, or an immediate user-facing error message if
     * pre-checks fail (such as watch plugin disconnected or busy).
     */
    fun push(
        staged: StagedWatchApk,
        callbacks: WatchPluginApkPushCallbacks,
    ): String?
}

/**
 * Companion-side repository that stages a user-selected local `.apk` file into WearBridge's
 * `FileProvider` cache (`cacheDir/watch_apks/`), parses its archive metadata, and dispatches it
 * either via hooked Galaxy Watch plugins ([BridgeActions.WATCH_APK_PUSH]) or directly through
 * WearBridge's authenticated watch plugin ([WatchPluginApkPusher]).
 */
class WatchApkRepository(
    private val context: Context? = null,
    private val eventLogStore: EventLogStore? = null,
    prefsOverride: SharedPreferences? = null,
    private val installedPluginFinder: (() -> List<String>)? = null,
    private val broadcastSender: ((String, StagedWatchApk, WatchApkTransferMode) -> Boolean)? = null,
    private val watchPluginApkPusher: WatchPluginApkPusher? = null,
    private val isWatchPluginChannelActive: (() -> Boolean)? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(context) { "Either context or prefsOverride must be provided" }
            .applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private data class ActivePushDispatch(
        val pushId: String,
        val targetPlugins: List<String>,
        val pendingPlugins: LinkedHashSet<String>,
        val failedPlugins: LinkedHashMap<String, String> = LinkedHashMap(),
        var claimedPlugin: String? = null,
    )

    private val dispatchLock = Any()
    private val pushSeq = AtomicLong(0L)
    private var activeDispatch: ActivePushDispatch? = null

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<WatchApkPushStatus> = _status.asStateFlow()

    private val _transferMode = MutableStateFlow(loadTransferMode())
    val transferMode: StateFlow<WatchApkTransferMode> = _transferMode.asStateFlow()

    fun currentStatus(): WatchApkPushStatus = _status.value

    fun currentTransferMode(): WatchApkTransferMode = _transferMode.value

    /** Returns true when the authenticated watch plugin channel is currently active and locked. */
    fun isWatchPluginChannelLocked(): Boolean {
        return isWatchPluginChannelActive?.invoke() == true
    }

    /**
     * Resolves the effective transfer mode: locked to [WatchApkTransferMode.WATCH_PLUGIN] whenever
     * the authenticated watch plugin channel is active, otherwise the persisted fallback choice.
     */
    fun effectiveTransferMode(
        preferredMode: WatchApkTransferMode = _transferMode.value,
    ): WatchApkTransferMode {
        return WatchApkTransferMode.resolveEffective(
            preferredMode = preferredMode,
            watchPluginChannelActive = isWatchPluginChannelLocked(),
        )
    }

    /** Returns the active push correlation ID while a push is in-flight, or null otherwise. */
    fun currentPushId(): String? = synchronized(dispatchLock) { activeDispatch?.pushId }

    /**
     * Returns true once at least one watch plugin has actively claimed the current push
     * (reported `SENDING` or `SENT`) rather than remaining silent or failing pre-checks.
     */
    fun hasActivePluginClaim(pushId: String? = null): Boolean = synchronized(dispatchLock) {
        val dispatch = activeDispatch ?: return false
        if (pushId != null && dispatch.pushId != pushId) return false
        dispatch.claimedPlugin != null
    }

    /**
     * Builds an actionable diagnostic message when no plugin claims a dispatched push within
     * the initial acknowledgement window (for example, when the connected watch plugin process
     * was not restarted after updating WearBridge).
     */
    fun buildAckTimeoutMessage(pushId: String? = null): String = synchronized(dispatchLock) {
        val dispatch = activeDispatch
        if (dispatch == null || (pushId != null && dispatch.pushId != pushId)) {
            return DEFAULT_TIMEOUT_MESSAGE
        }
        val unresponsive = dispatch.pendingPlugins.map(::shortPluginName)
        val orderedFailures = dispatch.targetPlugins.mapNotNull { pkg ->
            dispatch.failedPlugins[pkg]?.let { pkg to it }
        } + dispatch.failedPlugins.entries
            .filter { it.key !in dispatch.targetPlugins }
            .map { it.key to it.value }
        val specificFailure = orderedFailures.firstOrNull { (_, msg) ->
            !msg.startsWith(NOT_CONNECTED_PREFIX)
        }
        if (specificFailure != null) {
            val suffix = if (unresponsive.isNotEmpty()) {
                "（另未收到 ${unresponsive.joinToString("、")} 响应）"
            } else {
                ""
            }
            return "${shortPluginName(specificFailure.first)}：${specificFailure.second}$suffix"
        }
        val failedSummary = dispatch.failedPlugins.entries.joinToString("；") { (pkg, msg) ->
            "${shortPluginName(pkg)}：${summarizeFailureReason(msg)}"
        }
        when {
            unresponsive.isNotEmpty() && failedSummary.isNotEmpty() ->
                "手表插件无响应（${unresponsive.joinToString("、")}），其他插件回报：$failedSummary。" +
                    "请确认 LSPosed 已勾选并重启 ${unresponsive.joinToString("、")} 后重试"

            unresponsive.isNotEmpty() ->
                "手表插件无响应（${unresponsive.joinToString("、")}）：" +
                    "请确认 LSPosed 已勾选手表插件，且更新 WearBridge 后已重启该插件"

            else -> DEFAULT_TIMEOUT_MESSAGE
        }
    }

    fun setTransferMode(mode: WatchApkTransferMode) {
        if (isWatchPluginChannelLocked()) {
            return
        }
        if (mode.usesWatchPluginChannel) {
            return
        }
        prefs.edit().putString(KEY_TRANSFER_MODE, mode.name).apply()
        _transferMode.value = mode
    }

    /**
     * Copies a user-picked APK URI into `cacheDir/watch_apks/`, verifies ZIP & Android archive
     * metadata, and returns a [StagedWatchApk] ready for FileProvider sharing. Must run off main thread.
     */
    fun stageApkFromUri(uri: Uri): WatchApkStageResult {
        val ctx = context?.applicationContext
            ?: return WatchApkStageResult.Invalid("应用上下文不可用")

        val rawDisplayName = queryDisplayName(ctx, uri)
        val stageDir = File(ctx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        val tempFile = File(stageDir, "staging_${nowMs()}.tmp")

        return try {
            val copiedBytes = ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = WifiDirectTransferPolicy.FILE_STAGE_BUFFER_BYTES)
                        .also { output.flush() }
                }
            } ?: return WatchApkStageResult.Invalid("无法读取所选文件，请重试")

            if (copiedBytes <= 0L || !tempFile.isFile) {
                tempFile.delete()
                return WatchApkStageResult.Invalid("所选文件为空，无法推送")
            }

            finalizeStagedTempFile(ctx, stageDir, tempFile, rawDisplayName)
        } catch (t: Throwable) {
            tempFile.delete()
            WatchApkStageResult.Invalid("读取安装包失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /**
     * Copies a locally downloaded APK [sourceFile] into `cacheDir/watch_apks/`, verifies ZIP &
     * Android archive metadata, and returns a [StagedWatchApk] ready for FileProvider sharing.
     * Must run off the main thread.
     */
    fun stageApkFromFile(
        sourceFile: File,
        preferredFileName: String? = null,
    ): WatchApkStageResult {
        val ctx = context?.applicationContext
            ?: return WatchApkStageResult.Invalid("应用上下文不可用")
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return WatchApkStageResult.Invalid("本地安装包不存在或为空，请重新下载")
        }

        val stageDir = File(ctx.cacheDir, CACHE_SUBDIR).apply { mkdirs() }
        val tempFile = File(stageDir, "staging_${nowMs()}.tmp")

        return try {
            val copiedBytes = sourceFile.inputStream().use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, bufferSize = WifiDirectTransferPolicy.FILE_STAGE_BUFFER_BYTES)
                        .also { output.flush() }
                }
            }
            if (copiedBytes <= 0L || !tempFile.isFile) {
                tempFile.delete()
                return WatchApkStageResult.Invalid("安装包复制失败，无法推送")
            }

            val rawName = preferredFileName?.takeIf { it.isNotBlank() } ?: sourceFile.name
            finalizeStagedTempFile(ctx, stageDir, tempFile, rawName)
        } catch (t: Throwable) {
            tempFile.delete()
            WatchApkStageResult.Invalid("读取安装包失败：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun finalizeStagedTempFile(
        ctx: Context,
        stageDir: File,
        tempFile: File,
        rawDisplayName: String?,
    ): WatchApkStageResult {
        if (!UpdateDownloader.hasZipHeader(tempFile)) {
            tempFile.delete()
            return WatchApkStageResult.Invalid(
                "文件格式无效，请选择 ${WatchApkFileNamePolicy.SUPPORTED_FORMAT_HINT} 安装包",
            )
        }

        val tempBaseApk = File(stageDir, "inspect_base_${nowMs()}.apk")
        val inspected = try {
            WatchPackageBundleInspector.inspect(
                file = tempFile,
                fileNameHint = rawDisplayName,
                extractBaseApkTo = tempBaseApk,
            )
        } catch (t: Throwable) {
            tempBaseApk.delete()
            tempFile.delete()
            return WatchApkStageResult.Invalid("解析安装包失败：${t.message ?: t.javaClass.simpleName}")
        }

        if (inspected is WatchPackageBundleInspector.InspectResult.Invalid) {
            tempBaseApk.delete()
            tempFile.delete()
            return WatchApkStageResult.Invalid(inspected.reason)
        }

        val bundleInfo = (inspected as WatchPackageBundleInspector.InspectResult.Valid).info
        val parseTarget = if (bundleInfo.isSplitBundle) tempBaseApk else tempFile

        val pm = ctx.packageManager
        val archiveInfo = parseArchiveInfo(pm, parseTarget)
        if (archiveInfo == null || archiveInfo.packageName.isNullOrBlank()) {
            if (tempBaseApk.exists()) {
                tempBaseApk.delete()
            }
            tempFile.delete()
            return WatchApkStageResult.Invalid("安装包解析失败，文件可能已损坏或并非有效 Android 应用包")
        }

        val pkgName = archiveInfo.packageName.orEmpty()
        val versionName = archiveInfo.versionName?.trim().orEmpty()
        val versionCode = archiveInfo.longVersionCode
        val appLabel = try {
            resolveAppLabel(pm, archiveInfo, parseTarget).ifBlank { pkgName }
        } finally {
            if (tempBaseApk.exists()) {
                tempBaseApk.delete()
            }
        }
        val safeFileName = WatchApkFileNamePolicy.sanitizePackageFileName(
            rawName = rawDisplayName,
            fallbackPackageName = pkgName,
            format = bundleInfo.format,
        )

        // Keep only the latest staged package in cacheDir/watch_apks/.
        stageDir.listFiles()?.forEach { existing ->
            if (existing.absolutePath != tempFile.absolutePath) {
                existing.delete()
            }
        }

        val finalFile = File(stageDir, safeFileName)
        if (finalFile.exists()) {
            finalFile.delete()
        }
        if (!tempFile.renameTo(finalFile)) {
            tempFile.copyTo(finalFile, overwrite = true)
            tempFile.delete()
        }

        return WatchApkStageResult.Ready(
            StagedWatchApk(
                displayName = appLabel,
                packageName = pkgName,
                versionName = versionName,
                versionCode = versionCode,
                sizeBytes = finalFile.length(),
                stagedFileName = finalFile.name,
                stagedFilePath = finalFile.absolutePath,
                packageFormat = bundleInfo.format,
                splitCount = bundleInfo.splitCount,
                availableAbis = bundleInfo.abiSplits,
            ),
        )
    }

    /** Removes any locally staged APK cache files. */
    fun clearStagedCache() {
        val ctx = context?.applicationContext ?: return
        val stageDir = File(ctx.cacheDir, CACHE_SUBDIR)
        stageDir.listFiles()?.forEach { file ->
            try {
                file.delete()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Dispatches [staged] to the watch via the selected [mode] (Samsung watch plugin Wi-Fi Direct /
     * Bluetooth channel, or WearBridge's authenticated watch plugin Data Layer channel).
     * Must run off the main thread.
     */
    fun pushStagedApk(
        staged: StagedWatchApk,
        mode: WatchApkTransferMode = effectiveTransferMode(),
    ): WatchApkPushTriggerResult {
        val resolvedMode = if (isWatchPluginChannelLocked()) {
            WatchApkTransferMode.WATCH_PLUGIN
        } else {
            mode
        }
        if (resolvedMode.usesWatchPluginChannel) {
            return pushViaWatchPlugin(staged)
        }
        if (staged.isSplitBundle) {
            val message = "分包格式（${staged.packageFormat.extension}）需通过手表端插件通道安装，请先在手表上打开手表插件并完成连接"
            recordOutcome(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = message,
            )
            return WatchApkPushTriggerResult(ok = false, message = message, needsHookAckTimeout = false)
        }
        val targetPlugins = resolveTargetPlugins()
        if (targetPlugins.isEmpty()) {
            val message = "未检测到已安装的 Galaxy Watch 插件，请先安装并连接 Galaxy Wearable"
            recordOutcome(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = message,
            )
            return WatchApkPushTriggerResult(ok = false, message = message, needsHookAckTimeout = false)
        }

        if (broadcastSender == null) {
            val file = File(staged.stagedFilePath)
            if (!file.isFile || file.length() <= 0L) {
                val message = "暂存的安装包已失效，请重新选择 APK 文件"
                recordOutcome(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = WatchApkTransport.UNKNOWN,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    message = message,
                )
                return WatchApkPushTriggerResult(ok = false, message = message, needsHookAckTimeout = false)
            }
        }

        val now = nowMs()
        val pushId = "${now}_${pushSeq.incrementAndGet()}"
        val transport = resolvedMode.initialTransport
        val initialMessage = "已向手表插件下发「${staged.labelOrPackage}」，正在等待插件开始传输…"
        synchronized(dispatchLock) {
            activeDispatch = ActivePushDispatch(
                pushId = pushId,
                targetPlugins = targetPlugins,
                pendingPlugins = LinkedHashSet(targetPlugins),
            )
            saveStatus(
                WatchApkPushStatus(
                    stage = WatchApkPushStage.SENDING,
                    lastAtMs = now,
                    lastAppName = staged.displayName,
                    lastPackageName = staged.packageName,
                    lastFileName = staged.stagedFileName,
                    lastTransport = transport,
                    lastSuccess = null,
                    lastMessage = initialMessage,
                ),
            )
        }

        var sentCount = 0
        val failedToSend = mutableListOf<String>()
        for (pluginPkg in targetPlugins) {
            val ok = if (broadcastSender != null) {
                broadcastSender.invoke(pluginPkg, staged, resolvedMode)
            } else {
                sendExplicitPushBroadcast(pluginPkg, staged, resolvedMode, pushId)
            }
            if (ok) {
                sentCount++
            } else {
                failedToSend.add(pluginPkg)
            }
        }

        if (sentCount > 0) {
            var deferredFailureMessage: String? = null
            synchronized(dispatchLock) {
                val dispatch = activeDispatch
                if (dispatch != null && dispatch.pushId == pushId) {
                    failedToSend.forEach { dispatch.pendingPlugins.remove(it) }
                    if (dispatch.claimedPlugin == null &&
                        dispatch.pendingPlugins.isEmpty() &&
                        dispatch.failedPlugins.isNotEmpty()
                    ) {
                        deferredFailureMessage = pickBestFailureMessage(dispatch)
                        activeDispatch = null
                    }
                }
            }
            eventLogStore?.add(
                message = initialMessage,
                direction = SyncDirection.PHONE_TO_WATCH,
                time = now,
            )
            if (deferredFailureMessage != null) {
                recordOutcome(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = WatchApkTransport.UNKNOWN,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    message = deferredFailureMessage,
                )
            }
            return WatchApkPushTriggerResult(ok = true, message = initialMessage)
        } else {
            synchronized(dispatchLock) {
                if (activeDispatch?.pushId == pushId) {
                    activeDispatch = null
                }
            }
            val message = "下发 APK 推送广播失败，请确认手表插件已安装并在运行"
            recordOutcome(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.UNKNOWN,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = message,
            )
            return WatchApkPushTriggerResult(ok = false, message = message, needsHookAckTimeout = false)
        }
    }

    private fun pushViaWatchPlugin(staged: StagedWatchApk): WatchApkPushTriggerResult {
        val pusher = watchPluginApkPusher
        if (pusher == null) {
            val message = "手表插件推送通道未初始化，请重启应用后重试"
            recordOutcome(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.WATCH_PLUGIN,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = message,
            )
            return WatchApkPushTriggerResult(ok = false, message = message, needsHookAckTimeout = false)
        }

        val now = nowMs()
        val pushId = "${now}_${pushSeq.incrementAndGet()}"
        val initialMessage = "正在通过手表插件向手表传输「${staged.labelOrPackage}」…"
        synchronized(dispatchLock) {
            activeDispatch = ActivePushDispatch(
                pushId = pushId,
                targetPlugins = listOf(WATCH_PLUGIN_CHANNEL_SOURCE),
                pendingPlugins = LinkedHashSet(),
                claimedPlugin = WATCH_PLUGIN_CHANNEL_SOURCE,
            )
            saveStatus(
                WatchApkPushStatus(
                    stage = WatchApkPushStage.SENDING,
                    lastAtMs = now,
                    lastAppName = staged.displayName,
                    lastPackageName = staged.packageName,
                    lastFileName = staged.stagedFileName,
                    lastTransport = WatchApkTransport.WATCH_PLUGIN,
                    lastSuccess = null,
                    lastMessage = initialMessage,
                    uploadProgress = 0f,
                ),
            )
        }

        val callbacks = object : WatchPluginApkPushCallbacks {
            override fun onUploadProgress(progress: Float?, fileName: String) {
                onUploadStatus(
                    progress = progress,
                    fileName = fileName,
                    transport = WatchDirectApkProtocol.TRANSPORT_NONE,
                    bytesPerSecond = 0L,
                )
            }

            override fun onUploadStatus(
                progress: Float?,
                fileName: String,
                transport: String,
                bytesPerSecond: Long,
            ) {
                val transportLabel = WatchDirectApkProtocol.transportDisplayName(transport)
                val pctPart = progress?.let { "${(it * 100f).toInt().coerceIn(0, 100)}%" }
                val speedPart = WatchDirectApkProtocol.formatSpeed(bytesPerSecond).takeIf { it.isNotEmpty() }
                val metrics = listOfNotNull(pctPart, speedPart).joinToString(" · ")
                val metricsSuffix = if (metrics.isNotEmpty()) "（$metrics）" else ""
                val msg = "正在通过${transportLabel}传输「${staged.labelOrPackage}」$metricsSuffix…"
                updateLiveWatchPluginSending(
                    pushId = pushId,
                    message = msg,
                    uploadProgress = progress,
                )
            }

            override fun onInstallStarted(commandId: String, fileName: String) {
                val msg = if (staged.isSplitBundle) {
                    "「${staged.labelOrPackage}」传输完成，手表端正在解包并准备安装…"
                } else {
                    "「${staged.labelOrPackage}」传输完成，请在手表屏幕点击「安装」确认"
                }
                updateLiveWatchPluginSending(
                    pushId = pushId,
                    message = msg,
                    uploadProgress = null,
                )
            }

            override fun onInstallProgress(line: String) {
                val clean = line.trim()
                if (clean.isEmpty()) {
                    return
                }
                updateLiveWatchPluginSending(
                    pushId = pushId,
                    message = "手表插件：$clean",
                    uploadProgress = null,
                )
            }

            override fun onFinished(ok: Boolean, title: String, summary: String, detail: String) {
                val isActive = synchronized(dispatchLock) { activeDispatch?.pushId == pushId }
                if (!isActive) {
                    return
                }
                val finalMessage = formatWatchPluginOutcomeMessage(
                    staged = staged,
                    ok = ok,
                    title = title,
                    summary = summary,
                    detail = detail,
                )
                val finishedAt = nowMs()
                val applied = recordPluginResult(
                    stage = if (ok) WatchApkPushStage.SENT else WatchApkPushStage.FAILED,
                    success = ok,
                    transport = WatchApkTransport.WATCH_PLUGIN,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    detail = finalMessage,
                    timeMs = finishedAt,
                    sourcePlugin = WATCH_PLUGIN_CHANNEL_SOURCE,
                    pushId = pushId,
                )
                if (applied) {
                    eventLogStore?.add(
                        message = finalMessage,
                        direction = SyncDirection.PHONE_TO_WATCH,
                        time = finishedAt,
                    )
                }
            }
        }

        val immediateError = pusher.push(staged, callbacks)
        if (immediateError != null) {
            synchronized(dispatchLock) {
                if (activeDispatch?.pushId == pushId) {
                    activeDispatch = null
                }
            }
            recordOutcome(
                stage = WatchApkPushStage.FAILED,
                success = false,
                transport = WatchApkTransport.WATCH_PLUGIN,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = immediateError,
            )
            return WatchApkPushTriggerResult(
                ok = false,
                message = immediateError,
                needsHookAckTimeout = false,
            )
        }

        // Handle synchronous completion (e.g. unit tests or immediate local failure during push).
        val stillInFlight = synchronized(dispatchLock) { activeDispatch?.pushId == pushId }
        if (!stillInFlight) {
            val current = _status.value
            return WatchApkPushTriggerResult(
                ok = current.lastSuccess != false,
                message = current.lastMessage.ifBlank { initialMessage },
                needsHookAckTimeout = false,
            )
        }

        eventLogStore?.add(
            message = initialMessage,
            direction = SyncDirection.PHONE_TO_WATCH,
            time = now,
        )
        return WatchApkPushTriggerResult(
            ok = true,
            message = initialMessage,
            needsHookAckTimeout = false,
        )
    }

    private fun updateLiveWatchPluginSending(
        pushId: String,
        message: String,
        uploadProgress: Float?,
    ) {
        synchronized(dispatchLock) {
            if (activeDispatch?.pushId != pushId) {
                return
            }
            val current = _status.value
            if (current.stage != WatchApkPushStage.SENDING) {
                return
            }
            _status.value = current.copy(
                lastAtMs = nowMs(),
                lastTransport = WatchApkTransport.WATCH_PLUGIN,
                lastMessage = message,
                uploadProgress = uploadProgress,
            )
        }
    }

    private fun formatWatchPluginOutcomeMessage(
        staged: StagedWatchApk,
        ok: Boolean,
        title: String,
        summary: String,
        detail: String,
    ): String {
        val cleanDetail = detail.trim()
        if (cleanDetail.isNotEmpty()) {
            return cleanDetail
        }
        val label = staged.labelOrPackage
        val cleanSummary = summary.trim()
        val cleanTitle = title.trim()
        return if (ok) {
            val meaningfulSummary = cleanSummary.takeIf {
                it.isNotEmpty() && !it.equals("ok", ignoreCase = true) && !it.equals("success", ignoreCase = true)
            }
            if (meaningfulSummary != null) {
                "「$label」已通过手表插件安装完成（$meaningfulSummary）"
            } else {
                "「$label」已通过手表插件安装完成"
            }
        } else {
            val reason = cleanSummary.ifBlank { cleanTitle.ifBlank { "未知错误" } }
            "手表插件安装「$label」失败：$reason"
        }
    }

    /**
     * Records progress or completion reported by [WatchApkInstallHook] via
     * [BridgeActions.WATCH_APK_INSTALL_RESULT].
     *
     * When multiple Galaxy Watch plugins are installed (e.g. `watchuniteplugin` + `waterplugin`),
     * an unconnected sibling plugin's `FAILED` report is deferred or ignored so it cannot clobber
     * the connected plugin's active transfer.
     *
     * @return `true` if this report updated the persisted/live status, `false` if it was ignored
     * or deferred as a non-winning sibling plugin failure or stale callback.
     */
    fun recordPluginResult(
        stage: WatchApkPushStage,
        success: Boolean?,
        transport: WatchApkTransport,
        appName: String?,
        packageName: String?,
        fileName: String?,
        detail: String?,
        timeMs: Long = nowMs(),
        sourcePlugin: String? = null,
        pushId: String? = null,
    ): Boolean = synchronized(dispatchLock) {
        val normalizedSource = sourcePlugin?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedPushId = pushId?.trim()?.takeIf { it.isNotEmpty() }
        val dispatch = activeDispatch

        // Ignore stale callbacks that explicitly belong to an older push attempt.
        if (dispatch != null && normalizedPushId != null && normalizedPushId != dispatch.pushId) {
            return false
        }

        val current = _status.value
        val resolvedApp = appName?.takeIf { it.isNotBlank() } ?: current.lastAppName
        val resolvedPkg = packageName?.takeIf { it.isNotBlank() } ?: current.lastPackageName
        val resolvedFile = fileName?.takeIf { it.isNotBlank() } ?: current.lastFileName
        val resolvedTransport = if (transport != WatchApkTransport.UNKNOWN) transport else current.lastTransport
        val label = resolvedApp.ifBlank { resolvedPkg.ifBlank { resolvedFile } }
        var resolvedMessage = detail?.takeIf { it.isNotBlank() } ?: when (stage) {
            WatchApkPushStage.SENT -> "「$label」已推送至手表，请在手表屏幕点击「安装」确认"
            WatchApkPushStage.FAILED -> "推送「$label」到手表失败"
            WatchApkPushStage.SENDING -> "正在向手表推送「$label」…"
            else -> current.lastMessage
        }

        when (stage) {
            WatchApkPushStage.IDLE -> {
                activeDispatch = null
            }

            WatchApkPushStage.SENDING, WatchApkPushStage.SENT -> {
                if (dispatch != null) {
                    val claimed = dispatch.claimedPlugin
                    if (normalizedSource != null) {
                        if (claimed != null && claimed != LEGACY_CLAIMED_PLUGIN && claimed != normalizedSource) {
                            return false
                        }
                        dispatch.claimedPlugin = normalizedSource
                        dispatch.pendingPlugins.remove(normalizedSource)
                    } else if (claimed == null) {
                        dispatch.claimedPlugin = LEGACY_CLAIMED_PLUGIN
                    }
                }
                if (stage == WatchApkPushStage.SENT) {
                    activeDispatch = null
                }
            }

            WatchApkPushStage.FAILED -> {
                if (dispatch != null) {
                    val claimed = dispatch.claimedPlugin
                    if (claimed != null) {
                        // A connected plugin already claimed the transfer; ignore idle sibling failures.
                        if (normalizedSource != null && claimed != LEGACY_CLAIMED_PLUGIN && normalizedSource != claimed) {
                            return false
                        }
                        activeDispatch = null
                    } else if (normalizedSource != null) {
                        if (normalizedSource in dispatch.pendingPlugins) {
                            dispatch.pendingPlugins.remove(normalizedSource)
                            dispatch.failedPlugins[normalizedSource] = resolvedMessage
                            if (dispatch.pendingPlugins.isNotEmpty()) {
                                // Still waiting on other installed watch plugin(s) to respond.
                                return false
                            }
                            resolvedMessage = pickBestFailureMessage(dispatch)
                            activeDispatch = null
                        } else if (normalizedSource in dispatch.failedPlugins) {
                            return false
                        } else {
                            // Unrecognized plugin while other dispatched plugins are still pending.
                            if (dispatch.pendingPlugins.isNotEmpty()) {
                                return false
                            }
                            activeDispatch = null
                        }
                    } else {
                        // Local timeout or unattributed failure: conclude the push.
                        activeDispatch = null
                    }
                }
            }

            WatchApkPushStage.STAGING -> Unit
        }

        saveStatus(
            WatchApkPushStatus(
                stage = stage,
                lastAtMs = timeMs,
                lastAppName = resolvedApp,
                lastPackageName = resolvedPkg,
                lastFileName = resolvedFile,
                lastTransport = resolvedTransport,
                lastSuccess = success,
                lastMessage = resolvedMessage,
            ),
        )
        true
    }

    private fun resolveTargetPlugins(): List<String> {
        if (installedPluginFinder != null) return installedPluginFinder.invoke()
        val ctx = context?.applicationContext ?: return emptyList()
        val pm = ctx.packageManager
        return PackageNames.PLUGIN_PACKAGES.filter { pkg ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun sendExplicitPushBroadcast(
        pluginPkg: String,
        staged: StagedWatchApk,
        mode: WatchApkTransferMode,
        pushId: String,
    ): Boolean {
        val ctx = context?.applicationContext ?: return false
        return try {
            val file = File(staged.stagedFilePath)
            val authority = "${ctx.packageName}.fileprovider"
            val contentUri = FileProvider.getUriForFile(ctx, authority, file)
            ctx.grantUriPermission(pluginPkg, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val intent = Intent(BridgeActions.WATCH_APK_PUSH).apply {
                setPackage(pluginPkg)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = ClipData.newRawUri(staged.stagedFileName, contentUri)
                putExtra(BridgeActions.EXTRA_APK_URI, contentUri.toString())
                putExtra(BridgeActions.EXTRA_APK_FILE_NAME, staged.stagedFileName)
                putExtra(BridgeActions.EXTRA_APK_APP_NAME, staged.displayName)
                putExtra(BridgeActions.EXTRA_APK_PACKAGE_NAME, staged.packageName)
                putExtra(BridgeActions.EXTRA_APK_PREFER_WIFI_DIRECT, mode.preferWifiDirect)
                putExtra(BridgeActions.EXTRA_APK_PUSH_ID, pushId)
                putExtra(BridgeActions.EXTRA_TIME, nowMs())
            }
            BridgeBroadcasts.send(ctx, intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun pickBestFailureMessage(dispatch: ActivePushDispatch): String {
        val ordered = dispatch.targetPlugins.mapNotNull { pkg -> dispatch.failedPlugins[pkg] } +
            dispatch.failedPlugins.filterKeys { it !in dispatch.targetPlugins }.values
        return ordered.firstOrNull { !it.startsWith(NOT_CONNECTED_PREFIX) }
            ?: ordered.firstOrNull()
            ?: "推送安装包到手表失败"
    }

    private fun shortPluginName(packageName: String): String =
        packageName.substringAfterLast('.').ifBlank { packageName }

    private fun summarizeFailureReason(message: String): String =
        if (message.startsWith(NOT_CONNECTED_PREFIX)) "未连接手表" else message

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Throwable) {
            null
        } ?: uri.lastPathSegment
    }

    private fun parseArchiveInfo(pm: PackageManager, apkFile: File) = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }
    } catch (_: Throwable) {
        null
    }

    private fun resolveAppLabel(
        pm: PackageManager,
        info: android.content.pm.PackageInfo,
        apkFile: File,
    ): String {
        val appInfo = info.applicationInfo ?: return ""
        return try {
            appInfo.sourceDir = apkFile.absolutePath
            appInfo.publicSourceDir = apkFile.absolutePath
            pm.getApplicationLabel(appInfo).toString().trim()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun recordOutcome(
        stage: WatchApkPushStage,
        success: Boolean?,
        transport: WatchApkTransport,
        appName: String,
        packageName: String,
        fileName: String,
        message: String,
    ) {
        val now = nowMs()
        saveStatus(
            WatchApkPushStatus(
                stage = stage,
                lastAtMs = now,
                lastAppName = appName,
                lastPackageName = packageName,
                lastFileName = fileName,
                lastTransport = transport,
                lastSuccess = success,
                lastMessage = message,
            ),
        )
        eventLogStore?.add(
            message = message,
            direction = SyncDirection.PHONE_TO_WATCH,
            time = now,
        )
    }

    private fun saveStatus(next: WatchApkPushStatus) {
        prefs.edit()
            .putString(KEY_STAGE, next.stage.name)
            .putLong(KEY_LAST_AT, next.lastAtMs)
            .putString(KEY_LAST_APP_NAME, next.lastAppName)
            .putString(KEY_LAST_PACKAGE_NAME, next.lastPackageName)
            .putString(KEY_LAST_FILE_NAME, next.lastFileName)
            .putString(KEY_LAST_TRANSPORT, next.lastTransport.name)
            .putInt(
                KEY_LAST_SUCCESS,
                when (next.lastSuccess) {
                    true -> 1
                    false -> 0
                    null -> -1
                },
            )
            .putString(KEY_LAST_MESSAGE, next.lastMessage)
            .commit()
        _status.value = next
    }

    private fun loadStatus(): WatchApkPushStatus {
        val rawStage = WatchApkPushStage.fromName(prefs.getString(KEY_STAGE, null))
        // Do not restore an in-flight SENDING spinner across cold app restarts.
        val restoredStage = if (rawStage == WatchApkPushStage.SENDING || rawStage == WatchApkPushStage.STAGING) {
            WatchApkPushStage.IDLE
        } else {
            rawStage
        }
        return WatchApkPushStatus(
            stage = restoredStage,
            lastAtMs = prefs.getLong(KEY_LAST_AT, 0L),
            lastAppName = prefs.getString(KEY_LAST_APP_NAME, "") ?: "",
            lastPackageName = prefs.getString(KEY_LAST_PACKAGE_NAME, "") ?: "",
            lastFileName = prefs.getString(KEY_LAST_FILE_NAME, "") ?: "",
            lastTransport = WatchApkTransport.fromName(prefs.getString(KEY_LAST_TRANSPORT, null)),
            lastSuccess = when (prefs.getInt(KEY_LAST_SUCCESS, -1)) {
                1 -> true
                0 -> false
                else -> null
            },
            lastMessage = prefs.getString(KEY_LAST_MESSAGE, "") ?: "",
        )
    }

    private fun loadTransferMode(): WatchApkTransferMode {
        val stored = WatchApkTransferMode.fromName(prefs.getString(KEY_TRANSFER_MODE, null))
        return if (stored.usesWatchPluginChannel) {
            WatchApkTransferMode.AUTO
        } else {
            stored
        }
    }

    companion object {
        const val CACHE_SUBDIR = "watch_apks"
        private const val PREFS_NAME = "watch_apk_push_status"
        private const val KEY_STAGE = "stage"
        private const val KEY_LAST_AT = "last_at"
        private const val KEY_LAST_APP_NAME = "last_app_name"
        private const val KEY_LAST_PACKAGE_NAME = "last_package_name"
        private const val KEY_LAST_FILE_NAME = "last_file_name"
        private const val KEY_LAST_TRANSPORT = "last_transport"
        private const val KEY_LAST_SUCCESS = "last_success"
        private const val KEY_LAST_MESSAGE = "last_message"
        private const val KEY_TRANSFER_MODE = "transfer_mode"
        private const val NOT_CONNECTED_PREFIX = "未检测到已连接的手表"
        private const val LEGACY_CLAIMED_PLUGIN = "<legacy>"
        private const val WATCH_PLUGIN_CHANNEL_SOURCE = "<watchlink>"
        private const val DEFAULT_TIMEOUT_MESSAGE =
            "等待手表插件回传超时：请确认 LSPosed 已勾选手表插件、插件已重启且手表处于连接状态"
    }
}
