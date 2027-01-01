package com.alfred.wearbridge.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateDownloaderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun matchesExpectedSha256VerifiesDigestAndAllowsAbsentDigest() {
        val file = tempFolder.newFile("sample.apk")
        // PKZIP header + body
        file.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "wearbridge-apk-payload".toByteArray())
        val actual = UpdateDownloader.computeSha256Hex(file)
        assertNotNull(actual)

        assertTrue(UpdateDownloader.matchesExpectedSha256(file, actual))
        assertTrue(UpdateDownloader.matchesExpectedSha256(file, actual!!.uppercase()))
        assertTrue(UpdateDownloader.matchesExpectedSha256(file, null))
        assertTrue(UpdateDownloader.matchesExpectedSha256(file, ""))
        assertFalse(UpdateDownloader.matchesExpectedSha256(file, "0".repeat(64)))
    }

    @Test
    fun findCachedApkDeletesFileWhenSha256Mismatches() {
        val updatesDir = tempFolder.newFolder("updates")
        val downloader = UpdateDownloader(updatesDir = updatesDir)
        val cached = downloader.apkFileForTag("v0.12.0")
        cached.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4))
        val validDigest = UpdateDownloader.computeSha256Hex(cached)!!

        val matchingInfo = UpdateInfo(
            tag = "v0.12.0",
            version = "0.12.0",
            releaseUrl = "https://github.com/799953468/WearBrigde/releases/tag/v0.12.0",
            notes = "",
            publishedAt = "",
            apkSizeBytes = cached.length(),
            apkSha256 = validDigest,
        )
        assertEquals(cached, downloader.findCachedApk(matchingInfo))
        assertTrue(cached.exists())

        val tamperedInfo = matchingInfo.copy(apkSha256 = "f".repeat(64))
        assertNull(downloader.findCachedApk(tamperedInfo))
        assertFalse("Corrupted/mismatched cached APK must be deleted", cached.exists())
    }

    @Test
    fun resolveRedirectUrlBlocksHttpsToHttpDowngradeAndNonHttpsSchemes() {
        val httpsBase = "https://github.com/799953468/WearBrigde/releases/download/v0.12.0/WearBridge-v0.12.0.apk"

        assertEquals(
            "https://objects.githubusercontent.com/assets/app.apk",
            UpdateDownloader.resolveRedirectUrl(
                currentUrl = httpsBase,
                location = "https://objects.githubusercontent.com/assets/app.apk",
                requireHttps = true,
            ),
        )
        assertEquals(
            "https://github.com/other/path.apk",
            UpdateDownloader.resolveRedirectUrl(
                currentUrl = httpsBase,
                location = "/other/path.apk",
                requireHttps = true,
            ),
        )
        assertNull(
            "HTTPS -> HTTP downgrade must be rejected",
            UpdateDownloader.resolveRedirectUrl(
                currentUrl = httpsBase,
                location = "http://evil.example.com/app.apk",
                requireHttps = true,
            ),
        )
        assertNull(
            "HTTPS -> file:// redirect must be rejected",
            UpdateDownloader.resolveRedirectUrl(
                currentUrl = httpsBase,
                location = "file:///etc/passwd",
                requireHttps = true,
            ),
        )
        assertEquals(
            "http://127.0.0.1:8080/app.apk",
            UpdateDownloader.resolveRedirectUrl(
                currentUrl = "http://127.0.0.1:8080/start",
                location = "/app.apk",
                requireHttps = false,
            ),
        )
    }

    @Test
    fun pureJsonBackedReleaseParserRejectsTrailingGarbageAndExcessiveDepth() {
        var rejectedTrailing = false
        try {
            UpdateRepository.parseSingleReleaseJson("""{"tag_name":"v1.0.0"} trailing""")
        } catch (_: IllegalArgumentException) {
            rejectedTrailing = true
        }
        assertTrue(rejectedTrailing)

        val deep = "[".repeat(80) + "]".repeat(80)
        var rejectedDeep = false
        try {
            UpdateRepository.parseReleasesListJson(deep)
        } catch (_: IllegalArgumentException) {
            rejectedDeep = true
        }
        assertTrue(rejectedDeep)
    }
}
