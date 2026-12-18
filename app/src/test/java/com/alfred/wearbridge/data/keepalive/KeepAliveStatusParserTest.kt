package com.alfred.wearbridge.data.keepalive

import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.PackageNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveStatusParserTest {

    private val targets = listOf(
        KeepAliveTarget(PackageNames.MODULE, "WearBridge", KeepAliveTargetTier.CORE),
        KeepAliveTarget(PackageNames.PLUGIN, "Galaxy Watch 插件", KeepAliveTargetTier.CORE, isPlugin = true),
        KeepAliveTarget(PackageNames.SHEALTH, "三星健康", KeepAliveTargetTier.EXTENDED),
    )

    @Test
    fun parsesHealthyFrozenAndDeadTargetsAccurately() {
        val output = """
            ${KeepAliveCommandBuilder.MARKER_UID}
            0
            ${KeepAliveCommandBuilder.MARKER_DOZE}
            system,com.android.vending,10100
            user,${PackageNames.MODULE},10301
            user,${PackageNames.PLUGIN},10302
            ${KeepAliveCommandBuilder.MARKER_PROCS}
            PROC|${PackageNames.MODULE}|1200|-700|ep_poll|0
            PROC|${PackageNames.PLUGIN}:remote|2205|200|ep_poll|0
            PROC|${PackageNames.PLUGIN}|2201|-700|do_freezer_trap|0
            PROC|${PackageNames.SHEALTH}:remote|3300|500|ep_poll|1
            ${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${PackageNames.MODULE}
            BUCKET|10
            APPOPS|Uid mode: RUN_ANY_IN_BACKGROUND: allow
            ${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${PackageNames.PLUGIN}
            BUCKET|5
            APPOPS|RUN_ANY_IN_BACKGROUND: allow; time=+5m
            ${KeepAliveCommandBuilder.MARKER_PKG_PREFIX}${PackageNames.SHEALTH}
            BUCKET|40
            APPOPS|RUN_ANY_IN_BACKGROUND: ignore
        """.trimIndent()

        val parsed = KeepAliveStatusParser.parseInspectOutput(output, targets)
        assertTrue(parsed.rootGranted)
        assertEquals(3, parsed.statuses.size)

        val module = parsed.statuses[0]
        assertTrue(module.inDozeWhitelist)
        assertEquals(StandbyBucket.ACTIVE, module.standbyBucket)
        assertTrue(module.backgroundAllowed)
        assertTrue(module.policyReady)
        assertTrue(module.isRunning)
        assertFalse(module.isFrozen)
        assertEquals(-700, module.bestOomAdj)
        assertTrue(module.isOomProtected)

        val plugin = parsed.statuses[1]
        assertTrue(plugin.inDozeWhitelist)
        assertEquals(StandbyBucket.EXEMPTED, plugin.standbyBucket)
        assertTrue(plugin.backgroundAllowed)
        assertEquals(2, plugin.processes.size)
        // Main process sorted before subprocess
        assertEquals(PackageNames.PLUGIN, plugin.processes[0].processName)
        assertEquals("${PackageNames.PLUGIN}:remote", plugin.processes[1].processName)
        assertEquals(-700, plugin.bestOomAdj)
        // Detected frozen via wchan = do_freezer_trap
        assertTrue(plugin.isFrozen)

        val shealth = parsed.statuses[2]
        assertFalse(shealth.inDozeWhitelist)
        assertEquals(StandbyBucket.RARE, shealth.standbyBucket)
        assertFalse(shealth.backgroundAllowed)
        assertFalse(shealth.policyReady)
        assertTrue(shealth.isRunning)
        // Detected frozen via cgroup.freeze = 1
        assertTrue(shealth.isFrozen)
        assertFalse(shealth.isOomProtected)
    }

    @Test
    fun returnsUnprivilegedWhenUidIsNotZero() {
        val output = """
            ${KeepAliveCommandBuilder.MARKER_UID}
            2000
            ${KeepAliveCommandBuilder.MARKER_DOZE}
            user,${PackageNames.MODULE},10301
        """.trimIndent()

        val parsed = KeepAliveStatusParser.parseInspectOutput(output, targets)
        assertFalse(parsed.rootGranted)
        assertTrue(parsed.statuses.isEmpty())
    }

    @Test
    fun parsesApplyOutputMetricsAndDeduplicatesRevivedPackages() {
        val output = """
            ${KeepAliveCommandBuilder.MARKER_UID}
            0
            ${KeepAliveCommandBuilder.MARKER_EVENTS}
            REVIVED|${PackageNames.PLUGIN}
            REVIVED|${PackageNames.PLUGIN}
            THAWED|${PackageNames.PLUGIN}|2201
            OOM|${PackageNames.MODULE}|1200|-700
            OOM|${PackageNames.PLUGIN}|2201|-700
        """.trimIndent()

        val metrics = KeepAliveStatusParser.parseApplyOutput(output)
        assertTrue(metrics.rootGranted)
        assertEquals(2, metrics.oomProtectedPids)
        assertEquals(1, metrics.thawedPids)
        assertEquals(listOf(PackageNames.PLUGIN), metrics.revivedPackages)
    }

    @Test
    fun standbyBucketParsesNumbersAndNames() {
        assertEquals(StandbyBucket.EXEMPTED, StandbyBucket.parse("5"))
        assertEquals(StandbyBucket.ACTIVE, StandbyBucket.parse("10"))
        assertEquals(StandbyBucket.WORKING_SET, StandbyBucket.parse("20"))
        assertEquals(StandbyBucket.FREQUENT, StandbyBucket.parse("30"))
        assertEquals(StandbyBucket.RARE, StandbyBucket.parse("40"))
        assertEquals(StandbyBucket.RESTRICTED, StandbyBucket.parse("45"))
        assertEquals(StandbyBucket.ACTIVE, StandbyBucket.parse("ACTIVE"))
        assertEquals(StandbyBucket.WORKING_SET, StandbyBucket.parse("working_set"))
        assertEquals(StandbyBucket.UNKNOWN, StandbyBucket.parse(""))
        assertEquals(StandbyBucket.UNKNOWN, StandbyBucket.parse(null))
        assertTrue(StandbyBucket.EXEMPTED.isOptimal)
        assertTrue(StandbyBucket.ACTIVE.isOptimal)
        assertFalse(StandbyBucket.WORKING_SET.isOptimal)
    }

    @Test
    fun keepAliveConfigRoundTripsAndClampsInterval() {
        val prefs = InMemoryPrefs()
        assertEquals(KeepAliveConfig(), KeepAliveConfig.from(prefs))

        val custom = KeepAliveConfig(
            enabled = true,
            protectOom = false,
            autoRevivePlugin = false,
            applyOnBoot = false,
            includeExtendedApps = true,
            guardIntervalMin = 60,
        )
        custom.writeTo(prefs.edit()).apply()
        assertEquals(custom, KeepAliveConfig.from(prefs))

        val clampedPrefs = InMemoryPrefs()
        KeepAliveConfig(guardIntervalMin = 9999).writeTo(clampedPrefs.edit()).apply()
        assertEquals(KeepAliveConfig.MAX_GUARD_INTERVAL_MIN, KeepAliveConfig.from(clampedPrefs).guardIntervalMin)

        clampedPrefs.edit().putInt(KeepAliveConfig.KEY_GUARD_INTERVAL_MIN, -20).apply()
        assertEquals(KeepAliveConfig.MIN_GUARD_INTERVAL_MIN, KeepAliveConfig.from(clampedPrefs).guardIntervalMin)

        assertNull(TargetKeepAliveStatus(targets[0]).bestOomAdj)
    }

    private class InMemoryPrefs : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()
        override fun getAll(): Map<String, *> = data.toMap()
        override fun getString(key: String, defValue: String?) = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) = data[key] as? Set<String> ?: defValues
        override fun getInt(key: String, defValue: Int) = data[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long) = data[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float) = data[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = data[key] as? Boolean ?: defValue
        override fun contains(key: String) = key in data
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
                if (clear) data.clear()
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
                pending.clear()
            }
        }
    }
}
