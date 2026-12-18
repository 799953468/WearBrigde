package com.alfred.wearbridge.data.update

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRepositoryTest {

    private class InMemoryChannelStore(
        var key: String? = null,
    ) : UpdateChannelStore {
        override fun readChannelKey(): String? = key
        override fun writeChannelKey(key: String) {
            this.key = key
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        val values = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String?, defValue: String?): String? =
            (values[key] as? String) ?: defValue

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = (values[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (values[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (values[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = value
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this
            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) pending[key] = null
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearAll = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) values.clear()
                for ((k, v) in pending) {
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }
    }

    @Test
    fun defaultsChannelBasedOnCurrentVersionAndPersistsSelection() {
        val stableStore = InMemoryChannelStore()
        val stableRepo = UpdateRepository(
            channelStore = stableStore,
            currentVersionProvider = { "0.8.0" },
        )
        assertEquals(UpdateChannel.STABLE, stableRepo.currentChannel())

        stableRepo.setChannel(UpdateChannel.BETA)
        assertEquals("beta", stableStore.key)
        assertEquals(UpdateChannel.BETA, stableRepo.currentChannel())

        // Recreating repository with same backing store restores persisted channel
        val reloadedRepo = UpdateRepository(
            channelStore = stableStore,
            currentVersionProvider = { "0.8.0" },
        )
        assertEquals(UpdateChannel.BETA, reloadedRepo.currentChannel())

        // Prerelease build defaults to BETA when never explicitly set
        val betaDefaultRepo = UpdateRepository(
            channelStore = InMemoryChannelStore(),
            currentVersionProvider = { "0.9.0-beta.1" },
        )
        assertEquals(UpdateChannel.BETA, betaDefaultRepo.currentChannel())

        // Explicit STABLE choice overrides prerelease default
        betaDefaultRepo.setChannel(UpdateChannel.STABLE)
        assertEquals(UpdateChannel.STABLE, betaDefaultRepo.currentChannel())

        // Unknown/corrupt stored key falls back cleanly to version-derived default
        val corruptStore = InMemoryChannelStore(key = "canary")
        val corruptRepo = UpdateRepository(
            channelStore = corruptStore,
            currentVersionProvider = { "0.9.0-rc.1+sha" },
        )
        assertEquals(UpdateChannel.BETA, corruptRepo.currentChannel())
    }

    @Test
    fun sharedPrefsChannelStorePersistsExactKeyAndValues() {
        val fakePrefs = FakeSharedPreferences()
        val store = SharedPrefsUpdateChannelStore(fakePrefs)
        assertNull(store.readChannelKey())

        val repo = UpdateRepository(
            channelStore = store,
            currentVersionProvider = { "0.8.0" },
        )
        assertEquals(UpdateChannel.STABLE, repo.currentChannel())

        repo.setChannel(UpdateChannel.BETA)
        assertEquals("beta", fakePrefs.getString(SharedPrefsUpdateChannelStore.KEY_UPDATE_CHANNEL, null))
        assertEquals(UpdateChannel.BETA, repo.currentChannel())

        repo.setChannel(UpdateChannel.STABLE)
        assertEquals("stable", fakePrefs.getString(SharedPrefsUpdateChannelStore.KEY_UPDATE_CHANNEL, null))
        assertEquals(UpdateChannel.STABLE, repo.currentChannel())
    }

    @Test
    fun stableChannelIgnoresPrereleasesAndDrafts() {
        val releasesJson = """
            [
              {
                "tag_name": "v9.9.9",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v9.9.9",
                "body": "Draft release",
                "published_at": "2026-12-18T14:00:00Z",
                "draft": true,
                "prerelease": false,
                "assets": []
              },
              {
                "tag_name": "v0.9.0-beta.2",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.2",
                "body": "Beta 2",
                "published_at": "2026-12-18T12:00:00Z",
                "draft": false,
                "prerelease": true,
                "assets": []
              },
              {
                "tag_name": "v0.9.0-rc.1",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-rc.1",
                "body": "Mislabeled prerelease tag with prerelease=false",
                "published_at": "2026-12-18T11:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": []
              },
              {
                "tag_name": "v0.8.5",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.8.5",
                "body": "Stable release notes",
                "published_at": "2026-12-15T09:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "WearBridge-v0.8.5.apk",
                    "content_type": "application/vnd.android.package-archive",
                    "browser_download_url": "https://github.com/799953468/WearBrigde/releases/download/v0.8.5/WearBridge-v0.8.5.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val result = UpdateRepository.evaluateReleasesListJson(
            json = releasesJson,
            currentVersion = "0.8.0",
            channel = UpdateChannel.STABLE,
        ) as UpdateCheckResult.Available

        assertEquals("v0.8.5", result.info.tag)
        assertEquals("0.8.5", result.info.version)
        assertFalse(result.info.isPrerelease)
        assertEquals(
            "https://github.com/799953468/WearBrigde/releases/download/v0.8.5/WearBridge-v0.8.5.apk",
            result.info.apkDownloadUrl,
        )

        // Already on 0.8.5 -> UpToDate on STABLE even though beta/rc/draft exist
        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateRepository.evaluateReleasesListJson(
                json = releasesJson,
                currentVersion = "0.8.5",
                channel = UpdateChannel.STABLE,
            ),
        )
    }

    @Test
    fun betaChannelSelectsHighestSemVerAndSkipsDrafts() {
        val releasesJson = """
            [
              {
                "tag_name": "v1.0.0",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v1.0.0",
                "body": "Unpublished draft",
                "published_at": "2026-12-19T00:00:00Z",
                "draft": true,
                "prerelease": false,
                "assets": []
              },
              {
                "tag_name": "v0.9.0-beta.2",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.2",
                "body": "Beta 2",
                "published_at": "2026-12-17T00:00:00Z",
                "draft": false,
                "prerelease": true,
                "assets": []
              },
              {
                "tag_name": "v0.9.0-beta.10",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.10",
                "body": "Beta 10\n- Fixed sync",
                "published_at": "2026-12-18T10:00:00Z",
                "draft": false,
                "prerelease": true,
                "assets": [
                  {
                    "name": "checksums.sha256",
                    "content_type": "text/plain",
                    "browser_download_url": "https://example.com/checksums.sha256"
                  },
                  {
                    "name": "WearBridge-v0.9.0-beta.10.apk",
                    "content_type": "application/vnd.android.package-archive",
                    "browser_download_url": "https://github.com/799953468/WearBrigde/releases/download/v0.9.0-beta.10/WearBridge-v0.9.0-beta.10.apk"
                  }
                ]
              },
              {
                "tag_name": "v0.8.5",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.8.5",
                "body": "Older stable",
                "published_at": "2026-12-15T00:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": []
              }
            ]
        """.trimIndent()

        val result = UpdateRepository.evaluateReleasesListJson(
            json = releasesJson,
            currentVersion = "0.9.0-beta.2",
            channel = UpdateChannel.BETA,
        ) as UpdateCheckResult.Available

        assertEquals("v0.9.0-beta.10", result.info.tag)
        assertTrue(result.info.isPrerelease)
        assertEquals("Beta 10\n- Fixed sync", result.info.notes)
        assertEquals(
            "https://github.com/799953468/WearBrigde/releases/download/v0.9.0-beta.10/WearBridge-v0.9.0-beta.10.apk",
            result.info.apkDownloadUrl,
        )

        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateRepository.evaluateReleasesListJson(
                json = releasesJson,
                currentVersion = "0.9.0-beta.10",
                channel = UpdateChannel.BETA,
            ),
        )
    }

    @Test
    fun betaChannelGraduatesToStableReleaseOverBeta() {
        val releasesJson = """
            [
              {
                "tag_name": "v0.9.0-beta.10",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0-beta.10",
                "body": "Last beta",
                "published_at": "2026-12-17T00:00:00Z",
                "draft": false,
                "prerelease": true,
                "assets": []
              },
              {
                "tag_name": "v0.9.0",
                "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.0",
                "body": "Official stable 0.9.0",
                "published_at": "2026-12-18T12:00:00Z",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "WearBridge-v0.9.0.apk",
                    "browser_download_url": "https://github.com/799953468/WearBrigde/releases/download/v0.9.0/WearBridge-v0.9.0.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val result = UpdateRepository.evaluateReleasesListJson(
            json = releasesJson,
            currentVersion = "0.9.0-beta.10",
            channel = UpdateChannel.BETA,
        ) as UpdateCheckResult.Available

        assertEquals("v0.9.0", result.info.tag)
        assertEquals("0.9.0", result.info.version)
        assertFalse(result.info.isPrerelease)
        assertEquals(
            "https://github.com/799953468/WearBrigde/releases/download/v0.9.0/WearBridge-v0.9.0.apk",
            result.info.apkDownloadUrl,
        )
    }

    @Test
    fun extractsReleaseApkOverDebugApkAndParsesEscapedMarkdownNotes() {
        val latestJson = """
            {
              "tag_name": "v0.9.1",
              "html_url": "https://github.com/799953468/WearBrigde/releases/tag/v0.9.1",
              "body": "### \u66f4\u65b0\u5185\u5bb9\r\n- Fix \"quotes\" & \\path\\ {ok} [1, 2]",
              "published_at": "2026-12-18T15:00:00Z",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "WearBridge-v0.9.1-debug.apk",
                  "content_type": "application/vnd.android.package-archive",
                  "browser_download_url": "https://example.com/debug.apk"
                },
                {
                  "name": "WearBridge-v0.9.1.apk",
                  "content_type": "application/vnd.android.package-archive",
                  "size": 8388608,
                  "browser_download_url": "https://example.com/release.apk"
                }
              ]
            }
        """.trimIndent()

        val result = UpdateRepository.evaluateLatestReleaseJson(
            json = latestJson,
            currentVersion = "0.9.0",
        ) as UpdateCheckResult.Available

        assertEquals("v0.9.1", result.info.tag)
        assertEquals("### 更新内容\r\n- Fix \"quotes\" & \\path\\ {ok} [1, 2]", result.info.notes)
        assertEquals("https://example.com/release.apk", result.info.apkDownloadUrl)
        assertEquals("WearBridge-v0.9.1.apk", result.info.apkFileName)
        assertEquals(8_388_608L, result.info.apkSizeBytes)
        assertFalse(result.info.isPrerelease)
    }

    @Test
    fun latestReleaseJsonRejectsPrereleaseAndMalformedJson() {
        val prereleaseLatest = """
            {
              "tag_name": "v0.9.0-beta.1",
              "html_url": "https://example.com/beta",
              "body": "Beta",
              "published_at": "2026-12-18T15:00:00Z",
              "draft": false,
              "prerelease": true,
              "assets": []
            }
        """.trimIndent()

        assertEquals(
            UpdateCheckResult.UpToDate,
            UpdateRepository.evaluateLatestReleaseJson(prereleaseLatest, currentVersion = "0.8.0"),
        )

        assertTrue(
            UpdateRepository.evaluateLatestReleaseJson("{invalid", currentVersion = "0.8.0")
                is UpdateCheckResult.Failed,
        )
        assertTrue(
            UpdateRepository.evaluateReleasesListJson("{not-an-array}", "0.8.0", UpdateChannel.BETA)
                is UpdateCheckResult.Failed,
        )
    }
}
