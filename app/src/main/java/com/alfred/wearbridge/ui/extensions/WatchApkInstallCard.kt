package com.alfred.wearbridge.ui.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ChoiceChipsRow
import com.alfred.wearbridge.ui.components.ChoiceOption
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val apkPushTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val apkPickerMimeTypes = arrayOf(
    "application/vnd.android.package-archive",
    "application/octet-stream",
)

/**
 * Watch APK installer card rendered inside [CompanionToolsSection].
 * Pushes a user-selected local `.apk` file to Galaxy Watch via the hooked watch plugin's
 * native `WatchFaceResourceMessenger` / `WatchFaceCompanionHelper` channel without Wireless ADB.
 */
@Composable
fun WatchApkInstallCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val apkState = state.watchApkInstall
    val staged = apkState.stagedApk
    val isBusy = apkState.isBusy
    val isSending = apkState.stage == WatchApkPushStage.SENDING

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onAction(AppUiAction.SelectWatchApk(uri))
        }
    }

    val transferOptions = remember {
        WatchApkTransferMode.entries.map { mode -> ChoiceOption(mode, mode.label) }
    }

    val statusPill = when {
        apkState.isStaging -> Triple("解析中", colors.primary, colors.primaryContainer)
        isSending -> Triple(
            if (apkState.lastTransport.label.isNotEmpty()) {
                "${apkState.lastTransport.label}传输中"
            } else {
                "推送中"
            },
            colors.primary,
            colors.primaryContainer,
        )
        apkState.lastSuccess == true -> Triple("已推送", colors.primary, colors.primaryContainer)
        apkState.lastSuccess == false -> Triple("推送失败", colors.danger, colors.dangerContainer)
        else -> null
    }

    SurfaceCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "手表安装 APK（免无线调试）",
                        style = type.cardTitle,
                        color = colors.inkPrimary,
                    )
                    Text(
                        text = "经手表插件直接推送本地 .apk 到手表并自动亮屏弹出安装确认",
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                }
                if (statusPill != null) {
                    StatusPill(
                        text = statusPill.first,
                        contentColor = statusPill.second,
                        containerColor = statusPill.third,
                    )
                }
            }

            if (state.isChecked && !state.isModuleActive) {
                InlineCallout(
                    text = "需先在 LSPosed 启用 WearBridge 并勾选手表插件，重启插件后即可免调试推送安装包。",
                    tone = CalloutTone.WARNING,
                    icon = MiuixIcons.Info,
                )
            }

            if (staged != null) {
                val versionSummary = buildString {
                    if (staged.versionName.isNotBlank()) {
                        append("v")
                        append(staged.versionName)
                    }
                    if (staged.versionCode > 0L) {
                        if (isNotEmpty()) append(" ")
                        append("(")
                        append(staged.versionCode)
                        append(")")
                    }
                    if (staged.sizeBytes > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append(UpdateDownloader.formatByteSize(staged.sizeBytes))
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.ChipShape)
                        .background(colors.well)
                        .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.ChipShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = staged.labelOrPackage,
                        style = type.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = staged.packageName,
                        style = type.monoMeta,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (versionSummary.isNotBlank()) {
                        Text(
                            text = versionSummary,
                            style = type.caption,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            val resultText = apkState.lastResultText
            if (resultText != null) {
                val statusTint = when {
                    isSending -> colors.primary
                    apkState.lastSuccess == true -> colors.primary
                    apkState.lastSuccess == false -> colors.danger
                    else -> colors.inkSecondary
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(statusTint, CircleShape),
                    )
                    if (apkState.lastAtMs > 0L) {
                        Text(
                            text = formatApkPushTime(apkState.lastAtMs),
                            style = type.monoMeta,
                            color = statusTint,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = resultText,
                        modifier = Modifier.weight(1f),
                        style = type.caption,
                        color = statusTint,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(
                    text = when {
                        apkState.isStaging -> "解析中…"
                        staged != null -> "更换 APK"
                        else -> "选择 APK 文件"
                    },
                    icon = MiuixIcons.Layers,
                    prominent = staged == null && !isBusy,
                    enabled = !isBusy,
                    accentColor = colors.primary,
                    onClick = { pickerLauncher.launch(apkPickerMimeTypes) },
                )

                if (staged != null) {
                    ActionChip(
                        text = if (isSending) "正在推送…" else "推送到手表安装",
                        icon = MiuixIcons.Update,
                        prominent = !isBusy,
                        enabled = !isBusy,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.PushSelectedWatchApk) },
                    )
                }

                if (staged != null || isSending) {
                    ActionChip(
                        text = if (isSending) "重置状态" else "清除",
                        icon = MiuixIcons.Close,
                        prominent = false,
                        enabled = !apkState.isStaging,
                        accentColor = colors.inkSecondary,
                        onClick = { onAction(AppUiAction.ClearSelectedWatchApk) },
                    )
                }

                if (isBusy) {
                    InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                }
            }
        }

        CardDivider()

        ChoiceChipsRow(
            title = "推送传输通道",
            summary = "优先 Wi-Fi Direct 传输更快，失败会自动回退蓝牙；大文件若连不上 Wi-Fi 可直接选仅蓝牙",
            options = transferOptions,
            selected = apkState.transferMode,
            enabled = !isBusy,
            onSelect = { mode -> onAction(AppUiAction.SetWatchApkTransferMode(mode)) },
        )
    }
}

private fun formatApkPushTime(epochMs: Long): String =
    apkPushTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
