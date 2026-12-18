package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WatchMoonEmblem
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference

/**
 * About WearBridge card: sculpted brand emblem, build metadata, update checker,
 * 7-package LSPosed scope reference sheet trigger, and GitHub repository link.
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

    Column(modifier = modifier) {
        SectionHeader(title = "关于与更新")
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WatchMoonEmblem(size = 48.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "WearBridge",
                            modifier = Modifier.weight(1f, fill = false),
                            style = type.cardTitle,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        StatusPill(
                            text = if (state.isModuleActive) {
                                "API ${state.environment.report.moduleApi}"
                            } else if (state.isChecked) {
                                "未激活"
                            } else {
                                "检查中"
                            },
                            contentColor = if (state.isModuleActive) colors.bridgeActive else colors.inkSecondary,
                            containerColor = if (state.isModuleActive) colors.bridgeActiveContainer else colors.well,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "Galaxy Watch 全功能桥接套件",
                        style = type.caption,
                        color = colors.inkSecondary,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${PackageNames.MODULE}",
                        style = type.monoMeta,
                        color = colors.inkTertiary,
                    )
                }
            }

            CardDivider()

            ArrowPreference(
                title = "检查更新",
                summary = when {
                    update.isChecking -> "正在从 GitHub 获取最新版本…"
                    update.available != null -> "发现新版本 ${update.available.tag}，点按查看更新说明"
                    else -> update.statusMessage ?: "当前 ${BuildConfig.VERSION_NAME}"
                },
                endActions = {
                    if (update.isChecking) {
                        InfiniteProgressIndicator(modifier = Modifier.size(18.dp))
                    } else if (update.available != null) {
                        StatusPill(
                            text = update.available.tag,
                            contentColor = colors.primary,
                            containerColor = colors.primaryContainer,
                        )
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

            CardDivider()

            ArrowPreference(
                title = "LSPosed 作用域清单",
                summary = "查看 7 个目标包名与功能说明（支持一键复制）",
                onClick = onOpenScopeSheet,
            )

            CardDivider()

            ArrowPreference(
                title = "GitHub 仓库",
                summary = PackageNames.REPO_URL,
                onClick = { onAction(AppUiAction.OpenUrl(PackageNames.REPO_URL)) },
            )
        }
    }
}
