package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * Watch companion ecosystem tools card rendered inside Extensions Seg 0 ("生态解锁"):
 * 1. Watch APK Installer (push local `.apk` via watch plugin Bluetooth / Wi-Fi Direct without ADB)
 * 2. Watch Voice Recorder enhancement (Wi-Fi Direct high-speed transfer + Mi Sound Recorder import)
 * 3. Watch Camera Controller for Xiaomi Camera (experimental remote shutter / zoom / thumbnail)
 */
@Composable
fun CompanionToolsSection(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val config = state.config

    val recorderEnabled = config.voiceRecorderEnhanceEnabled || config.voiceRecorderMiImport
    val activeToolCount = listOf(
        recorderEnabled,
        config.cameraControllerEnabled,
    ).count { it }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(
            title = "手表生态工具",
            subtitle = "推送安装 APK、录音高速导入与遥控小米相机",
            badgeText = "$activeToolCount/2 开关已启用",
            badgeContentColor = if (activeToolCount > 0) colors.primary else colors.inkTertiary,
            badgeContainerColor = if (activeToolCount > 0) colors.primaryContainer else colors.well,
        )

        // 1. Watch APK Installer (Bluetooth / Wi-Fi Direct via hooked watch plugin)
        WatchApkInstallCard(
            state = state,
            onAction = onAction,
        )

        // 2. Watch Voice Recorder Enhancement
        SurfaceCard {
            SwitchPreference(
                title = "手表录音增强（Wi-Fi Direct 提速）",
                summary = "解锁手表录音机 Wi-Fi Direct 高速传输，并去除 VoiceNote 强制更新弹窗",
                checked = config.voiceRecorderEnhanceEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderEnhance(enabled))
                },
            )
            CardDivider()
            SwitchPreference(
                title = "自动导入小米录音机",
                summary = "收到手表录音文件后自动导入小米录音机目录（蓝牙传输同样生效）",
                checked = config.voiceRecorderMiImport,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleVoiceRecorderMiImport(enabled))
                },
            )
        }

        // 2. Watch Camera Controller (Experimental)
        SurfaceCard {
            SwitchPreference(
                title = "手表遥控小米相机（实验）",
                summary = "解锁手表相机控制器 App，支持远程快门、定时拍摄、录像、变焦与实时缩略图回传",
                checked = config.cameraControllerEnabled,
                onCheckedChange = { enabled ->
                    onAction(AppUiAction.ToggleCameraController(enabled))
                },
            )
        }

        // 4. DirtyFrag watch plugin (Wear OS Data Layer link)
        WatchPluginCard(
            state = state,
            onAction = onAction,
        )
    }
}
