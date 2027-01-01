package com.alfred.wearbridge.presentation

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.diagnostics.LogZipWriter
import com.alfred.wearbridge.core.watchlink.WatchPluginLogExportCallbacks
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.diagnostics.PhoneLogSnapshot
import com.alfred.wearbridge.data.diagnostics.WatchZipAttachment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/**
 * Unified phone-orchestrated diagnostic bundle exporter.
 *
 * Always collects comprehensive phone diagnostics together with watch plugin diagnostics
 * (automatically probing and fetching the watch log ZIP over WatchLink when reachable) into
 * one single `.zip`, then presents Share Sheet & SAF local-save controls.
 */
internal class LogExportController(
    private val appContext: Application,
    private val container: AppContainer,
    private val scope: CoroutineScope,
    private val emitEffect: (AppUiEffect) -> Unit,
    private val snapshotProvider: () -> PhoneLogSnapshot,
) {
    private val phoneLogCollector = container.phoneLogCollector
    private val watchPluginRepository = container.watchPluginRepository

    private val _busyTask = MutableStateFlow<String?>(null)
    val busyTask: StateFlow<String?> = _busyTask.asStateFlow()

    private val _readyLogExport = MutableStateFlow<LogExportReadyState?>(null)
    val readyLogExport: StateFlow<LogExportReadyState?> = _readyLogExport.asStateFlow()

    fun dismissReadyLogExport() {
        _readyLogExport.value = null
    }

    /**
     * Collects both watch-side and phone-side diagnostic logs into one unified ZIP archive.
     *
     * If the watch plugin is not yet handshaken, performs a short 2.5s WatchLink probe first;
     * if the watch plugin still isn't connected or busy, still produces the full phone diagnostic
     * ZIP with a clear notice so phone debugging is never blocked.
     */
    fun exportAllLogsZip() {
        if (_busyTask.value != null) {
            emitMessage("已有日志导出任务正在进行，请稍候", isError = true)
            return
        }
        _busyTask.value = "正在探测手表插件连接…"

        scope.launch {
            var watchAttachment: WatchZipAttachment? = null
            var watchWarning: String? = null
            try {
                // 1. Auto-probe WatchLink briefly if watch plugin is not yet connected
                var wpState = watchPluginRepository.state.value
                if (!wpState.connected && wpState.securityError == null && !wpState.executing && !wpState.silentApkUploading) {
                    watchPluginRepository.refreshConnection()
                    withTimeoutOrNull(WATCH_PROBE_TIMEOUT_MS) {
                        watchPluginRepository.state.first { state ->
                            state.connected || state.securityError != null
                        }
                    }
                    wpState = watchPluginRepository.state.value
                }

                // 2. Collect full watch diagnostic ZIP via WatchLink if connected & idle
                when {
                    wpState.securityError != null -> {
                        watchWarning = "手表插件安全校验未通过：${wpState.securityError}"
                    }
                    !wpState.connected -> {
                        watchWarning = "手表插件未连接（如需同步收集手表日志，请先在手表打开插件后重新导出）"
                    }
                    wpState.executing || wpState.silentApkUploading -> {
                        watchWarning = "手表插件正在执行其他任务，本次跳过手表端日志"
                    }
                    else -> {
                        _busyTask.value = "正在收集手表日志并回传 ZIP…"
                        val watchOutcome = collectWatchZipSuspending(tryRoot = true, logcatLines = WATCH_LOGCAT_LINES)
                        if (watchOutcome.ok && watchOutcome.zipFile != null && watchOutcome.zipFile.isFile) {
                            watchAttachment = WatchZipAttachment(
                                file = watchOutcome.zipFile,
                                fileName = watchOutcome.fileName,
                                privileged = watchOutcome.privileged,
                            )
                        } else {
                            watchWarning = watchOutcome.summary.ifBlank { "手表日志回传失败，本次仅打包手机端日志" }
                        }
                    }
                }

                // 3. Collect comprehensive phone logs & merge watch logs into a single ZIP
                _busyTask.value = "正在收集手机完整日志并打包 ZIP…"
                val latestSnapshot = snapshotProvider()
                val artifact = withContext(Dispatchers.IO) {
                    phoneLogCollector.collect(
                        snapshot = latestSnapshot,
                        watchAttachment = watchAttachment,
                        watchAttachmentWarning = watchWarning,
                        onStage = { stage ->
                            _busyTask.value = stage
                        },
                    )
                }

                val sizeText = LogZipWriter.formatByteSize(artifact.sizeBytes)
                val title = if (watchAttachment != null) {
                    "手机 + 手表完整日志包已就绪"
                } else {
                    "手机完整日志包已就绪"
                }
                val summary = buildString {
                    append("共 ${artifact.entryCount} 个诊断文件 · $sizeText")
                    if (watchAttachment != null) {
                        val mode = if (watchAttachment.privileged) "Root 完整" else "基础非 Root"
                        append("（已合并手表 $mode 日志）")
                    }
                }
                _readyLogExport.value = LogExportReadyState(
                    filePath = artifact.file.absolutePath,
                    fileName = artifact.fileName,
                    sizeBytes = artifact.sizeBytes,
                    entryCount = artifact.entryCount,
                    sha256Short = artifact.sha256.take(12),
                    title = title,
                    summary = summary,
                    includesWatch = watchAttachment != null,
                    watchPrivileged = watchAttachment?.privileged,
                    watchUnavailableNote = if (watchAttachment == null) watchWarning else null,
                )
            } catch (t: Throwable) {
                emitMessage("日志打包失败：${t.message ?: t.javaClass.simpleName}", isError = true)
            } finally {
                if (watchAttachment != null) {
                    try {
                        watchAttachment.file.delete()
                    } catch (_: Throwable) {
                    }
                }
                _busyTask.value = null
            }
        }
    }

    fun shareReadyLogExport() {
        val ready = _readyLogExport.value ?: return
        val file = File(ready.filePath)
        if (!file.isFile) {
            emitMessage("日志压缩包已过期，请重新收集导出", isError = true)
            _readyLogExport.value = null
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                appContext,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                file,
            )
            emitEffect(
                AppUiEffect.ShareFile(
                    uri = uri,
                    mimeType = "application/zip",
                    title = "导出日志压缩包 (${ready.fileName})",
                ),
            )
        } catch (t: Throwable) {
            emitMessage("无法调起系统分享：${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    fun saveReadyLogExportToUri(targetUri: Uri) {
        val ready = _readyLogExport.value ?: return
        val file = File(ready.filePath)
        if (!file.isFile) {
            emitMessage("日志压缩包已过期，请重新收集导出", isError = true)
            _readyLogExport.value = null
            return
        }
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { phoneLogCollector.copyZipToUri(file, targetUri) }
            }
            res.onSuccess {
                emitMessage("已保存日志压缩包：${ready.fileName}")
                _readyLogExport.value = null
            }.onFailure { err ->
                emitMessage("保存日志失败：${err.message ?: err.javaClass.simpleName}", isError = true)
            }
        }
    }

    private data class WatchZipOutcome(
        val ok: Boolean,
        val summary: String,
        val zipFile: File? = null,
        val fileName: String = "",
        val privileged: Boolean = false,
    )

    private suspend fun collectWatchZipSuspending(
        tryRoot: Boolean,
        logcatLines: Int,
    ): WatchZipOutcome {
        return suspendCancellableCoroutine { cont ->
            val err = watchPluginRepository.exportWatchLogsZip(
                tryRoot = tryRoot,
                logcatLines = logcatLines,
                callbacks = object : WatchPluginLogExportCallbacks {
                    override fun onProgress(line: String) {
                        val clean = line.trim()
                        if (clean.isNotEmpty()) {
                            _busyTask.value = "手表：${clean.take(36)}"
                        }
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
                        if (cont.isActive) {
                            cont.resume(
                                WatchZipOutcome(
                                    ok = ok,
                                    summary = summary.ifBlank { title },
                                    zipFile = zipFile,
                                    fileName = fileName,
                                    privileged = privileged,
                                ),
                            )
                        }
                    }
                },
            )
            if (err != null && cont.isActive) {
                cont.resume(WatchZipOutcome(ok = false, summary = err))
            }
        }
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    companion object {
        private const val WATCH_PROBE_TIMEOUT_MS = 2_500L
        private const val WATCH_LOGCAT_LINES = 6000
    }
}
