package com.alfred.wearbridge.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.platform.CapabilityId
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.UpdateDownloader
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.presentation.LogExportReadyState
import com.alfred.wearbridge.presentation.TaskFailure
import com.alfred.wearbridge.ui.compat.compatStatePillColors
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * Floating progress status capsule displayed while a Root or Health background task is running.
 * Applies `statusBarsPadding()` and safe top spacing so it never overlaps punch-hole cutouts or TopAppBar titles.
 */
@Composable
fun BusyBanner(
    taskTitle: String?,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    AnimatedVisibility(
        visible = taskTitle != null,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 8.dp, start = 16.dp, end = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .shadow(
                    elevation = if (colors.isDark) 8.dp else 6.dp,
                    shape = WearBridgeTokens.PillShape,
                    clip = false,
                )
                .clip(WearBridgeTokens.PillShape)
                .background(colors.cardElevated)
                .border(
                    width = WearBridgeTokens.HairlineBorder,
                    color = colors.controlBorder,
                    shape = WearBridgeTokens.PillShape,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
            Text(
                text = "正在执行：${taskTitle.orEmpty()}…",
                style = WearBridgeTheme.typography.label,
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Monospace scrollable output dialog for a failed Root or health command, with 1-tap copy. */
@Composable
fun FailureDialog(
    failure: TaskFailure?,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowDialog(
        show = failure != null,
        title = failure?.let { "${it.title} 失败" },
        onDismissRequest = onDismiss,
    ) {
        val output = failure?.output.orEmpty()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .clip(WearBridgeTokens.WellShape)
                .background(colors.well)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
        ) {
            Text(
                text = output.ifBlank { "未返回详细日志。" },
                style = type.codeMono,
                color = colors.inkSecondary,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(
                text = "复制日志",
                onClick = { onCopy(output) },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "知道了",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/** Reusable two-button confirmation dialog. */
@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/**
 * Bottom sheet displayed once a phone, watch, or combined log ZIP archive has been assembled
 * and verified, offering 1-tap system sharing (`FileProvider`) or local saving (SAF `CreateDocument`).
 */
@Composable
fun LogExportReadySheet(
    exportState: LogExportReadyState?,
    onShare: () -> Unit,
    onSaveLocal: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowBottomSheet(
        show = exportState != null,
        title = exportState?.title ?: "日志压缩包已就绪",
        onDismissRequest = onDismiss,
    ) {
        if (exportState != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StatusPill(
                        text = if (exportState.includesWatch) "手机 + 手表联合" else "仅手机日志",
                        contentColor = colors.onPrimaryContainer,
                        containerColor = colors.primaryContainer,
                        dotColor = colors.primary,
                    )
                    if (exportState.watchPrivileged != null) {
                        StatusPill(
                            text = if (exportState.watchPrivileged) "手表 Root 完整" else "手表基础模式",
                            contentColor = if (exportState.watchPrivileged) {
                                colors.onSuccessContainer
                            } else {
                                colors.onWarningContainer
                            },
                            containerColor = if (exportState.watchPrivileged) {
                                colors.successContainer
                            } else {
                                colors.warningContainer
                            },
                        )
                    }
                    StatusPill(
                        text = UpdateDownloader.formatByteSize(exportState.sizeBytes),
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.WellShape)
                        .background(colors.well)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = exportState.fileName,
                        style = type.monoMeta,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = exportState.summary,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                    )
                    if (exportState.sha256Short.isNotBlank()) {
                        Text(
                            text = "SHA-256: ${exportState.sha256Short}…",
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                            maxLines = 1,
                        )
                    }
                }

                exportState.watchUnavailableNote?.takeIf { it.isNotBlank() }?.let { note ->
                    InlineCallout(
                        text = note,
                        tone = CalloutTone.WARNING,
                    )
                }

                InlineCallout(
                    text = "已自动脱敏 MAC 地址、邮箱、账号与密码/令牌及设备序列号，且不包含数据库、Wi-Fi 密码与个人健康记录。",
                    tone = CalloutTone.INFO,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TextButton(
                        text = "保存到本地",
                        onClick = onSaveLocal,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "分享 ZIP",
                        onClick = onShare,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}

/** Bottom sheet displaying GitHub release notes and in-app APK download/install controls. */
@Composable
fun ReleaseNotesSheet(
    update: UpdateInfo?,
    downloadState: UpdateDownloadState,
    show: Boolean,
    onDownload: (forceRedownload: Boolean) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowBottomSheet(
        show = show && update != null,
        title = update?.let { "发现新版本 ${it.tag}" },
        onDismissRequest = onDismiss,
    ) {
        if (update != null) {
            val accentColor = if (update.isPrerelease) colors.warning else colors.primary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusPill(
                        text = if (update.isPrerelease) "测试版" else "正式版",
                        contentColor = if (update.isPrerelease) colors.onWarningContainer else colors.onPrimaryContainer,
                        containerColor = if (update.isPrerelease) colors.warningContainer else colors.primaryContainer,
                    )
                    val metaParts = buildList {
                        add("${BuildConfig.VERSION_NAME} → ${update.tag}")
                        update.apkSizeBytes?.takeIf { it > 0L }?.let {
                            add(UpdateDownloader.formatByteSize(it))
                        }
                        if (update.publishedAt.isNotBlank()) {
                            add(update.publishedAt.take(10))
                        }
                    }
                    Text(
                        text = metaParts.joinToString(" · "),
                        modifier = Modifier.weight(1f),
                        style = type.caption,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 240.dp)
                        .clip(WearBridgeTokens.WellShape)
                        .background(colors.well)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    Text(
                        text = update.notes.ifBlank {
                            "此版本通过 GitHub Releases 发布，点击下方按钮即可在应用内直接下载并安装更新。"
                        },
                        style = type.body,
                        color = colors.inkPrimary,
                    )
                }

                when (downloadState) {
                    UpdateDownloadState.Idle -> {
                        val sizeSuffix = update.apkSizeBytes
                            ?.takeIf { it > 0L }
                            ?.let { "（${UpdateDownloader.formatByteSize(it)}）" }
                            .orEmpty()
                        TextButton(
                            text = "立即下载更新$sizeSuffix",
                            onClick = { onDownload(false) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }

                    is UpdateDownloadState.Downloading -> {
                        val targetProgress = downloadState.progress ?: 0f
                        val animatedProgress by animateFloatAsState(
                            targetValue = targetProgress,
                            label = "update_download_progress",
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(WearBridgeTokens.WellShape)
                                .background(colors.well)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (downloadState.downloadedBytes > 0L) {
                                        "正在应用内下载安装包…"
                                    } else {
                                        "正在连接下载服务器…"
                                    },
                                    modifier = Modifier.weight(1f),
                                    style = type.label,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val percent = downloadState.percent
                                if (percent != null) {
                                    Text(
                                        text = "$percent%",
                                        style = type.monoMeta,
                                        color = accentColor,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                } else {
                                    InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                                }
                            }

                            if (downloadState.progress != null) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(WearBridgeTokens.PillShape)
                                        .background(colors.gaugeTrack),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                                            .fillMaxHeight()
                                            .clip(WearBridgeTokens.PillShape)
                                            .background(accentColor),
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                val downloadedText = UpdateDownloader.formatByteSize(downloadState.downloadedBytes)
                                val sizeText = if (downloadState.totalBytes > 0L) {
                                    "$downloadedText / ${UpdateDownloader.formatByteSize(downloadState.totalBytes)}"
                                } else {
                                    "已下载 $downloadedText"
                                }
                                Text(
                                    text = sizeText,
                                    modifier = Modifier.weight(1f),
                                    style = type.monoMeta,
                                    color = colors.inkSecondary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (downloadState.bytesPerSecond > 0L) {
                                    Text(
                                        text = "${UpdateDownloader.formatByteSize(downloadState.bytesPerSecond)}/s",
                                        style = type.monoMeta,
                                        color = colors.inkTertiary,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }

                        TextButton(
                            text = "取消下载",
                            onClick = onCancelDownload,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    is UpdateDownloadState.ReadyToInstall -> {
                        val sizeText = UpdateDownloader.formatByteSize(downloadState.fileSizeBytes)
                        InlineCallout(
                            text = if (downloadState.needsInstallPermission) {
                                "安装包已就绪（$sizeText），请先授予 WearBridge「安装未知应用」权限"
                            } else {
                                "安装包已下载完成（$sizeText），点击下方按钮直接安装"
                            },
                            tone = if (downloadState.needsInstallPermission) {
                                CalloutTone.WARNING
                            } else {
                                CalloutTone.SUCCESS
                            },
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = "重新下载",
                                onClick = { onDownload(true) },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = if (downloadState.needsInstallPermission) "授权并安装" else "立即安装",
                                onClick = onInstall,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }

                    is UpdateDownloadState.Failed -> {
                        InlineCallout(
                            text = "下载失败：${downloadState.message}",
                            tone = CalloutTone.DANGER,
                        )
                        TextButton(
                            text = "重试下载",
                            onClick = { onDownload(true) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }
    }
}

private data class ScopeEntry(
    val name: String,
    val pkg: String,
    val role: String,
    val required: Boolean,
)

private val ScopeEntries = listOf(
    ScopeEntry(
        "Galaxy Watch 插件 (Watch8+)",
        PackageNames.PLUGIN,
        "双向勿扰/影院/时钟/日历联动、电量遥测、Wi-Fi 同步、相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch7 插件",
        PackageNames.PLUGIN_WATCH7,
        "Watch7 全套双向同步、电量遥测、Wi-Fi 同步、相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch6 插件",
        PackageNames.PLUGIN_WATCH6,
        "Watch6 全套双向同步、电量遥测、Wi-Fi 同步、相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch5 插件",
        PackageNames.HEART_PLUGIN,
        "Watch5/5 Pro 全套双向同步、电量遥测、Wi-Fi 同步、相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch 插件 (Watch4/FE)",
        PackageNames.WATER_PLUGIN,
        "Watch4/FE（及部分旧版 Watch）全套双向同步、电量遥测、Wi-Fi 同步、相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "小米时钟",
        PackageNames.DESKCLOCK,
        "手机闹钟、倒计时与世界时钟双向同步、响铃提醒推送与手表端控制",
        false,
    ),
    ScopeEntry(
        "三星健康",
        PackageNames.SHEALTH,
        "中国区与进阶特性解锁、21 类手表健康与运动数据无头导出",
        false,
    ),
    ScopeEntry(
        "三星健康监测器",
        PackageNames.SHM,
        "ECG 心电图与血压监测地区解锁及可选年龄限制解除",
        false,
    ),
    ScopeEntry(
        "三星智能卡 (Gear)",
        PackageNames.SPAY_GEAR,
        "设备解锁、跳过更新检测与账号令牌修复",
        false,
    ),
    ScopeEntry(
        "小米运动健康",
        PackageNames.MI_HEALTH,
        "后台无头写入 21 类手表健康、运动与睡眠数据",
        false,
    ),
    ScopeEntry(
        "系统蓝牙 (AOSP / OEM)",
        PackageNames.BLUETOOTH,
        "向系统蓝牙公告手表实时电量与充电状态（蓝牙设置、状态栏与电量小部件）",
        false,
    ),
    ScopeEntry(
        "系统蓝牙 (Google Mainline)",
        PackageNames.GOOGLE_BLUETOOTH,
        "Pixel / GMS Mainline 机型的系统蓝牙电量公告服务",
        false,
    ),
)

/** Bottom sheet listing applicable LSPosed scope packages with live install/compat badges and 1-tap copy actions. */
@Composable
fun ScopeInfoSheet(
    show: Boolean,
    onCopyPackage: (label: String, pkg: String) -> Unit,
    onDismiss: () -> Unit,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    capabilities: DeviceCapabilities = DeviceCapabilities.unknown(),
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val isXiaomi = capabilities.profile.isXiaomiRom
    val showMiHealth = isXiaomi || capabilities.isAvailable(CapabilityId.HEALTH_SINK_MI_HEALTH)
    val btHostPkg = capabilities.hostPackageOf(CapabilityId.BT_BATTERY_BROADCAST)

    val visibleEntries = ScopeEntries.filter { entry ->
        when (entry.pkg) {
            PackageNames.DESKCLOCK -> isXiaomi
            PackageNames.MI_HEALTH -> showMiHealth
            PackageNames.BLUETOOTH -> btHostPkg == null || btHostPkg == PackageNames.BLUETOOTH
            PackageNames.GOOGLE_BLUETOOTH -> btHostPkg == PackageNames.GOOGLE_BLUETOOTH
            else -> true
        }
    }

    WindowBottomSheet(
        show = show,
        title = "LSPosed 作用域清单",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "当前设备适用 ${visibleEntries.size} 个作用域（手表插件按已安装机型勾选其一即可）；启用模块或修改作用域后，请重启手机让 Hook 生效。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )
            Spacer(Modifier.height(12.dp))
            visibleEntries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = entry.name,
                                modifier = Modifier.weight(1f, fill = false),
                                style = type.rowTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            StatusPill(
                                text = if (entry.required) "必需" else "扩展",
                                contentColor = if (entry.required) colors.onPrimaryContainer else colors.inkSecondary,
                                containerColor = if (entry.required) colors.primaryContainer else colors.well,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        val pkgCompat = hookCompat.packageSummary(entry.pkg)
                        val versionSuffix = pkgCompat?.versionName?.takeIf { pkgCompat.installed }?.let { " v$it" }.orEmpty()
                        Text(
                            text = "${entry.pkg}$versionSuffix",
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (pkgCompat != null) {
                            Spacer(Modifier.height(4.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                val compatPill = compatStatePillColors(pkgCompat)
                                MicroBadge(
                                    text = compatPill.label,
                                    contentColor = compatPill.fg,
                                    containerColor = compatPill.bg,
                                )
                                when (pkgCompat.inLspScope) {
                                    true -> MicroBadge(
                                        text = "已勾选作用域",
                                        contentColor = colors.onSuccessContainer,
                                        containerColor = colors.successContainer,
                                    )

                                    false -> {
                                        if (pkgCompat.installed) {
                                            MicroBadge(
                                                text = "未勾选作用域",
                                                contentColor = colors.onWarningContainer,
                                                containerColor = colors.warningContainer,
                                            )
                                        }
                                    }

                                    null -> Unit
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = entry.role,
                            style = type.caption,
                            color = colors.inkSecondary,
                        )
                    }
                    ActionChip(
                        text = "复制",
                        icon = MiuixIcons.Copy,
                        onClick = { onCopyPackage(entry.name, entry.pkg) },
                    )
                }
            }
        }
    }
}
