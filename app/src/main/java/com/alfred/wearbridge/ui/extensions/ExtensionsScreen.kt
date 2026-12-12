package com.alfred.wearbridge.ui.extensions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.basic.TabRowWithContour

private val ExtensionTabs = listOf("功能解锁", "健康桥接")

/**
 * Extensions Studio ("扩展") screen with Miuix [TabRowWithContour] switching smoothly
 * between the App-Grouped Unlock Suite and the Samsung Health → Mi Health Bridge.
 */
@Composable
fun ExtensionsScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    var selectedSegment by rememberSaveable { mutableIntStateOf(0) }

    // Lazily load Health Bridge dump/queue summary when user visits the Health segment
    LaunchedEffect(selectedSegment, state.isRootGranted) {
        if (selectedSegment == 1 &&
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
                selectedTabIndex = selectedSegment,
                onTabSelected = { selectedSegment = it },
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
                targetState = selectedSegment,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "extensions_segment",
            ) { segment ->
                if (segment == 0) {
                    UnlockSuiteSection(state = state, onAction = onAction)
                } else {
                    HealthBridgeSection(state = state, onAction = onAction)
                }
            }
        }
    }
}
