package com.alfred.wearbridge.data

import com.alfred.wearbridge.BuildConfig
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the latest GitHub release of the module.
 *
 * The app is distributed only through GitHub Releases, so the release tag is both the version
 * source and the place to download from. The check is intentionally read-only: it never
 * downloads or installs anything, it only reports whether a newer release exists.
 */
object UpdateChecker {
    private const val API_URL = "https://api.github.com/repos/799953468/WearBrigde/releases/latest"
    private const val ATOM_URL = "https://github.com/799953468/WearBrigde/releases.atom"
    const val REPO_URL = "https://github.com/799953468/WearBrigde"
    const val RELEASES_URL = "https://github.com/799953468/WearBrigde/releases/latest"

    data class UpdateInfo(
        val tag: String,
        val version: String,
        val releaseUrl: String,
        val notes: String,
        val publishedAt: String,
    )

    sealed interface Result {
        data class Available(val info: UpdateInfo) : Result
        data object UpToDate : Result
        data class Failed(val message: String) : Result
    }

    fun check(): Result {
        // api.github.com is rate-limited per IP and often returns 403 behind carrier NAT, so fall
        // back to the public releases Atom feed, which is not subject to the API quota.
        val api = checkApi()
        if (api !is Result.Failed) return api
        val atom = checkAtom()
        return if (atom is Result.Failed) api else atom
    }

    private fun checkApi(): Result = try {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "WearBridge/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                Result.Failed("HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                if (tag.isEmpty()) {
                    Result.Failed("响应缺少版本号")
                } else {
                    val version = tag.removePrefix("v")
                    if (compareVersions(version, BuildConfig.VERSION_NAME) <= 0) {
                        Result.UpToDate
                    } else {
                        Result.Available(
                            UpdateInfo(
                                tag = tag,
                                version = version,
                                releaseUrl = json.optString("html_url").ifBlank { RELEASES_URL },
                                notes = json.optString("body"),
                                publishedAt = json.optString("published_at"),
                            )
                        )
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        Result.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun checkAtom(): Result = try {
        val connection = (URL(ATOM_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/atom+xml")
            setRequestProperty("User-Agent", "WearBridge/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                Result.Failed("Atom HTTP $code")
            } else {
                val xml = connection.inputStream.bufferedReader().use { it.readText() }
                val entry = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
                    .find(xml)?.groupValues?.get(1) ?: return Result.Failed("响应缺少版本条目")
                val link = Regex("href=\"([^\"]*/releases/tag/[^\"]+)\"")
                    .find(entry)?.groupValues?.get(1) ?: return Result.Failed("响应缺少版本链接")
                val tag = link.substringAfterLast('/')
                if (tag.isBlank()) return Result.Failed("响应缺少版本号")
                if (compareVersions(tag.removePrefix("v"), BuildConfig.VERSION_NAME) <= 0) {
                    Result.UpToDate
                } else {
                    Result.Available(
                        UpdateInfo(
                            tag = tag,
                            version = tag.removePrefix("v"),
                            releaseUrl = link,
                            notes = "",
                            publishedAt = Regex("<updated>([^<]+)</updated>")
                                .find(entry)?.groupValues?.get(1).orEmpty(),
                        )
                    )
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        Result.Failed(t.message ?: t.javaClass.simpleName)
    }

    /** Numeric part comparison: "0.4.0" < "0.4.1", "1.0" == "1.0.0". */
    private fun compareVersions(a: String, b: String): Int {
        val left = versionParts(a)
        val right = versionParts(b)
        for (i in 0 until maxOf(left.size, right.size)) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun versionParts(value: String): List<Int> =
        value.removePrefix("v").split('.', '-', '_').mapNotNull { it.toIntOrNull() }
}
