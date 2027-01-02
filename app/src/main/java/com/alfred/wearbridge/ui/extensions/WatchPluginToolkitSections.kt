package com.alfred.wearbridge.ui.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.core.watchlink.WatchPluginCapabilityPolicy
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

private val silentApkMimeTypes = arrayOf("*/*")

/**
 * 5 distinct collapsible accordion groups organizing all watch-side privileged actions:
 * 1. 健康监测与实验室解锁 (SHM + SHealth Labs/Hidden Components/Routines) -> [WatchPluginHealthLabsSection]
 * 2. 国行 GMS、OMC 与地区解锁 (GMS Pro/Components/NLP + OMC CSC/Wallet/Fonts/RRO + Runtime CSC) -> [WatchPluginRegionUnlockSection]
 * 3. 系统保护与应用管理 (OTA + Native Apps + Direct APK & Package Manage) -> [WatchPluginSystemAppsSection]
 * 4. 省电优化与电池保护 (Battery Health/Charge Limit/Bypass + Power Audit/Doze/Bg Suppress/Debloat) -> [WatchPluginPowerControlSection]
 * 5. 模式直控、按键与音频调优 (Modes + Tweaks + Keys/Roles/Gestures + BT HD Audio + Diagnostics) -> [WatchPluginModesTweaksSection]
 *
 * Uses a unified tactile button hierarchy ([ToolkitCommandChip] & uniform [CompactSegmentButton])
 * so peer watch-plugin operations never mix arbitrary solid-blue, pale-blue, and borderless-white chips.
 */
