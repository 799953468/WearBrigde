package com.alfred.wearbridge.data.keepalive

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.data.platform.RomPowerAdapter
import com.alfred.wearbridge.data.shell.RootShell
import com.alfred.wearbridge.data.shell.ShellExecutor
import com.alfred.wearbridge.data.telemetry.EventLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Companion-app repository managing Root process keep-alive configuration, live process inspection,
 * policy + OOM enforcement, headless watch-plugin revival, and clean default-policy restoration.
 *
 * All shell-backed methods block and must run off the main thread.
 */
class KeepAliveRepository(
    context: Context? = null,
    private val shell: ShellExecutor = RootShell,
    private val eventLogStore: EventLogStore? = null,
    prefsOverride: SharedPreferences? = null,
    private val installedCheck: (String) -> Boolean = { pkg -> isPackageInstalled(context, pkg) },
    private val providerAuthorityFinder: (String) -> String? = { pkg ->
        findMainProcessProviderAuthority(context, pkg)
    },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val capabilitiesProvider: (() -> DeviceCapabilities)? = null,
    private val extraAppOpsProvider: () -> List<String> = {
        capabilitiesProvider?.invoke()?.profile?.let { RomPowerAdapter.forProfile(it).extraKeepAliveAppOps }
            .orEmpty()
    },
    private val activePluginVersionProvider: () -> String? = {
        readActivePluginVersion(context)
    },
    private val packageVersionFinder: (String) -> String? = { pkg ->
        findPackageVersionName(context, pkg)
    },
) {
    private val prefs: SharedPreferences? = prefsOverride
        ?: context?.applicationContext?.getSharedPreferences(
            KeepAliveConfig.PREFS_NAME,
            Context.MODE_PRIVATE,
        )

    private val _config = MutableStateFlow(prefs?.let(KeepAliveConfig::from) ?: KeepAliveConfig())
    val config: StateFlow<KeepAliveConfig> = _config.asStateFlow()

    private val applyRunning = AtomicBoolean(false)

    // Keep strong reference because SharedPreferences holds listeners weakly.
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { shared, key ->
        if (key != null && key.startsWith(CONFIG_KEY_PREFIX)) {
            _config.value = KeepAliveConfig.from(shared)
        }
    }

    init {
        prefs?.registerOnSharedPreferenceChangeListener(prefsListener)
    }

    fun currentConfig(): KeepAliveConfig = prefs?.let(KeepAliveConfig::from) ?: _config.value

    fun updateConfig(transform: (KeepAliveConfig) -> KeepAliveConfig): KeepAliveConfig {
        val next = transform(_config.value)
        _config.value = next
        prefs?.let { next.writeTo(it.edit()).apply() }
        return next
    }

    /** Fast non-blocking initial snapshot seeded with persisted config and last guard run. */
    fun cachedState(): KeepAliveState {
        val persisted = readLastRun()
        return KeepAliveState(
            config = currentConfig(),
            lastRunAt = persisted.at,
            lastRunSummary = persisted.summary,
            lastRunOk = persisted.ok,
        )
    }

    /** Resolves currently installed packages to protect based on [includeExtended]. */
    fun resolveTargets(
        includeExtended: Boolean = currentConfig().includeExtendedApps,
        includeInactivePlugins: Boolean = false,
    ): List<KeepAliveTarget> {
        val result = mutableListOf<KeepAliveTarget>()
        result += KeepAliveTarget(
            packageName = PackageNames.MODULE,
            label = "WearBridge",
            tier = KeepAliveTargetTier.CORE,
        )
        val installedPlugins = PackageNames.PLUGIN_PACKAGES.filter { pkg ->
            installedCheck(pkg)
        }
        val effectivePlugins = if (!includeInactivePlugins && installedPlugins.size > 1) {
            val activeVersion = activePluginVersionProvider()?.trim().orEmpty()
            if (activeVersion.isNotEmpty()) {
                val matched = installedPlugins.filter { pkg ->
                    packageVersionFinder(pkg)?.trim() == activeVersion
                }
                if (matched.isNotEmpty()) {
                    matched
                } else {
                    installedPlugins
                }
            } else {
                installedPlugins
            }
        } else {
            installedPlugins
        }
        for (pluginPkg in effectivePlugins) {
            result += KeepAliveTarget(
                packageName = pluginPkg,
                label = pluginLabel(pluginPkg),
                tier = KeepAliveTargetTier.CORE,
                isPlugin = true,
            )
        }
        if (installedCheck(PackageNames.WEARABLE)) {
            result += KeepAliveTarget(
                packageName = PackageNames.WEARABLE,
                label = "Galaxy Wearable",
                tier = KeepAliveTargetTier.CORE,
            )
        }
        if (installedCheck(PackageNames.SAMSUNG_ACCESSORY)) {
            result += KeepAliveTarget(
                packageName = PackageNames.SAMSUNG_ACCESSORY,
                label = "Samsung Accessory",
                tier = KeepAliveTargetTier.CORE,
            )
        }
        if (includeExtended) {
            val caps = capabilitiesProvider?.invoke()
            if (installedCheck(PackageNames.SHEALTH)) {
                result += KeepAliveTarget(
                    packageName = PackageNames.SHEALTH,
                    label = "三星健康",
                    tier = KeepAliveTargetTier.EXTENDED,
                )
            }
            if (installedCheck(PackageNames.MI_HEALTH) &&
                (caps == null || caps.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH))
            ) {
                result += KeepAliveTarget(
                    packageName = PackageNames.MI_HEALTH,
                    label = "小米运动健康",
                    tier = KeepAliveTargetTier.EXTENDED,
                )
            }
            if (installedCheck(PackageNames.DESKCLOCK) &&
                (caps == null || caps.isAvailable(CapabilityId.CLOCK_ALARM_BRIDGE))
            ) {
                result += KeepAliveTarget(
                    packageName = PackageNames.DESKCLOCK,
                    label = "系统时钟",
                    tier = KeepAliveTargetTier.EXTENDED,
                )
            }
        }
        return result
    }

    /** Inspects live process state, OOM adj, freezer state, Doze, bucket, and AppOps in 1 `su` call. */
    fun inspectStatus(config: KeepAliveConfig = currentConfig()): KeepAliveState {
        val persisted = readLastRun()
        val targets = resolveTargets(includeExtended = config.includeExtendedApps)
        val out = shell.exec(
            *KeepAliveCommandBuilder.buildInspectScript(targets.map { it.packageName }),
            timeoutSec = SHELL_TIMEOUT_SEC,
        )
        if (!out.ok) {
            return KeepAliveState(
                config = config,
                isLoading = false,
                hasChecked = true,
                targets = emptyList(),
                lastRunAt = persisted.at,
                lastRunSummary = persisted.summary,
                lastRunOk = persisted.ok,
            )
        }
        val parsed = KeepAliveStatusParser.parseInspectOutput(out.text, targets)
        return KeepAliveState(
            config = config,
            isLoading = false,
            hasChecked = true,
            targets = if (parsed.rootGranted) parsed.statuses else emptyList(),
            lastRunAt = persisted.at,
            lastRunSummary = persisted.summary,
            lastRunOk = persisted.ok,
        )
    }

    /**
     * Applies Doze whitelist, active standby bucket, background AppOps, targeted cgroup thaw,
     * optional OOM `-700` protection, and optional headless Watch plugin revival in 1 `su` call.
     */
    fun applyKeepAlive(
        trigger: String = "manual",
        config: KeepAliveConfig = currentConfig(),
    ): KeepAliveActionResult {
        if (!applyRunning.compareAndSet(false, true)) {
            return KeepAliveActionResult(
                ok = true,
                summary = "保活任务正在执行中，跳过重复触发",
            )
        }
        try {
            val targets = resolveTargets(includeExtended = config.includeExtendedApps)
            val packages = targets.map { it.packageName }
            val reviveAuthorities = if (config.autoRevivePlugin) {
                targets.filter { it.isPlugin }
                    .associate { it.packageName to providerAuthorityFinder(it.packageName) }
            } else {
                emptyMap()
            }

            val script = KeepAliveCommandBuilder.buildApplyScript(
                packages = packages,
                protectOom = config.protectOom,
                oomScoreAdj = KeepAliveConfig.TARGET_OOM_ADJ,
                reviveAuthorities = reviveAuthorities,
                extraAppOps = extraAppOpsProvider(),
            )
            val out = shell.exec(*script, timeoutSec = SHELL_TIMEOUT_SEC)
            val metrics = KeepAliveStatusParser.parseApplyOutput(out.text)

            if (!out.ok || !metrics.rootGranted) {
                val msg = if (!metrics.rootGranted) {
                    "无法获取 Root 权限"
                } else {
                    "保活执行失败（exit=${out.code}）"
                }
                val detail = out.text.ifBlank { msg }
                recordLastRun(ok = false, summary = msg)
                eventLogStore?.add("Root 保活失败：$msg", SyncDirection.SYSTEM)
                return KeepAliveActionResult(
                    ok = false,
                    summary = msg,
                    detail = detail,
                    permanentFailure = !metrics.rootGranted || out.code == ROOT_UNAVAILABLE_CODE,
                )
            }

            val summary = formatApplySummary(
                targetCount = packages.size,
                metrics = metrics,
                protectOom = config.protectOom,
            )
            recordLastRun(ok = true, summary = summary)

            val notable = trigger != "periodic" ||
                metrics.revivedPackages.isNotEmpty() ||
                metrics.thawedPids > 0
            if (notable) {
                eventLogStore?.add("Root 保活（$trigger）：$summary", SyncDirection.SYSTEM)
            }

            return KeepAliveActionResult(
                ok = true,
                summary = summary,
                detail = out.text.ifBlank { summary },
            )
        } finally {
            applyRunning.set(false)
        }
    }

    /**
     * Disables Root keep-alive and cleanly reverts Doze whitelist, standby bucket, and background
     * AppOps for all installed managed targets without killing running processes.
     */
    fun restoreDefaults(): KeepAliveActionResult {
        updateConfig { it.copy(enabled = false) }
        val targets = resolveTargets(includeExtended = true, includeInactivePlugins = true)
        val packages = targets.map { it.packageName }

        val out = shell.exec(
            *KeepAliveCommandBuilder.buildRestoreDefaultsScript(
                packages = packages,
                extraAppOps = extraAppOpsProvider(),
            ),
            timeoutSec = SHELL_TIMEOUT_SEC,
        )
        val rootOk = out.ok && KeepAliveStatusParser.parseRootGrantedOnly(out.text)
        if (!rootOk) {
            val msg = "恢复默认策略失败：无法获取 Root 权限"
            recordLastRun(ok = false, summary = msg)
            return KeepAliveActionResult(
                ok = false,
                summary = msg,
                detail = out.text.ifBlank { msg },
                permanentFailure = true,
            )
        }

        val summary = "已停用保活并恢复 ${packages.size} 个应用的系统默认策略"
        recordLastRun(ok = true, summary = summary)
        eventLogStore?.add("Root 保活：$summary", SyncDirection.SYSTEM)
        return KeepAliveActionResult(ok = true, summary = summary)
    }

    private data class PersistedRun(
        val at: Long,
        val summary: String?,
        val ok: Boolean?,
    )

    private fun readLastRun(): PersistedRun {
        val p = prefs ?: return PersistedRun(0L, null, null)
        val at = p.getLong(KEY_LAST_RUN_AT, 0L)
        val summary = p.getString(KEY_LAST_RUN_SUMMARY, null)
        val ok = if (p.contains(KEY_LAST_RUN_OK)) p.getBoolean(KEY_LAST_RUN_OK, false) else null
        return PersistedRun(at = at, summary = summary, ok = ok)
    }

    private fun recordLastRun(ok: Boolean, summary: String) {
        prefs?.edit()
            ?.putLong(KEY_LAST_RUN_AT, nowMs())
            ?.putString(KEY_LAST_RUN_SUMMARY, summary)
            ?.putBoolean(KEY_LAST_RUN_OK, ok)
            ?.apply()
    }

    companion object {
        private const val CONFIG_KEY_PREFIX = "ka_"
        private const val KEY_LAST_RUN_AT = "last_run_at"
        private const val KEY_LAST_RUN_SUMMARY = "last_run_summary"
        private const val KEY_LAST_RUN_OK = "last_run_ok"
        private const val SHELL_TIMEOUT_SEC = 25L
        private const val ROOT_UNAVAILABLE_CODE = -1

        private fun pluginLabel(packageName: String): String = when (packageName) {
            PackageNames.PLUGIN -> "Galaxy Watch 插件"
            PackageNames.PLUGIN_WATCH7 -> "Galaxy Watch7 插件"
            PackageNames.PLUGIN_WATCH6 -> "Galaxy Watch6 插件"
            PackageNames.HEART_PLUGIN -> "Galaxy Watch5 插件"
            PackageNames.WATER_PLUGIN -> "Galaxy Watch 插件 (Watch4/FE)"
            else -> "Galaxy Watch 插件"
        }

        internal fun formatApplySummary(
            targetCount: Int,
            metrics: KeepAliveApplyMetrics,
            protectOom: Boolean,
        ): String {
            val details = mutableListOf<String>()
            if (metrics.revivedPackages.isNotEmpty()) {
                details += "拉起 ${metrics.revivedPackages.size} 个插件"
            }
            if (metrics.thawedPids > 0) {
                details += "解冻 ${metrics.thawedPids} 进程"
            }
            if (protectOom && metrics.oomProtectedPids > 0) {
                details += "OOM ${KeepAliveConfig.TARGET_OOM_ADJ}：${metrics.oomProtectedPids} 进程"
            }
            return if (details.isEmpty()) {
                "已加固 $targetCount 个目标（策略与状态已就绪）"
            } else {
                "已加固 $targetCount 个目标（${details.joinToString("，")}）"
            }
        }

        private const val SYNC_STATUS_PREFS_NAME = "sync_status"
        private const val KEY_ACTIVE_PLUGIN_VERSION = "plugin_version"

        private fun isPackageInstalled(context: Context?, packageName: String): Boolean {
            if (context == null) {
                return false
            }
            return try {
                context.packageManager.getPackageInfo(packageName, 0)
                true
            } catch (_: Throwable) {
                false
            }
        }

        private fun readActivePluginVersion(context: Context?): String? {
            if (context == null) {
                return null
            }
            return try {
                context.applicationContext
                    .getSharedPreferences(SYNC_STATUS_PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_ACTIVE_PLUGIN_VERSION, null)
            } catch (_: Throwable) {
                null
            }
        }

        private fun findPackageVersionName(context: Context?, packageName: String): String? {
            if (context == null) {
                return null
            }
            return try {
                context.packageManager.getPackageInfo(packageName, 0).versionName
            } catch (_: Throwable) {
                null
            }
        }

        private fun findMainProcessProviderAuthority(context: Context?, packageName: String): String? {
            if (context == null) return null
            return try {
                val info = context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.GET_PROVIDERS,
                )
                val providers = info.providers.orEmpty()
                val preferred = providers.firstOrNull { provider ->
                    provider.enabled &&
                        (provider.processName == null || provider.processName == packageName) &&
                        !provider.authority.isNullOrBlank()
                } ?: providers.firstOrNull { provider ->
                    provider.enabled && !provider.authority.isNullOrBlank()
                }
                preferred?.authority
                    ?.split(';')
                    ?.firstOrNull { KeepAliveCommandBuilder.isValidAuthority(it.trim()) }
                    ?.trim()
            } catch (_: Throwable) {
                null
            }
        }
    }
}
