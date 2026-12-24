package com.alfred.wearbridge.data.keepalive

import android.content.SharedPreferences
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityAvailability
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.CapabilityResolution
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.DeviceProfile
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveRepositoryTest {

    @Test
    fun resolvesOnlyInstalledCoreAndExtendedTargets() {
        val installed = setOf(
            PackageNames.PLUGIN_WATCH7,
            PackageNames.WEARABLE,
            PackageNames.SHEALTH,
            PackageNames.DESKCLOCK,
        )
        val repo = KeepAliveRepository(
            shell = FakeShell { ShellResult(0, "") },
            prefsOverride = FakePrefs(),
            installedCheck = { it in installed },
        )

        val coreOnly = repo.resolveTargets(includeExtended = false)
        assertEquals(
            listOf(PackageNames.MODULE, PackageNames.PLUGIN_WATCH7, PackageNames.WEARABLE),
            coreOnly.map { it.packageName },
        )
        assertTrue(coreOnly.first { it.packageName == PackageNames.PLUGIN_WATCH7 }.isPlugin)

        val withExtended = repo.resolveTargets(includeExtended = true)
        assertEquals(
            listOf(
                PackageNames.MODULE,
                PackageNames.PLUGIN_WATCH7,
                PackageNames.WEARABLE,
                PackageNames.SHEALTH,
                PackageNames.DESKCLOCK,
            ),
            withExtended.map { it.packageName },
        )
    }

    @Test
    fun resolvesWatch6HeartAndWaterPluginsAsCorePluginTargets() {
        val installed = setOf(
            PackageNames.PLUGIN_WATCH6,
            PackageNames.HEART_PLUGIN,
            PackageNames.WATER_PLUGIN,
        )
        val repo = KeepAliveRepository(
            shell = FakeShell { ShellResult(0, "") },
            prefsOverride = FakePrefs(),
            installedCheck = { it in installed },
        )

        val targets = repo.resolveTargets(includeExtended = false)
        assertEquals(
            listOf(
                PackageNames.MODULE,
                PackageNames.PLUGIN_WATCH6,
                PackageNames.HEART_PLUGIN,
                PackageNames.WATER_PLUGIN,
            ),
            targets.map { it.packageName },
        )
        assertTrue(targets.first { it.packageName == PackageNames.PLUGIN_WATCH6 }.isPlugin)
        assertTrue(targets.first { it.packageName == PackageNames.HEART_PLUGIN }.isPlugin)
        assertTrue(targets.first { it.packageName == PackageNames.WATER_PLUGIN }.isPlugin)
    }

    @Test
    fun applyKeepAliveUsesPluginProviderAuthorityAndPersistsRunSummary() {
        var executedScript = ""
        val prefs = FakePrefs()
        val repo = KeepAliveRepository(
            shell = FakeShell { cmds ->
                executedScript = cmds.joinToString("\n")
                ShellResult(
                    0,
                    """
                        ${KeepAliveCommandBuilder.MARKER_UID}
                        0
                        ${KeepAliveCommandBuilder.MARKER_EVENTS}
                        REVIVED|${PackageNames.PLUGIN}
                        OOM|${PackageNames.MODULE}|100|-700
                        OOM|${PackageNames.PLUGIN}|200|-700
                    """.trimIndent(),
                )
            },
            prefsOverride = prefs,
            installedCheck = { it == PackageNames.PLUGIN || it == PackageNames.WEARABLE },
            providerAuthorityFinder = { pkg ->
                if (pkg == PackageNames.PLUGIN) "com.samsung.wearable.watchuniteplugin.provider" else null
            },
            nowMs = { 1_700_000_000_000L },
        )

        val result = repo.applyKeepAlive(
            trigger = "manual",
            config = KeepAliveConfig(enabled = true, protectOom = true, autoRevivePlugin = true),
        )

        assertTrue(result.ok)
        assertTrue(executedScript.contains("content://com.samsung.wearable.watchuniteplugin.provider"))
        assertTrue(result.summary.contains("已加固 3 个目标"))
        assertTrue(result.summary.contains("拉起 1 个插件"))
        assertTrue(result.summary.contains("OOM -700：2 进程"))

        val cached = repo.cachedState()
        assertEquals(1_700_000_000_000L, cached.lastRunAt)
        assertEquals(true, cached.lastRunOk)
        assertEquals(result.summary, cached.lastRunSummary)
    }

    @Test
    fun applyKeepAliveReportsPermanentFailureWhenRootDenied() {
        val prefs = FakePrefs()
        val repo = KeepAliveRepository(
            shell = FakeShell { ShellResult(-1, "无法获取 Root：su denied") },
            prefsOverride = prefs,
            installedCheck = { it == PackageNames.PLUGIN },
            nowMs = { 1234L },
        )

        val result = repo.applyKeepAlive(trigger = "periodic")
        assertFalse(result.ok)
        assertTrue(result.permanentFailure)
        assertEquals(false, repo.cachedState().lastRunOk)
    }

    @Test
    fun restoreDefaultsDisablesConfigAndRevertsBothCoreAndExtendedInstalledPackages() {
        var executedScript = ""
        val prefs = FakePrefs()
        val repo = KeepAliveRepository(
            shell = FakeShell { cmds ->
                executedScript = cmds.joinToString("\n")
                ShellResult(0, "${KeepAliveCommandBuilder.MARKER_UID}\n0")
            },
            prefsOverride = prefs,
            installedCheck = {
                it == PackageNames.PLUGIN || it == PackageNames.SHEALTH
            },
            nowMs = { 5678L },
        )
        repo.updateConfig { it.copy(enabled = true, includeExtendedApps = false) }

        val result = repo.restoreDefaults()

        assertTrue(result.ok)
        assertFalse(repo.currentConfig().enabled)
        assertTrue(executedScript.contains("dumpsys deviceidle whitelist -${PackageNames.MODULE}"))
        assertTrue(executedScript.contains("dumpsys deviceidle whitelist -${PackageNames.PLUGIN}"))
        assertTrue(executedScript.contains("dumpsys deviceidle whitelist -${PackageNames.SHEALTH}"))
    }

    @Test
    fun inspectStatusHandlesRootFailureGracefully() {
        val repo = KeepAliveRepository(
            shell = FakeShell { ShellResult(-1, "no su") },
            prefsOverride = FakePrefs(),
            installedCheck = { it == PackageNames.PLUGIN },
        )

        val state = repo.inspectStatus()
        assertTrue(state.hasChecked)
        assertFalse(state.isLoading)
        assertTrue(state.targets.isEmpty())
    }

    @Test
    fun injectsMiuiAppOpsOnlyOnXiaomiRomsAndExcludesUnadaptedDeskClock() {
        var pixelScript = ""
        val pixelCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.PIXEL_AOSP, manufacturer = "Google", sdkInt = 35),
            items = mapOf(
                CapabilityId.CLOCK_ALARM_BRIDGE to CapabilityResolution(
                    id = CapabilityId.CLOCK_ALARM_BRIDGE,
                    availability = CapabilityAvailability.HOST_APP_MISMATCH,
                    hostPackage = PackageNames.DESKCLOCK,
                ),
            ),
        )
        val pixelRepo = KeepAliveRepository(
            shell = FakeShell { cmds ->
                pixelScript = cmds.joinToString("\n")
                ShellResult(0, "${KeepAliveCommandBuilder.MARKER_UID}\n0\n${KeepAliveCommandBuilder.MARKER_EVENTS}")
            },
            prefsOverride = FakePrefs(),
            installedCheck = { it == PackageNames.PLUGIN || it == PackageNames.DESKCLOCK },
            capabilitiesProvider = { pixelCaps },
        )
        val pixelTargets = pixelRepo.resolveTargets(includeExtended = true).map { it.packageName }
        assertFalse(PackageNames.DESKCLOCK in pixelTargets)
        assertTrue(pixelRepo.applyKeepAlive().ok)
        assertFalse(pixelScript.contains("10008"))
        assertFalse(pixelScript.contains("10021"))

        var hyperScript = ""
        val hyperCaps = DeviceCapabilities(
            profile = DeviceProfile(romFamily = RomFamily.HYPER_OS, romVersion = "OS2.0", sdkInt = 35),
            items = emptyMap(),
        )
        val hyperRepo = KeepAliveRepository(
            shell = FakeShell { cmds ->
                hyperScript = cmds.joinToString("\n")
                ShellResult(0, "${KeepAliveCommandBuilder.MARKER_UID}\n0\n${KeepAliveCommandBuilder.MARKER_EVENTS}")
            },
            prefsOverride = FakePrefs(),
            installedCheck = { it == PackageNames.PLUGIN },
            capabilitiesProvider = { hyperCaps },
        )
        assertTrue(hyperRepo.applyKeepAlive().ok)
        assertTrue(hyperScript.contains("cmd appops set ${PackageNames.PLUGIN} 10008 allow"))
        assertTrue(hyperScript.contains("cmd appops set ${PackageNames.PLUGIN} 10021 allow"))
    }

    private class FakeShell(
        private val handler: (Array<out String>) -> ShellResult,
    ) : ShellExecutor {
        override fun exec(vararg commands: String, timeoutSec: Long): ShellResult = handler(commands)
    }

    private class FakePrefs : SharedPreferences {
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
