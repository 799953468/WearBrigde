package com.alfred.wearbridge.data.update

import android.content.Context
import com.alfred.wearbridge.BuildConfig
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/** Live state of an in-app APK update download and install lifecycle. */
sealed interface UpdateDownloadState {
    /** No active or completed download for the current update. */
    data object Idle : UpdateDownloadState

    /** Actively streaming the APK directly inside the app. */
    data class Downloading(
        val tag: String,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val bytesPerSecond: Long = 0L,
    ) : UpdateDownloadState {
        /** Normalized progress in `0f..1f`, or `null` when total size is unknown. */
        val progress: Float?
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }

        /** Integer percentage in `0..100`, or `null` when total size is unknown. */
        val percent: Int?
            get() = progress?.let { (it * 100f).toInt().coerceIn(0, 100) }
    }

    /** APK downloaded and verified locally, ready to invoke Android's package installer. */
    data class ReadyToInstall(
        val tag: String,
        val filePath: String,
        val fileSizeBytes: Long,
        val needsInstallPermission: Boolean = false,
    ) : UpdateDownloadState

    /** Download failed with a human-readable message (retryable in-app). */
    data class Failed(
        val tag: String,
        val message: String,
    ) : UpdateDownloadState
}

/** Terminal outcome of a single [UpdateDownloader.download] invocation. */
sealed interface UpdateDownloadResult {
    data class Success(val file: File, val fileSizeBytes: Long) : UpdateDownloadResult
    data object Cancelled : UpdateDownloadResult
    data class Failed(val message: String) : UpdateDownloadResult
}

/**
 * Streams WearBridge release APKs directly into app-private cache storage with redirect handling,
 * progress throttling, cancellation cleanup, size verification, and ZIP/APK header validation.
 *
 * Pure JVM-testable when constructed directly with an [updatesDir].
 */
