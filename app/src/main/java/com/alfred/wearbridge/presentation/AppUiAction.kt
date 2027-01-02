package com.alfred.wearbridge.presentation

import android.net.Uri
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.compat.UnitOverride
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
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
    data object OpenAssociateStart : AppUiAction
    data object OpenWearable : AppUiAction
    data class OpenStore(val packageName: String) : AppUiAction
    data class OpenAppInfo(val packageName: String) : AppUiAction
    data class OpenUrl(val url: String) : AppUiAction

    // Watch telemetry, modes & auto-mute actions
    data class ToggleWatchBatteryTelemetry(val enabled: Boolean) : AppUiAction
    data class ToggleWatchFullChargeAlert(val enabled: Boolean) : AppUiAction
    data class SetWatchFullChargeThreshold(val threshold: Int) : AppUiAction
    data class ToggleWatchDisconnectAlert(val enabled: Boolean) : AppUiAction
    data class ToggleWatchBluetoothBatteryBroadcast(val enabled: Boolean) : AppUiAction
    data class ToggleWatchDeviceCenterBridge(val enabled: Boolean) : AppUiAction
    data object PinWatchWidget : AppUiAction
    data object RequestAddQuickTile : AppUiAction
    data class ToggleTheaterModeSync(val enabled: Boolean) : AppUiAction
    data class ToggleWearingAutoMute(val enabled: Boolean) : AppUiAction

    // Root Wi-Fi password sync actions
    data class ToggleWifiConfigSync(val enabled: Boolean) : AppUiAction
    data object TriggerWifiSync : AppUiAction

    // Clock, calendar & companion ecosystem tool actions
    data class ToggleTimerSync(val enabled: Boolean) : AppUiAction
    data class ToggleWorldClockSync(val enabled: Boolean) : AppUiAction
    data class ToggleCalendarEnhance(val enabled: Boolean) : AppUiAction
    data class ToggleVoiceRecorderEnhance(val enabled: Boolean) : AppUiAction
    data class ToggleVoiceRecorderMiImport(val enabled: Boolean) : AppUiAction
    data class SetVoiceRecorderExportDir(val dir: String) : AppUiAction
    data class ToggleCameraController(val enabled: Boolean) : AppUiAction

    // Watch APK install push actions
    data class SelectWatchApk(val uri: Uri) : AppUiAction
    data object ClearSelectedWatchApk : AppUiAction
    data class SetWatchApkTransferMode(val mode: WatchApkTransferMode) : AppUiAction
    data object PushSelectedWatchApk : AppUiAction

    // Extended unlock suite actions
    data class ToggleUnlockShmAgeGate(val enabled: Boolean) : AppUiAction
    data class ToggleUnlockSHealthAdvanced(val enabled: Boolean) : AppUiAction

    // Root process keep-alive actions
    data object RefreshKeepAliveStatus : AppUiAction
    data class UpdateKeepAliveConfig(val transform: (KeepAliveConfig) -> KeepAliveConfig) : AppUiAction
    data object ApplyKeepAliveNow : AppUiAction
    data object RestoreKeepAliveDefaults : AppUiAction

    // Samsung Health -> Mi Health / Health Connect bridge actions
    data object RefreshHealthSummary : AppUiAction
    data object RunHealthSyncNow : AppUiAction
    data object RequestHealthDump : AppUiAction
    data object PushToMiHealth : AppUiAction
    data class ToggleHealthConnectSync(val enabled: Boolean) : AppUiAction
    data object RequestHealthConnectPermissions : AppUiAction
    data class OnHealthConnectPermissionsResult(val granted: Set<String>) : AppUiAction
    data object PushToHealthConnect : AppUiAction

    // Hook compatibility scanner, software adaptation detail, circuit-breaker recovery & diagnostic export actions
    data object RefreshAllCompatAndEnvironment : AppUiAction
    data class InspectSupportedApp(val appId: String) : AppUiAction
    data object DismissSupportedAppDetail : AppUiAction
    data class ScanAllCompat(val force: Boolean = true) : AppUiAction
    data class ScanPackageCompat(val packageName: String, val force: Boolean = true) : AppUiAction
    data class ResetUnitCircuitBreaker(val packageName: String, val unitId: String) : AppUiAction
    data class SetUnitOverride(
        val packageName: String,
        val unitId: String,
        val override: UnitOverride?,
    ) : AppUiAction
    data class RequestLspScope(val packageName: String) : AppUiAction
    data class RestartTargetPackage(val packageName: String) : AppUiAction
    data class ExportCompatDiagnostics(val packageName: String? = null) : AppUiAction
    data class CopyCompatDiagnosticsSummary(val packageName: String? = null) : AppUiAction

    // Unified Phone + Watch log ZIP collection and export
    data object ExportAllLogsZip : AppUiAction
    data object ShareReadyLogExport : AppUiAction
    data class SaveReadyLogExportToUri(val uri: Uri) : AppUiAction
    data object DismissReadyLogExport : AppUiAction

    // Debug, telemetry, clipboard & dialogs
    data object SyncAlarmsNow : AppUiAction
    data class SimulateWatchSleep(val sleeping: Boolean) : AppUiAction
    // Watch plugin (Wear OS Data Layer) actions
    data object RefreshWatchPlugin : AppUiAction
    data object OpenWatchRemoteControl : AppUiAction
    data class RunWatchPluginCommand(
        val command: WatchPluginCommand,
        val args: String = "",
    ) : AppUiAction
    data class SilentInstallWatchApk(
        val uri: Uri,
        val downgrade: Boolean = true,
        val grantAll: Boolean = false,
    ) : AppUiAction
    data object ClearWatchPluginResult : AppUiAction
    data class CheckWatchPluginUpdate(val manual: Boolean = true) : AppUiAction
    data class InstallWatchPluginUpdate(val forceRedownload: Boolean = false) : AppUiAction
    data object CancelWatchPluginDownload : AppUiAction

    data object ClearEventLogs : AppUiAction
    data object ClearSyncStats : AppUiAction
    data class CopyText(val label: String, val text: String) : AppUiAction
    data class CheckUpdate(val manual: Boolean = true) : AppUiAction
    data class SetUpdateChannel(val channel: UpdateChannel) : AppUiAction
    data class DownloadUpdate(val forceRedownload: Boolean = false) : AppUiAction
    data object CancelUpdateDownload : AppUiAction
    data object InstallDownloadedUpdate : AppUiAction
    data object DismissUpdateBanner : AppUiAction
    data object DismissFailureDialog : AppUiAction
}
