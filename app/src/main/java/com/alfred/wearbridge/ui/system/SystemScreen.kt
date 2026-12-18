package com.alfred.wearbridge.ui.system

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.ScopeInfoSheet
import top.yukonga.miuix.kmp.basic.ScrollBehavior

/**
 * System ("系统") screen consolidating environment readiness, keep-alive/permissions,
 * watch & LSPosed tools, inline 4-mode theme swatch picker, and About/Updates.
 */
@Composable
fun SystemScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
) {
    var showScopeSheet by remember { mutableStateOf(false) }

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
        isRefreshing = state.environment.isChecking,
        onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
    ) {
        item(key = "env_tools") {
            EnvironmentToolsSection(
                state = state,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
            )
        }

        item(key = "root_keep_alive") {
            KeepAliveCard(
                state = state,
                onAction = onAction,
            )
        }

        item(key = "theme_picker") {
            ThemePickerCard(
                selected = state.themeMode,
                onSelect = { mode -> onAction(AppUiAction.SetThemeMode(mode)) },
            )
        }

        item(key = "about_update") {
            AboutUpdateCard(
                state = state,
                onAction = onAction,
                onOpenReleaseNotes = onOpenReleaseNotes,
                onOpenScopeSheet = { showScopeSheet = true },
            )
        }
    }

    ScopeInfoSheet(
        show = showScopeSheet,
        onCopyPackage = { label, pkg ->
            onAction(AppUiAction.CopyText(label, pkg))
        },
        onDismiss = { showScopeSheet = false },
    )
}
