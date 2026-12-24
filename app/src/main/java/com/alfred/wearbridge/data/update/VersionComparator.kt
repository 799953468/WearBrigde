package com.alfred.wearbridge.data.update

import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.version.FlexibleVersionComparator

/** Metadata about an available GitHub release update. */
data class UpdateInfo(
    val tag: String,
    val version: String,
    val releaseUrl: String,
    val notes: String,
    val publishedAt: String,
    val isPrerelease: Boolean = false,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long? = null,
    val apkSha256: String? = null,
) {
    /**
     * Direct APK download URL for in-app downloading.
     *
     * Uses the GitHub Release asset URL when parsed from REST API JSON, and falls back to the
     * canonical GitHub Release asset URL (`WearBridge-<tag>.apk`) when check fell back to Atom.
     */
    val resolvedApkDownloadUrl: String
        get() = apkDownloadUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: defaultApkDownloadUrl(tag)

    companion object {
        fun defaultApkDownloadUrl(tag: String): String {
            val trimmed = tag.trim()
            return "${PackageNames.REPO_URL}/releases/download/$trimmed/WearBridge-$trimmed.apk"
        }
    }
}

/** Outcome of checking GitHub releases for a newer version. */
sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * Pure JVM-testable SemVer comparator (with pre-release precedence) and GitHub Release / Atom feed
 * parsers. Contains zero Android framework or `org.json` runtime dependencies.
 */
object VersionComparator {
    private val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val linkRegex = Regex("""href="([^"]*/releases/tag/[^"]+)"""")
    private val updatedRegex = Regex("<updated>([^<]+)</updated>")

    /**
     * SemVer-compatible comparison with pre-release precedence and build metadata ignored:
     * - `"0.9.0" > "0.9.0-rc.1" > "0.9.0-beta.10" > "0.9.0-beta.2" > "0.9.0-beta.1" > "0.9.0-alpha.1" > "0.8.0"`
     * - Handles compact forms like `"0.9.0-beta1"` vs `"0.9.0-beta2"` vs `"0.9.0-beta10"`
     * - Strips leading `v`/`V` and ignores `+build` metadata
     * - Normalizes missing trailing numeric segments (`"1.0" == "1.0.0"`)
     */
    fun compare(a: String, b: String): Int = FlexibleVersionComparator.compare(a, b)

    fun isNewer(candidate: String, current: String): Boolean =
        FlexibleVersionComparator.isNewer(candidate, current)

    fun normalizeVersion(tag: String): String =
        FlexibleVersionComparator.normalizeVersion(tag)

    /**
     * Returns `true` when [version] carries a non-empty SemVer pre-release segment (after `-` and
     * before any `+` build metadata), e.g. `0.9.0-beta.1`, `v0.9.0-rc.1+sha`.
     */
    fun isPrerelease(version: String): Boolean =
        FlexibleVersionComparator.isPrerelease(version)

    fun parseReleaseFields(
        tag: String,
        htmlUrl: String,
        body: String,
        publishedAt: String,
        currentVersion: String,
        fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
        prerelease: Boolean = false,
        apkDownloadUrl: String? = null,
        apkFileName: String? = null,
        apkSizeBytes: Long? = null,
        apkSha256: String? = null,
    ): UpdateCheckResult {
        val trimmedTag = tag.trim()
        if (trimmedTag.isEmpty()) return UpdateCheckResult.Failed("响应缺少版本号")
        val version = normalizeVersion(trimmedTag)
        if (!isNewer(version, currentVersion)) return UpdateCheckResult.UpToDate
        return UpdateCheckResult.Available(
            UpdateInfo(
                tag = trimmedTag,
                version = version,
                releaseUrl = htmlUrl.trim().ifBlank { fallbackReleaseUrl },
                notes = body.trim(),
                publishedAt = publishedAt.trim(),
                isPrerelease = prerelease || isPrerelease(trimmedTag),
                apkDownloadUrl = apkDownloadUrl?.trim()?.takeIf { it.isNotEmpty() },
                apkFileName = apkFileName?.trim()?.takeIf { it.isNotEmpty() },
                apkSizeBytes = apkSizeBytes?.takeIf { it > 0L },
                apkSha256 = apkSha256?.trim()?.lowercase()?.takeIf { it.length == 64 },
            ),
        )
    }

    fun parseAtomFeed(
        xml: String,
        currentVersion: String,
        fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
        channel: UpdateChannel = UpdateChannel.STABLE,
    ): UpdateCheckResult {
        val entries = entryRegex.findAll(xml).toList()
        if (entries.isEmpty()) return UpdateCheckResult.Failed("响应缺少版本条目")

        var sawValidTag = false
        var best: UpdateInfo? = null

        for (match in entries) {
            val entry = match.groupValues[1]
            val link = linkRegex.find(entry)?.groupValues?.get(1)?.trim() ?: continue
            val tag = link.substringAfterLast('/').trim()
            if (tag.isEmpty()) continue
            sawValidTag = true

            val entryIsPrerelease = isPrerelease(tag)
            if (channel == UpdateChannel.STABLE && entryIsPrerelease) continue

            val version = normalizeVersion(tag)
            val updated = updatedRegex.find(entry)?.groupValues?.get(1).orEmpty().trim()
            val candidate = UpdateInfo(
                tag = tag,
                version = version,
                releaseUrl = link.ifBlank { fallbackReleaseUrl },
                notes = "",
                publishedAt = updated,
                isPrerelease = entryIsPrerelease,
            )

            val currentBest = best
            if (currentBest == null || compare(candidate.version, currentBest.version) > 0) {
                best = candidate
            }
        }

        if (!sawValidTag) return UpdateCheckResult.Failed("响应缺少版本链接")
        val selected = best ?: return UpdateCheckResult.UpToDate
        return if (isNewer(selected.version, currentVersion)) {
            UpdateCheckResult.Available(selected)
        } else {
            UpdateCheckResult.UpToDate
        }
    }
}
