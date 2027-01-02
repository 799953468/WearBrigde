package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.camera.MediaBridgeContract
import com.alfred.wearbridge.core.camera.VoiceRecorderPathPolicy
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.platform.RomFamily
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * Watch Companion Tools via Samsung Watch Plugin channel:
 * 1. Companion switches (Voice Recorder boost, ROM/custom recorder auto-archive, remote Camera)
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
    val effective = state.effectiveConfig
    val archiveEnabled = effective.voiceRecorderAutoArchive
    val hasCustomDir = effective.customVoiceRecorderExportDir.isNotEmpty()
    var showExportDirDialog by remember { mutableStateOf(false) }

    val romFamily = state.deviceCapabilities.profile.romFamily
    val archiveTitle = when {
        state.isXiaomiRom && !hasCustomDir -> "自动导入小米录音机"
        state.isColorOsRom && !hasCustomDir -> "自动归档至 ColorOS 录音机"
        romFamily == RomFamily.FLYME && !hasCustomDir -> "自动归档至 Flyme 录音机"
        romFamily == RomFamily.ORIGIN_OS && !hasCustomDir -> "自动归档至 vivo 录音机"
        else -> "手表录音自动归档"
    }
    val archiveSummary = when {
        state.isXiaomiRom && !hasCustomDir -> "接收手表录音后自动归档至手机录音机目录"
        state.isColorOsRom && !hasCustomDir -> "接收手表录音后转封装为 AAC 并归档至标准录音目录"
        romFamily == RomFamily.FLYME && !hasCustomDir -> "接收手表录音后归档至 Flyme 录音机目录以触发 AI 转写"
        romFamily == RomFamily.ORIGIN_OS && !hasCustomDir -> "接收手表录音后归档至 vivo 录音机目录以触发蓝心转写"
        else -> "接收手表录音后自动复制至目标目录并触发媒体扫描"
    }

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
                CardDivider()
                CompatAwareSwitchPreference(
                    title = archiveTitle,
                    summary = archiveSummary,
                    checked = archiveEnabled,
                    hookCompat = state.hookCompat,
                    configSwitchKey = SyncConfig.KEY_VOICE_RECORDER_MI_IMPORT,
                    onInspectPackage = onInspectCompatPackage,
                    onCheckedChange = { enabled ->
                        onAction(AppUiAction.ToggleVoiceRecorderMiImport(enabled))
                    },
                )
                CardDivider()
                BridgeActionRow(
                    title = "录音归档目标目录",
                    summary = "${state.resolvedVoiceRecorderExportDir}${if (hasCustomDir) "（自定义）" else "（默认）"}",
                    summaryMaxLines = 2,
                    enabled = archiveEnabled,
                    onClick = { showExportDirDialog = true },
                )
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

    VoiceRecorderExportDirDialog(
        show = showExportDirDialog,
        currentDir = state.resolvedVoiceRecorderExportDir,
        defaultDir = state.defaultVoiceRecorderExportDir,
        hasRomPreset = effective.hasRomRecorderPreset,
        romFamily = romFamily,
        onSave = { nextDir ->
            showExportDirDialog = false
            onAction(AppUiAction.SetVoiceRecorderExportDir(nextDir))
        },
        onDismiss = { showExportDirDialog = false },
    )
}

@Composable
private fun VoiceRecorderExportDirDialog(
    show: Boolean,
    currentDir: String,
    defaultDir: String,
    hasRomPreset: Boolean,
    romFamily: RomFamily,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var draft by remember(show, currentDir) { mutableStateOf(currentDir) }
    var focused by remember { mutableStateOf(false) }

    val trimmed = draft.trim()
    val validationError = VoiceRecorderPathPolicy.validateCustomTargetDir(trimmed)
    val canSave = validationError == null && (hasRomPreset || trimmed.isNotEmpty())

    val presets: List<Pair<String, String>> = buildList {
        when (romFamily) {
            RomFamily.HYPER_OS, RomFamily.MIUI -> {
                add("小米录音机" to MediaBridgeContract.DEFAULT_MI_SOUND_RECORDER_DIR)
                add("通用目录" to MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR)
            }

            RomFamily.COLOR_OS -> {
                add("标准录音" to MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR)
                add("手表录音" to MediaBridgeContract.DEFAULT_COLOROS_WATCH_RECORDER_DIR)
                add("会议录音" to "/sdcard/Music/Recordings/Meeting Recordings")
                add("通用目录" to MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR)
            }

            RomFamily.FLYME -> {
                add("Flyme 录音机" to MediaBridgeContract.DEFAULT_FLYME_SOUND_RECORDER_DIR)
                add("通用目录" to MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR)
            }

            RomFamily.ORIGIN_OS -> {
                add("vivo 录音机" to MediaBridgeContract.DEFAULT_VIVO_SOUND_RECORDER_DIR)
                add("通用目录" to MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR)
            }

            else -> {
                add("通用目录" to MediaBridgeContract.DEFAULT_GENERIC_SOUND_RECORDER_DIR)
                add("ColorOS 标准" to MediaBridgeContract.DEFAULT_COLOROS_SOUND_RECORDER_DIR)
                add("Flyme 录音" to MediaBridgeContract.DEFAULT_FLYME_SOUND_RECORDER_DIR)
                add("vivo 录音" to MediaBridgeContract.DEFAULT_VIVO_SOUND_RECORDER_DIR)
            }
        }
    }

    WindowDialog(
        show = show,
        title = "录音归档目标目录",
        summary = "手表录音传回后会自动复制到此目录并触发系统媒体扫描（需位于 /sdcard/... 子目录下）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(WearBridgeTokens.ChipShape)
                    .background(colors.well)
                    .border(
                        width = if (focused) WearBridgeTokens.SelectedBorder else WearBridgeTokens.HairlineBorder,
                        color = when {
                            validationError != null -> colors.danger
                            focused -> colors.primary
                            else -> colors.controlBorder
                        },
                        shape = WearBridgeTokens.ChipShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (draft.isEmpty()) {
                        Text(
                            text = defaultDir,
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        textStyle = type.monoMeta.copy(color = colors.inkPrimary),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState -> focused = focusState.isFocused },
                    )
                }
                if (draft.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(WearBridgeTokens.PillShape)
                            .background(colors.wellPressed)
                            .clickable(
                                role = Role.Button,
                                onClick = { draft = "" },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Close,
                            contentDescription = "清除输入",
                            modifier = Modifier.size(14.dp),
                            tint = colors.inkSecondary,
                        )
                    }
                }
            }

            if (validationError != null) {
                Text(
                    text = validationError,
                    style = type.caption,
                    color = colors.danger,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                presets.forEach { (label, path) ->
                    ActionChip(
                        text = label,
                        prominent = trimmed == path,
                        accentColor = if (trimmed == path) colors.primary else colors.inkSecondary,
                        onClick = { draft = path },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "恢复默认",
                    onClick = { onSave(if (hasRomPreset) "" else defaultDir) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "保存",
                    enabled = canSave,
                    onClick = {
                        val toPersist = if (hasRomPreset &&
                            (trimmed.isEmpty() || VoiceRecorderPathPolicy.normalizeCustomTargetDir(trimmed) == defaultDir)
                        ) {
                            ""
                        } else {
                            trimmed
                        }
                        onSave(toPersist)
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
