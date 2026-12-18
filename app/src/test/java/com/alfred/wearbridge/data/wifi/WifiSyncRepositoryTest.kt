package com.alfred.wearbridge.data.wifi

import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.wifi.WifiSyncPayload
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiSyncRepositoryTest {

    @Test
    fun syncReadsXmlAndDispatchesPayloadWithoutLeakingPasswordsToStatus() {
        val sampleXml = """
            <WifiConfigStoreData>
              <NetworkList>
                <Network>
                  <WifiConfiguration>
                    <string name="SSID">&quot;StudioWiFi&quot;</string>
                    <string name="PreSharedKey">&quot;TopSecret999&quot;</string>
                    <SecurityParamsList>
                      <SecurityParams>
                        <int name="SecurityType" value="2" />
                      </SecurityParams>
                    </SecurityParamsList>
                  </WifiConfiguration>
                </Network>
              </NetworkList>
            </WifiConfigStoreData>
        """.trimIndent()

        val sentTargets = mutableListOf<String>()
        var capturedPayload: WifiSyncPayload? = null
        val prefs = FakePrefs()
        val repo = WifiSyncRepository(
            shell = FakeShell { ShellResult(0, sampleXml) },
            prefsOverride = prefs,
            broadcastSender = { pkg, payload, _ ->
                sentTargets.add(pkg)
                capturedPayload = payload
                true
            },
            nowMs = { 1_700_000_000_000L },
        )

        val result = repo.syncSavedNetworksToWatch(force = true)
        assertTrue(result.ok)
        assertEquals(1, result.networkCount)
        assertEquals(PackageNames.PLUGIN_PACKAGES, sentTargets)
        val payload = requireNotNull(capturedPayload)
        assertTrue(payload.json.contains("StudioWiFi"))
        assertTrue(payload.json.contains("TopSecret999"))

        // Persisted status & result message must NEVER contain credentials.
        assertFalse(result.message.contains("TopSecret999"))
        assertFalse(repo.currentStatus().lastMessage.contains("TopSecret999"))
        assertEquals(1, repo.currentStatus().lastNetworkCount)
        assertEquals(true, repo.currentStatus().lastSuccess)
    }

    @Test
    fun handlesRootDeniedAndPluginResultCallback() {
        val prefs = FakePrefs()
        val repo = WifiSyncRepository(
            shell = FakeShell { ShellResult(-1, "su denied") },
            prefsOverride = prefs,
            broadcastSender = { _, _, _ -> true },
            nowMs = { 5_000L },
        )

        val failed = repo.syncSavedNetworksToWatch()
        assertFalse(failed.ok)
        assertEquals(0, failed.networkCount)
        assertEquals(false, repo.currentStatus().lastSuccess)

        repo.recordPluginResult(
            success = true,
            networkCount = 4,
            targetCount = 1,
            detail = "已推送 4 个 Wi-Fi 配置",
            timeMs = 9_000L,
        )
        val updated = repo.currentStatus()
        assertEquals(true, updated.lastSuccess)
        assertEquals(4, updated.lastNetworkCount)
        assertEquals(9_000L, updated.lastSyncAtMs)
        assertEquals("已推送 4 个 Wi-Fi 配置", updated.lastMessage)
    }

    private class FakeShell(
        private val handler: (Array<out String>) -> ShellResult,
    ) : ShellExecutor {
        override fun exec(vararg commands: String, timeoutSec: Long): ShellResult = handler(commands)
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
