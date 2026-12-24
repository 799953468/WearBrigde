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
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Watch Companion Tools via Samsung Watch Plugin channel:
 * 1. Companion switches (Voice Recorder boost, auto-import into Mi Recorder, remote Xiaomi Camera)
 * 2. Wireless ADB-free Watch APK Installer ([WatchApkInstallCard])
 */
@Composable
fun CompanionToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val config = state.config

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.SectionGap),
    ) {
        Column {
            SectionHeader(title = "手表伴侣增强")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            SurfaceCard {
                CompatAwareSwitchPreference(
                    title = "手表录音增强",
                    summary = "开启 Wi-Fi 高速传输并跳过录音机更新弹窗",
                    checked = config.voiceRecorderEnhanceEnabled,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_VOICE_RECORDER_ENHANCE_ENABLED,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleVoiceRecorderEnhance(enabled))
                    },
                )
                if (state.showVoiceRecorderMiImport) {
                    CardDivider()
                    CompatAwareSwitchPreference(
                        title = "自动导入小米录音机",
                        summary = "接收手表录音后自动归档至手机录音机目录",
                        checked = config.voiceRecorderMiImport,
                        hookCompat = state.hookCompat,
                        configSwitchKey = SyncConfig.KEY_VOICE_RECORDER_MI_IMPORT,
                        onInspectPackage = onInspectCompatPackage,
                        onCheckedChange = { enabled ->
                            onAction(AppUiAction.ToggleVoiceRecorderMiImport(enabled))
                        },
                    )
                }
                CardDivider()
                CompatAwareSwitchPreference(
                    title = "手表遥控相机",
                    summary = "解锁相机控制器远程快门、录像、变焦与实时预览",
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

        Column {
            SectionHeader(title = "免无线调试安装手表应用")
            Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
            WatchApkInstallCard(
                state = state,
                onAction = onAction,
            )
        }
    }
}
