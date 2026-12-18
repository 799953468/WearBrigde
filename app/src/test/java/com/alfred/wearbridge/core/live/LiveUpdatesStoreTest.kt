package com.alfred.wearbridge.core.live

import android.content.SharedPreferences
import com.alfred.wearbridge.data.live.LiveUpdatesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesStoreTest {

    @Test
    fun recordsPushRemovalAndCapabilityPersistence() {
        val prefs = InMemoryPrefs()
        val store = LiveUpdatesStore(prefsOverride = prefs)

        assertEquals(0, store.current().activeCount)
        assertEquals(LiveBridgeCapability.LISTENER_NOT_GRANTED, store.current().capability)

        store.updateListenerConnected(true)
        assertTrue(store.current().listenerConnected)
        assertTrue(store.current().listenerGranted)

        val payload = LiveUpdatePayload(
            key = "ride-key",
            sourcePackage = "com.sdu.didi.psnger",
            category = LiveUpdateCategory.RIDE,
            sourceKind = LiveUpdateSourceKind.HYPEROS_FOCUS,
            title = "快车距您 2 分钟",
            text = "京A·12345",
            updatedAtMs = 1_234_567L,
        )
        store.recordBridgedPush(payload, listOf("ride-key"))
        store.updateCapability(
            capability = LiveBridgeCapability.NOWBAR_AND_NOTIFICATION_BRIDGE,
            nodeId = "node-watch-8",
            detail = "Now Bar 已同步",
        )

        val reloaded = LiveUpdatesStore(prefsOverride = prefs).current()
        assertEquals(1, reloaded.activeCount)
        assertEquals(listOf("ride-key"), reloaded.activeKeys)
        assertEquals("com.sdu.didi.psnger", reloaded.lastBridgedPackage)
        assertEquals("快车距您 2 分钟", reloaded.lastBridgedTitle)
        assertEquals("京A·12345", reloaded.lastBridgedText)
        assertEquals(LiveUpdateCategory.RIDE, reloaded.lastBridgedCategory)
        assertEquals(1_234_567L, reloaded.lastBridgedAtMs)
        assertEquals(LiveBridgeCapability.NOWBAR_AND_NOTIFICATION_BRIDGE, reloaded.capability)
        assertEquals("node-watch-8", reloaded.connectedWatchNodeId)
        assertEquals("Now Bar 已同步", reloaded.lastStatusDetail)

        store.recordBridgedRemoval(emptyList())
        assertEquals(0, store.current().activeCount)
        assertTrue(store.current().activeKeys.isEmpty())

        store.updateListenerConnected(false)
        assertFalse(store.current().listenerConnected)
    }

    private class InMemoryPrefs : SharedPreferences {
        private val map = mutableMapOf<String, Any?>()

        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) =
            map[key] as? Set<String> ?: defValues

        override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(
            l: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            l: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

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
