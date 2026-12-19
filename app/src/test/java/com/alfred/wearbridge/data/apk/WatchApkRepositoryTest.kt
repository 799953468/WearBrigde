package com.alfred.wearbridge.data.apk

import android.content.SharedPreferences
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchApkRepositoryTest {

    private val sampleApk = StagedWatchApk(
        displayName = "Watch Demo",
        packageName = "com.example.watchdemo",
        versionName = "1.0.0",
        versionCode = 10L,
        sizeBytes = 123_456L,
        stagedFileName = "watch_demo.apk",
        stagedFilePath = "/cache/watch_apks/watch_demo.apk",
    )

    @Test
    fun pushFailsCleanlyWhenNoWatchPluginInstalled() {
        val prefs = FakePrefs()
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { emptyList() },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 10_000L },
        )

        val result = repo.pushStagedApk(sampleApk, WatchApkTransferMode.AUTO)
        assertFalse(result.ok)
        assertEquals(WatchApkPushStage.FAILED, repo.currentStatus().stage)
        assertEquals(false, repo.currentStatus().lastSuccess)
        assertEquals("com.example.watchdemo", repo.currentStatus().lastPackageName)
    }

    @Test
    fun pushDispatchesToInstalledPluginsAndHandlesPluginCallbacks() {
        val prefs = FakePrefs()
        val dispatched = mutableListOf<Triple<String, StagedWatchApk, WatchApkTransferMode>>()
        val primaryPlugin = PackageNames.PLUGIN_PACKAGES.first()
        val installed = listOf(primaryPlugin)
        val repo = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { installed },
            broadcastSender = { pkg, apk, mode ->
                dispatched.add(Triple(pkg, apk, mode))
                true
            },
            nowMs = { 20_000L },
        )

        repo.setTransferMode(WatchApkTransferMode.BLUETOOTH_ONLY)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo.currentTransferMode())

        val result = repo.pushStagedApk(sampleApk)
        assertTrue(result.ok)
        assertEquals(1, dispatched.size)
        assertEquals(primaryPlugin, dispatched.first().first)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, dispatched.first().third)
        assertEquals(WatchApkPushStage.SENDING, repo.currentStatus().stage)
        assertEquals(WatchApkTransport.BLUETOOTH, repo.currentStatus().lastTransport)
        assertNull(repo.currentStatus().lastSuccess)

        // Plugin reports progress
        repo.recordPluginResult(
            stage = WatchApkPushStage.SENDING,
            success = null,
            transport = WatchApkTransport.BLUETOOTH,
            appName = null,
            packageName = null,
            fileName = null,
            detail = "正在通过蓝牙通道发送…",
            timeMs = 21_000L,
        )
        assertEquals("Watch Demo", repo.currentStatus().lastAppName)
        assertEquals("正在通过蓝牙通道发送…", repo.currentStatus().lastMessage)

        // Plugin reports completion
        repo.recordPluginResult(
            stage = WatchApkPushStage.SENT,
            success = true,
            transport = WatchApkTransport.BLUETOOTH,
            appName = "Watch Demo",
            packageName = "com.example.watchdemo",
            fileName = "watch_demo.apk",
            detail = "已推送至手表，请在手表屏幕点击「安装」",
            timeMs = 25_000L,
        )
        val done = repo.currentStatus()
        assertEquals(WatchApkPushStage.SENT, done.stage)
        assertEquals(true, done.lastSuccess)
        assertEquals(25_000L, done.lastAtMs)
        assertEquals("已推送至手表，请在手表屏幕点击「安装」", done.lastMessage)
    }

    @Test
    fun coldRestartResetsInFlightSendingStageToIdleAndPreservesMode() {
        val prefs = FakePrefs()
        val primaryPlugin = PackageNames.PLUGIN_PACKAGES.first()
        val repo1 = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(primaryPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 30_000L },
        )
        repo1.setTransferMode(WatchApkTransferMode.BLUETOOTH_ONLY)
        repo1.pushStagedApk(sampleApk, WatchApkTransferMode.BLUETOOTH_ONLY)
        assertEquals(WatchApkPushStage.SENDING, repo1.currentStatus().stage)

        // Simulate process restart with same SharedPreferences.
        val repo2 = WatchApkRepository(
            prefsOverride = prefs,
            installedPluginFinder = { listOf(primaryPlugin) },
            broadcastSender = { _, _, _ -> true },
            nowMs = { 40_000L },
        )
        assertEquals(WatchApkPushStage.IDLE, repo2.currentStatus().stage)
        assertEquals(WatchApkTransferMode.BLUETOOTH_ONLY, repo2.currentTransferMode())
        assertEquals("Watch Demo", repo2.currentStatus().lastAppName)
    }

    private class FakePrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()
        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) = map[key] as? Set<String> ?: defValues
        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clear) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                pending.clear()
            }
        }
    }
}
