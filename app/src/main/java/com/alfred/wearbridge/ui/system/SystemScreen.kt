package com.alfred.wearbridge.ui.system

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.ScopeInfoSheet
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour

private val SystemTabs = listOf("系统环境", "进程保活")

/**
 * System & Guardian Studio ("系统") screen with Miuix [TabRowWithContour]:
 * - Segment 0 ("系统环境"): Environment readiness, watch telemetry/focus, Root Wi-Fi sync, watch/LSPosed tools, DND/listener permissions, theme picker, About & Updates
 * - Segment 1 ("进程保活"): Root process keep-alive guardian, live process monitor, guard policy, and HyperOS/MIUI battery settings
 */
@Composable
fun SystemScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
    selectedSegment: Int = 0,
    onSelectSegment: (Int) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val segment = selectedSegment.coerceIn(0, SystemTabs.lastIndex)
    var showScopeSheet by remember { mutableStateOf(false) }

    // Lazily load Root process keep-alive status when entering the Guardian segment
    LaunchedEffect(segment, state.isRootGranted) {
        if (segment == 1 &&
            state.isRootGranted &&
            !state.keepAlive.hasChecked &&
            !state.keepAlive.isLoading
        ) {
            onAction(AppUiAction.RefreshKeepAliveStatus)
        }
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = if (segment == 0) state.environment.isChecking else state.keepAlive.isLoading,
        onRefresh = {
            if (segment == 0) {
                onAction(AppUiAction.RefreshEnvironment)
            } else if (state.isRootGranted) {
                onAction(AppUiAction.RefreshKeepAliveStatus)
            }
        },
    ) {
        item(key = "system_segment_bar") {
            TabRowWithContour(
                tabs = SystemTabs,
                selectedTabIndex = segment,
                onTabSelected = onSelectSegment,
                modifier = Modifier.fillMaxWidth(),
                colors = TabRowDefaults.tabRowColors(
                    backgroundColor = colors.well,
                    contentColor = colors.inkSecondary,
                    selectedBackgroundColor = colors.card,
                    selectedContentColor = colors.primary,
                ),
            )
        }

        item(key = "system_segment_body") {
            AnimatedContent(
                targetState = segment,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "system_segment",
            ) { currentSegment ->
                if (currentSegment == 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        EnvironmentToolsSection(
                            state = state,
                            onAction = onAction,
                            onOpenSetup = onOpenSetup,
                            onInspectCompatPackage = onInspectCompatPackage,
                        )
                        WatchTelemetryCard(
                            state = state,
                            onAction = onAction,
                        )
                        WifiSyncCard(
                            state = state,
                            onAction = onAction,
                        )
                        ThemePickerCard(
                            selected = state.themeMode,
                            onSelect = { mode -> onAction(AppUiAction.SetThemeMode(mode)) },
                        )
                        AboutUpdateCard(
                            state = state,
                            onAction = onAction,
                            onOpenReleaseNotes = onOpenReleaseNotes,
                            onOpenScopeSheet = { showScopeSheet = true },
                        )
                    }
                } else {
                    KeepAliveCard(
                        state = state,
                        onAction = onAction,
                    )
                }
            }
        }
    }

    ScopeInfoSheet(
        show = showScopeSheet,
        hookCompat = state.hookCompat,
        onCopyPackage = { label, pkg ->
            onAction(AppUiAction.CopyText(label, pkg))
        },
        onDismiss = { showScopeSheet = false },
    )
}
