package com.alfred.wearbridge.data.update

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/** Outcome of verifying a locally downloaded APK archive before handing it to Android's installer. */
sealed interface ApkVerificationResult {
    data class Valid(
        val versionName: String?,
        val versionCode: Long,
    ) : ApkVerificationResult

    data class Invalid(val reason: String) : ApkVerificationResult
}

/**
 * Verifies locally downloaded WearBridge APKs and launches Android's system package installer via
 * [FileProvider], guiding the user to grant unknown-sources install permission when needed.
 */
class UpdateInstaller(
    private val appContext: Context,
) {
    fun canRequestPackageInstalls(): Boolean = try {
        appContext.packageManager.canRequestPackageInstalls()
    } catch (_: Throwable) {
        false
    }

    fun verifyApk(apkFile: File): ApkVerificationResult {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return ApkVerificationResult.Invalid("安装包不存在，请重新下载")
        }
        if (!UpdateDownloader.hasZipHeader(apkFile)) {
            return ApkVerificationResult.Invalid("安装包格式无效，请重新下载")
        }
        val info = try {
            appContext.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } catch (_: Throwable) {
            null
        } ?: return ApkVerificationResult.Invalid("安装包解析失败，文件可能已损坏")

        if (info.packageName != appContext.packageName) {
            return ApkVerificationResult.Invalid("安装包应用标识不匹配（${info.packageName}）")
        }
        return ApkVerificationResult.Valid(
            versionName = info.versionName,
            versionCode = info.longVersionCode,
        )
    }

    fun openUnknownSourcesSettings(context: Context = appContext): Boolean {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun launchInstaller(context: Context = appContext, apkFile: File): Boolean {
        if (!apkFile.isFile) return false
        return try {
            val authority = "${context.packageName}.fileprovider"
            val uri = FileProvider.getUriForFile(context, authority, apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, APK_MIME_TYPE)
                clipData = ClipData.newRawUri(apkFile.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
