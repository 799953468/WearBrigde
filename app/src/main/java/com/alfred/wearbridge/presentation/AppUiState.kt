package com.alfred.wearbridge.presentation

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.environment.CheckReport
import com.alfred.wearbridge.data.health.HealthBridgeState
import com.alfred.wearbridge.data.keepalive.KeepAliveState
import com.alfred.wearbridge.data.telemetry.DailySyncStat
import com.alfred.wearbridge.data.telemetry.EventRecord
import com.alfred.wearbridge.data.telemetry.SyncStatus
import com.alfred.wearbridge.data.update.UpdateChannel
import com.alfred.wearbridge.data.update.UpdateInfo

/** Environment readiness snapshot plus active refresh flag. */
data class EnvironmentState(
    val report: CheckReport = CheckReport(),
    val isChecking: Boolean = false,
)

/** GitHub release check status, selected update channel, and banner dismissal flag. */
data class UpdateState(
    val channel: UpdateChannel = UpdateChannel.STABLE,
    val isChecking: Boolean = false,
    val available: UpdateInfo? = null,
    val statusMessage: String? = null,
    val dismissedBanner: Boolean = false,
)

/** Failed Root or health operation details shown in the global failure dialog. */
data class TaskFailure(
    val title: String,
    val output: String,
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
data class AppUiState(
    val onboarded: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val environment: EnvironmentState = EnvironmentState(),
    val config: SyncConfig = SyncConfig(),
    val syncStatus: SyncStatus = SyncStatus(),
    val weeklyTrend: List<DailySyncStat> = emptyList(),
    val events: List<EventRecord> = emptyList(),
    val healthBridge: HealthBridgeState = HealthBridgeState(),
    val keepAlive: KeepAliveState = KeepAliveState(),
    val update: UpdateState = UpdateState(),
    val busyTask: String? = null,
    val failureDialog: TaskFailure? = null,
) {
    val isChecked: Boolean
        get() = environment.report.isChecked

    val isRootGranted: Boolean
        get() = environment.report[CheckItem.ROOT] == true

    val isModuleActive: Boolean
        get() = environment.report[CheckItem.MODULE] == true

    val canRunRoot: Boolean
        get() = isRootGranted && busyTask == null

    val enabledUnlockCount: Int
        get() = config.enabledUnlockCount

    val updateChannel: UpdateChannel
        get() = update.channel
}
