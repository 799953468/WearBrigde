package com.alfred.wearbridge.presentation

import android.content.Context
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.AppContainer
import com.alfred.wearbridge.data.apk.WatchApkStageResult
import com.alfred.wearbridge.data.update.ApkVerificationResult
import com.alfred.wearbridge.data.update.UpdateChannel
import com.alfred.wearbridge.data.update.UpdateCheckResult
import com.alfred.wearbridge.data.update.UpdateDownloadResult
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.data.update.VersionComparator
import com.alfred.wearbridge.data.update.WatchPluginApkVerification
import com.alfred.wearbridge.data.update.WatchPluginUpdateCheckResult
import com.alfred.wearbridge.data.update.WatchPluginUpdateRepository
import com.alfred.wearbridge.data.update.WatchPluginVersionSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Manages companion app self-updates and watch plugin (`WearDirtyFrag-Release`)
 * check/download/verify/push lifecycles, including cooperative download cancellation.
 */
internal class UpdateFlowController(
    container: AppContainer,
    private val scope: CoroutineScope,
    private val emitEffect: (AppUiEffect) -> Unit,
    private val onWatchApkPushed: (StagedWatchApk) -> Unit,
) {
    private val updateRepository = container.updateRepository
    private val updateDownloader = container.updateDownloader
    private val updateInstaller = container.updateInstaller
    private val watchPluginRepository = container.watchPluginRepository
    private val watchPluginUpdateRepository = container.watchPluginUpdateRepository
    private val watchPluginUpdateDownloader = container.watchPluginUpdateDownloader
    private val watchApkRepository = container.watchApkRepository

    private val _update = MutableStateFlow(
        UpdateState(channel = updateRepository.currentChannel()),
    )
    val updateState: StateFlow<UpdateState> = _update.asStateFlow()

    private val _watchPluginUpdate = MutableStateFlow(
        watchPluginUpdateRepository.knownVersion().let { known ->
            WatchPluginUpdateState(
                installedVersion = known.version,
                versionSource = known.source,
            )
        },
    )
    val watchPluginUpdateState: StateFlow<WatchPluginUpdateState> = _watchPluginUpdate.asStateFlow()

    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var updateDownloadCancelFlag: AtomicBoolean = AtomicBoolean(false)
    private var pendingInstallAfterPermission: Boolean = false

    private var watchPluginCheckJob: Job? = null
    private var watchPluginInstallJob: Job? = null
    private var watchPluginDownloadCancelFlag: AtomicBoolean = AtomicBoolean(false)
    private var activeWatchPluginPush: ActiveWatchPluginPush? = null

    private data class ActiveWatchPluginPush(
        val tag: String,
        val version: String,
        val startedAtMs: Long,
    )

    init {
        maybeAutoCheckUpdate()
        observeWatchPluginVersion()
        observeWatchPluginPushStatus()
    }

    fun setUpdateChannel(channel: UpdateChannel) {
        if (_update.value.channel == channel) return
        updateRepository.setChannel(channel)
        updateCheckJob?.cancel()
        updateCheckJob = null
        cancelUpdateDownload(silent = true)
        _update.value = UpdateState(
            channel = channel,
            isChecking = false,
            available = null,
            statusMessage = null,
            dismissedBanner = false,
            download = UpdateDownloadState.Idle,
        )
        checkUpdate(manual = true, channel = channel)
        if (_watchPluginUpdate.value.hasChecked) {
            checkWatchPluginUpdate(manual = false, channel = channel)
        }
    }

    fun checkUpdate(
        manual: Boolean,
        channel: UpdateChannel = _update.value.channel,
    ) {
        if (_update.value.isChecking && updateCheckJob?.isActive == true) return
        _update.update {
            it.copy(
                channel = channel,
                isChecking = true,
                statusMessage = if (manual) "正在检查${channel.label}更新…" else it.statusMessage,
            )
        }
        updateCheckJob = scope.launch {
            val result = withContext(Dispatchers.IO) { updateRepository.check(channel = channel) }
            // Ignore stale result if the user switched channels while the request was in flight.
            if (_update.value.channel != channel) return@launch
            updateRepository.markChecked()
            when (result) {
                is UpdateCheckResult.Available -> {
                    val info = result.info
                    val currentDownload = _update.value.download
                    val nextDownload = when {
                        currentDownload is UpdateDownloadState.Downloading && currentDownload.tag == info.tag ->
                            currentDownload

                        else -> {
                            if (currentDownload is UpdateDownloadState.Downloading) {
                                cancelUpdateDownload(silent = true)
                            }
                            withContext(Dispatchers.IO) { resolveCachedDownloadState(info) }
                        }
                    }
                    _update.value = UpdateState(
                        channel = channel,
                        isChecking = false,
                        available = info,
                        statusMessage = null,
                        dismissedBanner = false,
                        download = nextDownload,
                    )
                    if (manual) {
                        val badge = if (info.isPrerelease) "测试版 " else ""
                        emitMessage("发现新版本 ${badge}${info.tag}")
                    }
                }

                UpdateCheckResult.UpToDate -> {
                    cancelUpdateDownload(silent = true)
                    _update.update {
                        it.copy(
                            channel = channel,
                            isChecking = false,
                            available = null,
                            statusMessage = "${channel.label}已是最新版本",
                            download = UpdateDownloadState.Idle,
                        )
                    }
                    if (manual) emitMessage("${channel.label}已是最新版本 ${BuildConfig.VERSION_NAME}")
                }

                is UpdateCheckResult.Failed -> {
                    val statusText = "检查失败：${result.message}"
                    _update.update {
                        it.copy(
                            channel = channel,
                            isChecking = false,
                            statusMessage = statusText,
                        )
                    }
                    if (manual) emitMessage(statusText, isError = true)
                }
            }
        }
    }

    fun downloadUpdate(forceRedownload: Boolean) {
        val info = _update.value.available ?: return
        val currentDownload = _update.value.download
        if (!forceRedownload &&
            currentDownload is UpdateDownloadState.Downloading &&
            currentDownload.tag == info.tag &&
            updateDownloadJob?.isActive == true
        ) {
            return
        }

        cancelUpdateDownload(silent = true)
        pendingInstallAfterPermission = false

        val cancelFlag = AtomicBoolean(false)
        updateDownloadCancelFlag = cancelFlag
        _update.update {
            it.copy(
                download = UpdateDownloadState.Downloading(
                    tag = info.tag,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSizeBytes ?: -1L,
                    bytesPerSecond = 0L,
                ),
            )
        }

        updateDownloadJob = scope.launch {
            if (forceRedownload) {
                withContext(Dispatchers.IO) { updateDownloader.clearApkForTag(info.tag) }
            } else {
                val cachedState = withContext(Dispatchers.IO) { resolveCachedDownloadState(info) }
                if (cachedState is UpdateDownloadState.ReadyToInstall) {
                    if (_update.value.available?.tag == info.tag) {
                        _update.update { it.copy(download = cachedState) }
                        launchInstallOrRequestPermission(File(cachedState.filePath), info.tag)
                    }
                    return@launch
                }
            }

            val result = withContext(Dispatchers.IO) {
                updateDownloader.download(
                    info = info,
                    isCancelled = { cancelFlag.get() || !isActive },
                    onProgress = { downloaded, total, bytesPerSecond ->
                        if (!cancelFlag.get()) {
                            _update.update { state ->
                                if (state.available?.tag != info.tag) return@update state
                                state.copy(
                                    download = UpdateDownloadState.Downloading(
                                        tag = info.tag,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        bytesPerSecond = bytesPerSecond,
                                    ),
                                )
                            }
                        }
                    },
                )
            }

            if (_update.value.available?.tag != info.tag) return@launch

            when (result) {
                is UpdateDownloadResult.Success -> {
                    val verification = withContext(Dispatchers.IO) {
                        updateInstaller.verifyApk(result.file)
                    }
                    when (verification) {
                        is ApkVerificationResult.Valid -> {
                            val canInstall = updateInstaller.canRequestPackageInstalls()
                            _update.update {
                                it.copy(
                                    download = UpdateDownloadState.ReadyToInstall(
                                        tag = info.tag,
                                        filePath = result.file.absolutePath,
                                        fileSizeBytes = result.fileSizeBytes,
                                        needsInstallPermission = !canInstall,
                                    ),
                                )
                            }
                            launchInstallOrRequestPermission(result.file, info.tag)
                        }

                        is ApkVerificationResult.Invalid -> {
                            withContext(Dispatchers.IO) { result.file.delete() }
                            _update.update {
                                it.copy(download = UpdateDownloadState.Failed(info.tag, verification.reason))
                            }
                            emitMessage(verification.reason, isError = true)
                        }
                    }
                }

                UpdateDownloadResult.Cancelled -> {
                    _update.update { state ->
                        if (state.download is UpdateDownloadState.Downloading) {
                            state.copy(download = UpdateDownloadState.Idle)
                        } else {
                            state
                        }
                    }
                }

                is UpdateDownloadResult.Failed -> {
                    _update.update {
                        it.copy(download = UpdateDownloadState.Failed(info.tag, result.message))
                    }
                    emitMessage("下载失败：${result.message}", isError = true)
                }
            }
        }
    }

    fun cancelUpdateDownload(silent: Boolean = false) {
        updateDownloadCancelFlag.set(true)
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        pendingInstallAfterPermission = false
        val wasDownloading = _update.value.download is UpdateDownloadState.Downloading
        if (wasDownloading) {
            _update.update { it.copy(download = UpdateDownloadState.Idle) }
            if (!silent) emitMessage("已取消下载更新")
        }
    }

    fun installDownloadedUpdate() {
        val ready = _update.value.download as? UpdateDownloadState.ReadyToInstall ?: return
        val file = File(ready.filePath)
        if (!file.isFile) {
            _update.update {
                it.copy(download = UpdateDownloadState.Failed(ready.tag, "安装包已被清理，请重新下载"))
            }
            emitMessage("安装包不存在，请重新下载", isError = true)
            return
        }
        launchInstallOrRequestPermission(file, ready.tag)
    }

    fun dismissUpdateBanner() {
        _update.update { it.copy(dismissedBanner = true) }
    }

    fun syncInstallPermissionOnResume() {
        val ready = _update.value.download as? UpdateDownloadState.ReadyToInstall ?: return
        val canInstall = updateInstaller.canRequestPackageInstalls()
        if (ready.needsInstallPermission != !canInstall) {
            _update.update { state ->
                val cur = state.download
                if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == ready.tag) {
                    state.copy(download = cur.copy(needsInstallPermission = !canInstall))
                } else {
                    state
                }
            }
        }
        if (pendingInstallAfterPermission) {
            pendingInstallAfterPermission = false
            if (canInstall) {
                val file = File(ready.filePath)
                if (file.isFile) {
                    emitIntent("无法拉起系统安装器") { ctx ->
                        updateInstaller.launchInstaller(ctx, file)
                    }
                }
            }
        }
    }

    fun checkWatchPluginUpdate(
        manual: Boolean,
        channel: UpdateChannel = _update.value.channel,
    ) {
        if (_watchPluginUpdate.value.isChecking && watchPluginCheckJob?.isActive == true) return
        _watchPluginUpdate.update {
            it.copy(
                isChecking = true,
                statusMessage = if (manual) "正在检测手表插件更新…" else it.statusMessage,
            )
        }
        watchPluginCheckJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                watchPluginUpdateRepository.check(channel = channel)
            }
            watchPluginUpdateRepository.markChecked()
            when (result) {
                is WatchPluginUpdateCheckResult.Resolved -> {
                    val latest = result.latest
                    val currentPhase = _watchPluginUpdate.value.installPhase
                    val nextPhase = when {
                        currentPhase is WatchPluginInstallPhase.Downloading && currentPhase.tag == latest.tag ->
                            currentPhase

                        currentPhase is WatchPluginInstallPhase.Pushing && currentPhase.tag == latest.tag ->
                            currentPhase

                        currentPhase is WatchPluginInstallPhase.Pushed && currentPhase.tag == latest.tag ->
                            currentPhase

                        else -> withContext(Dispatchers.IO) {
                            resolveCachedWatchPluginPhase(latest)
                        }
                    }
                    val statusText = formatWatchPluginUpdateStatus(
                        latest = latest,
                        installedVersion = result.installedVersion,
                        hasUpdate = result.hasUpdate,
                    )
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            installedVersion = result.installedVersion,
                            versionSource = result.versionSource,
                            latestRelease = latest,
                            hasUpdate = result.hasUpdate,
                            usedPrereleaseFallback = result.usedPrereleaseFallback,
                            statusMessage = statusText,
                            installPhase = nextPhase,
                        )
                    }
                    if (manual) emitMessage(statusText)
                }

                WatchPluginUpdateCheckResult.NoReleaseFound -> {
                    val msg = "手表插件仓库暂无已发布版本"
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            latestRelease = null,
                            hasUpdate = false,
                            usedPrereleaseFallback = false,
                            statusMessage = msg,
                        )
                    }
                    if (manual) emitMessage(msg)
                }

                is WatchPluginUpdateCheckResult.Failed -> {
                    val msg = "手表插件检测失败：${result.message}"
                    _watchPluginUpdate.update {
                        it.copy(
                            isChecking = false,
                            hasChecked = true,
                            statusMessage = msg,
                        )
                    }
                    if (manual) emitMessage(msg, isError = true)
                }
            }
        }
    }

    fun installWatchPluginUpdate(forceRedownload: Boolean) {
        if (watchApkRepository.currentStatus().stage == WatchApkPushStage.SENDING) {
            emitMessage("当前正在向手表推送安装包，请等待完成", isError = true)
            return
        }
        val currentPhase = _watchPluginUpdate.value.installPhase
        if (!forceRedownload &&
            (currentPhase is WatchPluginInstallPhase.Downloading ||
                currentPhase is WatchPluginInstallPhase.Verifying ||
                currentPhase is WatchPluginInstallPhase.Pushing) &&
            watchPluginInstallJob?.isActive == true
        ) {
            return
        }

        cancelWatchPluginDownload(silent = true)
        val cancelFlag = AtomicBoolean(false)
        watchPluginDownloadCancelFlag = cancelFlag

        watchPluginInstallJob = scope.launch {
            val info = _watchPluginUpdate.value.latestRelease ?: run {
                _watchPluginUpdate.update {
                    it.copy(isChecking = true, statusMessage = "正在获取手表插件最新版本…")
                }
                val checked = withContext(Dispatchers.IO) {
                    watchPluginUpdateRepository.check(channel = _update.value.channel)
                }
                watchPluginUpdateRepository.markChecked()
                when (checked) {
                    is WatchPluginUpdateCheckResult.Resolved -> {
                        val statusText = formatWatchPluginUpdateStatus(
                            latest = checked.latest,
                            installedVersion = checked.installedVersion,
                            hasUpdate = checked.hasUpdate,
                        )
                        _watchPluginUpdate.update {
                            it.copy(
                                isChecking = false,
                                hasChecked = true,
                                installedVersion = checked.installedVersion,
                                versionSource = checked.versionSource,
                                latestRelease = checked.latest,
                                hasUpdate = checked.hasUpdate,
                                usedPrereleaseFallback = checked.usedPrereleaseFallback,
                                statusMessage = statusText,
                            )
                        }
                        checked.latest
                    }

                    WatchPluginUpdateCheckResult.NoReleaseFound -> {
                        val msg = "手表插件仓库暂无可安装版本"
                        _watchPluginUpdate.update {
                            it.copy(isChecking = false, hasChecked = true, statusMessage = msg)
                        }
                        emitMessage(msg, isError = true)
                        return@launch
                    }

                    is WatchPluginUpdateCheckResult.Failed -> {
                        val msg = "获取手表插件版本失败：${checked.message}"
                        _watchPluginUpdate.update {
                            it.copy(isChecking = false, hasChecked = true, statusMessage = msg)
                        }
                        emitMessage(msg, isError = true)
                        return@launch
                    }
                }
            }

            if (forceRedownload) {
                withContext(Dispatchers.IO) { watchPluginUpdateDownloader.clearApkForTag(info.tag) }
            } else {
                val cached = withContext(Dispatchers.IO) {
                    watchPluginUpdateDownloader.findCachedApk(info)?.takeIf { file ->
                        WatchPluginUpdateRepository.verifyDownloadedApk(file, info) is WatchPluginApkVerification.Valid
                    }
                }
                if (cached != null) {
                    stageAndPushWatchPlugin(cached, info)
                    return@launch
                }
            }

            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Downloading(
                        tag = info.tag,
                        downloadedBytes = 0L,
                        totalBytes = info.apkSizeBytes ?: -1L,
                        bytesPerSecond = 0L,
                    ),
                )
            }

            val downloadResult = withContext(Dispatchers.IO) {
                watchPluginUpdateDownloader.download(
                    info = info,
                    isCancelled = { cancelFlag.get() || !isActive },
                    onProgress = { downloaded, total, bytesPerSecond ->
                        if (!cancelFlag.get()) {
                            _watchPluginUpdate.update { state ->
                                state.copy(
                                    installPhase = WatchPluginInstallPhase.Downloading(
                                        tag = info.tag,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        bytesPerSecond = bytesPerSecond,
                                    ),
                                )
                            }
                        }
                    },
                )
            }

            when (downloadResult) {
                is UpdateDownloadResult.Success -> {
                    _watchPluginUpdate.update {
                        it.copy(installPhase = WatchPluginInstallPhase.Verifying(info.tag))
                    }
                    val verification = withContext(Dispatchers.IO) {
                        WatchPluginUpdateRepository.verifyDownloadedApk(downloadResult.file, info)
                    }
                    when (verification) {
                        WatchPluginApkVerification.Valid -> {
                            stageAndPushWatchPlugin(downloadResult.file, info)
                        }

                        is WatchPluginApkVerification.Invalid -> {
                            withContext(Dispatchers.IO) { downloadResult.file.delete() }
                            _watchPluginUpdate.update {
                                it.copy(
                                    installPhase = WatchPluginInstallPhase.Failed(
                                        tag = info.tag,
                                        message = verification.reason,
                                    ),
                                )
                            }
                            emitMessage(verification.reason, isError = true)
                        }
                    }
                }

                UpdateDownloadResult.Cancelled -> {
                    _watchPluginUpdate.update { state ->
                        if (state.installPhase is WatchPluginInstallPhase.Downloading) {
                            state.copy(installPhase = WatchPluginInstallPhase.Idle)
                        } else {
                            state
                        }
                    }
                }

                is UpdateDownloadResult.Failed -> {
                    _watchPluginUpdate.update {
                        it.copy(
                            installPhase = WatchPluginInstallPhase.Failed(
                                tag = info.tag,
                                message = downloadResult.message,
                            ),
                        )
                    }
                    emitMessage("手表插件下载失败：${downloadResult.message}", isError = true)
                }
            }
        }
    }

    fun cancelWatchPluginDownload(silent: Boolean = false) {
        watchPluginDownloadCancelFlag.set(true)
        watchPluginInstallJob?.cancel()
        watchPluginInstallJob = null
        val wasDownloading = _watchPluginUpdate.value.installPhase is WatchPluginInstallPhase.Downloading
        if (wasDownloading) {
            _watchPluginUpdate.update { it.copy(installPhase = WatchPluginInstallPhase.Idle) }
            if (!silent) emitMessage("已取消下载手表插件")
        }
    }

    /** Flips both cooperative download cancel flags and cancels active download jobs on teardown. */
    fun cancelAllDownloads() {
        updateDownloadCancelFlag.set(true)
        watchPluginDownloadCancelFlag.set(true)
        updateCheckJob?.cancel()
        updateCheckJob = null
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        watchPluginCheckJob?.cancel()
        watchPluginCheckJob = null
        watchPluginInstallJob?.cancel()
        watchPluginInstallJob = null
        pendingInstallAfterPermission = false
    }

    private fun maybeAutoCheckUpdate() {
        if (!updateRepository.shouldAutoCheck()) return
        checkUpdate(manual = false)
    }

    private fun resolveCachedDownloadState(info: UpdateInfo): UpdateDownloadState {
        val cached = updateDownloader.findCachedApk(info) ?: return UpdateDownloadState.Idle
        return when (updateInstaller.verifyApk(cached)) {
            is ApkVerificationResult.Valid -> UpdateDownloadState.ReadyToInstall(
                tag = info.tag,
                filePath = cached.absolutePath,
                fileSizeBytes = cached.length(),
                needsInstallPermission = !updateInstaller.canRequestPackageInstalls(),
            )

            is ApkVerificationResult.Invalid -> {
                cached.delete()
                UpdateDownloadState.Idle
            }
        }
    }

    private fun launchInstallOrRequestPermission(file: File, tag: String) {
        if (!updateInstaller.canRequestPackageInstalls()) {
            pendingInstallAfterPermission = true
            _update.update { state ->
                val cur = state.download
                if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == tag) {
                    state.copy(download = cur.copy(needsInstallPermission = true))
                } else {
                    state
                }
            }
            emitMessage("请允许 WearBridge 安装未知应用，授权后返回即可安装")
            emitIntent("无法打开「安装未知应用」权限设置") { ctx ->
                updateInstaller.openUnknownSourcesSettings(ctx)
            }
            return
        }
        pendingInstallAfterPermission = false
        _update.update { state ->
            val cur = state.download
            if (cur is UpdateDownloadState.ReadyToInstall && cur.tag == tag && cur.needsInstallPermission) {
                state.copy(download = cur.copy(needsInstallPermission = false))
            } else {
                state
            }
        }
        emitIntent("无法拉起系统安装器") { ctx ->
            updateInstaller.launchInstaller(ctx, file)
        }
    }

    private fun observeWatchPluginVersion() {
        scope.launch {
            watchPluginRepository.state.collect { pluginState ->
                val reported = VersionComparator.normalizeVersion(pluginState.appVersion)
                if (reported.isEmpty()) return@collect
                watchPluginUpdateRepository.recordLiveWatchVersion(reported)
                _watchPluginUpdate.update { current ->
                    val latest = current.latestRelease
                    val hasUpdate = latest == null || VersionComparator.isNewer(latest.version, reported)
                    val statusMessage = if (latest != null) {
                        formatWatchPluginUpdateStatus(
                            latest = latest,
                            installedVersion = reported,
                            hasUpdate = hasUpdate,
                        )
                    } else {
                        current.statusMessage
                    }
                    current.copy(
                        installedVersion = reported,
                        versionSource = WatchPluginVersionSource.LIVE_WATCH,
                        hasUpdate = latest != null && hasUpdate,
                        statusMessage = statusMessage,
                    )
                }
            }
        }
    }

    private fun observeWatchPluginPushStatus() {
        scope.launch {
            watchApkRepository.status.collect { status ->
                val activePush = activeWatchPluginPush ?: return@collect
                if (status.lastAtMs > 0L && status.lastAtMs < activePush.startedAtMs) {
                    return@collect
                }
                when (status.stage) {
                    WatchApkPushStage.SENDING -> {
                        _watchPluginUpdate.update { current ->
                            current.copy(
                                installPhase = WatchPluginInstallPhase.Pushing(
                                    tag = activePush.tag,
                                    transport = status.lastTransport,
                                    detail = status.lastMessage.ifBlank { "正在向手表推送手表插件 ${activePush.tag}…" },
                                    progress = status.uploadProgress,
                                ),
                            )
                        }
                    }

                    WatchApkPushStage.SENT -> {
                        if (status.lastSuccess == true) {
                            activeWatchPluginPush = null
                            watchPluginUpdateRepository.recordPushedVersion(activePush.version)
                            val known = watchPluginUpdateRepository.knownVersion()
                            val detail = status.lastMessage.ifBlank {
                                "手表插件 ${activePush.tag} 已推送至手表，请在手表屏幕点击「安装」确认"
                            }
                            _watchPluginUpdate.update { current ->
                                val latest = current.latestRelease
                                val hasUpdate = latest != null && (
                                    known.version == null ||
                                        VersionComparator.isNewer(latest.version, known.version)
                                    )
                                current.copy(
                                    installedVersion = known.version,
                                    versionSource = known.source,
                                    hasUpdate = hasUpdate,
                                    statusMessage = if (latest != null) {
                                        formatWatchPluginUpdateStatus(
                                            latest = latest,
                                            installedVersion = known.version,
                                            hasUpdate = hasUpdate,
                                        )
                                    } else {
                                        current.statusMessage
                                    },
                                    installPhase = WatchPluginInstallPhase.Pushed(
                                        tag = activePush.tag,
                                        detail = detail,
                                        pushedAtMs = status.lastAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                                    ),
                                )
                            }
                            emitMessage(detail)
                        }
                    }

                    WatchApkPushStage.FAILED -> {
                        activeWatchPluginPush = null
                        val reason = status.lastMessage.ifBlank { "推送手表插件到手表失败" }
                        _watchPluginUpdate.update { current ->
                            current.copy(
                                installPhase = WatchPluginInstallPhase.Failed(
                                    tag = activePush.tag,
                                    message = reason,
                                    canRetryPushOnly = true,
                                ),
                            )
                        }
                    }

                    WatchApkPushStage.IDLE -> {
                        activeWatchPluginPush = null
                        _watchPluginUpdate.update { current ->
                            if (current.installPhase is WatchPluginInstallPhase.Pushing) {
                                current.copy(installPhase = WatchPluginInstallPhase.Idle)
                            } else {
                                current
                            }
                        }
                    }

                    WatchApkPushStage.STAGING -> Unit
                }
            }
        }
    }

    private fun resolveCachedWatchPluginPhase(info: UpdateInfo): WatchPluginInstallPhase {
        val cached = watchPluginUpdateDownloader.findCachedApk(info) ?: return WatchPluginInstallPhase.Idle
        return when (WatchPluginUpdateRepository.verifyDownloadedApk(cached, info)) {
            WatchPluginApkVerification.Valid -> WatchPluginInstallPhase.ReadyToPush(
                tag = info.tag,
                filePath = cached.absolutePath,
                fileSizeBytes = cached.length(),
            )

            is WatchPluginApkVerification.Invalid -> {
                cached.delete()
                WatchPluginInstallPhase.Idle
            }
        }
    }

    private suspend fun stageAndPushWatchPlugin(apkFile: File, info: UpdateInfo) {
        val preferredName = info.apkFileName?.takeIf { it.isNotBlank() }
            ?: UpdateDownloader.apkFileNameForTag(
                tag = info.tag,
                filePrefix = UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX,
            )
        val stageResult = withContext(Dispatchers.IO) {
            watchApkRepository.stageApkFromFile(apkFile, preferredFileName = preferredName)
        }
        val staged = when (stageResult) {
            is WatchApkStageResult.Ready -> stageResult.apk
            is WatchApkStageResult.Invalid -> {
                _watchPluginUpdate.update {
                    it.copy(
                        installPhase = WatchPluginInstallPhase.Failed(
                            tag = info.tag,
                            message = stageResult.reason,
                        ),
                    )
                }
                emitMessage(stageResult.reason, isError = true)
                return
            }
        }

        if (staged.packageName != PackageNames.MODULE) {
            val reason = "手表插件应用标识不匹配（${staged.packageName}）"
            withContext(Dispatchers.IO) { apkFile.delete() }
            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Failed(
                        tag = info.tag,
                        message = reason,
                    ),
                )
            }
            emitMessage(reason, isError = true)
            return
        }

        val mode = watchApkRepository.effectiveTransferMode()
        val pushStartedAt = System.currentTimeMillis()
        activeWatchPluginPush = ActiveWatchPluginPush(
            tag = info.tag,
            version = info.version,
            startedAtMs = pushStartedAt,
        )
        _watchPluginUpdate.update {
            it.copy(
                installPhase = WatchPluginInstallPhase.Pushing(
                    tag = info.tag,
                    transport = mode.initialTransport,
                    detail = if (mode.usesWatchPluginChannel) {
                        "正在通过手表插件传输 ${info.tag}…"
                    } else {
                        "正在向手表插件下发 ${info.tag}…"
                    },
                    progress = if (mode.usesWatchPluginChannel) 0f else null,
                ),
            )
        }

        val pushResult = withContext(Dispatchers.IO) {
            watchApkRepository.pushStagedApk(staged = staged, mode = mode)
        }
        emitMessage(pushResult.message, isError = !pushResult.ok)
        if (pushResult.ok) {
            if (pushResult.needsHookAckTimeout) {
                onWatchApkPushed(staged)
            }
        } else {
            activeWatchPluginPush = null
            _watchPluginUpdate.update {
                it.copy(
                    installPhase = WatchPluginInstallPhase.Failed(
                        tag = info.tag,
                        message = pushResult.message,
                        canRetryPushOnly = true,
                    ),
                )
            }
        }
    }

    private fun formatWatchPluginUpdateStatus(
        latest: UpdateInfo,
        installedVersion: String?,
        hasUpdate: Boolean,
    ): String = when {
        installedVersion == null -> {
            val badge = if (latest.isPrerelease) "测试版 " else ""
            "最新版本 ${badge}${latest.tag}，可直接下载并安装到手表"
        }

        hasUpdate -> {
            val badge = if (latest.isPrerelease) "测试版 " else ""
            "发现手表插件更新 ${badge}${latest.tag}（当前 v$installedVersion）"
        }

        else -> "手表插件已是最新版本（v$installedVersion）"
    }

    private fun emitMessage(message: String, isError: Boolean = false) {
        emitEffect(AppUiEffect.ShowMessage(message = message, isError = isError))
    }

    private fun emitIntent(fallbackMessage: String, launcher: (Context) -> Boolean) {
        emitEffect(AppUiEffect.LaunchIntent(action = launcher, fallbackMessage = fallbackMessage))
    }
}
