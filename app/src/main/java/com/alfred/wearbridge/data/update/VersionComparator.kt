package com.alfred.wearbridge.data.update

import com.alfred.wearbridge.core.contract.PackageNames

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
    private val prereleaseTokenRegex = Regex("[A-Za-z]+|[0-9]+")

    private data class ParsedVersion(
        val core: List<Long>,
        val prerelease: List<PrereleaseToken>,
    )

    private sealed interface PrereleaseToken {
        data class Numeric(val raw: String) : PrereleaseToken
        data class Text(val value: String) : PrereleaseToken
    }

    /**
     * SemVer-compatible comparison with pre-release precedence and build metadata ignored:
     * - `"0.9.0" > "0.9.0-rc.1" > "0.9.0-beta.10" > "0.9.0-beta.2" > "0.9.0-beta.1" > "0.9.0-alpha.1" > "0.8.0"`
     * - Handles compact forms like `"0.9.0-beta1"` vs `"0.9.0-beta2"` vs `"0.9.0-beta10"`
     * - Strips leading `v`/`V` and ignores `+build` metadata
     * - Normalizes missing trailing numeric segments (`"1.0" == "1.0.0"`)
     */
    fun compare(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)

        val coreCount = maxOf(left.core.size, right.core.size)
        for (i in 0 until coreCount) {
            val x = left.core.getOrElse(i) { 0L }
            val y = right.core.getOrElse(i) { 0L }
            if (x != y) return x.compareTo(y)
        }

        val leftHasPre = left.prerelease.isNotEmpty()
        val rightHasPre = right.prerelease.isNotEmpty()
        if (!leftHasPre && !rightHasPre) return 0
        if (!leftHasPre) return 1
        if (!rightHasPre) return -1

        val preCount = minOf(left.prerelease.size, right.prerelease.size)
        for (i in 0 until preCount) {
            val cmp = compareToken(left.prerelease[i], right.prerelease[i])
            if (cmp != 0) return cmp
        }
        return left.prerelease.size.compareTo(right.prerelease.size)
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    fun normalizeVersion(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    /**
     * Returns `true` when [version] carries a non-empty SemVer pre-release segment (after `-` and
     * before any `+` build metadata), e.g. `0.9.0-beta.1`, `v0.9.0-rc.1+sha`.
     */
    fun isPrerelease(version: String): Boolean = parseVersion(version).prerelease.isNotEmpty()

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

    private fun parseVersion(value: String): ParsedVersion {
        val withoutBuild = normalizeVersion(value).substringBefore('+').trim()
        if (withoutBuild.isEmpty()) return ParsedVersion(emptyList(), emptyList())

        val dashIndex = withoutBuild.indexOf('-')
        val coreRaw = if (dashIndex >= 0) withoutBuild.substring(0, dashIndex) else withoutBuild
        val prereleaseRaw = if (dashIndex >= 0) withoutBuild.substring(dashIndex + 1).trim() else ""

        val core = coreRaw
            .split('.', '_')
            .mapNotNull { it.trim().toLongOrNull() }

        val prerelease = if (prereleaseRaw.isEmpty()) {
            emptyList()
        } else {
            prereleaseRaw
                .split('.', '-', '_')
                .asSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .flatMap { segment ->
                    val matches = prereleaseTokenRegex.findAll(segment).map { it.value }.toList()
                    if (matches.isEmpty()) sequenceOf(segment) else matches.asSequence()
                }
                .map { token ->
                    if (token.all { it.isDigit() }) {
                        PrereleaseToken.Numeric(token)
                    } else {
                        PrereleaseToken.Text(token.lowercase())
                    }
                }
                .toList()
        }

        return ParsedVersion(core = core, prerelease = prerelease)
    }

    private fun compareToken(left: PrereleaseToken, right: PrereleaseToken): Int = when {
        left is PrereleaseToken.Numeric && right is PrereleaseToken.Numeric ->
            compareUnsignedDecimal(left.raw, right.raw)

        // SemVer 2.0.0 §11.4.3: Numeric identifiers always have lower precedence than non-numeric.
        left is PrereleaseToken.Numeric && right is PrereleaseToken.Text -> -1
        left is PrereleaseToken.Text && right is PrereleaseToken.Numeric -> 1
        left is PrereleaseToken.Text && right is PrereleaseToken.Text ->
            left.value.compareTo(right.value)

        else -> 0
    }

    private fun compareUnsignedDecimal(a: String, b: String): Int {
        val left = a.trimStart('0').ifEmpty { "0" }
        val right = b.trimStart('0').ifEmpty { "0" }
        if (left.length != right.length) return left.length.compareTo(right.length)
        return left.compareTo(right)
    }
}
