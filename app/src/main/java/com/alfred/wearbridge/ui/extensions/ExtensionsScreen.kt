package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour

private val ExtensionTabs = listOf("生态解锁", "健康桥接")

/**
 * Ecosystem Studio ("生态") screen with Miuix [TabRowWithContour] switching smoothly
 * between the App-Grouped Unlock Suite (Cyan) and the Samsung Health → Mi Health Bridge (Rose).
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
) {
    val colors = WearBridgeTheme.colors
    val segment = selectedSegment.coerceIn(0, ExtensionTabs.lastIndex)

    // Lazily load Health Bridge dump/queue summary when user visits the Health segment
    LaunchedEffect(segment, state.isRootGranted) {
        if (segment == 1 &&
            state.isRootGranted &&
            !state.healthBridge.isLoadingSummary &&
            !state.healthBridge.hasDump &&
            state.healthBridge.lastImportResult == null
        ) {
            onAction(AppUiAction.RefreshHealthSummary)
        }
    }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        item(key = "segment_bar") {
            TabRowWithContour(
                tabs = ExtensionTabs,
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

        item(key = "segment_body") {
            AnimatedContent(
                targetState = segment,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "extensions_segment",
            ) { currentSegment ->
                if (currentSegment == 0) {
                    UnlockSuiteSection(
                        state = state,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                } else {
                    HealthBridgeSection(
                        state = state,
                        onAction = onAction,
                        onInspectCompatPackage = onInspectCompatPackage,
                    )
                }
            }
        }
    }
}
