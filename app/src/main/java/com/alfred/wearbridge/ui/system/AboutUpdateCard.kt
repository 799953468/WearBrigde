package com.alfred.wearbridge.ui.system

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.R
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.update.UpdateChannel
import com.alfred.wearbridge.data.update.UpdateDownloadState
import com.alfred.wearbridge.data.update.VersionComparator
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BridgeActionRow
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text

/**
 * Inlined About & Update card on System Home:
 * - WearBridge launcher app icon, API status pill, build version, and inline Stable/Beta channel toggle
 * - In-app update check / live download progress / ReleaseNotesSheet trigger
 * - LSPosed 11-package scope reference sheet trigger
 * - Open-source GitHub repository link
 */
@Composable
fun AboutUpdateCard(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onOpenScopeSheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val update = state.update
    val downloadState = update.download
    val isCurrentPrerelease = VersionComparator.isPrerelease(BuildConfig.VERSION_NAME)

    Column(modifier = modifier) {
        SectionHeader(title = "关于与更新")
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WearBridgeAppIcon(size = 46.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "WearBridge",
                                modifier = Modifier.weight(1f, fill = false),
                                style = type.rowTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            StatusPill(
                                text = if (state.isModuleActive) {
                                    "API\u00A0${state.environment.report.moduleApi}"
                                } else if (state.isChecked) {
                                    "未激活"
                                } else {
                                    "检查中"
                                },
                                contentColor = if (state.isModuleActive) {
                                    colors.onSuccessContainer
                                } else if (state.isChecked) {
                                    colors.onDangerContainer
                                } else {
                                    colors.inkSecondary
                                },
                                containerColor = if (state.isModuleActive) {
                                    colors.successContainer
                                } else if (state.isChecked) {
                                    colors.dangerContainer
                                } else {
                                    colors.well
                                },
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                style = type.monoMeta,
                                color = colors.inkTertiary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (isCurrentPrerelease) {
                                MicroBadge(
                                    text = "测试版",
                                    contentColor = colors.onWarningContainer,
                                    containerColor = colors.warningContainer,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "更新通道",
                        style = type.label,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    InlineChannelToggle(
                        selected = update.channel,
                        onSelect = { channel ->
                            onAction(AppUiAction.SetUpdateChannel(channel))
                        },
                    )
                }
            }

            CardDivider()

            val updateSummary = when {
                update.isChecking -> "正在检查 GitHub Release 新版本…"
                update.available != null -> when (downloadState) {
                    is UpdateDownloadState.Downloading -> {
                        val percentSuffix = downloadState.percent?.let { " $it%" }.orEmpty()
                        "正在应用内下载 ${update.available.tag}$percentSuffix，点按查看详情"
                    }

                    is UpdateDownloadState.ReadyToInstall ->
                        "${update.available.tag} 安装包已就绪，点按立即安装"

                    is UpdateDownloadState.Failed ->
                        "${update.available.tag} 下载失败，点按查看日志或重试"

                    UpdateDownloadState.Idle ->
                        "发现新版本 ${update.available.tag}，查看更新日志并应用内下载"
                }

                !update.statusMessage.isNullOrBlank() -> update.statusMessage
                else -> "查看 GitHub Release 说明并支持应用内下载"
            }

            BridgeActionRow(
                title = "检查更新",
                summary = updateSummary,
                showSummary = true,
                endActions = {
                    if (update.isChecking) {
                        InfiniteProgressIndicator(modifier = Modifier.size(18.dp))
                    } else if (update.available != null) {
                        val isBetaUpdate = update.available.isPrerelease
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            when (downloadState) {
                                is UpdateDownloadState.Downloading -> {
                                    InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
                                    StatusPill(
                                        text = downloadState.percent?.let { "$it%" } ?: "下载中",
                                        contentColor = if (isBetaUpdate) {
                                            colors.onWarningContainer
                                        } else {
                                            colors.onPrimaryContainer
                                        },
                                        containerColor = if (isBetaUpdate) {
                                            colors.warningContainer
                                        } else {
                                            colors.primaryContainer
                                        },
                                    )
                                }

                                is UpdateDownloadState.ReadyToInstall -> {
                                    StatusPill(
                                        text = "待安装",
                                        contentColor = colors.onSuccessContainer,
                                        containerColor = colors.successContainer,
                                    )
                                }

                                is UpdateDownloadState.Failed -> {
                                    StatusPill(
                                        text = "重试下载",
                                        contentColor = colors.onDangerContainer,
                                        containerColor = colors.dangerContainer,
                                    )
                                }

                                UpdateDownloadState.Idle -> {
                                    StatusPill(
                                        text = if (isBetaUpdate) {
                                            "测试新版"
                                        } else {
                                            "有新版本"
                                        },
                                        contentColor = if (isBetaUpdate) {
                                            colors.onWarningContainer
                                        } else {
                                            colors.onPrimaryContainer
                                        },
                                        containerColor = if (isBetaUpdate) {
                                            colors.warningContainer
                                        } else {
                                            colors.primaryContainer
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
                onClick = {
                    if (update.available != null) {
                        onOpenReleaseNotes()
                    } else {
                        onAction(AppUiAction.CheckUpdate(manual = true))
                    }
                },
            )

            val downloadProgress = (downloadState as? UpdateDownloadState.Downloading)?.progress
            if (downloadProgress != null) {
                val animatedProgress by animateFloatAsState(
                    targetValue = downloadProgress.coerceIn(0f, 1f),
                    animationSpec = WearBridgeTokens.gentleSpring(),
                    label = "about_update_download_progress",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                        .height(4.dp)
                        .clip(WearBridgeTokens.PillShape)
                        .background(colors.gaugeTrack),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedProgress)
                            .fillMaxHeight()
                            .clip(WearBridgeTokens.PillShape)
                            .background(
                                if (update.available?.isPrerelease == true) {
                                    colors.warning
                                } else {
                                    colors.primary
                                },
                            ),
                    )
                }
            }

            CardDivider()

            BridgeActionRow(
                title = "LSPosed 作用域清单",
                summary = "共 ${PackageNames.ALL_HOOK_SCOPES.size} 个目标包名，支持一键复制与实时兼容查看",
                onClick = onOpenScopeSheet,
            )

            CardDivider()

            BridgeActionRow(
                title = "GitHub 开源仓库",
                summary = PackageNames.REPO_URL,
                onClick = { onAction(AppUiAction.OpenUrl(PackageNames.REPO_URL)) },
            )
        }
    }
}

@Composable
private fun InlineChannelToggle(
    selected: UpdateChannel,
    onSelect: (UpdateChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .clip(WearBridgeTokens.SegmentOuterShape)
            .background(colors.well)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (channel in UpdateChannel.entries) {
            val isSelected = channel == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) colors.card else Color.Transparent,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "channel_pill_bg",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) {
                    if (channel == UpdateChannel.BETA) colors.warning else colors.primary
                } else {
                    colors.inkSecondary
                },
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "channel_pill_fg",
            )
            Box(
                modifier = Modifier
                    .heightIn(min = 36.dp)
                    .clip(WearBridgeTokens.SegmentInnerShape)
                    .background(bg)
                    .clickable(
                        role = Role.RadioButton,
                        onClick = { onSelect(channel) },
                    )
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = channel.label,
                    style = type.micro.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = fg,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Renders WearBridge's adaptive launcher icon by layering the standard vector
 * [R.drawable.ic_launcher_background] and [R.drawable.ic_launcher_foreground] resources
 * at the exact Android Adaptive Icon 108/72 (1.5x) safe-zone framing inside a rounded container.
 */
@Composable
private fun WearBridgeAppIcon(
    size: Dp = 46.dp,
    modifier: Modifier = Modifier,
) {
    val iconShape = RoundedCornerShape(12.dp)
    val adaptiveLayerSize = size * 1.5f

    Box(
        modifier = modifier
            .size(size)
            .clip(iconShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_background),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.requiredSize(adaptiveLayerSize),
        )
        Image(
            painter = painterResource(id = R.drawable.ic_launcher_foreground),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.requiredSize(adaptiveLayerSize),
        )
    }
}
