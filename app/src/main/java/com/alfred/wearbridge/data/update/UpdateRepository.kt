package com.alfred.wearbridge.data.update

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.config.ConfigRepository
import java.net.HttpURLConnection
import java.net.URL

/** Persistence abstraction for [UpdateChannel], allowing pure JVM unit testing without Android Context. */
interface UpdateChannelStore {
    fun readChannelKey(): String?
    fun writeChannelKey(key: String)
}

/** SharedPreferences-backed [UpdateChannelStore] sharing the companion app's `"app"` prefs file. */
class SharedPrefsUpdateChannelStore(
    private val prefs: SharedPreferences,
) : UpdateChannelStore {
    override fun readChannelKey(): String? = prefs.getString(KEY_UPDATE_CHANNEL, null)

    override fun writeChannelKey(key: String) {
        prefs.edit().putString(KEY_UPDATE_CHANNEL, key).apply()
    }

    companion object {
        const val PREFS_NAME = "app"
        const val KEY_UPDATE_CHANNEL = "update_channel"
    }
}

/** Parsed candidate entry from GitHub Releases REST API responses. */
data class ReleaseCandidate(
    val tag: String,
    val htmlUrl: String,
    val body: String,
    val publishedAt: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long? = null,
    val apkSha256: String? = null,
) {
    val isEffectivePrerelease: Boolean
        get() = prerelease || VersionComparator.isPrerelease(tag)
}

/**
 * Checks GitHub Releases for newer WearBridge builds.
 *
 * Channel-aware:
 * - [UpdateChannel.STABLE]: queries `/releases/latest`, ignoring drafts and pre-releases.
 * - [UpdateChannel.BETA]: queries `/releases?per_page=20`, filters drafts, and picks the highest
 *   semantic version across both pre-releases and stable releases so beta builds seamlessly
 *   graduate to stable releases.
 *
 * Uses the GitHub REST API first and falls back to the public Atom feed when rate-limited (HTTP 403
 * behind carrier NAT).
 */
