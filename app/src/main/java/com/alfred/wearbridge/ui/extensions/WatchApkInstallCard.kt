package com.alfred.wearbridge.ui.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.apk.WatchApkPushStage
import com.alfred.wearbridge.core.apk.WatchApkTransferMode
import com.alfred.wearbridge.core.apk.WatchApkTransport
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
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Update
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val apkPushTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private val apkPickerMimeTypes = arrayOf("*/*")

/**
 * Clean Watch package installer card pushing local `.apk` / `.apkm` / `.apks` / `.xapk` files
 * without requiring Wireless ADB.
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
    val isModeLocked = apkState.isTransferModeLocked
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

    val transferOptions = remember(isModeLocked) {
        if (isModeLocked) {
            listOf(ChoiceOption(WatchApkTransferMode.WATCH_PLUGIN, WatchApkTransferMode.WATCH_PLUGIN.label))
        } else {
            WatchApkTransferMode.selectableFallbackModes.map { mode -> ChoiceOption(mode, mode.label) }
        }
    }

    val statusPill = when {
        apkState.isStaging -> Triple("解析中", colors.onPrimaryContainer, colors.primaryContainer)
        isSending -> {
            val pct = apkState.uploadPercent
            val label = when {
                pct != null && apkState.lastTransport.label.isNotEmpty() ->
                    "${apkState.lastTransport.label} $pct%"

                apkState.lastTransport == WatchApkTransport.WATCH_PLUGIN ->
                    "手表插件安装中"

                apkState.lastTransport.label.isNotEmpty() ->
                    "${apkState.lastTransport.label}传输中"

                else -> "推送中"
            }
            Triple(label, colors.onPrimaryContainer, colors.primaryContainer)
        }

        apkState.lastSuccess == true -> Triple(
            if (apkState.lastTransport == WatchApkTransport.WATCH_PLUGIN) "已安装" else "已推送",
            colors.onSuccessContainer,
            colors.successContainer,
        )

        apkState.lastSuccess == false -> Triple("推送失败", colors.onDangerContainer, colors.dangerContainer)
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
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = when {
                        staged != null -> "已选安装包"
                        isModeLocked -> "支持 .apk / .apkm / .apks / .xapk"
                        else -> "支持 .apk（分包格式需连接手表插件）"
                    },
                    modifier = Modifier.weight(1f),
                    style = if (staged != null) type.rowTitle else type.cardSummary,
                    color = if (staged != null) colors.inkPrimary else colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (statusPill != null) {
                    StatusPill(
                        text = statusPill.first,
                        contentColor = statusPill.second,
                        containerColor = statusPill.third,
                    )
                }
            }

            if (!isModeLocked && state.isChecked && !state.isModuleActive) {
                InlineCallout(
                    text = "请先在 LSPosed 启用模块并勾选手表插件",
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
                        if (isNotEmpty()) {
                            append(" ")
                        }
                        append("(")
                        append(staged.versionCode)
                        append(")")
                    }
                    if (staged.sizeBytes > 0L) {
                        if (isNotEmpty()) {
                            append(" · ")
                        }
                        append(UpdateDownloader.formatByteSize(staged.sizeBytes))
                    }
                }
                val bundleSummary = if (staged.isSplitBundle) {
                    buildList {
                        add("${staged.packageFormat.label} · ${staged.splitCount} 个分包")
                        if (staged.availableAbis.isNotEmpty()) {
                            add(staged.availableAbis.joinToString("/"))
                        }
                    }.joinToString(" · ")
                } else {
                    ""
                }
                TonalWell(
                    cornerRadius = WearBridgeTokens.WellRadius,
                    containerColor = colors.well,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = staged.labelOrPackage,
                        style = type.rowTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = buildList {
                            add(staged.packageName)
                            if (versionSummary.isNotBlank()) {
                                add(versionSummary)
                            }
                        }.joinToString(" · "),
                        style = type.caption,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (bundleSummary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = bundleSummary,
                            style = type.caption,
                            color = colors.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (staged.isSplitBundle && !isModeLocked) {
                    InlineCallout(
                        text = "分包格式（${staged.packageFormat.extension}）需先在手表上打开手表插件并连接后再推送安装",
                        tone = CalloutTone.WARNING,
                        icon = MiuixIcons.Info,
                    )
                }
            }

            val resultText = apkState.lastResultText
            if (resultText != null) {
                val statusTint = when {
                    isSending -> colors.primary
                    apkState.lastSuccess == true -> colors.success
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
                    val prefix = if (apkState.lastAtMs > 0L) "${formatApkPushTime(apkState.lastAtMs)}  " else ""
                    Text(
                        text = "$prefix$resultText",
                        modifier = Modifier.weight(1f),
                        style = type.caption,
                        color = statusTint,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ActionChip(
                    text = when {
                        apkState.isStaging -> "解析中…"
                        staged != null -> "更换文件"
                        else -> "选择安装包"
                    },
                    icon = WearBridgeIcons.PackageInstall,
                    prominent = staged == null && !isBusy,
                    enabled = !isBusy,
                    accentColor = colors.primary,
                    onClick = { pickerLauncher.launch(apkPickerMimeTypes) },
                )

                if (staged != null) {
                    val canPush = !isBusy && (!staged.isSplitBundle || isModeLocked)
                    ActionChip(
                        text = if (isSending) "正在推送…" else "推送至手表",
                        icon = MiuixIcons.Update,
                        prominent = canPush,
                        enabled = canPush,
                        accentColor = colors.primary,
                        onClick = { onAction(AppUiAction.PushSelectedWatchApk) },
                    )
                }

                if (staged != null || isSending) {
                    ActionChip(
                        text = if (isSending) "重置" else "清除",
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
            summary = null,
            options = transferOptions,
            selected = apkState.transferMode,
            enabled = !isBusy && !isModeLocked,
            onSelect = { mode -> onAction(AppUiAction.SetWatchApkTransferMode(mode)) },
        )
    }
}

private fun formatApkPushTime(epochMs: Long): String {
    return apkPushTimeFormatter.format(
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()),
    )
}
