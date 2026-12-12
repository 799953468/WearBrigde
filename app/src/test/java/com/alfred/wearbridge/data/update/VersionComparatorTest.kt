package com.alfred.wearbridge.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun comparesNumericVersionsAndPrefixes() {
        assertTrue(VersionComparator.compare("0.5.1", "0.5.0") > 0)
        assertTrue(VersionComparator.compare("v0.6.0", "0.5.9") > 0)
        assertTrue(VersionComparator.compare("0.4.9", "0.5.0") < 0)
        assertEquals(0, VersionComparator.compare("1.0", "1.0.0"))
        assertEquals(0, VersionComparator.compare("v0.5.0", "0.5.0"))
        assertTrue(VersionComparator.isNewer("v1.0.0", "0.9.9"))
        assertFalse(VersionComparator.isNewer("0.5.0", "0.5.0"))
    }

    @Test
    fun parseReleaseFieldsHandlesAvailableUpToDateAndErrors() {
        val available = VersionComparator.parseReleaseFields(
            tag = "v0.6.0",
            htmlUrl = "https://github.com/799953468/WearBrigde/releases/tag/v0.6.0",
            body = "Changelog text",
            publishedAt = "2026-12-12T10:00:00Z",
            currentVersion = "0.5.0",
        )
        assertTrue(available is UpdateCheckResult.Available)
        val info = (available as UpdateCheckResult.Available).info
        assertEquals("v0.6.0", info.tag)
        assertEquals("0.6.0", info.version)
        assertEquals("Changelog text", info.notes)
        assertEquals("2026-12-12T10:00:00Z", info.publishedAt)

        val fallbackUrl = VersionComparator.parseReleaseFields(
            tag = "v0.6.1",
            htmlUrl = "   ",
            body = "",
            publishedAt = "",
            currentVersion = "0.5.0",
            fallbackReleaseUrl = "https://example.com/latest",
        ) as UpdateCheckResult.Available
        assertEquals("https://example.com/latest", fallbackUrl.info.releaseUrl)

        assertEquals(
            UpdateCheckResult.UpToDate,
            VersionComparator.parseReleaseFields("v0.5.0", "", "", "", "0.5.0"),
        )
        assertTrue(
            VersionComparator.parseReleaseFields("   ", "", "", "", "0.5.0") is UpdateCheckResult.Failed,
        )
    }

    @Test
    fun parseAtomFeedExtractsLatestReleaseTagAndDate() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <updated>2026-12-12T08:30:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/799953468/WearBrigde/releases/tag/v0.6.2"/>
                <title>v0.6.2</title>
              </entry>
            </feed>
        """.trimIndent()

        val result = VersionComparator.parseAtomFeed(xml, currentVersion = "0.5.0")
        assertTrue(result is UpdateCheckResult.Available)
        val info = (result as UpdateCheckResult.Available).info
        assertEquals("v0.6.2", info.tag)
        assertEquals("0.6.2", info.version)
        assertEquals("https://github.com/799953468/WearBrigde/releases/tag/v0.6.2", info.releaseUrl)
        assertEquals("2026-12-12T08:30:00Z", info.publishedAt)

        assertEquals(
            UpdateCheckResult.UpToDate,
            VersionComparator.parseAtomFeed(xml, currentVersion = "0.6.2"),
        )
        assertTrue(
            VersionComparator.parseAtomFeed("<feed></feed>", "0.5.0") is UpdateCheckResult.Failed,
        )
    }
}
