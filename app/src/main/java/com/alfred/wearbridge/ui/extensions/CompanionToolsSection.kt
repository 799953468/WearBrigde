package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Channel 1: Watch Companion Tools via Samsung Watch Plugin channel ("三星插件通道").
 *
 * Clearly separated from the DirtyFrag Wear OS Data Layer console below:
 * 1. Watch APK Installer (push local `.apk` via watch plugin Bluetooth / Wi-Fi Direct without ADB)
 * 2. 3 separate individual switches with clear summaries:
 *    - `手表录音增强` (Wi-Fi Direct high-speed transfer + VoiceNote update bypass)
 *    - `自动导入小米录音机` (auto-archive recordings into Mi Sound Recorder)
 *    - `手表遥控小米相机（实验）` (remote shutter, timer, video, zoom & live thumbnail)
 */
@Composable
fun CompanionToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val config = state.config

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap),
    ) {
        Column {
            SectionHeader(
                title = "手表伴侣工具",
                subtitle = "经由 Galaxy Wearable 手表插件原生通道工作，无需手表端安装 DirtyFrag 插件",
                badgeText = "三星插件通道",
                badgeContentColor = colors.onPrimaryContainer,
                badgeContainerColor = colors.primaryContainer,
            )
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))

            // 1. Watch APK Installer (Bluetooth / Wi-Fi Direct via hooked watch plugin)
            WatchApkInstallCard(
                state = state,
                onAction = onAction,
            )
        }

        // 2. Three separate individual companion switches with clear summaries
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "手表录音增强",
                summary = "解锁手表录音机 Wi-Fi Direct 高速传输，并去除 VoiceNote 强制更新弹窗",
                checked = config.voiceRecorderEnhanceEnabled,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderEnhance(enabled))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "自动导入小米录音机",
                summary = "同步完成后自动归档至小米录音机目录（蓝牙传输同样生效）",
                checked = config.voiceRecorderMiImport,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_VOICE_RECORDER_MI_IMPORT,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderMiImport(enabled))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "手表遥控小米相机（实验）",
                summary = "解锁手表相机控制器 App，支持远程快门、定时拍摄、录像、变焦与实时缩略图回传",
                checked = config.cameraControllerEnabled,
                hookCompat = state.hookCompat,
                configSwitchKey = SyncConfig.KEY_CAMERA_CONTROLLER_ENABLED,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleCameraController(enabled))
                },
            )
        }
    }
}
