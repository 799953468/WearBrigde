package com.alfred.wearbridge.data.update

import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.config.ConfigRepository
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for newer WearBridge builds (read-only: never downloads or installs).
 *
 * Uses the GitHub REST API first and falls back to the public Atom feed when rate-limited (HTTP 403
 * behind carrier NAT).
 */
class UpdateRepository(
    private val configRepository: ConfigRepository,
) {
    fun shouldAutoCheck(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs - configRepository.lastUpdateCheckAt() >= AUTO_CHECK_INTERVAL_MS

    fun markChecked(nowMs: Long = System.currentTimeMillis()) {
        configRepository.setLastUpdateCheckAt(nowMs)
    }

    /** Blocking network request; call on an IO dispatcher. */
    fun check(currentVersion: String = BuildConfig.VERSION_NAME): UpdateCheckResult {
        val api = checkApi(currentVersion)
        if (api !is UpdateCheckResult.Failed) return api
        val atom = checkAtom(currentVersion)
        return if (atom is UpdateCheckResult.Failed) api else atom
    }

    private fun checkApi(currentVersion: String): UpdateCheckResult = try {
        val connection = openConnection(PackageNames.RELEASES_API_URL, "application/vnd.github+json")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                UpdateCheckResult.Failed("HTTP $code")
            } else {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                VersionComparator.parseReleaseFields(
                    tag = json.optString("tag_name"),
                    htmlUrl = json.optString("html_url"),
                    body = json.optString("body"),
                    publishedAt = json.optString("published_at"),
                    currentVersion = currentVersion,
                )
            }
        } finally {
            connection.disconnect()
        }
    } catch (t: Throwable) {
        UpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
    }

    private fun checkAtom(currentVersion: String): UpdateCheckResult = try {
        val connection = openConnection(PackageNames.RELEASES_ATOM_URL, "application/atom+xml")
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                UpdateCheckResult.Failed("Atom HTTP $code")
            } else {
                val xml = connection.inputStream.bufferedReader().use { it.readText() }
                VersionComparator.parseAtomFeed(xml, currentVersion)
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
            setRequestProperty("User-Agent", "WearBridge/${BuildConfig.VERSION_NAME}")
        }

    companion object {
        const val AUTO_CHECK_INTERVAL_MS = 12 * 60 * 60 * 1000L
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 10_000
    }
}
