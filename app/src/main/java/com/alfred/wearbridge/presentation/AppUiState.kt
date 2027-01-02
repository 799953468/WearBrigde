package com.alfred.wearbridge.presentation

import androidx.compose.runtime.Immutable
import com.alfred.wearbridge.core.apk.StagedWatchApk
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.core.health.HealthCategory
import com.alfred.wearbridge.core.platform.CapabilityAvailability
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.core.platform.EffectiveConfig
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.data.compat.AppAdaptationUiState
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.environment.CheckReport
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.keepalive.KeepAliveState
import com.alfred.wearbridge.data.platform.RomPowerAdapter
import com.alfred.wearbridge.data.telemetry.DailySyncStat
import com.alfred.wearbridge.data.telemetry.EventRecord
import com.alfred.wearbridge.data.telemetry.SyncStatus
import com.alfred.wearbridge.data.update.UpdateChannel
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.data.update.WatchPluginVersionSource

/** Environment readiness snapshot plus active refresh flag. */
@Immutable
data class EnvironmentState(
    val report: CheckReport = CheckReport(),
    val isChecking: Boolean = false,
)

/** Live UI state for Root-driven Wi-Fi password sync to Galaxy Watch. */
@Immutable
data class WifiSyncUiState(
    val isSyncing: Boolean = false,
    val lastResultText: String? = null,
    val lastSyncedCount: Int = 0,
    val lastSyncedAt: Long = 0L,
    val lastSuccess: Boolean? = null,
)

/** Live UI state for pushing a local `.apk` file to Galaxy Watch via the selected transfer channel. */
@Immutable
data class WatchApkInstallUiState(
    val transferMode: WatchApkTransferMode = WatchApkTransferMode.AUTO,
    val isTransferModeLocked: Boolean = false,
    val stagedApk: StagedWatchApk? = null,
    val isStaging: Boolean = false,
    val stage: WatchApkPushStage = WatchApkPushStage.IDLE,
    val lastResultText: String? = null,
    val lastTransport: WatchApkTransport = WatchApkTransport.UNKNOWN,
    val lastAtMs: Long = 0L,
    val lastSuccess: Boolean? = null,
    val uploadProgress: Float? = null,
) {
    val isBusy: Boolean
        get() = isStaging || stage == WatchApkPushStage.SENDING

    val uploadPercent: Int?
        get() = uploadProgress?.let { (it * 100f).toInt().coerceIn(0, 100) }
}

/** Grouping of the 21 bridged Samsung Health -> Mi Health data categories. */
enum class HealthCategoryGroup(val title: String) {
    CORE_VITALS("核心体征"),
    WORKOUT_GPS("运动与轨迹"),
    BODY_AND_BP("体成分与血压"),
    RECOVERY_AND_TEMP("体温与恢复"),
    SLEEP_AND_ALERTS("睡眠与告警"),
}

/** Display metadata and live queue record count for a single bridged health category. */
@Immutable
data class HealthCategoryItem(
    val category: HealthCategory,
    val label: String,
    val group: HealthCategoryGroup,
    val queuedCount: Int = 0,
) {
    val key: String
        get() = category.key
}

/** Ordered catalog of all 21 bridged Samsung Health -> Mi Health categories. */
val BridgedHealthCategoryCatalog: List<HealthCategoryItem> = listOf(
    HealthCategoryItem(HealthCategory.HR, "心率", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.SPO2, "血氧", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.STRESS, "压力", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.STEPS, "步数", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.CALORIES, "热量", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.FLOORS, "爬楼", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.VALID_STAND, "站立", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.ACTIVE_STAGES, "活动阶段", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.MH_INTENSITY, "中高强度", HealthCategoryGroup.CORE_VITALS),
    HealthCategoryItem(HealthCategory.WORKOUT, "运动报告 & GPS", HealthCategoryGroup.WORKOUT_GPS),
    HealthCategoryItem(HealthCategory.WEIGHT, "体重 & BIA", HealthCategoryGroup.BODY_AND_BP),
    HealthCategoryItem(HealthCategory.BLOOD_PRESSURE, "血压", HealthCategoryGroup.BODY_AND_BP),
    HealthCategoryItem(HealthCategory.SKIN_TEMP, "皮肤温度", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.TEMP_TREND, "体温趋势", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.REST_HR, "静息心率", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.TRAINING_LOAD, "训练负荷", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.VO2_MAX, "VO2 Max", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.ENERGY_SCORE, "能量得分", HealthCategoryGroup.RECOVERY_AND_TEMP),
    HealthCategoryItem(HealthCategory.SLEEP, "夜间睡眠", HealthCategoryGroup.SLEEP_AND_ALERTS),
    HealthCategoryItem(HealthCategory.DAYTIME_SLEEP, "零星小睡", HealthCategoryGroup.SLEEP_AND_ALERTS),
    HealthCategoryItem(HealthCategory.ABNORMAL_ALERT, "异常告警", HealthCategoryGroup.SLEEP_AND_ALERTS),
)

