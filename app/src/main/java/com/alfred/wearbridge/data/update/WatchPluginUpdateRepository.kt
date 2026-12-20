package com.alfred.wearbridge.data.update

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.watchlink.ApkSignatureVerifier
import com.alfred.wearbridge.core.watchlink.WatchLinkAuth
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Where the currently known installed watch plugin version came from. */
enum class WatchPluginVersionSource {
    /** Never observed over Data Layer and never pushed via WearBridge. */
    UNKNOWN,

    /** Remembered locally from the most recent successful push via WearBridge. */
    LAST_PUSHED,

    /** Reported live by the watch plugin during authenticated Data Layer handshake. */
    LIVE_WATCH,
}

/** Snapshot of known watch plugin version metadata. */
data class KnownWatchPluginVersion(
    val version: String? = null,
    val source: WatchPluginVersionSource = WatchPluginVersionSource.UNKNOWN,
)

/** Outcome of checking GitHub Releases for the DirtyFrag watch plugin (`WearDirtyFrag-Release`). */
sealed interface WatchPluginUpdateCheckResult {
    data class Resolved(
        val latest: UpdateInfo,
        val hasUpdate: Boolean,
        val installedVersion: String?,
        val versionSource: WatchPluginVersionSource,
        val usedPrereleaseFallback: Boolean = false,
    ) : WatchPluginUpdateCheckResult

    data object NoReleaseFound : WatchPluginUpdateCheckResult

    data class Failed(val message: String) : WatchPluginUpdateCheckResult
}

/** Verification outcome for a locally downloaded DirtyFrag watch plugin APK. */
sealed interface WatchPluginApkVerification {
    data object Valid : WatchPluginApkVerification
    data class Invalid(val reason: String) : WatchPluginApkVerification
}

/** Persistence abstraction for known watch plugin versions (pure JVM testable). */
interface WatchPluginVersionStore {
    fun readLiveWatchVersion(): String?
    fun writeLiveWatchVersion(version: String)
    fun readPushedVersion(): String?
    fun writePushedVersion(version: String)
    fun readLastCheckAtMs(): Long
    fun writeLastCheckAtMs(epochMs: Long)
}

