package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.SegmentedTabBar
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ScrollBehavior

/** Legacy secondary module enum retained for route compatibility with [WearBridgeAppRoot]. */
enum class EcologyModule(val title: String) {
    WEARABLE_UNLOCK("Galaxy Wearable 与手表插件"),
    HEALTH_UNLOCK("三星健康与健康监测器"),
    SPAY_UNLOCK("三星智能卡"),
    HEALTH_BRIDGE("健康数据桥接"),
    COMPANION_TOOLS("手表生态工具"),
    WATCH_PLUGIN("手表插件"),
}

private enum class EcologySegment(val label: String) {
    UNLOCK("生态解锁"),
    HEALTH("健康桥接"),
    TOOLS("工具与插件"),
}

/**
 * Ecosystem & Health ("生态与健康") workbench:
 * - On Xiaomi ROMs (or when `com.mi.health` is installed): 3 segments (`生态解锁`, `健康桥接`, `工具与插件`)
 * - On non-Xiaomi ROMs without `com.mi.health`: 2 segments (`生态解锁`, `工具与插件`), completely hiding Health Bridge.
 */
@Composable
fun ExtensionsScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
    selectedSegment: Int = 0,
    onSelectSegment: (Int) -> Unit = {},
    activeModule: EcologyModule? = null,
    @Suppress("UNUSED_PARAMETER") onOpenModule: (EcologyModule) -> Unit = {},
) {
    val showHealth = state.showHealthBridge
    val visibleSegments = if (showHealth) {
        listOf(EcologySegment.UNLOCK, EcologySegment.HEALTH, EcologySegment.TOOLS)
    } else {
        listOf(EcologySegment.UNLOCK, EcologySegment.TOOLS)
    }

    val effectiveSegmentKind = when (activeModule) {
        EcologyModule.WEARABLE_UNLOCK,
        EcologyModule.HEALTH_UNLOCK,
        EcologyModule.SPAY_UNLOCK -> EcologySegment.UNLOCK

        EcologyModule.HEALTH_BRIDGE -> if (showHealth) EcologySegment.HEALTH else EcologySegment.UNLOCK

        EcologyModule.COMPANION_TOOLS,
        EcologyModule.WATCH_PLUGIN -> EcologySegment.TOOLS

        null -> visibleSegments[selectedSegment.coerceIn(0, visibleSegments.lastIndex)]
    }
    val effectiveSegmentIndex = visibleSegments.indexOf(effectiveSegmentKind).coerceAtLeast(0)

    var showTerminalSheet by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(effectiveSegmentKind, state.isRootGranted) {
        if (effectiveSegmentKind == EcologySegment.HEALTH &&
            state.isRootGranted &&
            !state.healthBridge.isLoadingSummary &&
            !state.healthBridge.hasDump &&
            state.healthBridge.lastImportResult == null
        ) {
            onAction(AppUiAction.RefreshHealthSummary)
        }
    }

    val plugin = state.watchPlugin
    val hasTerminalActivity = plugin.executing ||
        plugin.silentApkUploading ||
        plugin.securityError != null ||
        plugin.lastResult != null

    val showStickyTerminalDock = effectiveSegmentKind == EcologySegment.TOOLS &&
        (activeModule == null || activeModule == EcologyModule.WATCH_PLUGIN) &&
        hasTerminalActivity

    val bottomClearance = if (showStickyTerminalDock) {
        20.dp + WearBridgeTokens.TerminalDockClearance
    } else {
        20.dp
    }

    Box(modifier = Modifier.fillMaxSize()) {
        PageContainer(
            contentPadding = contentPadding,
            scrollBehavior = scrollBehavior,
            bottomExtraPadding = bottomClearance,
        ) {
            if (activeModule == null) {
                item(key = "extensions_segment_bar") {
                    SegmentedTabBar(
                        tabs = visibleSegments.map { it.label },
                        selectedIndex = effectiveSegmentIndex,
                        onSelect = onSelectSegment,
                    )
                }
            }

            if (activeModule != null) {
                item(key = "ecology_legacy_${activeModule.name}") {
                    when (activeModule) {
                        EcologyModule.WEARABLE_UNLOCK -> {
                            WearableUnlockSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }

                        EcologyModule.HEALTH_UNLOCK -> {
                            HealthUnlockSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }

                        EcologyModule.SPAY_UNLOCK -> {
                            SpayUnlockSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }

                        EcologyModule.HEALTH_BRIDGE -> {
                            if (showHealth) {
                                HealthBridgeSection(
                                    state = state,
                                    onAction = onAction,
                                    onInspectCompatPackage = onInspectCompatPackage,
                                )
                            } else {
                                UnlockSuiteSection(
                                    state = state,
                                    onAction = onAction,
                                    onInspectCompatPackage = onInspectCompatPackage,
                                )
                            }
                        }

                        EcologyModule.COMPANION_TOOLS -> {
                            CompanionToolsSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }

                        EcologyModule.WATCH_PLUGIN -> {
                            WatchPluginCard(
                                state = state,
                                onAction = onAction,
                                onOpenTerminal = { showTerminalSheet = true },
                            )
                        }
                    }
                }
            } else {
                when (effectiveSegmentKind) {
                    EcologySegment.UNLOCK -> {
                        item(key = "segment_unlock_suite") {
                            UnlockSuiteSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }
                    }

                    EcologySegment.HEALTH -> {
                        item(key = "segment_health_bridge") {
                            HealthBridgeSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }
                    }

                    EcologySegment.TOOLS -> {
                        item(key = "segment_companion_tools") {
                            CompanionToolsSection(
                                state = state,
                                onAction = onAction,
                                onInspectCompatPackage = onInspectCompatPackage,
                            )
                        }
                        item(key = "segment_watch_plugin") {
                            WatchPluginCard(
                                state = state,
                                onAction = onAction,
                                onOpenTerminal = { showTerminalSheet = true },
                            )
                        }
                    }
                }
            }
        }

        if (showStickyTerminalDock) {
            WatchPluginTerminalBar(
                plugin = state.watchPlugin,
                onOpenTerminal = { showTerminalSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = WearBridgeTokens.ScreenHorizontalPadding,
                        end = WearBridgeTokens.ScreenHorizontalPadding,
                        bottom = contentPadding.calculateBottomPadding() + 8.dp,
                    ),
            )
        }
    }

    WatchPluginTerminalSheet(
        show = showTerminalSheet,
        plugin = state.watchPlugin,
        onAction = onAction,
        onDismiss = { showTerminalSheet = false },
    )
}