/** Hydrates all 21 bridged health categories with current queue counts, reusing the base catalog when empty. */
fun buildHealthCategories(queueCounts: Map<String, Int>): List<HealthCategoryItem> =
    if (queueCounts.isEmpty()) {
        BridgedHealthCategoryCatalog
    } else {
        BridgedHealthCategoryCatalog.map { spec ->
            val count = queueCounts[spec.key] ?: 0
            if (count == spec.queuedCount) spec else spec.copy(queuedCount = count)
        }
    }

/** Live download / verification / watch-push lifecycle for the DirtyFrag watch plugin APK. */
@Immutable
sealed interface WatchPluginInstallPhase {
    @Immutable
    data object Idle : WatchPluginInstallPhase

    @Immutable
    data class Downloading(
        val tag: String,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val bytesPerSecond: Long = 0L,
    ) : WatchPluginInstallPhase {
        val progress: Float?
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                null
            }

        val percent: Int?
            get() = progress?.let { (it * 100f).toInt().coerceIn(0, 100) }
    }

    @Immutable
    data class Verifying(val tag: String) : WatchPluginInstallPhase

    @Immutable
    data class ReadyToPush(
        val tag: String,
        val filePath: String,
        val fileSizeBytes: Long,
    ) : WatchPluginInstallPhase

    @Immutable
    data class Pushing(
        val tag: String,
        val transport: WatchApkTransport = WatchApkTransport.UNKNOWN,
        val detail: String = "正在推送手表插件到手表…",
        val progress: Float? = null,
    ) : WatchPluginInstallPhase {
        val percent: Int?
            get() = progress?.let { (it * 100f).toInt().coerceIn(0, 100) }
    }

    @Immutable
    data class Pushed(
        val tag: String,
        val detail: String,
        val pushedAtMs: Long,
    ) : WatchPluginInstallPhase

    @Immutable
    data class Failed(
        val tag: String,
        val message: String,
        val canRetryPushOnly: Boolean = false,
    ) : WatchPluginInstallPhase
}

/** Update check & one-tap watch installation state for `WearDirtyFrag-Release`. */
@Immutable
data class WatchPluginUpdateState(
    val isChecking: Boolean = false,
    val hasChecked: Boolean = false,
    val installedVersion: String? = null,
    val versionSource: WatchPluginVersionSource = WatchPluginVersionSource.UNKNOWN,
    val latestRelease: UpdateInfo? = null,
    val hasUpdate: Boolean = false,
    val usedPrereleaseFallback: Boolean = false,
    val statusMessage: String? = null,
    val installPhase: WatchPluginInstallPhase = WatchPluginInstallPhase.Idle,
) {
    val isBusy: Boolean
        get() = isChecking ||
            installPhase is WatchPluginInstallPhase.Downloading ||
            installPhase is WatchPluginInstallPhase.Verifying ||
            installPhase is WatchPluginInstallPhase.Pushing
}

/** GitHub release check status, selected update channel, download state, and banner dismissal flag. */
@Immutable
data class UpdateState(
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val isChecking: Boolean = false,
    val available: UpdateInfo? = null,
    val statusMessage: String? = null,
    val dismissedBanner: Boolean = false,
    val download: UpdateDownloadState = UpdateDownloadState.Idle,
)

/** Failed Root or health operation details shown in the global failure dialog. */
@Immutable
data class TaskFailure(
    val title: String,
    val output: String,
)

/** Verified exported log ZIP archive ready to be shared or saved to local storage. */
@Immutable
data class LogExportReadyState(
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val entryCount: Int,
    val sha256Short: String,
    val title: String,
    val summary: String,
    val includesWatch: Boolean = false,
    val watchPrivileged: Boolean? = null,
    val watchUnavailableNote: String? = null,
)

/** Filter chips for the event timeline on the Dashboard screen. */
enum class EventFilter(val label: String) {
    ALL("全部"),
    WATCH_TO_PHONE("手表 → 手机"),
    PHONE_TO_WATCH("手机 → 手表"),
}

/**
 * Single cohesive UI state contract exposed by [MainViewModel].
 *
 * UI screens depend only on this immutable snapshot and dispatch [AppUiAction] intents.
 */