/** SharedPreferences-backed [WatchPluginVersionStore]. */
class SharedPrefsWatchPluginVersionStore(
    private val prefs: SharedPreferences,
) : WatchPluginVersionStore {
    override fun readLiveWatchVersion(): String? =
        prefs.getString(KEY_LIVE_WATCH_VERSION, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun writeLiveWatchVersion(version: String) {
        prefs.edit().putString(KEY_LIVE_WATCH_VERSION, version.trim()).apply()
    }

    override fun readPushedVersion(): String? =
        prefs.getString(KEY_PUSHED_VERSION, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun writePushedVersion(version: String) {
        prefs.edit().putString(KEY_PUSHED_VERSION, version.trim()).apply()
    }

    override fun readLastCheckAtMs(): Long = prefs.getLong(KEY_LAST_CHECK_AT_MS, 0L)

    override fun writeLastCheckAtMs(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_CHECK_AT_MS, epochMs).apply()
    }

    companion object {
        const val PREFS_NAME = "watch_plugin_update"
        const val KEY_LIVE_WATCH_VERSION = "live_watch_version"
        const val KEY_PUSHED_VERSION = "pushed_version"
        const val KEY_LAST_CHECK_AT_MS = "last_check_at_ms"
    }
}

/**
 * Checks GitHub Releases at `https://github.com/799953468/WearDirtyFrag-Release` for DirtyFrag
 * watch plugin builds, tracks the known installed watch plugin version, and verifies downloaded
 * APKs (ZIP header, optional SHA-256 digest, and release signing certificate match).
 *
 * Channel behavior:
 * - [UpdateChannel.BETA]: selects the highest semantic version across both pre-releases and stable
 *   releases so beta builds graduate cleanly to stable releases.
 * - [UpdateChannel.STABLE]: prefers the highest non-draft stable release; if the release repository
 *   has no stable release published yet, falls back to the highest non-draft pre-release (flagged
 *   via `usedPrereleaseFallback = true` and `latest.isPrerelease = true`) so users can still
 *   install the watch plugin during beta-only periods.
 */
class WatchPluginUpdateRepository(
    context: Context? = null,
    versionStore: WatchPluginVersionStore? = null,
    private val apiUrl: String = PackageNames.WATCH_PLUGIN_RELEASES_API_URL,
    private val atomUrl: String = PackageNames.WATCH_PLUGIN_RELEASES_ATOM_URL,
    private val userAgentProvider: () -> String = { "WearBridge/${BuildConfig.VERSION_NAME}" },
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val store: WatchPluginVersionStore? = versionStore ?: context?.applicationContext?.let { ctx ->
        SharedPrefsWatchPluginVersionStore(
            ctx.getSharedPreferences(SharedPrefsWatchPluginVersionStore.PREFS_NAME, Context.MODE_PRIVATE),
        )
    }

    @Volatile
    private var inMemoryLiveVersion: String? = store?.readLiveWatchVersion()

    @Volatile
    private var inMemoryPushedVersion: String? = store?.readPushedVersion()

    fun knownVersion(): KnownWatchPluginVersion {
        val live = (store?.readLiveWatchVersion() ?: inMemoryLiveVersion)
            ?.let(VersionComparator::normalizeVersion)
            ?.takeIf { it.isNotEmpty() }
        if (live != null) {
            return KnownWatchPluginVersion(version = live, source = WatchPluginVersionSource.LIVE_WATCH)
        }
        val pushed = (store?.readPushedVersion() ?: inMemoryPushedVersion)
            ?.let(VersionComparator::normalizeVersion)
            ?.takeIf { it.isNotEmpty() }
        if (pushed != null) {
            return KnownWatchPluginVersion(version = pushed, source = WatchPluginVersionSource.LAST_PUSHED)
        }
        return KnownWatchPluginVersion(version = null, source = WatchPluginVersionSource.UNKNOWN)
    }

    fun recordLiveWatchVersion(version: String) {
        val normalized = VersionComparator.normalizeVersion(version)
        if (normalized.isEmpty()) return
        inMemoryLiveVersion = normalized
        store?.writeLiveWatchVersion(normalized)
    }

    fun recordPushedVersion(version: String) {
        val normalized = VersionComparator.normalizeVersion(version)
        if (normalized.isEmpty()) return
        inMemoryPushedVersion = normalized
        store?.writePushedVersion(normalized)
        // If we pushed a newer version than the previously cached live version, clear stale live
        // version until the newly installed watch plugin connects and reports its version.
        val currentLive = store?.readLiveWatchVersion() ?: inMemoryLiveVersion
        if (!currentLive.isNullOrBlank() && VersionComparator.isNewer(normalized, currentLive)) {
            inMemoryLiveVersion = null
            store?.writeLiveWatchVersion("")
        }
    }

    fun markChecked(epochMs: Long = nowMs()) {
        store?.writeLastCheckAtMs(epochMs)
    }

    /** Blocking network request; call on an IO dispatcher. */
    fun check(
        channel: UpdateChannel,
        knownOverride: KnownWatchPluginVersion? = null,
    ): WatchPluginUpdateCheckResult {
        val known = knownOverride ?: knownVersion()
        val api = checkApi(channel, known)
        if (api !is WatchPluginUpdateCheckResult.Failed) return api
        val atom = checkAtom(channel, known)
        return if (atom is WatchPluginUpdateCheckResult.Failed) api else atom
    }

    private fun checkApi(
        channel: UpdateChannel,
        known: KnownWatchPluginVersion,
    ): WatchPluginUpdateCheckResult = try {
        val connection = openConnection(apiUrl, "application/vnd.github+json")
        try {
            val code = connection.responseCode
            when {
                code == HttpURLConnection.HTTP_NOT_FOUND -> WatchPluginUpdateCheckResult.NoReleaseFound
                code != HttpURLConnection.HTTP_OK -> WatchPluginUpdateCheckResult.Failed("HTTP $code")
                else -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    evaluateReleasesListJson(
                        json = body,
                        channel = channel,
                        known = known,
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        WatchPluginUpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun checkAtom(
        channel: UpdateChannel,
        known: KnownWatchPluginVersion,
    ): WatchPluginUpdateCheckResult = try {
        val connection = openConnection(atomUrl, "application/atom+xml")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                WatchPluginUpdateCheckResult.Failed("Atom HTTP $code")
            } else {
                val xml = connection.inputStream.bufferedReader().use { it.readText() }
                evaluateAtomFeed(
                    xml = xml,
                    channel = channel,
                    known = known,
                )
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        WatchPluginUpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun openConnection(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", userAgentProvider())
        }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 10_000

        private val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
        private val linkRegex = Regex("""href="([^"]*/releases/tag/[^"]+)"""")
        private val updatedRegex = Regex("<updated>([^<]+)</updated>")

        fun defaultApkDownloadUrl(tag: String): String {
            val trimmed = tag.trim()
            return "${PackageNames.WATCH_PLUGIN_REPO_URL}/releases/download/$trimmed/" +
                "${UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX}-$trimmed.apk"
        }

        /** Pure JVM-testable evaluator for `/releases?per_page=20` JSON from `WearDirtyFrag-Release`. */
        fun evaluateReleasesListJson(
            json: String,
            channel: UpdateChannel,
            known: KnownWatchPluginVersion = KnownWatchPluginVersion(),
            fallbackReleaseUrl: String = PackageNames.WATCH_PLUGIN_RELEASES_URL,
        ): WatchPluginUpdateCheckResult = try {
            val candidates = UpdateRepository.parseReleasesListJson(json)
            selectLatestRelease(
                candidates = candidates,
                channel = channel,
                known = known,
                fallbackReleaseUrl = fallbackReleaseUrl,
            )
        } catch (t: Throwable) {
            WatchPluginUpdateCheckResult.Failed("响应解析失败：${t.message ?: t.javaClass.simpleName}")
        }

        /** Pure JVM-testable evaluator for `releases.atom` fallback feed. */
        fun evaluateAtomFeed(
            xml: String,
            channel: UpdateChannel,
            known: KnownWatchPluginVersion = KnownWatchPluginVersion(),
            fallbackReleaseUrl: String = PackageNames.WATCH_PLUGIN_RELEASES_URL,
        ): WatchPluginUpdateCheckResult {
            val entries = entryRegex.findAll(xml).toList()
            if (entries.isEmpty()) {
                return WatchPluginUpdateCheckResult.Failed("响应缺少版本条目")
            }

            val candidates = ArrayList<ReleaseCandidate>()
            for (match in entries) {
                val entry = match.groupValues[1]
                val link = linkRegex.find(entry)?.groupValues?.get(1)?.trim() ?: continue
                val tag = link.substringAfterLast('/').trim()
                if (tag.isEmpty()) continue
                val updated = updatedRegex.find(entry)?.groupValues?.get(1).orEmpty().trim()
                candidates.add(
                    ReleaseCandidate(
                        tag = tag,
                        htmlUrl = link.ifBlank { fallbackReleaseUrl },
                        body = "",
                        publishedAt = updated,
                        draft = false,
                        prerelease = VersionComparator.isPrerelease(tag),
                        apkDownloadUrl = defaultApkDownloadUrl(tag),
                        apkFileName = UpdateDownloader.apkFileNameForTag(
                            tag = tag,
                            filePrefix = UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX,
                        ),
                    ),
                )
            }
            if (candidates.isEmpty()) {
                return WatchPluginUpdateCheckResult.Failed("响应缺少版本链接")
            }
            return selectLatestRelease(
                candidates = candidates,
                channel = channel,
                known = known,
                fallbackReleaseUrl = fallbackReleaseUrl,
            )
        }

        /**
         * Selects the best published non-draft release for [channel] and compares it against [known].
         *
         * On [UpdateChannel.STABLE], if zero stable releases exist yet in the repository, falls back
         * to the highest pre-release so first-time users can still download and install the watch
         * plugin while only beta builds have been published.
         */
        fun selectLatestRelease(
            candidates: List<ReleaseCandidate>,
            channel: UpdateChannel,
            known: KnownWatchPluginVersion = KnownWatchPluginVersion(),
            fallbackReleaseUrl: String = PackageNames.WATCH_PLUGIN_RELEASES_URL,
        ): WatchPluginUpdateCheckResult {
            val published = candidates.filter { !it.draft && it.tag.isNotBlank() }
            if (published.isEmpty()) return WatchPluginUpdateCheckResult.NoReleaseFound

            val stableCandidates = published.filter { !it.isEffectivePrerelease }
            val (eligible, usedPrereleaseFallback) = when (channel) {
                UpdateChannel.BETA -> published to false
                UpdateChannel.STABLE -> {
                    if (stableCandidates.isNotEmpty()) {
                        stableCandidates to false
                    } else {
                        published to true
                    }
                }
            }

            var best = eligible.first()
            for (i in 1 until eligible.size) {
                val next = eligible[i]
                val cmp = VersionComparator.compare(next.tag, best.tag)
                if (cmp > 0 || (cmp == 0 && !next.isEffectivePrerelease && best.isEffectivePrerelease)) {
                    best = next
                }
            }

            val normalizedVersion = VersionComparator.normalizeVersion(best.tag)
            val resolvedUrl = best.apkDownloadUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: defaultApkDownloadUrl(best.tag)
            val resolvedFileName = best.apkFileName?.trim()?.takeIf { it.isNotEmpty() }
                ?: UpdateDownloader.apkFileNameForTag(
                    tag = best.tag,
                    filePrefix = UpdateDownloader.WATCH_PLUGIN_FILE_PREFIX,
                )
            val latest = UpdateInfo(
                tag = best.tag.trim(),
                version = normalizedVersion,
                releaseUrl = best.htmlUrl.trim().ifBlank { fallbackReleaseUrl },
                notes = best.body.trim(),
                publishedAt = best.publishedAt.trim(),
                isPrerelease = best.isEffectivePrerelease,
                apkDownloadUrl = resolvedUrl,
                apkFileName = resolvedFileName,
                apkSizeBytes = best.apkSizeBytes?.takeIf { it > 0L },
                apkSha256 = best.apkSha256?.trim()?.lowercase()?.takeIf { it.length == 64 },
            )

            val installed = known.version?.let(VersionComparator::normalizeVersion)?.takeIf { it.isNotEmpty() }
            val hasUpdate = installed == null || VersionComparator.isNewer(latest.version, installed)
            return WatchPluginUpdateCheckResult.Resolved(
                latest = latest,
                hasUpdate = hasUpdate,
                installedVersion = installed,
                versionSource = if (installed != null) known.source else WatchPluginVersionSource.UNKNOWN,
                usedPrereleaseFallback = usedPrereleaseFallback,
            )
        }

        /**
         * Verifies a downloaded DirtyFrag watch plugin APK before staging & pushing to the watch:
         * 1. File exists, non-empty, and starts with PKZIP header.
         * 2. Matches release SHA-256 digest when provided in GitHub release metadata.
         * 3. Matches the phone app's v2/v3 signing certificate when [enforceCertMatch] is true.
         */
        fun verifyDownloadedApk(
            apkFile: File,
            info: UpdateInfo,
            expectedCertSha256: String = BuildConfig.WATCHLINK_CERT_SHA256,
            enforceCertMatch: Boolean = BuildConfig.WATCHLINK_IS_RELEASE_KEY,
        ): WatchPluginApkVerification {
            if (!apkFile.isFile || apkFile.length() <= 0L) {
                return WatchPluginApkVerification.Invalid("手表插件安装包不存在，请重新下载")
            }
            if (!UpdateDownloader.hasZipHeader(apkFile)) {
                return WatchPluginApkVerification.Invalid("下载的手表插件不是有效的 APK 安装包")
            }

            val expectedSize = info.apkSizeBytes
            if (expectedSize != null && expectedSize > 0L && apkFile.length() != expectedSize) {
                return WatchPluginApkVerification.Invalid("手表插件安装包大小不匹配，请重新下载")
            }

            val expectedSha256 = info.apkSha256?.trim()?.lowercase()?.takeIf { it.length == 64 }
            if (expectedSha256 != null) {
                val actualSha256 = UpdateDownloader.computeSha256Hex(apkFile)
                    ?: return WatchPluginApkVerification.Invalid("无法计算手表插件安装包校验和")
                if (!WatchLinkAuth.constantTimeEquals(actualSha256, expectedSha256)) {
                    return WatchPluginApkVerification.Invalid("手表插件安装包 SHA-256 校验失败，请重新下载")
                }
            }

            val normalizedCert = expectedCertSha256.trim().lowercase()
            if (enforceCertMatch && normalizedCert.length == 64) {
                val certResult = ApkSignatureVerifier.verifyApkFile(apkFile, normalizedCert)
                if (certResult is ApkSignatureVerifier.VerificationResult.Failed) {
                    return WatchPluginApkVerification.Invalid(
                        "手表插件签名与当前手机端不一致，无法建立安全连接（${certResult.reason}）",
                    )
                }
            }

            return WatchPluginApkVerification.Valid
        }
    }
}
