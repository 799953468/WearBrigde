package com.alfred.wearbridge.presentation

import android.net.Uri
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkPushStatus
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.apk.WatchApkStageResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Manages WatchLink Data Layer commands, silent APK installation, and hooked watch-plugin APK push flows.
 */
internal class WatchPluginController(
    container: AppContainer,
    private val scope: CoroutineScope,
    private val emitEffect: (AppUiEffect) -> Unit,
) {
    private val watchPluginRepository = container.watchPluginRepository
    private val watchApkRepository = container.watchApkRepository

    private val _stagedWatchApk = MutableStateFlow<StagedWatchApk?>(null)
    private val _stagingWatchApk = MutableStateFlow(false)
    private var watchApkTimeoutJob: Job? = null

    val watchPluginState: StateFlow<WatchPluginUiState>
        get() = watchPluginRepository.state

    val watchApkInstallFlow: Flow<WatchApkInstallUiState> = combine(
        watchApkRepository.transferMode,
        _stagedWatchApk,
        _stagingWatchApk,
        watchApkRepository.status,
        watchPluginRepository.state,
    ) { mode, stagedApk, isStaging, status, pluginState ->
        val pluginChannelActive = (pluginState.connected && pluginState.securityError == null) ||
            (status.stage == WatchApkPushStage.SENDING && status.lastTransport == WatchApkTransport.WATCH_PLUGIN)
        val effectiveMode = WatchApkTransferMode.resolveEffective(
            preferredMode = mode,
            watchPluginChannelActive = pluginChannelActive,
        )
        status.toUiState(
            transferMode = effectiveMode,
            isTransferModeLocked = pluginChannelActive,
            stagedApk = stagedApk,
            isStaging = isStaging,
        )
    }

    fun initialWatchApkInstallState(): WatchApkInstallUiState {
        val status = watchApkRepository.status.value
        val pluginState = watchPluginRepository.state.value
        val pluginChannelActive = (pluginState.connected && pluginState.securityError == null) ||
            (status.stage == WatchApkPushStage.SENDING && status.lastTransport == WatchApkTransport.WATCH_PLUGIN)
        val effectiveMode = WatchApkTransferMode.resolveEffective(
            preferredMode = watchApkRepository.currentTransferMode(),
            watchPluginChannelActive = pluginChannelActive,
        )
        return status.toUiState(
            transferMode = effectiveMode,
            isTransferModeLocked = pluginChannelActive,
            stagedApk = null,
            isStaging = false,
        )
    }

    fun refreshWatchPlugin() {
        watchPluginRepository.refreshConnection()
    }

    fun runWatchPluginCommand(command: WatchPluginCommand, args: String) {
        val error = watchPluginRepository.sendCommand(command, args)
        if (error != null) emitMessage(error, isError = true)
    }

    fun silentInstallWatchApk(uri: Uri, downgrade: Boolean, grantAll: Boolean) {
        val error = watchPluginRepository.silentInstallApk(
            uri = uri,
            downgrade = downgrade,
            grantAll = grantAll,
        )
        if (error != null) emitMessage(error, isError = true)
    }

    fun clearWatchPluginResult() {
        watchPluginRepository.clearLastResult()
    }

    fun selectWatchApk(uri: Uri) {
        if (_stagingWatchApk.value || watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            return
        }
        _stagingWatchApk.value = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                watchApkRepository.stageApkFromUri(uri)
            }
            _stagingWatchApk.value = false
            when (result) {
                is WatchApkStageResult.Ready -> {
                    _stagedWatchApk.value = result.apk
                    emitMessage("已解析安装包：${result.apk.labelOrPackage}")
                }

                is WatchApkStageResult.Invalid -> {
                    emitMessage(result.reason, isError = true)
                }
            }
        }
    }

    fun clearSelectedWatchApk() {
        if (_stagingWatchApk.value) {
            return
        }
        _stagedWatchApk.value = null
        watchApkTimeoutJob?.cancel()
        watchApkTimeoutJob = null
        watchPluginRepository.cancelActiveApkUpload()
        scope.launch(Dispatchers.IO) {
            watchApkRepository.clearStagedCache()
        }
        if (watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            watchApkRepository.recordPluginResult(
                stage = WatchApkPushStage.IDLE,
                success = null,
                transport = WatchApkTransport.UNKNOWN,
                appName = null,
                packageName = null,
                fileName = null,
                detail = "已取消等待，可重新选择并推送",
            )
        }
    }

    fun setWatchApkTransferMode(mode: WatchApkTransferMode) {
        if (watchApkRepository.isWatchPluginChannelLocked()) {
            return
        }
        watchApkRepository.setTransferMode(mode)
    }

    fun pushSelectedWatchApk() {
        val staged = _stagedWatchApk.value
        if (staged == null) {
            emitMessage("请先选择一个本地安装包（.apk / .apkm / .apks / .xapk）", isError = true)
            return
        }
        if (_stagingWatchApk.value || watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            return
        }
        val mode = watchApkRepository.effectiveTransferMode()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                watchApkRepository.pushStagedApk(staged = staged, mode = mode)
            }
            emitMessage(result.message, isError = !result.ok)
            if (result.ok && result.needsHookAckTimeout) {
                scheduleWatchApkTimeout(staged)
            }
        }
    }

    fun scheduleWatchApkTimeout(staged: StagedWatchApk) {
        watchApkTimeoutJob?.cancel()
        val pushId = watchApkRepository.currentPushId()
        val dispatchedAt = watchApkRepository.currentStatus().lastAtMs
        watchApkTimeoutJob = scope.launch {
            delay(WATCH_APK_ACK_TIMEOUT_MS)
            val afterAck = watchApkRepository.currentStatus()
            val samePushAfterAck = pushId == null || watchApkRepository.currentPushId() == pushId
            if (afterAck.stage == WatchApkPushStage.SENDING &&
                samePushAfterAck &&
                afterAck.lastAtMs >= dispatchedAt &&
                !watchApkRepository.hasActivePluginClaim(pushId)
            ) {
                val msg = watchApkRepository.buildAckTimeoutMessage(pushId)
                watchApkRepository.recordPluginResult(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = afterAck.lastTransport,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    detail = msg,
                    pushId = pushId,
                )
                emitMessage(msg, isError = true)
                return@launch
            }

            delay(WATCH_APK_TIMEOUT_MS - WATCH_APK_ACK_TIMEOUT_MS)
            val current = watchApkRepository.currentStatus()
            val samePush = pushId == null || watchApkRepository.currentPushId() == pushId
            if (current.stage == WatchApkPushStage.SENDING && samePush && current.lastAtMs >= dispatchedAt) {
                val msg = "等待手表插件传输回传超时：请确认手表在线且在附近后重试"
                watchApkRepository.recordPluginResult(
                    stage = WatchApkPushStage.FAILED,
                    success = false,
                    transport = current.lastTransport,
                    appName = staged.displayName,
                    packageName = staged.packageName,
                    fileName = staged.stagedFileName,
                    detail = msg,
                    pushId = pushId,
                )
                emitMessage(msg, isError = true)
            }
        }
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    private fun WatchApkPushStatus.toUiState(
        transferMode: WatchApkTransferMode,
        isTransferModeLocked: Boolean,
        stagedApk: StagedWatchApk?,
        isStaging: Boolean,
    ): WatchApkInstallUiState = WatchApkInstallUiState(
        transferMode = transferMode,
        isTransferModeLocked = isTransferModeLocked,
        stagedApk = stagedApk,
        isStaging = isStaging,
        stage = stage,
        lastResultText = lastMessage.takeIf { it.isNotBlank() },
        lastTransport = lastTransport,
        lastAtMs = lastAtMs,
        lastSuccess = lastSuccess,
        uploadProgress = uploadProgress,
    )

    companion object {
        private const val WATCH_APK_ACK_TIMEOUT_MS = 10_000L
        private const val WATCH_APK_TIMEOUT_MS = 120_000L
    }
}