@Immutable
data class AppUiState(
    val onboarded: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val environment: EnvironmentState = EnvironmentState(),
    val config: SyncConfig = SyncConfig(),
    val syncStatus: SyncStatus = SyncStatus(),
    val weeklyTrend: List<DailySyncStat> = emptyList(),
    val events: List<EventRecord> = emptyList(),
    val healthBridge: HealthBridgeState = HealthBridgeState(),
    val healthCategories: List<HealthCategoryItem> = buildHealthCategories(healthBridge.queueCounts),
    val keepAlive: KeepAliveState = KeepAliveState(),
    val watchTelemetry: WatchTelemetryState = WatchTelemetryState(),
    val watchPlugin: WatchPluginUiState = WatchPluginUiState(),
    val watchPluginUpdate: WatchPluginUpdateState = WatchPluginUpdateState(),
    val wifiSync: WifiSyncUiState = WifiSyncUiState(),
    val watchApkInstall: WatchApkInstallUiState = WatchApkInstallUiState(),
    val hookCompat: HookCompatUiState = HookCompatUiState(),
    val deviceCapabilities: DeviceCapabilities = DeviceCapabilities.unknown(),
    val adaptationState: AppAdaptationUiState? = null,
    val selectedAdaptationAppId: String? = null,
    val update: UpdateState = UpdateState(),
    val busyTask: String? = null,
    val failureDialog: TaskFailure? = null,
    val readyLogExport: LogExportReadyState? = null,
) {
    val effectiveConfig: EffectiveConfig
        get() = EffectiveConfig(raw = config, capabilities = deviceCapabilities)

    val isXiaomiRom: Boolean
        get() = deviceCapabilities.profile.isXiaomiRom

    val isColorOsRom: Boolean
        get() = deviceCapabilities.profile.romFamily == RomFamily.COLOR_OS

    val hasMiHealthSink: Boolean
        get() = deviceCapabilities.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH)

    val hasHealthConnectSink: Boolean
        get() = deviceCapabilities.isAvailable(CapabilityId.HEALTH_SINK_HEALTH_CONNECT)

    /** Show Health Bridge on Xiaomi ROMs or when Mi Health or Android Health Connect is available. */
    val showHealthBridge: Boolean
        get() = isXiaomiRom || hasMiHealthSink || hasHealthConnectSink

    /** True when the host device provides an adapted clock bridge (e.g. Xiaomi DeskClock). */
    val hasAdaptedClock: Boolean
        get() = deviceCapabilities.isAvailable(CapabilityId.CLOCK_ALARM_BRIDGE) ||
            deviceCapabilities.isAvailable(CapabilityId.CLOCK_TIMER_BRIDGE) ||
            deviceCapabilities.isAvailable(CapabilityId.CLOCK_WORLDCLOCK_BRIDGE)

    /** Show HyperOS Converged Device Center switch strictly on Xiaomi HyperOS devices. */
    val showDeviceCenterBridge: Boolean
        get() = isXiaomiRom &&
            deviceCapabilities.availabilityOf(CapabilityId.HYPEROS_DEVICE_CENTER) !=
            CapabilityAvailability.UNSUPPORTED_ROM

    /** Show Xiaomi Sound Recorder auto-import strictly on Xiaomi ROMs. */
    val showVoiceRecorderMiImport: Boolean
        get() = isXiaomiRom

    /** Effective target directory used when archiving received Watch Voice Recorder audio files. */
    val resolvedVoiceRecorderExportDir: String
        get() = effectiveConfig.resolvedVoiceRecorderExportDir

    /** ROM default archive directory used when no custom directory is set. */
    val defaultVoiceRecorderExportDir: String
        get() = effectiveConfig.defaultVoiceRecorderExportDir

    /** Show dedicated vendor autostart shortcut only on ROMs that provide one. */
    val showAutostartEntry: Boolean
        get() = RomPowerAdapter.forProfile(deviceCapabilities.profile).hasAutostartPage

    /** Show dedicated vendor associate-startup shortcut only on ROMs that provide one. */
    val showAssociateStartEntry: Boolean
        get() = RomPowerAdapter.forProfile(deviceCapabilities.profile).hasAssociateStartPage

    val visibleCompatIssueCount: Int
        get() = adaptationState?.issueCount
            ?: (hookCompat.totalAutoDisabledUnits + hookCompat.totalRuntimeFailedUnits)

    val isChecked: Boolean
        get() = environment.report.isChecked

    val isRootGranted: Boolean
        get() = environment.report[CheckItem.ROOT] == true

    val isModuleActive: Boolean
        get() = environment.report[CheckItem.MODULE] == true

    val canRunRoot: Boolean
        get() = isRootGranted && busyTask == null

    /** Enabled unlock switches across the full 9-item unlock suite (7 core + SHM age + SHealth advanced). */
    val enabledUnlockCount: Int
        get() = config.enabledUnlockCount +
            (if (config.unlockShmAgeGate) 1 else 0) +
            (if (config.unlockSHealthAdvanced) 1 else 0)

    /** Total unlock switches surfaced in the Ecology unlock suite (9). */
    val totalUnlockCount: Int
        get() = SyncConfig.TOTAL_UNLOCK_SWITCHES + 2

    /** Total supported bridged health data categories (21). */
    val totalHealthCategoryCount: Int
        get() = BridgedHealthCategoryCatalog.size

    /** Number of health categories currently holding queued records. */
    val activeHealthCategoryCount: Int
        get() = healthBridge.queueCounts.values.count { it > 0 }

    val updateChannel: UpdateChannel
        get() = update.channel
}