class UpdateRepository(
    private val configRepository: ConfigRepository? = null,
    channelStore: UpdateChannelStore? = null,
    private val currentVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
) {
    @Volatile
    private var store: UpdateChannelStore? = channelStore

    @Volatile
    private var inMemoryChannelKey: String? = null

    /**
     * Attaches the app's `"app"` SharedPreferences for channel persistence if no custom
     * [UpdateChannelStore] was injected. Safe to call repeatedly.
     */
    fun bindPreferences(context: Context) {
        if (store != null) return
        synchronized(this) {
            if (store == null) {
                val prefs = context.applicationContext.getSharedPreferences(
                    SharedPrefsUpdateChannelStore.PREFS_NAME,
                    Context.MODE_PRIVATE,
                )
                store = SharedPrefsUpdateChannelStore(prefs)
            }
        }
    }

    fun currentChannel(): UpdateChannel {
        val storedKey = store?.readChannelKey() ?: inMemoryChannelKey
        return UpdateChannel.resolve(storedKey, currentVersionProvider())
    }

    fun setChannel(channel: UpdateChannel) {
        inMemoryChannelKey = channel.storageKey
        store?.writeChannelKey(channel.storageKey)
    }

    fun shouldAutoCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = configRepository?.lastUpdateCheckAt() ?: 0L
        return nowMs - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun markChecked(nowMs: Long = System.currentTimeMillis()) {
        configRepository?.setLastUpdateCheckAt(nowMs)
    }

    /** Blocking network request; call on an IO dispatcher. */
    fun check(
        currentVersion: String = currentVersionProvider(),
        channel: UpdateChannel = currentChannel(),
    ): UpdateCheckResult {
        val api = checkApi(currentVersion, channel)
        if (api !is UpdateCheckResult.Failed) return api
        val atom = checkAtom(currentVersion, channel)
        return if (atom is UpdateCheckResult.Failed) api else atom
    }

    private fun checkApi(currentVersion: String, channel: UpdateChannel): UpdateCheckResult = try {
        val url = when (channel) {
            UpdateChannel.STABLE -> PackageNames.RELEASES_API_URL
            UpdateChannel.BETA -> RELEASES_LIST_API_URL
        }
        val connection = openConnection(url, "application/vnd.github+json")
        try {
            val code = connection.responseCode
            when {
                code == HttpURLConnection.HTTP_NOT_FOUND && channel == UpdateChannel.STABLE -> {
                    UpdateCheckResult.UpToDate
                }

                code != HttpURLConnection.HTTP_OK -> {
                    UpdateCheckResult.Failed("HTTP $code")
                }

                else -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    when (channel) {
                        UpdateChannel.STABLE -> evaluateLatestReleaseJson(body, currentVersion)
                        UpdateChannel.BETA -> evaluateReleasesListJson(body, currentVersion, UpdateChannel.BETA)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        UpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun checkAtom(currentVersion: String, channel: UpdateChannel): UpdateCheckResult = try {
        val connection = openConnection(PackageNames.RELEASES_ATOM_URL, "application/atom+xml")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                UpdateCheckResult.Failed("Atom HTTP $code")
            } else {
                val xml = connection.inputStream.bufferedReader().use { it.readText() }
                VersionComparator.parseAtomFeed(
                    xml = xml,
                    currentVersion = currentVersion,
                    channel = channel,
                )
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        UpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun openConnection(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "WearBridge/${currentVersionProvider()}")
        }

    companion object {
        const val AUTO_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 10_000

        /** GitHub Releases list endpoint used by the Beta channel (`per_page=20`). */
        val RELEASES_LIST_API_URL: String =
            PackageNames.RELEASES_API_URL.removeSuffix("/latest") + "?per_page=20"

        /**
         * Pure JVM-testable evaluator for `/releases/latest` JSON object (Stable channel).
         * Ignores drafts and pre-releases even if mislabeled on GitHub.
         */
        fun evaluateLatestReleaseJson(
            json: String,
            currentVersion: String,
            fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
        ): UpdateCheckResult = try {
            val candidate = parseSingleReleaseJson(json)
            if (candidate.tag.isBlank()) {
                UpdateCheckResult.Failed("响应缺少版本号")
            } else {
                selectBestUpdate(
                    candidates = listOf(candidate),
                    currentVersion = currentVersion,
                    channel = UpdateChannel.STABLE,
                    fallbackReleaseUrl = fallbackReleaseUrl,
                )
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Failed("响应解析失败：${t.message ?: t.javaClass.simpleName}")
        }

        /**
         * Pure JVM-testable evaluator for `/releases?per_page=20` JSON array.
         * Supports both [UpdateChannel.STABLE] and [UpdateChannel.BETA] selection rules.
         */
        fun evaluateReleasesListJson(
            json: String,
            currentVersion: String,
            channel: UpdateChannel,
            fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
        ): UpdateCheckResult = try {
            val candidates = parseReleasesListJson(json)
            selectBestUpdate(
                candidates = candidates,
                currentVersion = currentVersion,
                channel = channel,
                fallbackReleaseUrl = fallbackReleaseUrl,
            )
        } catch (t: Throwable) {
            UpdateCheckResult.Failed("响应解析失败：${t.message ?: t.javaClass.simpleName}")
        }

        fun parseSingleReleaseJson(json: String): ReleaseCandidate {
            val parsed = SimpleJsonParser(json).parseRoot()
            val obj = parsed as? Map<*, *>
                ?: throw IllegalArgumentException("Expected JSON object for release")
            return mapToCandidate(obj)
        }

        fun parseReleasesListJson(json: String): List<ReleaseCandidate> {
            val parsed = SimpleJsonParser(json).parseRoot()
            val array = parsed as? List<*>
                ?: throw IllegalArgumentException("Expected JSON array for releases list")
            return array.mapNotNull { item ->
                (item as? Map<*, *>)?.let(::mapToCandidate)
            }
        }

        /**
         * Selects the highest semantic version eligible for [channel] (skipping drafts and,
         * on [UpdateChannel.STABLE], pre-releases) and compares it against [currentVersion].
         */
        fun selectBestUpdate(
            candidates: List<ReleaseCandidate>,
            currentVersion: String,
            channel: UpdateChannel,
            fallbackReleaseUrl: String = PackageNames.RELEASES_URL,
        ): UpdateCheckResult {
            val eligible = candidates.filter { candidate ->
                if (candidate.tag.isBlank() || candidate.draft) return@filter false
                when (channel) {
                    UpdateChannel.STABLE -> !candidate.isEffectivePrerelease
                    UpdateChannel.BETA -> true
                }
            }
            if (eligible.isEmpty()) return UpdateCheckResult.UpToDate

            var best = eligible.first()
            for (i in 1 until eligible.size) {
                val next = eligible[i]
                val cmp = VersionComparator.compare(next.tag, best.tag)
                if (cmp > 0 || (cmp == 0 && !next.isEffectivePrerelease && best.isEffectivePrerelease)) {
                    best = next
                }
            }

            return VersionComparator.parseReleaseFields(
                tag = best.tag,
                htmlUrl = best.htmlUrl,
                body = best.body,
                publishedAt = best.publishedAt,
                currentVersion = currentVersion,
                fallbackReleaseUrl = fallbackReleaseUrl,
                prerelease = best.prerelease,
                apkDownloadUrl = best.apkDownloadUrl,
                apkFileName = best.apkFileName,
                apkSizeBytes = best.apkSizeBytes,
                apkSha256 = best.apkSha256,
            )
        }

        private data class ParsedApkAsset(
            val name: String,
            val url: String,
            val sizeBytes: Long?,
            val sha256: String?,
        )

        private val bodyApkSha256Regex = Regex(
            """APK\s+SHA-?256[^\r\n`]*`([0-9a-fA-F]{64})`""",
            RegexOption.IGNORE_CASE,
        )

        private fun mapToCandidate(obj: Map<*, *>): ReleaseCandidate {
            val assets = obj["assets"] as? List<*>
            val body = (obj["body"] as? String).orEmpty()
            val apkAsset = extractApkAsset(assets)
            val resolvedSha256 = apkAsset?.sha256
                ?: bodyApkSha256Regex.find(body)?.groupValues?.getOrNull(1)?.lowercase()
            return ReleaseCandidate(
                tag = (obj["tag_name"] as? String).orEmpty().trim(),
                htmlUrl = (obj["html_url"] as? String).orEmpty().trim(),
                body = body,
                publishedAt = (obj["published_at"] as? String).orEmpty().trim(),
                draft = obj["draft"] as? Boolean ?: false,
                prerelease = obj["prerelease"] as? Boolean ?: false,
                apkDownloadUrl = apkAsset?.url,
                apkFileName = apkAsset?.name,
                apkSizeBytes = apkAsset?.sizeBytes,
                apkSha256 = resolvedSha256,
            )
        }

        private fun extractApkAsset(assets: List<*>?): ParsedApkAsset? {
            if (assets.isNullOrEmpty()) return null
            val apkAssets = assets.mapNotNull { item ->
                val map = item as? Map<*, *> ?: return@mapNotNull null
                val name = (map["name"] as? String)?.trim().orEmpty()
                val url = (map["browser_download_url"] as? String)?.trim().orEmpty()
                val contentType = (map["content_type"] as? String)?.trim().orEmpty()
                val sizeBytes = (map["size"] as? Number)?.toLong()?.takeIf { it > 0L }
                val rawDigest = (map["digest"] as? String)?.trim().orEmpty()
                val sha256 = rawDigest
                    .removePrefix("sha256:")
                    .removePrefix("SHA256:")
                    .trim()
                    .lowercase()
                    .takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
                val isApk = name.endsWith(".apk", ignoreCase = true) ||
                    contentType.equals("application/vnd.android.package-archive", ignoreCase = true)
                if (isApk && url.isNotEmpty()) ParsedApkAsset(name, url, sizeBytes, sha256) else null
            }
            if (apkAssets.isEmpty()) return null
            return apkAssets.firstOrNull { !it.name.contains("debug", ignoreCase = true) }
                ?: apkAssets.first()
        }
    }
}

/**
 * Minimal RFC 8259 compliant recursive-descent JSON parser with zero Android / `org.json`
 * runtime dependencies so GitHub Release JSON parsing runs identically on Android and pure JVM tests.
 */
private class SimpleJsonParser(private val input: String) {
    private var index: Int = 0

    fun parseRoot(): Any? {
        skipWhitespace()
        val value = parseValue(depth = 0)
        skipWhitespace()
        if (index != input.length) {
            throw IllegalArgumentException("Unexpected trailing character at $index")
        }
        return value
    }

    private fun parseValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) throw IllegalArgumentException("JSON nesting too deep")
        skipWhitespace()
        if (index >= input.length) throw IllegalArgumentException("Unexpected end of JSON")
        return when (input[index]) {
            '{' -> parseObject(depth + 1)
            '[' -> parseArray(depth + 1)
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> throw IllegalArgumentException("Unexpected character '${input[index]}' at $index")
        }
    }

    private fun parseObject(depth: Int): Map<String, Any?> {
        expect('{')
        skipWhitespace()
        val result = LinkedHashMap<String, Any?>()
        if (peek('}')) {
            index++
            return result
        }
        while (true) {
            skipWhitespace()
            val key = parseString()
            skipWhitespace()
            expect(':')
            val value = parseValue(depth)
            result[key] = value
            skipWhitespace()
            when {
                peek(',') -> index++
                peek('}') -> {
                    index++
                    return result
                }

                else -> throw IllegalArgumentException("Expected ',' or '}' at $index")
            }
        }
    }

    private fun parseArray(depth: Int): List<Any?> {
        expect('[')
        skipWhitespace()
        val result = ArrayList<Any?>()
        if (peek(']')) {
            index++
            return result
        }
        while (true) {
            result.add(parseValue(depth))
            skipWhitespace()
            when {
                peek(',') -> index++
                peek(']') -> {
                    index++
                    return result
                }

                else -> throw IllegalArgumentException("Expected ',' or ']' at $index")
            }
        }
    }

    private fun parseString(): String {
        expect('"')
        val sb = StringBuilder()
        while (index < input.length) {
            val ch = input[index++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (index >= input.length) throw IllegalArgumentException("Unterminated escape")
                    when (val esc = input[index++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (index + 4 > input.length) {
                                throw IllegalArgumentException("Incomplete unicode escape at $index")
                            }
                            val hex = input.substring(index, index + 4)
                            val codeUnit = hex.toIntOrNull(16)
                                ?: throw IllegalArgumentException("Invalid unicode escape \\u$hex")
                            sb.append(codeUnit.toChar())
                            index += 4
                        }

                        else -> throw IllegalArgumentException("Invalid escape '\\$esc' at ${index - 1}")
                    }
                }

                else -> sb.append(ch)
            }
        }
        throw IllegalArgumentException("Unterminated string literal")
    }

    private fun parseNumber(): Number {
        val start = index
        if (peek('-')) index++
        var hasDigits = false
        while (index < input.length && input[index] in '0'..'9') {
            hasDigits = true
            index++
        }
        if (!hasDigits) throw IllegalArgumentException("Invalid number at $start")
        var isFloat = false
        if (peek('.')) {
            isFloat = true
            index++
            var fracDigits = false
            while (index < input.length && input[index] in '0'..'9') {
                fracDigits = true
                index++
            }
            if (!fracDigits) throw IllegalArgumentException("Invalid fraction at $start")
        }
        if (peek('e') || peek('E')) {
            isFloat = true
            index++
            if (peek('+') || peek('-')) index++
            var expDigits = false
            while (index < input.length && input[index] in '0'..'9') {
                expDigits = true
                index++
            }
            if (!expDigits) throw IllegalArgumentException("Invalid exponent at $start")
        }
        val token = input.substring(start, index)
        return if (isFloat) token.toDouble() else (token.toLongOrNull() ?: token.toDouble())
    }

    private fun parseLiteral(expected: String, value: Any?): Any? {
        if (!input.startsWith(expected, startIndex = index)) {
            throw IllegalArgumentException("Expected '$expected' at $index")
        }
        index += expected.length
        return value
    }

    private fun skipWhitespace() {
        while (index < input.length && input[index] in " \t\r\n") {
            index++
        }
    }

    private fun peek(expected: Char): Boolean = index < input.length && input[index] == expected

    private fun expect(expected: Char) {
        if (!peek(expected)) {
            throw IllegalArgumentException("Expected '$expected' at $index")
        }
        index++
    }

    companion object {
        private const val MAX_DEPTH = 64
    }
}
