package com.alfred.wearbridge.data.update

import com.alfred.wearbridge.core.contract.PackageNames

/** Metadata about an available GitHub release update. */
data class UpdateInfo(
    val tag: String,
    val version: String,
    val releaseUrl: String,
    val notes: String,
    val publishedAt: String,
)

/** Outcome of checking GitHub releases for a newer version. */
sealed interface UpdateCheckResult {
    data class Available(val info: UpdateInfo) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * Pure JVM-testable version comparator and GitHub Release / Atom feed parsers.
 * Contains zero Android framework or `org.json` runtime dependencies.
 */
object VersionComparator {
    private val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val linkRegex = Regex("""href="([^"]*/releases/tag/[^"]+)"""")
    private val updatedRegex = Regex("<updated>([^<]+)</updated>")

    /** Numeric part comparison: `"0.4.0" < "0.4.1"`, `"1.0" == "1.0.0"`, `"v0.5.1" > "0.5.0"`. */
    fun compare(a: String, b: String): Int {
        val left = versionParts(a)
        val right = versionParts(b)
        val count = maxOf(left.size, right.size)
        for (i in 0 until count) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    fun normalizeVersion(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    fun parseReleaseFields(
        tag: String,
        htmlUrl: String,
        body: String,
        publishedAt: String,
        currentVersion: String,
        fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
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
            ),
        )
    }

    fun parseAtomFeed(
        xml: String,
        currentVersion: String,
        fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
    ): UpdateCheckResult {
        val entry = entryRegex.find(xml)?.groupValues?.get(1)
            ?: return UpdateCheckResult.Failed("响应缺少版本条目")
        val link = linkRegex.find(entry)?.groupValues?.get(1)
            ?: return UpdateCheckResult.Failed("响应缺少版本链接")
        val tag = link.substringAfterLast('/').trim()
        if (tag.isEmpty()) return UpdateCheckResult.Failed("响应缺少版本号")
        val updated = updatedRegex.find(entry)?.groupValues?.get(1).orEmpty()
        return parseReleaseFields(
            tag = tag,
            htmlUrl = link,
            body = "",
            publishedAt = updated,
            currentVersion = currentVersion,
            fallbackReleaseUrl = fallbackReleaseUrl,
        )
    }

    private fun versionParts(value: String): List<Int> =
        normalizeVersion(value)
            .split('.', '-', '_')
            .mapNotNull { it.toIntOrNull() }
}
