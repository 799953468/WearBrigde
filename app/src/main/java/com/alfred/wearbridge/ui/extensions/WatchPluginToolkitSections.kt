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
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchPluginUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

private val silentApkMimeTypes = arrayOf(
    "application/vnd.android.package-archive",
    "application/octet-stream",
)

/**
 * 4 distinct collapsible accordion groups organizing all 55+ watch-side privileged actions:
 * 1. 健康监测与实验室解锁 (SHM 7 + SHealth Labs 4) -> [WatchPluginHealthLabsSection]
 * 2. 系统保护与应用管理 (OTA 3 + Native Apps 5 + Data Layer Silent APK & Package Manage 5) -> [WatchPluginSystemAppsSection]
 * 3. 省电优化与后台控制 (Power Audit/Doze 6 + Bg Suppress & Tier Debloat 7) -> [WatchPluginPowerControlSection]
 * 4. 模式直控与系统调优 (Modes + Tweaks + Diagnostics 4 + CSC 5) -> [WatchPluginModesTweaksSection]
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
    val canSend = watchPlugin.connected &&
        !watchPlugin.executing &&
        !watchPlugin.silentApkUploading &&
        watchPlugin.securityError == null

    var pendingConfirm by remember { mutableStateOf<PendingCommandConfirm?>(null) }
    var showPkgDialog by remember { mutableStateOf(false) }
    var showDpiDialog by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var showGestureDialog by remember { mutableStateOf(false) }
    var showBgSuppressDialog by remember { mutableStateOf(false) }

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
            canSend = canSend,
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginSystemAppsSection(
            canSend = canSend,
            silentApkUploading = watchPlugin.silentApkUploading,
            silentApkUploadProgress = watchPlugin.silentApkUploadProgress,
            onPickSilentApk = { silentApkPicker.launch(silentApkMimeTypes) },
            onOpenPackageDialog = { showPkgDialog = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginPowerControlSection(
            canSend = canSend,
            onOpenBgSuppressDialog = { showBgSuppressDialog = true },
            onDispatch = dispatch,
            onAskConfirm = askConfirm,
        )

        WatchPluginModesTweaksSection(
            canSend = canSend,
            onOpenDpiDialog = { showDpiDialog = true },
            onOpenGestureDialog = { showGestureDialog = true },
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
}
