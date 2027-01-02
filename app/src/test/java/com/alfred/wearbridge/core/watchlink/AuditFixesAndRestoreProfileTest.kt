package com.alfred.wearbridge.core.watchlink

import android.content.SharedPreferences
import com.alfred.wearbridge.core.compat.ResolutionStrategy
import com.alfred.wearbridge.core.compat.WearBridgeHookCatalog
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.core.telemetry.WatchBatterySample
import com.alfred.wearbridge.core.telemetry.WatchChargingState
import com.alfred.wearbridge.core.telemetry.WatchConnectionType
import com.alfred.wearbridge.core.telemetry.WatchTelemetryPolicy
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.data.keepalive.KeepAliveCommandBuilder
import com.alfred.wearbridge.data.keepalive.KeepAliveRepository
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import com.alfred.wearbridge.ui.extensions.parseWatchClipboardResult
import com.alfred.wearbridge.ui.extensions.parseWatchPackageListOutput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditFixesAndRestoreProfileTest {

    @Test
    fun catalog_supportsSHealth714004AndShm154004WithoutUnsafeObfuscatedVersionPrefixes() {
        val registry = WearBridgeHookCatalog.registry
        val shealthRegion = registry.unitById(WearBridgeHookCatalog.UNIT_SHEALTH_CHINA_ACCOUNT)!!
        val chinaAccount = shealthRegion.points.first { it.pointId == "china_account_predicate" }
        val profileEntries = chinaAccount.strategies
            .filterIsInstance<ResolutionStrategy.VersionProfiledMap>()
            .flatMap { it.profiles }
        assertTrue(
            profileEntries.any {
                it.target.owner == "wun" &&
                    it.target.name == "t0" &&
                    it.minVersionCode == 7_014_004L &&
                    it.maxVersionCode == 7_014_004L
            },
        )
        // No obfuscated VersionProfileEntry should rely on a multi-build versionNamePrefix without versionCode bounds.
        for (unit in registry.units) {
            for (point in unit.points) {
                for (strategy in point.strategies) {
                    if (strategy is ResolutionStrategy.VersionProfiledMap) {
                        for (entry in strategy.profiles) {
                            if (!entry.versionNamePrefix.isNullOrEmpty()) {
                                assertNotNull("Expected minVersionCode on ${point.pointId}", entry.minVersionCode)
                            }
                        }
                    }
                }
            }
        }

        val shmCore = registry.unitById(WearBridgeHookCatalog.UNIT_SHM_CORE)!!
        val ecgTnc = shmCore.points.first { it.pointId == "ecg_tnc" }
        val ecgEntries = ecgTnc.strategies
            .filterIsInstance<ResolutionStrategy.VersionProfiledMap>()
            .flatMap { it.profiles }
        assertTrue(
            ecgEntries.any {
                it.target.owner == "gc.c" &&
                    it.target.name == "e" &&
                    it.minVersionCode == 1_504_004L &&
                    it.maxVersionCode == 1_504_004L
            },
        )
    }

    @Test
    fun keepAliveScriptsAndRepo_coverHyperOs4AppsCgroupAndDisambiguateActiveWatchPlugin() {
        val inspect = KeepAliveCommandBuilder.buildInspectScript(listOf(PackageNames.MODULE)).joinToString("\n")
        val apply = KeepAliveCommandBuilder.buildApplyScript(listOf(PackageNames.MODULE), protectOom = true).joinToString("\n")
        assertTrue(inspect.contains("/sys/fs/cgroup/apps/uid_\$nuid/pid_\$pid/cgroup.freeze"))
        assertTrue(inspect.contains("/proc/\$pid/cgroup"))
        assertTrue(apply.contains("/sys/fs/cgroup/apps/uid_\$nuid/pid_\$pid/cgroup.freeze"))
        assertTrue(apply.contains("/proc/\$pid/cgroup"))

        val installed = setOf(PackageNames.PLUGIN, PackageNames.WATER_PLUGIN, PackageNames.WEARABLE)
        val versions = mapOf(
            PackageNames.PLUGIN to "2.2.17.26120151",
            PackageNames.WATER_PLUGIN to "2.2.11.26071051",
        )
        var lastScript = ""
        val repo = KeepAliveRepository(
            shell = object : ShellExecutor {
                override fun exec(vararg commands: String, timeoutSec: Long): ShellResult {
                    lastScript = commands.joinToString("\n")
                    return ShellResult(0, "${KeepAliveCommandBuilder.MARKER_UID}\n0\n${KeepAliveCommandBuilder.MARKER_EVENTS}")
                }
            },
            prefsOverride = InMemoryPrefs(),
            installedCheck = { pkg -> pkg in installed },
            activePluginVersionProvider = { "2.2.17.26120151" },
            packageVersionFinder = { pkg -> versions[pkg] },
        )

        val activeTargets = repo.resolveTargets(includeExtended = false).map { it.packageName }
        assertTrue(PackageNames.PLUGIN in activeTargets)
        assertFalse(PackageNames.WATER_PLUGIN in activeTargets)

        // restoreDefaults must still include inactive legacy plugins so their system policy is cleaned up too.
        assertTrue(repo.restoreDefaults().ok)
        assertTrue(lastScript.contains("dumpsys deviceidle whitelist -${PackageNames.PLUGIN}"))
        assertTrue(lastScript.contains("dumpsys deviceidle whitelist -${PackageNames.WATER_PLUGIN}"))
    }

    @Test
    fun protectedFullBelow95ThresholdDoesNotSpamFullAlertOnTrickleDrop() {
        val config = SyncConfig(
            watchBatteryTelemetry = true,
            watchFullChargeAlert = true,
            watchFullChargeThreshold = 95,
        )
        val start = WatchTelemetryState(connectionType = WatchConnectionType.BLUETOOTH)

        // 1. Watch hits 90% charge limit (PROTECTED_FULL) -> alerts ONCE
        val t1 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = start,
            sample = WatchBatterySample(
                batteryLevel = 90,
                chargingState = WatchChargingState.PROTECTED_FULL,
                isProtectedFully = true,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 1_000L,
        )
        assertTrue(t1.triggerFullChargeAlert)
        assertTrue(t1.nextState.fullChargeAlertedForCycle)

        // 2. While still PROTECTED_FULL, battery trickles from 90% -> 88% -> 87% (< 95 - 5 = 90)
        // Must NOT reset cycle latch or re-fire full-charge alert!
        val t2 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = t1.nextState,
            sample = WatchBatterySample(
                batteryLevel = 88,
                chargingState = WatchChargingState.PROTECTED_FULL,
                isProtectedFully = true,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 2_000L,
        )
        assertFalse(t2.triggerFullChargeAlert)
        assertTrue(t2.nextState.fullChargeAlertedForCycle)

        val t3 = WatchTelemetryPolicy.evaluateBatteryUpdate(
            previous = t2.nextState,
            sample = WatchBatterySample(
                batteryLevel = 87,
                chargingState = WatchChargingState.PROTECTED_FULL,
                isProtectedFully = true,
                connectionType = WatchConnectionType.BLUETOOTH,
            ),
            config = config,
            nowMs = 3_000L,
        )
        assertFalse(t3.triggerFullChargeAlert)
        assertTrue(t3.nextState.fullChargeAlertedForCycle)
    }

    @Test
    fun deviceProfile_detectsFlymeViaDisplayIdAndMeizuFallback() {
        val flymeDisplay = DeviceProfile.detectFromProperties(
            props = mapOf("ro.build.display.id" to "Flyme 11.2.0.0A"),
            manufacturer = "MEIZU",
            brand = "meizu",
            model = "M481Q",
            sdkInt = 35,
        )
        assertEquals(RomFamily.FLYME, flymeDisplay.romFamily)

        val flymePublished = DeviceProfile.detectFromProperties(
            props = mapOf("ro.flyme.published" to "true"),
            manufacturer = "Meizu",
            sdkInt = 35,
        )
        assertEquals(RomFamily.FLYME, flymePublished.romFamily)
    }

    @Test
    fun watchRestoreProfile_roundTripsPrefsAndEvaluatesColdRebootProbe() {
        val prefs = InMemoryPrefs()
        val custom = WatchRestoreProfile(
            autoRestoreOnConnect = true,
            gmsPro = true,
            enableGmsComponents = true,
            gmsNlp = false,
            omcOverlays = true,
            cleanCnCsc = true,
            spoofCsc = true,
            salesCode = "XAA",
            countryIso = "US",
            btHdAudio = true,
            chargeLimit = 85,
            dockClock = true,
            allowRestart = true,
        )
        WatchRestoreProfile.saveToPrefs(prefs, custom)
        val loaded = WatchRestoreProfile.loadFromPrefs(prefs)
        assertEquals(custom, loaded)

        val argsJson = loaded.toCommandArgsJson()
        assertTrue(argsJson.contains("\"action\":\"restore_profile\""))
        assertTrue(argsJson.contains("\"salesCode\":\"XAA\""))
        assertTrue(argsJson.contains("\"chargeLimit\":85"))
        assertTrue(argsJson.contains("\"dockClock\":true"))

        val coldBootProbe = WatchRestoreProfile.parseProbeOutput(
            "[profile.probe] rootd=1 gms_mount=0 csc_mount=0 skip_mount=0 sales=CHC iso=CN " +
                "rro_wcs=1 rro_burnin=1 cmiit_disabled=1 bt_ldac=0 batt_cap=100 dock_ambient=0",
        )
        assertNotNull(coldBootProbe)
        assertTrue(WatchRestoreProfile.needsColdRebootRestore(loaded, coldBootProbe!!))

        val alreadyAppliedProbe = WatchRestoreProfile.parseProbeOutput(
            "[profile.probe] rootd=1 gms_mount=1 csc_mount=1 skip_mount=1 sales=XAA iso=US " +
                "rro_wcs=1 rro_burnin=1 cmiit_disabled=1 bt_ldac=1 batt_cap=85 dock_ambient=1",
        )
        assertNotNull(alreadyAppliedProbe)
        assertFalse(WatchRestoreProfile.needsColdRebootRestore(loaded, alreadyAppliedProbe!!))
    }

    @Test
    fun toolkitParsers_extractPackagesAndClipboardCleanly() {
        val pkgOut = """
            [pkg.safe_state] branch=KDP_AZL2 states=com.sec.android.diagmonagent=frozen,com.samsung.android.bixby.wakeup=enabled
            [pkg.disabled] count=2 pkgs=com.sec.android.diagmonagent,com.samsung.android.app.sreminder
            [pkg.third_party] count=1 pkgs=com.tencent.watchwechat
        """.trimIndent()
        val items = parseWatchPackageListOutput(pkgOut)
        assertEquals(4, items.size)
        assertEquals("已冻结", items.first { it.packageName == "com.sec.android.diagmonagent" }.tag)
        assertEquals("第三方", items.first { it.packageName == "com.tencent.watchwechat" }.tag)

        val clipOut = "[tweak.clipboard] len=11 text=Hello\\nWatch"
        assertEquals("Hello\nWatch", parseWatchClipboardResult(clipOut))
    }

    private class InMemoryPrefs : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()
        override fun getAll(): Map<String, *> = data.toMap()
        override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? =
            data[key] as? Set<String> ?: defValues
        override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) {
                    data.clear()
                }
                for ((k, v) in pending) {
                    if (v == null) {
                        data.remove(k)
                    } else {
                        data[k] = v
                    }
                }
                pending.clear()
            }
        }
    }
}