@Composable
fun WatchPluginToolkitSections(
    watchPlugin: WatchPluginUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val capability = remember(watchPlugin) { WatchPluginCapabilityPolicy.snapshot(watchPlugin) }

    var pendingConfirm by remember { mutableStateOf<PendingCommandConfirm?>(null) }
    var showPkgDialog by remember { mutableStateOf(false) }
    var showDpiDialog by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var showGestureDialog by remember { mutableStateOf(false) }
    var showBgSuppressDialog by remember { mutableStateOf(false) }
    var showSHealthComponentsSheet by remember { mutableStateOf(false) }
    var showGmsComponentsSheet by remember { mutableStateOf(false) }
    var showOmcCscSheet by remember { mutableStateOf(false) }
    var showOmcFontsSheet by remember { mutableStateOf(false) }
    var showOmcOverlaysSheet by remember { mutableStateOf(false) }
    var showChargeLimitDialog by remember { mutableStateOf(false) }
    var showBtAudioSheet by remember { mutableStateOf(false) }
    var showHomeKeysSheet by remember { mutableStateOf(false) }
    var showAssistantRoleSheet by remember { mutableStateOf(false) }

    val silentApkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onAction(AppUiAction.SilentInstallWatchApk(uri = uri, downgrade = true, grantAll = false))
        }
    }

    val dispatch: (WatchPluginCommand, String) -> Unit = { command, args ->
        onAction(AppUiAction.RunWatchPluginCommand(command, args))
    }

    val askConfirm: (PendingCommandConfirm) -> Unit = { confirm ->
        pendingConfirm = confirm
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap),
    ) {
        WatchPluginHealthLabsSection(
            capability = capability,
            onOpenSHealthComponentsSheet = { showSHealthComponentsSheet = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginRegionUnlockSection(
            capability = capability,
            onOpenGmsComponentsSheet = { showGmsComponentsSheet = true },
            onOpenOmcCscSheet = { showOmcCscSheet = true },
            onOpenOmcFontsSheet = { showOmcFontsSheet = true },
            onOpenOmcOverlaysSheet = { showOmcOverlaysSheet = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginSystemAppsSection(
            capability = capability,
            silentApkUploading = watchPlugin.silentApkUploading,
            silentApkUploadProgress = watchPlugin.silentApkUploadProgress,
            onPickSilentApk = { silentApkPicker.launch(silentApkMimeTypes) },
            onOpenPackageDialog = { showPkgDialog = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginPowerControlSection(
            capability = capability,
            onOpenBgSuppressDialog = { showBgSuppressDialog = true },
            onOpenChargeLimitDialog = { showChargeLimitDialog = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginModesTweaksSection(
            capability = capability,
            remoteControlReady = capability.canRunPrivileged &&
                watchPlugin.remoteProto >= WatchRemoteControlProtocol.PROTO_VERSION,
            onOpenRemoteControl = { onAction(AppUiAction.OpenWatchRemoteControl) },
            onOpenDpiDialog = { showDpiDialog = true },
            onOpenGestureDialog = { showGestureDialog = true },
            onOpenHomeKeysSheet = { showHomeKeysSheet = true },
            onOpenAssistantRoleSheet = { showAssistantRoleSheet = true },
            onOpenBtAudioSheet = { showBtAudioSheet = true },
            onOpenPermDialog = { showPermDialog = true },
            onExportWatchLogsZip = { onAction(AppUiAction.ExportAllLogsZip) },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )
    }

    // Confirm Dialog for sensitive actions
    val activeConfirm = pendingConfirm
    ConfirmDialog(
        show = activeConfirm != null,
        title = activeConfirm?.title.orEmpty(),
        summary = activeConfirm?.summary.orEmpty(),
        confirmText = activeConfirm?.confirmText ?: "确认",
        onConfirm = {
            val target = pendingConfirm
            pendingConfirm = null
            if (target != null) {
                dispatch(target.command, target.args)
            }
        },
        onDismiss = { pendingConfirm = null },
    )

    // Dialog 1: Custom Package Manager
    CustomPackageDialog(
        show = showPkgDialog,
        onDismiss = { showPkgDialog = false },
        onExecute = { action, pkg ->
            showPkgDialog = false
            dispatch(WatchPluginCommand.PACKAGE_MANAGE, watchPluginArgsObj("action" to action, "pkg" to pkg))
        },
    )

    // Dialog 2: Custom DPI
    CustomDpiDialog(
        show = showDpiDialog,
        onDismiss = { showDpiDialog = false },
        onExecute = { value ->
            showDpiDialog = false
            dispatch(WatchPluginCommand.SYSTEM_TWEAKS, watchPluginArgsObj("action" to "dpi", "value" to value))
        },
    )

    // Dialog 3: Permission & Notification Listener Grant
    CustomPermissionDialog(
        show = showPermDialog,
        onDismiss = { showPermDialog = false },
        onGrantPermission = { pkg, perm ->
            showPermDialog = false
            dispatch(
                WatchPluginCommand.DIAGNOSTICS,
                watchPluginArgsObj("action" to "grant_perm", "pkg" to pkg, "perm" to perm),
            )
        },
        onEnableNotiListener = { comp ->
            showPermDialog = false
            dispatch(
                WatchPluginCommand.DIAGNOSTICS,
                watchPluginArgsObj("action" to "enable_noti_listener", "component" to comp),
            )
        },
    )

    // Dialog 4: Assistant / Gesture App Binding
    CustomGestureDialog(
        show = showGestureDialog,
        onDismiss = { showGestureDialog = false },
        onSetAssistant = { comp ->
            showGestureDialog = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj("action" to "assistant", "component" to comp),
            )
        },
        onSetGestureApp = { comp ->
            showGestureDialog = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj("action" to "gesture", "launchApp" to comp),
            )
        },
    )

    // Dialog 5: Single-Package Background Suppression
    CustomBgSuppressDialog(
        show = showBgSuppressDialog,
        onDismiss = { showBgSuppressDialog = false },
        onExecute = { action, pkg ->
            showBgSuppressDialog = false
            dispatch(WatchPluginCommand.POWER_OPTIMIZE, watchPluginArgsObj("action" to action, "pkg" to pkg))
        },
    )

    // Sheet 6: Samsung Health Hidden Components
    SHealthComponentsSheet(
        show = showSHealthComponentsSheet,
        onDismiss = { showSHealthComponentsSheet = false },
        onExecute = { enable, groupsCsv, includeBpTrend ->
            showSHealthComponentsSheet = false
            val action = if (enable) "unlock_components" else "restore_components"
            dispatch(
                WatchPluginCommand.SHEALTH_LABS,
                watchPluginArgsObj(
                    "action" to action,
                    "groups" to groupsCsv,
                    "includeBpTrend" to includeBpTrend,
                ),
            )
        },
    )

    // Sheet 7: GMS Extra Component Groups
    GmsComponentsSheet(
        show = showGmsComponentsSheet,
        onDismiss = { showGmsComponentsSheet = false },
        onExecute = { enable, groupsCsv ->
            showGmsComponentsSheet = false
            val action = if (enable) "enable_components" else "disable_components"
            dispatch(
                WatchPluginCommand.GMS_UNLOCK,
                watchPluginArgsObj("action" to action, "groups" to groupsCsv),
            )
        },
    )

    // Sheet 8: OMC cscfeature.xml Patch Options
    OmcCscPatchSheet(
        show = showOmcCscSheet,
        onDismiss = { showOmcCscSheet = false },
        onApply = { enableGoogle, removeChinaNal, restoreWifiText, weatherGlobal, removeChnAgps, unlockSettingsCountryIso, restart ->
            showOmcCscSheet = false
            dispatch(
                WatchPluginCommand.OMC_UNLOCK,
                watchPluginArgsObj(
                    "action" to "patch_csc",
                    "enableGoogle" to enableGoogle,
                    "removeChinaNal" to removeChinaNal,
                    "restoreWifiText" to restoreWifiText,
                    "weatherGlobal" to weatherGlobal,
                    "removeChnAgps" to removeChnAgps,
                    "unlockSettingsCountryIso" to unlockSettingsCountryIso,
                    "restart" to restart,
                ),
            )
        },
    )

    // Sheet 9: OMC Preloaded Samsung Fonts
    OmcFontsSheet(
        show = showOmcFontsSheet,
        onDismiss = { showOmcFontsSheet = false },
        onUnlock = { fontsCsv, restart ->
            showOmcFontsSheet = false
            dispatch(
                WatchPluginCommand.OMC_UNLOCK,
                watchPluginArgsObj(
                    "action" to "unlock_fonts",
                    "fonts" to fontsCsv,
                    "restart" to restart,
                ),
            )
        },
    )

    // Sheet 10: OMC Native Fabricated RRO Overlays
    OmcOverlaysSheet(
        show = showOmcOverlaysSheet,
        onDismiss = { showOmcOverlaysSheet = false },
        onExecute = { apply, overlaysCsv ->
            showOmcOverlaysSheet = false
            val action = if (apply) "overlays_apply" else "overlays_restore"
            dispatch(
                WatchPluginCommand.OMC_UNLOCK,
                watchPluginArgsObj("action" to action, "overlays" to overlaysCsv),
            )
        },
    )

    // Dialog 11: Custom Battery Charge Limit
    CustomChargeLimitDialog(
        show = showChargeLimitDialog,
        onDismiss = { showChargeLimitDialog = false },
        onApply = { percent ->
            showChargeLimitDialog = false
            dispatch(
                WatchPluginCommand.BATTERY_CTRL,
                watchPluginArgsObj("action" to "charge_limit", "percent" to percent),
            )
        },
        onReset = {
            showChargeLimitDialog = false
            dispatch(
                WatchPluginCommand.BATTERY_CTRL,
                watchPluginArgsObj("action" to "charge_limit", "reset" to true),
            )
        },
    )

    // Sheet 12: Bluetooth HD Audio Configuration
    BtAudioConfigSheet(
        show = showBtAudioSheet,
        onDismiss = { showBtAudioSheet = false },
        onApply = { ldac, aptxHd, aptx, lhdcv5, maxDevices, restartBt ->
            showBtAudioSheet = false
            dispatch(
                WatchPluginCommand.BT_AUDIO_TUNE,
                watchPluginArgsObj(
                    "action" to "enable_hd",
                    "ldac" to ldac,
                    "aptxHd" to aptxHd,
                    "aptx" to aptx,
                    "lhdcv5" to lhdcv5,
                    "maxDevices" to maxDevices,
                    "restartBt" to restartBt,
                ),
            )
        },
    )

    // Sheet 13: Physical Home Keys Remap
    HomeKeysRemapSheet(
        show = showHomeKeysSheet,
        onDismiss = { showHomeKeysSheet = false },
        onReadCurrent = {
            showHomeKeysSheet = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj("action" to "home_keys"),
            )
        },
        onRestoreFactory = {
            showHomeKeysSheet = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj("action" to "home_keys", "restore" to true),
            )
        },
        onApply = { longPress, doublePress, actionButton ->
            showHomeKeysSheet = false
            val args = ArrayList<Pair<String, Any>>()
            args.add("action" to "home_keys")
            if (longPress != null) {
                args.add("longPress" to longPress)
            }
            if (doublePress != null) {
                args.add("doublePress" to doublePress)
            }
            if (actionButton != null) {
                args.add("actionButton" to actionButton)
            }
            dispatch(WatchPluginCommand.SYSTEM_TWEAKS, watchPluginArgsList(args))
        },
    )

    // Sheet 14: Default Assistant Role Takeover
    AssistantRoleSheet(
        show = showAssistantRoleSheet,
        onDismiss = { showAssistantRoleSheet = false },
        onTakeover = { target, bindLongPress, bindRaiseToTalk ->
            showAssistantRoleSheet = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj(
                    "action" to "assistant_role",
                    "target" to target,
                    "bindLongPress" to bindLongPress,
                    "bindRaiseToTalk" to bindRaiseToTalk,
                ),
            )
        },
        onClear = {
            showAssistantRoleSheet = false
            dispatch(
                WatchPluginCommand.SYSTEM_TWEAKS,
                watchPluginArgsObj("action" to "assistant_role", "target" to "none"),
            )
        },
    )
}
