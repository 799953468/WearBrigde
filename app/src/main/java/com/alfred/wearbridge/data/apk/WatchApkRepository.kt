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
import com.alfred.wearbridge.core.contract.BridgeActions
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.data.telemetry.EventLogStore
import com.alfred.wearbridge.data.update.UpdateDownloader
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

/** Outcome of staging a user-selected APK URI into WearBridge's FileProvider cache. */
sealed interface WatchApkStageResult {
    data class Ready(val apk: StagedWatchApk) : WatchApkStageResult
    data class Invalid(val reason: String) : WatchApkStageResult
}

/** Outcome of dispatching a staged APK to the hooked Galaxy Watch plugin. */
data class WatchApkPushTriggerResult(
    val ok: Boolean,
    val message: String,
)

/**
 * Companion-side repository that stages a user-selected local `.apk` file into WearBridge's
 * `FileProvider` cache (`cacheDir/watch_apks/`), parses its archive metadata, grants temporary
 * URI read permission to installed Galaxy Watch plugins, and dispatches [BridgeActions.WATCH_APK_PUSH].
 */
class WatchApkRepository(
    private val context: Context? = null,
    private val eventLogStore: EventLogStore? = null,
    prefsOverride: SharedPreferences? = null,
    private val installedPluginFinder: (() -> List<String>)? = null,
    private val broadcastSender: ((String, StagedWatchApk, WatchApkTransferMode) -> Boolean)? = null,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: requireNotNull(context) { "Either context or prefsOverride must be provided" }
            .applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _status = MutableStateFlow(loadStatus())
    val status: StateFlow<WatchApkPushStatus> = _status.asStateFlow()

    private val _transferMode = MutableStateFlow(loadTransferMode())
    val transferMode: StateFlow<WatchApkTransferMode> = _transferMode.asStateFlow()

    fun currentStatus(): WatchApkPushStatus = _status.value

    fun currentTransferMode(): WatchApkTransferMode = _transferMode.value

    fun setTransferMode(mode: WatchApkTransferMode) {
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
                    input.copyTo(output, bufferSize = 32 * 1024).also { output.flush() }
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
                    input.copyTo(output, bufferSize = 32 * 1024).also { output.flush() }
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
            return WatchApkStageResult.Invalid("文件格式无效，请选择标准 .apk 安装包")
        }

        val pm = ctx.packageManager
        val archiveInfo = parseArchiveInfo(pm, tempFile)
        if (archiveInfo == null || archiveInfo.packageName.isNullOrBlank()) {
            tempFile.delete()
            return WatchApkStageResult.Invalid("APK 解析失败，文件可能已损坏或并非有效安装包")
        }

        val pkgName = archiveInfo.packageName.orEmpty()
        val versionName = archiveInfo.versionName?.trim().orEmpty()
        val versionCode = archiveInfo.longVersionCode
        val appLabel = resolveAppLabel(pm, archiveInfo, tempFile).ifBlank { pkgName }
        val safeFileName = WatchApkFileNamePolicy.sanitizeFileName(rawDisplayName, pkgName)

        // Keep only the latest staged APK in cacheDir/watch_apks/.
        stageDir.listFiles()?.forEach { existing ->
            if (existing.absolutePath != tempFile.absolutePath) {
                existing.delete()
            }
        }

        val finalFile = File(stageDir, safeFileName)
        if (finalFile.exists()) finalFile.delete()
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
     * Dispatches [staged] to installed Galaxy Watch plugin package(s) via [BridgeActions.WATCH_APK_PUSH].
     * Must run off the main thread.
     */
    fun pushStagedApk(
        staged: StagedWatchApk,
        mode: WatchApkTransferMode = _transferMode.value,
    ): WatchApkPushTriggerResult {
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
            return WatchApkPushTriggerResult(ok = false, message = message)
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
                return WatchApkPushTriggerResult(ok = false, message = message)
            }
        }

        var sentCount = 0
        for (pluginPkg in targetPlugins) {
            val ok = if (broadcastSender != null) {
                broadcastSender.invoke(pluginPkg, staged, mode)
            } else {
                sendExplicitPushBroadcast(pluginPkg, staged, mode)
            }
            if (ok) sentCount++
        }

        return if (sentCount > 0) {
            val transport = if (mode.preferWifiDirect) {
                WatchApkTransport.WIFI_DIRECT
            } else {
                WatchApkTransport.BLUETOOTH
            }
            val message = "已向手表插件下发「${staged.labelOrPackage}」，正在等待插件开始传输…"
            recordOutcome(
                stage = WatchApkPushStage.SENDING,
                success = null,
                transport = transport,
                appName = staged.displayName,
                packageName = staged.packageName,
                fileName = staged.stagedFileName,
                message = message,
            )
            WatchApkPushTriggerResult(ok = true, message = message)
        } else {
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
            WatchApkPushTriggerResult(ok = false, message = message)
        }
    }

    /** Records progress or completion reported by [WatchApkInstallHook] via [BridgeActions.WATCH_APK_INSTALL_RESULT]. */
    fun recordPluginResult(
        stage: WatchApkPushStage,
        success: Boolean?,
        transport: WatchApkTransport,
        appName: String?,
        packageName: String?,
        fileName: String?,
        detail: String?,
        timeMs: Long = nowMs(),
    ) {
        val current = _status.value
        val resolvedApp = appName?.takeIf { it.isNotBlank() } ?: current.lastAppName
        val resolvedPkg = packageName?.takeIf { it.isNotBlank() } ?: current.lastPackageName
        val resolvedFile = fileName?.takeIf { it.isNotBlank() } ?: current.lastFileName
        val resolvedTransport = if (transport != WatchApkTransport.UNKNOWN) transport else current.lastTransport
        val label = resolvedApp.ifBlank { resolvedPkg.ifBlank { resolvedFile } }
        val resolvedMessage = detail?.takeIf { it.isNotBlank() } ?: when (stage) {
            WatchApkPushStage.SENT -> "「$label」已推送至手表，请在手表屏幕点击「安装」确认"
            WatchApkPushStage.FAILED -> "推送「$label」到手表失败"
            WatchApkPushStage.SENDING -> "正在向手表推送「$label」…"
            else -> current.lastMessage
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
                putExtra(BridgeActions.EXTRA_TIME, nowMs())
            }
            ctx.sendBroadcast(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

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

    private fun loadTransferMode(): WatchApkTransferMode =
        WatchApkTransferMode.fromName(prefs.getString(KEY_TRANSFER_MODE, null))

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
    }
}
