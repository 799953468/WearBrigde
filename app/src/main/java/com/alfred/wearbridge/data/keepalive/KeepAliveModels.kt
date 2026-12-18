package com.alfred.wearbridge.data.keepalive

import android.content.SharedPreferences

/** Grouping tier for Root process keep-alive targets. */
enum class KeepAliveTargetTier {
    /** Always included when Root keep-alive is enabled (WearBridge, Watch plugin, Galaxy Wearable, SAP). */
    CORE,

    /** Optional companion apps included when [KeepAliveConfig.includeExtendedApps] is enabled. */
    EXTENDED,
}

/** A resolved, installed Android package managed by Root keep-alive. */
data class KeepAliveTarget(
    val packageName: String,
    val label: String,
    val tier: KeepAliveTargetTier,
    val isPlugin: Boolean = false,
)

/** Android App Standby Bucket mapped from `am get-standby-bucket` output. */
enum class StandbyBucket(val code: Int, val label: String) {
    EXEMPTED(5, "exempted"),
    ACTIVE(10, "active"),
    WORKING_SET(20, "working_set"),
    FREQUENT(30, "frequent"),
    RARE(40, "rare"),
    RESTRICTED(45, "restricted"),
    UNKNOWN(-1, "未知"),
    ;

    val isOptimal: Boolean
        get() = this == EXEMPTED || this == ACTIVE

    companion object {
        fun parse(raw: String?): StandbyBucket {
            val cleaned = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return UNKNOWN
            val intVal = cleaned.toIntOrNull()
            if (intVal != null) {
                return entries.firstOrNull { it.code == intVal } ?: UNKNOWN
            }
            return when {
                "exempt" in cleaned -> EXEMPTED
                "active" in cleaned -> ACTIVE
                "working" in cleaned -> WORKING_SET
                "frequent" in cleaned -> FREQUENT
                "rare" in cleaned -> RARE
                "restrict" in cleaned -> RESTRICTED
                else -> UNKNOWN
            }
        }
    }
}

/** A single live OS process belonging to a [KeepAliveTarget]. */
data class ProcessEntry(
    val pid: Int,
    val processName: String,
    val oomScoreAdj: Int? = null,
    val frozen: Boolean = false,
)

/** Live Root-inspected keep-alive status for one target package. */
data class TargetKeepAliveStatus(
    val target: KeepAliveTarget,
    val inDozeWhitelist: Boolean = false,
    val standbyBucket: StandbyBucket = StandbyBucket.UNKNOWN,
    val backgroundAllowed: Boolean = false,
    val processes: List<ProcessEntry> = emptyList(),
) {
    val isRunning: Boolean
        get() = processes.isNotEmpty()

    val isFrozen: Boolean
        get() = processes.any { it.frozen }

    val bestOomAdj: Int?
        get() = processes.mapNotNull { it.oomScoreAdj }.minOrNull()

    val isOomProtected: Boolean
        get() = bestOomAdj?.let { it <= KeepAliveConfig.TARGET_OOM_ADJ } == true

    val policyReady: Boolean
        get() = inDozeWhitelist && standbyBucket.isOptimal && backgroundAllowed
}

/**
 * Local companion-app configuration for Root-based process keep-alive.
 *
 * Stored in its own SharedPreferences (`PREFS_NAME = "keep_alive"`) rather than `SyncConfig`
 * because hooked processes do not read keep-alive settings.
 */
