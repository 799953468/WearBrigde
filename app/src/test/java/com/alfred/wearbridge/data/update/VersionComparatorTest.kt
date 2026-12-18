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
        assertTrue(VersionComparator.compare("V0.6.0", "0.5.9") > 0)
        assertTrue(VersionComparator.compare("0.4.9", "0.5.0") < 0)
        assertEquals(0, VersionComparator.compare("1.0", "1.0.0"))
        assertEquals(0, VersionComparator.compare("v0.5.0", "0.5.0"))
        assertTrue(VersionComparator.isNewer("v1.0.0", "0.9.9"))
        assertFalse(VersionComparator.isNewer("0.5.0", "0.5.0"))
    }

    @Test
    fun comparesSemVerPrereleaseOrdering() {
        val orderedAscending = listOf(
            "0.8.0",
            "0.9.0-alpha.1",
            "0.9.0-beta.1",
            "0.9.0-beta.2",
            "0.9.0-beta.10",
            "0.9.0-rc.1",
            "0.9.0",
        )
        for (i in orderedAscending.indices) {
            for (j in i + 1 until orderedAscending.size) {
                val lower = orderedAscending[i]
                val higher = orderedAscending[j]
                assertTrue(
                    "Expected $higher > $lower",
                    VersionComparator.compare(higher, lower) > 0,
                )
                assertTrue(
                    "Expected $lower < $higher",
                    VersionComparator.compare(lower, higher) < 0,
                )
                assertTrue(VersionComparator.isNewer(higher, lower))
                assertFalse(VersionComparator.isNewer(lower, higher))
            }
        }
    }

    @Test
    fun comparesCompactPrereleaseFormsAndBuildMetadata() {
        // Compact beta1 vs beta2 vs beta10
        assertTrue(VersionComparator.compare("0.9.0-beta2", "0.9.0-beta1") > 0)
        assertTrue(VersionComparator.compare("0.9.0-beta10", "0.9.0-beta2") > 0)
        assertEquals(0, VersionComparator.compare("0.9.0-beta1", "0.9.0-beta.1"))
        assertTrue(VersionComparator.compare("0.9.0-beta.2", "0.9.0-beta1") > 0)

        // SemVer §10: build metadata is ignored for precedence
        assertEquals(0, VersionComparator.compare("0.9.0+20261218", "0.9.0"))
        assertEquals(0, VersionComparator.compare("v0.9.0-beta.1+sha.aaa", "0.9.0-beta.1+sha.bbb"))
        assertTrue(VersionComparator.compare("0.9.0-beta.2+1", "0.9.0-beta.1+999") > 0)

        // SemVer §11.4.3 & §11.4.4: numeric < non-numeric, shorter < longer
        assertTrue(VersionComparator.compare("0.9.0-alpha", "0.9.0-1") > 0)
        assertTrue(VersionComparator.compare("0.9.0-beta.1", "0.9.0-beta") > 0)
        assertTrue(VersionComparator.compare("v0.9.0-Beta.2", "v0.9.0-alpha.9") > 0)
    }

    @Test
    fun detectsPrereleaseVersionsAccurately() {
        assertTrue(VersionComparator.isPrerelease("0.9.0-beta.1"))
        assertTrue(VersionComparator.isPrerelease("v0.9.0-rc.1"))
        assertTrue(VersionComparator.isPrerelease("V1.0.0-alpha1+build.42"))
        assertTrue(VersionComparator.isPrerelease("0.9.0-beta2"))

        assertFalse(VersionComparator.isPrerelease("0.9.0"))
        assertFalse(VersionComparator.isPrerelease("v0.9.0"))
        assertFalse(VersionComparator.isPrerelease("0.9.0+20261218"))
        assertFalse(VersionComparator.isPrerelease("0.9.0-"))
        assertFalse(VersionComparator.isPrerelease(""))
    }

    @Test
    fun parseReleaseFieldsHandlesAvailableUpToDatePrereleaseAndErrors() {
        val available = VersionComparator.parseReleaseFields(
            tag = "v0.6.0",
            htmlUrl = "https://github.com/799953468/WearBrigde/releases/tag/v0.6.0",
            body = "Changelog text",
            publishedAt = "2026-12-12T10:00:00Z",
            currentVersion = "0.5.0",
            apkDownloadUrl = "https://github.com/799953468/WearBrigde/releases/download/v0.6.0/WearBridge-v0.6.0.apk",
        )
        assertTrue(available is UpdateCheckResult.Available)
        val info = (available as UpdateCheckResult.Available).info
        assertEquals("v0.6.0", info.tag)
        assertEquals("0.6.0", info.version)
        assertEquals("Changelog text", info.notes)
        assertEquals("2026-12-12T10:00:00Z", info.publishedAt)
        assertFalse(info.isPrerelease)
        assertEquals(
            "https://github.com/799953468/WearBrigde/releases/download/v0.6.0/WearBridge-v0.6.0.apk",
            info.apkDownloadUrl,
        )

        val prereleaseByTag = VersionComparator.parseReleaseFields(
            tag = "v0.9.0-beta.1",
            htmlUrl = "",
            body = "Beta notes",
            publishedAt = "",
            currentVersion = "0.8.0",
            prerelease = false,
        ) as UpdateCheckResult.Available
        assertTrue(prereleaseByTag.info.isPrerelease)

        val prereleaseByFlag = VersionComparator.parseReleaseFields(
            tag = "v0.9.0",
            htmlUrl = "",
            body = "Flagged prerelease",
            publishedAt = "",
            currentVersion = "0.8.0",
            prerelease = true,
        ) as UpdateCheckResult.Available
        assertTrue(prereleaseByFlag.info.isPrerelease)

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
    fun parseAtomFeedRespectsUpdateChannel() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <updated>2026-12-18T12:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.2"/>
                <title>v0.9.0-beta.2</title>
              </entry>
              <entry>
                <updated>2026-12-12T08:30:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/799953468/WearBrigde/releases/tag/v0.8.2"/>
                <title>v0.8.2</title>
              </entry>
            </feed>
        """.trimIndent()

        // STABLE channel skips v0.9.0-beta.2 and picks v0.8.2
        val stableResult = VersionComparator.parseAtomFeed(
            xml = xml,
            currentVersion = "0.8.0",
            channel = UpdateChannel.STABLE,
        ) as UpdateCheckResult.Available
        assertEquals("v0.8.2", stableResult.info.tag)
        assertFalse(stableResult.info.isPrerelease)

        assertEquals(
            UpdateCheckResult.UpToDate,
            VersionComparator.parseAtomFeed(xml, currentVersion = "0.8.2", channel = UpdateChannel.STABLE),
        )

        // BETA channel picks v0.9.0-beta.2 over v0.8.2
        val betaResult = VersionComparator.parseAtomFeed(
            xml = xml,
            currentVersion = "0.8.2",
            channel = UpdateChannel.BETA,
        ) as UpdateCheckResult.Available
        assertEquals("v0.9.0-beta.2", betaResult.info.tag)
        assertTrue(betaResult.info.isPrerelease)

        assertTrue(
            VersionComparator.parseAtomFeed("<feed></feed>", "0.5.0") is UpdateCheckResult.Failed,
        )
    }
}
