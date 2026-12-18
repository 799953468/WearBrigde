package com.alfred.wearbridge.presentation

import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.keepalive.KeepAliveConfig
import com.alfred.wearbridge.data.update.UpdateChannel

/** All user intents dispatched from the Compose UI into [MainViewModel.onAction]. */
sealed interface AppUiAction {
    data object RefreshEnvironment : AppUiAction
    data object CompleteOnboarding : AppUiAction
    data class SetThemeMode(val mode: ThemeMode) : AppUiAction
    data class UpdateConfig(val transform: (SyncConfig) -> SyncConfig) : AppUiAction

    /** Centralized fix dispatcher for each of the 7 setup checklist items. */
    data class FixCheckItem(val item: CheckItem) : AppUiAction

    // Root system operations
    data object FixAllWithRoot : AppUiAction
    data object GrantDndAccess : AppUiAction
    data object ApplyBatteryWhitelist : AppUiAction
    data object RestartPlugin : AppUiAction
    data object OpenWatchFirmwareUpdate : AppUiAction
    data object OpenLsposedManager : AppUiAction
    data object RepairSpayDatabase : AppUiAction

    // Non-root system settings & external app navigation
    data object OpenDndSettings : AppUiAction
    data object RequestBatteryWhitelistApp : AppUiAction
    data class OpenBatteryConfig(val packageName: String, val label: String) : AppUiAction
    data object OpenAutostart : AppUiAction
    data object OpenWearable : AppUiAction
    data class OpenStore(val packageName: String) : AppUiAction
    data class OpenUrl(val url: String) : AppUiAction

    // Root process keep-alive actions
    data object RefreshKeepAliveStatus : AppUiAction
    data class UpdateKeepAliveConfig(val transform: (KeepAliveConfig) -> KeepAliveConfig) : AppUiAction
    data object ApplyKeepAliveNow : AppUiAction
    data object RestoreKeepAliveDefaults : AppUiAction

    // Samsung Health -> Mi Health bridge actions
    data object RefreshHealthSummary : AppUiAction
    data object RunHealthSyncNow : AppUiAction
    data object RequestHealthDump : AppUiAction
    data object PushToMiHealth : AppUiAction

    // Debug, telemetry, clipboard & dialogs
    data object SyncAlarmsNow : AppUiAction
    data class SimulateWatchSleep(val sleeping: Boolean) : AppUiAction
    data object ClearEventLogs : AppUiAction
    data object ClearSyncStats : AppUiAction
    data class CopyText(val label: String, val text: String) : AppUiAction
    data class CheckUpdate(val manual: Boolean = true) : AppUiAction
    data class SetUpdateChannel(val channel: UpdateChannel) : AppUiAction
    data object DismissUpdateBanner : AppUiAction
    data object DismissFailureDialog : AppUiAction
}