data class KeepAliveConfig(
    /** Master switch for Root keep-alive policy, periodic guard, and boot re-apply. */
    val enabled: Boolean = false,
    /** Apply `/proc/<pid>/oom_score_adj = -700` to reduce LMKD reclamation of running targets. */
    val protectOom: Boolean = true,
    /** Headlessly wake installed watch plugin via its ContentProvider if found dead during a pass. */
    val autoRevivePlugin: Boolean = true,
    /** Automatically re-apply keep-alive policy and reschedule guard after device reboot. */
    val applyOnBoot: Boolean = true,
    /** Also protect installed extended bridge apps (Samsung Health, Mi Health, DeskClock). */
    val includeExtendedApps: Boolean = false,
    /** Periodic JobScheduler guard interval in minutes (0 = manual / boot only). */
    val guardIntervalMin: Int = DEFAULT_GUARD_INTERVAL_MIN,
) {
    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor = editor
        .putBoolean(KEY_ENABLED, enabled)
        .putBoolean(KEY_PROTECT_OOM, protectOom)
        .putBoolean(KEY_AUTO_REVIVE_PLUGIN, autoRevivePlugin)
        .putBoolean(KEY_APPLY_ON_BOOT, applyOnBoot)
        .putBoolean(KEY_INCLUDE_EXTENDED_APPS, includeExtendedApps)
        .putInt(
            KEY_GUARD_INTERVAL_MIN,
            guardIntervalMin.coerceIn(MIN_GUARD_INTERVAL_MIN, MAX_GUARD_INTERVAL_MIN),
        )

    companion object {
        const val PREFS_NAME = "keep_alive"

        /** PERSISTENT_SERVICE_ADJ (-700): strongly protected against LMKD while safely above system_server (-900). */
        const val TARGET_OOM_ADJ = -700

        const val KEY_ENABLED = "ka_enabled"
        const val KEY_PROTECT_OOM = "ka_protect_oom"
        const val KEY_AUTO_REVIVE_PLUGIN = "ka_auto_revive_plugin"
        const val KEY_APPLY_ON_BOOT = "ka_apply_on_boot"
        const val KEY_INCLUDE_EXTENDED_APPS = "ka_include_extended_apps"
        const val KEY_GUARD_INTERVAL_MIN = "ka_guard_interval_min"

        const val MIN_GUARD_INTERVAL_MIN = 0
        const val MAX_GUARD_INTERVAL_MIN = 360
        const val DEFAULT_GUARD_INTERVAL_MIN = 15

        val GUARD_INTERVAL_CHOICES: List<Pair<Int, String>> = listOf(
            0 to "仅手动/开机",
            15 to "15 分钟",
            30 to "30 分钟",
            60 to "1 小时",
        )

        private val DEFAULT = KeepAliveConfig()

        fun from(prefs: SharedPreferences): KeepAliveConfig = KeepAliveConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, DEFAULT.enabled),
            protectOom = prefs.getBoolean(KEY_PROTECT_OOM, DEFAULT.protectOom),
            autoRevivePlugin = prefs.getBoolean(KEY_AUTO_REVIVE_PLUGIN, DEFAULT.autoRevivePlugin),
            applyOnBoot = prefs.getBoolean(KEY_APPLY_ON_BOOT, DEFAULT.applyOnBoot),
            includeExtendedApps = prefs.getBoolean(KEY_INCLUDE_EXTENDED_APPS, DEFAULT.includeExtendedApps),
            guardIntervalMin = prefs.getInt(KEY_GUARD_INTERVAL_MIN, DEFAULT.guardIntervalMin)
                .coerceIn(MIN_GUARD_INTERVAL_MIN, MAX_GUARD_INTERVAL_MIN),
        )
    }
}

/** UI-facing live snapshot of Root keep-alive settings, process states, and last guard run. */
data class KeepAliveState(
    val config: KeepAliveConfig = KeepAliveConfig(),
    val isLoading: Boolean = false,
    val hasChecked: Boolean = false,
    val targets: List<TargetKeepAliveStatus> = emptyList(),
    val lastRunAt: Long = 0L,
    val lastRunSummary: String? = null,
    val lastRunOk: Boolean? = null,
) {
    val totalCount: Int
        get() = targets.size

    val runningCount: Int
        get() = targets.count { it.isRunning }

    val oomProtectedCount: Int
        get() = targets.count { it.isOomProtected }

    val frozenCount: Int
        get() = targets.count { it.isFrozen }

    val coreTargets: List<TargetKeepAliveStatus>
        get() = targets.filter { it.target.tier == KeepAliveTargetTier.CORE }

    val coreRunningCount: Int
        get() = coreTargets.count { it.isRunning }

    val allCoreRunning: Boolean
        get() = coreTargets.isNotEmpty() && coreTargets.all { it.isRunning && !it.isFrozen }
}

/** Result of an apply or restore keep-alive action. */
data class KeepAliveActionResult(
    val ok: Boolean,
    val summary: String,
    val detail: String = summary,
    val permanentFailure: Boolean = false,
)