class UpdateDownloader(
    private val updatesDir: File,
    private val userAgent: String = "WearBridge/${BuildConfig.VERSION_NAME}",
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val filePrefix: String = DEFAULT_FILE_PREFIX,
) {
    constructor(
        context: Context,
        dirName: String = UPDATES_DIR_NAME,
        filePrefix: String = DEFAULT_FILE_PREFIX,
    ) : this(
        updatesDir = File(context.applicationContext.cacheDir, dirName),
        filePrefix = filePrefix,
    )

    fun apkFileForTag(tag: String): File = File(updatesDir, apkFileNameForTag(tag, filePrefix))

    /**
     * Returns an already-downloaded APK for [info] if present, valid ZIP/APK magic, and matching
     * the expected byte size (when known).
     */
    fun findCachedApk(info: UpdateInfo): File? {
        val file = apkFileForTag(info.tag)
        if (!file.isFile) return null
        val size = file.length()
        if (size <= 0L) return null
        val expected = info.apkSizeBytes
        if (expected != null && expected > 0L && size != expected) return null
        if (!hasZipHeader(file)) return null
        if (!matchesExpectedSha256(file, info.apkSha256)) {
            file.delete()
            return null
        }
        return file
    }

    fun clearApkForTag(tag: String) {
        val target = apkFileForTag(tag)
        val part = File(updatesDir, "${target.name}$PART_SUFFIX")
        target.delete()
        part.delete()
    }

    /** Blocking network & disk I/O; must be called on an IO dispatcher. */
    fun download(
        info: UpdateInfo,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloadedBytes: Long, totalBytes: Long, bytesPerSecond: Long) -> Unit = { _, _, _ -> },
    ): UpdateDownloadResult {
        val targetUrl = info.resolvedApkDownloadUrl.trim()
        if (targetUrl.isEmpty()) {
            return UpdateDownloadResult.Failed("缺少安装包下载地址")
        }

        if (!updatesDir.exists() && !updatesDir.mkdirs()) {
            return UpdateDownloadResult.Failed("无法创建更新缓存目录")
        }

        val targetFile = apkFileForTag(info.tag)
        val partFile = File(updatesDir, "${targetFile.name}$PART_SUFFIX")
        if (partFile.exists()) partFile.delete()

        var connection: HttpURLConnection? = null
        try {
            if (isCancelled()) return UpdateDownloadResult.Cancelled

            val opened = openWithRedirects(targetUrl, isCancelled)
            when (opened) {
                is RedirectOutcome.Cancelled -> return UpdateDownloadResult.Cancelled
                is RedirectOutcome.Failed -> return UpdateDownloadResult.Failed(opened.message)
                is RedirectOutcome.Connected -> connection = opened.connection
            }

            val conn = connection
            val contentLength = conn.contentLengthLong
            val totalBytes = when {
                contentLength > 0L -> contentLength
                info.apkSizeBytes != null && info.apkSizeBytes > 0L -> info.apkSizeBytes
                else -> -1L
            }

            onProgress(0L, totalBytes, 0L)

            var downloadedBytes = 0L
            val startedAt = nowMs()
            var lastEmitAt = startedAt
            var lastSpeedWindowAt = startedAt
            var lastSpeedWindowBytes = 0L
            var currentSpeed = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        if (isCancelled() || Thread.currentThread().isInterrupted) {
                            return UpdateDownloadResult.Cancelled
                        }
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue

                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = nowMs()
                        val speedElapsed = now - lastSpeedWindowAt
                        if (speedElapsed >= SPEED_WINDOW_MS) {
                            val deltaBytes = downloadedBytes - lastSpeedWindowBytes
                            currentSpeed = if (speedElapsed > 0L) {
                                (deltaBytes * 1000L) / speedElapsed
                            } else {
                                currentSpeed
                            }
                            lastSpeedWindowAt = now
                            lastSpeedWindowBytes = downloadedBytes
                        } else if (currentSpeed == 0L && now > startedAt) {
                            currentSpeed = (downloadedBytes * 1000L) / (now - startedAt)
                        }

                        if (now - lastEmitAt >= PROGRESS_EMIT_INTERVAL_MS ||
                            (totalBytes > 0L && downloadedBytes >= totalBytes)
                        ) {
                            lastEmitAt = now
                            onProgress(downloadedBytes, totalBytes, currentSpeed)
                        }
                    }
                    output.fd.sync()
                }
            }

            if (isCancelled()) return UpdateDownloadResult.Cancelled

            if (downloadedBytes <= 0L) {
                return UpdateDownloadResult.Failed("下载内容为空")
            }
            if (contentLength > 0L && downloadedBytes != contentLength) {
                return UpdateDownloadResult.Failed(
                    "安装包下载不完整（已下载 ${formatByteSize(downloadedBytes)} / ${formatByteSize(contentLength)}）",
                )
            }
            if (!hasZipHeader(partFile)) {
                return UpdateDownloadResult.Failed("下载的文件不是有效的 APK 安装包")
            }
            if (!matchesExpectedSha256(partFile, info.apkSha256)) {
                return UpdateDownloadResult.Failed("安装包 SHA-256 校验失败，请重新下载")
            }

            if (targetFile.exists() && !targetFile.delete()) {
                return UpdateDownloadResult.Failed("无法覆盖旧的更新安装包")
            }
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            pruneOtherApks(keepFileName = targetFile.name)
            onProgress(downloadedBytes, downloadedBytes, currentSpeed)
            return UpdateDownloadResult.Success(file = targetFile, fileSizeBytes = downloadedBytes)
        } catch (_: InterruptedIOException) {
            return if (isCancelled() || Thread.currentThread().isInterrupted) {
                UpdateDownloadResult.Cancelled
            } else {
                UpdateDownloadResult.Failed("下载超时或连接中断")
            }
        } catch (t: Throwable) {
            if (isCancelled() || Thread.currentThread().isInterrupted) {
                return UpdateDownloadResult.Cancelled
            }
            return UpdateDownloadResult.Failed(t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
            if (partFile.exists()) {
                partFile.delete()
            }
        }
    }

    private sealed interface RedirectOutcome {
        data class Connected(val connection: HttpURLConnection) : RedirectOutcome
        data object Cancelled : RedirectOutcome
        data class Failed(val message: String) : RedirectOutcome
    }

    private fun openWithRedirects(
        initialUrl: String,
        isCancelled: () -> Boolean,
    ): RedirectOutcome {
        val requireHttps = runCatching {
            URL(initialUrl).protocol.equals("https", ignoreCase = true)
        }.getOrDefault(false)
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (isCancelled()) return RedirectOutcome.Cancelled
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("Accept", "application/octet-stream, */*")
                setRequestProperty("User-Agent", userAgent)
            }
            val code = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }

            when (code) {
                HttpURLConnection.HTTP_OK -> return RedirectOutcome.Connected(conn)

                HttpURLConnection.HTTP_MOVED_PERM,
                HttpURLConnection.HTTP_MOVED_TEMP,
                HttpURLConnection.HTTP_SEE_OTHER,
                307,
                308,
                -> {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    conn.disconnect()
                    if (location.isEmpty()) {
                        return RedirectOutcome.Failed("下载重定向缺少目标地址（HTTP $code）")
                    }
                    if (hop == MAX_REDIRECTS) {
                        return RedirectOutcome.Failed("下载重定向次数过多")
                    }
                    val nextUrl = resolveRedirectUrl(currentUrl, location, requireHttps)
                        ?: return RedirectOutcome.Failed("拒绝不安全的重定向目标（禁止从 HTTPS 降级）")
                    currentUrl = nextUrl
                }

                HttpURLConnection.HTTP_NOT_FOUND -> {
                    conn.disconnect()
                    return RedirectOutcome.Failed("未找到该版本的 APK 安装包（HTTP 404）")
                }

                HttpURLConnection.HTTP_FORBIDDEN, 429 -> {
                    conn.disconnect()
                    return RedirectOutcome.Failed("下载受限或触发频率限制（HTTP $code）")
                }

                else -> {
                    conn.disconnect()
                    return RedirectOutcome.Failed("服务器返回 HTTP $code")
                }
            }
        }
        return RedirectOutcome.Failed("下载重定向次数过多")
    }

    private fun pruneOtherApks(keepFileName: String) {
        val entries = updatesDir.listFiles() ?: return
        for (file in entries) {
            if (file.name != keepFileName) {
                file.delete()
            }
        }
    }

    companion object {
        const val UPDATES_DIR_NAME = "updates"
        const val WATCH_PLUGIN_UPDATES_DIR_NAME = "watch_plugin_updates"
        const val DEFAULT_FILE_PREFIX = "WearBridge"
        const val WATCH_PLUGIN_FILE_PREFIX = "WearDirtyFrag"
        private const val PART_SUFFIX = ".part"
        private const val BUFFER_SIZE = 16 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 5
        private const val PROGRESS_EMIT_INTERVAL_MS = 100L
        private const val SPEED_WINDOW_MS = 400L

        private val SAFE_TAG_REGEX = Regex("[^A-Za-z0-9._-]")

        fun apkFileNameForTag(tag: String, filePrefix: String = DEFAULT_FILE_PREFIX): String {
            val cleaned = tag.trim().replace(SAFE_TAG_REGEX, "_").ifBlank { "latest" }
            val safePrefix = filePrefix.trim().replace(SAFE_TAG_REGEX, "_").ifBlank { DEFAULT_FILE_PREFIX }
            return "$safePrefix-$cleaned.apk"
        }

        /** Computes lowercase SHA-256 hex digest for [file], or `null` on I/O failure. */
        fun computeSha256Hex(file: File): String? {
            if (!file.isFile) return null
            return try {
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(BUFFER_SIZE)
                FileInputStream(file).use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (read > 0) md.update(buf, 0, read)
                    }
                }
                md.digest().joinToString("") { "%02x".format(it) }
            } catch (_: Throwable) {
                null
            }
        }

        /**
         * Verifies [file] against [expectedSha256] using constant-time comparison when a valid
         * 64-char hex digest is provided. Returns `true` if no digest is specified.
         */
        fun matchesExpectedSha256(file: File, expectedSha256: String?): Boolean {
            val expected = expectedSha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
                ?: return true
            val actual = computeSha256Hex(file) ?: return false
            return MessageDigest.isEqual(
                expected.toByteArray(Charsets.US_ASCII),
                actual.toByteArray(Charsets.US_ASCII),
            )
        }

        /**
         * Resolves redirect [location] relative to [currentUrl], returning `null` if [requireHttps]
         * is true and the resolved target downgrades away from `https`.
         */
        internal fun resolveRedirectUrl(
            currentUrl: String,
            location: String,
            requireHttps: Boolean,
        ): String? = try {
            val resolved = URL(URL(currentUrl), location)
            if (requireHttps && !resolved.protocol.equals("https", ignoreCase = true)) {
                null
            } else {
                resolved.toString()
            }
        } catch (_: Throwable) {
            null
        }

        /** Verifies the standard PKZIP local file header (`PK\x03\x04`) required by all APK files. */
        fun hasZipHeader(file: File): Boolean {
            if (!file.isFile || file.length() < 4L) return false
            return try {
                FileInputStream(file).use { input ->
                    val header = ByteArray(4)
                    val read = input.read(header)
                    read == 4 &&
                        header[0] == 0x50.toByte() &&
                        header[1] == 0x4B.toByte() &&
                        header[2] == 0x03.toByte() &&
                        header[3] == 0x04.toByte()
                }
            } catch (_: Throwable) {
                false
            }
        }

        fun formatByteSize(bytes: Long): String {
            if (bytes < 0L) return "--"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
    }
}
