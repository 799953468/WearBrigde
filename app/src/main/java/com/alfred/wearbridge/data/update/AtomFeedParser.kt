package com.alfred.wearbridge.data.update

/** Single `<entry>` extracted from a GitHub Releases Atom feed (`releases.atom`). */
internal data class AtomReleaseEntry(
    val tag: String,
    val releaseUrl: String,
    val publishedAt: String,
)

/** Outcome of parsing a GitHub Releases Atom XML feed. */
internal sealed interface AtomFeedParseResult {
    data class Parsed(val entries: List<AtomReleaseEntry>) : AtomFeedParseResult
    data class Failed(val message: String) : AtomFeedParseResult
}

/**
 * Shared pure-JVM parser for GitHub `releases.atom` XML feeds used by both [VersionComparator]
 * and [WatchPluginUpdateRepository].
 */
internal object AtomFeedParser {
    private val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val linkRegex = Regex("""href="([^"]*/releases/tag/[^"]+)"""")
    private val updatedRegex = Regex("<updated>([^<]+)</updated>")

    fun parseReleaseEntries(
        xml: String,
        fallbackReleaseUrl: String,
    ): AtomFeedParseResult {
        val rawEntries = entryRegex.findAll(xml).toList()
        if (rawEntries.isEmpty()) {
            return AtomFeedParseResult.Failed("响应缺少版本条目")
        }

        val parsed = ArrayList<AtomReleaseEntry>(rawEntries.size)
        for (match in rawEntries) {
            val entry = match.groupValues[1]
            val link = linkRegex.find(entry)?.groupValues?.get(1)?.trim() ?: continue
            val tag = link.substringAfterLast('/').trim()
            if (tag.isEmpty()) continue
            val updated = updatedRegex.find(entry)?.groupValues?.get(1).orEmpty().trim()
            parsed.add(
                AtomReleaseEntry(
                    tag = tag,
                    releaseUrl = link.ifBlank { fallbackReleaseUrl },
                    publishedAt = updated,
                ),
            )
        }
        if (parsed.isEmpty()) {
            return AtomFeedParseResult.Failed("响应缺少版本链接")
        }
        return AtomFeedParseResult.Parsed(parsed)
    }
}
