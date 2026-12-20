package com.alfred.wearbridge.data.update

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress

class WatchPluginUpdateRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemoryVersionStore : WatchPluginVersionStore {
        var live: String? = null
        var pushed: String? = null
        var lastCheck: Long = 0L

        override fun readLiveWatchVersion(): String? = live?.takeIf { it.isNotBlank() }
        override fun writeLiveWatchVersion(version: String) {
            live = version.trim().takeIf { it.isNotEmpty() }
        }

        override fun readPushedVersion(): String? = pushed?.takeIf { it.isNotBlank() }
        override fun writePushedVersion(version: String) {
            pushed = version.trim().takeIf { it.isNotEmpty() }
        }

        override fun readLastCheckAtMs(): Long = lastCheck
        override fun writeLastCheckAtMs(epochMs: Long) {
            lastCheck = epochMs
        }
    }

    private val prereleaseOnlyJson = """
        [
          {
            "tag_name": "v2.0.0-beta.1",
            "html_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v2.0.0-beta.1",
            "body": "> [!WARNING]\n> **Pre-release**\n- **APK SHA-256**: `e0521bcdde94209a5205551d62bb19b968e6801ecc7d931af776327904a9ea23`",
            "published_at": "2026-12-20T03:11:06Z",
            "draft": false,
            "prerelease": true,
            "assets": [
              {
                "name": "WearDirtyFrag-v2.0.0-beta.1.apk",
                "content_type": "application/vnd.android.package-archive",
                "size": 4340276,
                "digest": "sha256:e0521bcdde94209a5205551d62bb19b968e6801ecc7d931af776327904a9ea23",
                "browser_download_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/download/v2.0.0-beta.1/WearDirtyFrag-v2.0.0-beta.1.apk"
              },
              {
                "name": "WearDirtyFrag-v2.0.0-beta.1.apk.sha256",
                "content_type": "application/octet-stream",
                "size": 98,
                "browser_download_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/download/v2.0.0-beta.1/WearDirtyFrag-v2.0.0-beta.1.apk.sha256"
              }
            ]
          }
        ]
    """.trimIndent()

    private val mixedReleasesJson = """
        [
          {
            "tag_name": "v9.9.9",
            "html_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v9.9.9",
            "body": "Draft",
            "published_at": "2026-12-25T00:00:00Z",
            "draft": true,
            "prerelease": false,
            "assets": []
          },
          {
            "tag_name": "v2.1.0-beta.1",
            "html_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v2.1.0-beta.1",
            "body": "Next beta",
            "published_at": "2026-12-22T00:00:00Z",
            "draft": false,
            "prerelease": true,
            "assets": [
              {
                "name": "WearDirtyFrag-v2.1.0-beta.1.apk",
                "content_type": "application/vnd.android.package-archive",
                "size": 4400000,
                "browser_download_url": "https://example.com/WearDirtyFrag-v2.1.0-beta.1.apk"
              }
            ]
          },
          {
            "tag_name": "v2.0.0",
            "html_url": "https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v2.0.0",
            "body": "Stable release",
            "published_at": "2026-12-21T00:00:00Z",
            "draft": false,
            "prerelease": false,
            "assets": [
              {
                "name": "WearDirtyFrag-v2.0.0.apk",
                "content_type": "application/vnd.android.package-archive",
                "size": 4350000,
                "browser_download_url": "https://example.com/WearDirtyFrag-v2.0.0.apk"
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun stableChannelFallsBackToPrereleaseOnlyWhenNoStableExists() {
        val fallback = WatchPluginUpdateRepository.evaluateReleasesListJson(
            json = prereleaseOnlyJson,
            channel = UpdateChannel.STABLE,
            known = KnownWatchPluginVersion(),
        ) as WatchPluginUpdateCheckResult.Resolved

        assertEquals("v2.0.0-beta.1", fallback.latest.tag)
        assertEquals("2.0.0-beta.1", fallback.latest.version)
        assertTrue(fallback.latest.isPrerelease)
        assertTrue(fallback.usedPrereleaseFallback)
        assertTrue(fallback.hasUpdate)
        assertNull(fallback.installedVersion)
        assertEquals(
            "e0521bcdde94209a5205551d62bb19b968e6801ecc7d931af776327904a9ea23",
            fallback.latest.apkSha256,
        )
        assertEquals(4_340_276L, fallback.latest.apkSizeBytes)

        // Once a stable release exists, STABLE channel ignores newer betas.
        val stable = WatchPluginUpdateRepository.evaluateReleasesListJson(
            json = mixedReleasesJson,
            channel = UpdateChannel.STABLE,
            known = KnownWatchPluginVersion("2.0.0", WatchPluginVersionSource.LIVE_WATCH),
        ) as WatchPluginUpdateCheckResult.Resolved

        assertEquals("v2.0.0", stable.latest.tag)
        assertFalse(stable.latest.isPrerelease)
        assertFalse(stable.usedPrereleaseFallback)
        assertFalse(stable.hasUpdate)
        assertEquals("2.0.0", stable.installedVersion)
        assertEquals(WatchPluginVersionSource.LIVE_WATCH, stable.versionSource)
    }

    @Test
    fun betaChannelSelectsHighestSemVerAndDetectsUpgradeFromBetaToStableOrNewerBeta() {
        val betaUpgrade = WatchPluginUpdateRepository.evaluateReleasesListJson(
            json = mixedReleasesJson,
            channel = UpdateChannel.BETA,
            known = KnownWatchPluginVersion("2.0.0", WatchPluginVersionSource.LAST_PUSHED),
        ) as WatchPluginUpdateCheckResult.Resolved

        assertEquals("v2.1.0-beta.1", betaUpgrade.latest.tag)
        assertTrue(betaUpgrade.latest.isPrerelease)
        assertTrue(betaUpgrade.hasUpdate)
        assertEquals("2.0.0", betaUpgrade.installedVersion)
        assertEquals(WatchPluginVersionSource.LAST_PUSHED, betaUpgrade.versionSource)

        val upToDate = WatchPluginUpdateRepository.evaluateReleasesListJson(
            json = mixedReleasesJson,
            channel = UpdateChannel.BETA,
            known = KnownWatchPluginVersion("2.1.0-beta.1", WatchPluginVersionSource.LIVE_WATCH),
        ) as WatchPluginUpdateCheckResult.Resolved

        assertEquals("v2.1.0-beta.1", upToDate.latest.tag)
        assertFalse(upToDate.hasUpdate)
    }

    @Test
    fun atomFeedFallbackParsesWearDirtyFragReleaseAndBuildsCanonicalApkUrl() {
        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <link rel="alternate" type="text/html" href="https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v2.0.0-beta.1"/>
                <updated>2026-12-20T03:11:06Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val result = WatchPluginUpdateRepository.evaluateAtomFeed(
            xml = atomXml,
            channel = UpdateChannel.BETA,
            known = KnownWatchPluginVersion(),
        ) as WatchPluginUpdateCheckResult.Resolved

        assertEquals("v2.0.0-beta.1", result.latest.tag)
        assertEquals(
            "https://github.com/799953468/WearDirtyFrag-Release/releases/download/v2.0.0-beta.1/WearDirtyFrag-v2.0.0-beta.1.apk",
            result.latest.resolvedApkDownloadUrl,
        )
        assertEquals("WearDirtyFrag-v2.0.0-beta.1.apk", result.latest.apkFileName)
        assertTrue(result.hasUpdate)
    }

    @Test
    fun versionStorePrefersLiveWatchVersionAndClearsStaleLiveOnNewerPush() {
        val store = InMemoryVersionStore()
        val repo = WatchPluginUpdateRepository(versionStore = store)

        assertEquals(WatchPluginVersionSource.UNKNOWN, repo.knownVersion().source)
        assertNull(repo.knownVersion().version)

        repo.recordPushedVersion("v2.0.0-beta.1")
        assertEquals("2.0.0-beta.1", repo.knownVersion().version)
        assertEquals(WatchPluginVersionSource.LAST_PUSHED, repo.knownVersion().source)

        repo.recordLiveWatchVersion("2.0.0-beta.1")
        assertEquals("2.0.0-beta.1", repo.knownVersion().version)
        assertEquals(WatchPluginVersionSource.LIVE_WATCH, repo.knownVersion().source)

        // Pushing a newer version supersedes stale live version until the updated watch connects.
        repo.recordPushedVersion("v2.0.0")
        assertEquals("2.0.0", repo.knownVersion().version)
        assertEquals(WatchPluginVersionSource.LAST_PUSHED, repo.knownVersion().source)
    }

    @Test
    fun verifyDownloadedApkChecksZipHeaderSizeAndSha256() {
        val apkBytes = ByteArray(1024) { (it % 199).toByte() }.apply {
            this[0] = 0x50
            this[1] = 0x4B
            this[2] = 0x03
            this[3] = 0x04
        }
        val apkFile = File(tempFolder.root, "WearDirtyFrag-v2.0.0-beta.1.apk").apply {
            writeBytes(apkBytes)
        }
        val digest = UpdateDownloader.computeSha256Hex(apkFile)
        assertNotNull(digest)

        val validInfo = UpdateInfo(
            tag = "v2.0.0-beta.1",
            version = "2.0.0-beta.1",
            releaseUrl = "https://example.com/release",
            notes = "",
            publishedAt = "",
            apkSizeBytes = apkBytes.size.toLong(),
            apkSha256 = digest,
        )

        assertEquals(
            WatchPluginApkVerification.Valid,
            WatchPluginUpdateRepository.verifyDownloadedApk(
                apkFile = apkFile,
                info = validInfo,
                enforceCertMatch = false,
            ),
        )

        val badSha = WatchPluginUpdateRepository.verifyDownloadedApk(
            apkFile = apkFile,
            info = validInfo.copy(apkSha256 = "0".repeat(64)),
            enforceCertMatch = false,
        )
        assertTrue(badSha is WatchPluginApkVerification.Invalid)

        val badSize = WatchPluginUpdateRepository.verifyDownloadedApk(
            apkFile = apkFile,
            info = validInfo.copy(apkSizeBytes = 2048L),
            enforceCertMatch = false,
        )
        assertTrue(badSize is WatchPluginApkVerification.Invalid)
    }

    @Test
    fun checkFallsBackToAtomWhenGitHubApiRateLimits() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/releases") { exchange ->
            exchange.sendResponseHeaders(403, -1)
            exchange.close()
        }
        server.createContext("/releases.atom") { exchange ->
            val xml = """
                <feed xmlns="http://www.w3.org/2005/Atom">
                  <entry>
                    <link rel="alternate" href="https://github.com/799953468/WearDirtyFrag-Release/releases/tag/v2.0.0"/>
                    <updated>2026-12-21T00:00:00Z</updated>
                  </entry>
                </feed>
            """.trimIndent().toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, xml.size.toLong())
            exchange.responseBody.use { it.write(xml) }
        }
        server.start()
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val repo = WatchPluginUpdateRepository(
                versionStore = InMemoryVersionStore(),
                apiUrl = "$baseUrl/api/releases",
                atomUrl = "$baseUrl/releases.atom",
                userAgentProvider = { "WearBridge/test" },
            )
            val result = repo.check(channel = UpdateChannel.STABLE) as WatchPluginUpdateCheckResult.Resolved
            assertEquals("v2.0.0", result.latest.tag)
            assertFalse(result.latest.isPrerelease)
            assertTrue(result.hasUpdate)
        } finally {
            server.stop(0)
        }
    }
}
