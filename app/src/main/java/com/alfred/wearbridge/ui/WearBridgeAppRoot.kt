package com.alfred.wearbridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiEffect
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.BusyBanner
import com.alfred.wearbridge.ui.components.FailureDialog
import com.alfred.wearbridge.ui.components.FloatingNavCapsule
import com.alfred.wearbridge.ui.components.NavDestination
import com.alfred.wearbridge.ui.components.ReleaseNotesSheet
import com.alfred.wearbridge.ui.dashboard.DashboardScreen
import com.alfred.wearbridge.ui.extensions.ExtensionsScreen
import com.alfred.wearbridge.ui.setup.SetupScreen
import com.alfred.wearbridge.ui.sync.SyncRulesScreen
import com.alfred.wearbridge.ui.system.SystemScreen
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import kotlinx.coroutines.flow.SharedFlow
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tune

private enum class MainTab(
    val label: String,
    val title: String,
    val icon: ImageVector,
) {
    DASHBOARD("概览", "WearBridge", MiuixIcons.GridView),
    SYNC("同步", "勿扰同步", MiuixIcons.Tune),
    EXTENSIONS("扩展", "扩展与健康", MiuixIcons.Layers),
    SYSTEM("系统", "系统设置", MiuixIcons.Settings),
}

/**
 * Top-level Compose root orchestrating:
 * - Onboarding/Setup flow vs 4-tab FloatingNavCapsule main shell
 * - One-shot [AppUiEffect] handling (Snackbar, external Intents, Clipboard)
 * - Global overlays: [BusyBanner], [FailureDialog], [ReleaseNotesSheet]
 */
@Composable
fun WearBridgeAppRoot(
    state: AppUiState,
    effects: SharedFlow<AppUiEffect>,
    onAction: (AppUiAction) -> Unit,
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var reviewingSetup by rememberSaveable { mutableStateOf(false) }
    var showReleaseNotes by remember { mutableStateOf(false) }

    // Refresh environment status automatically whenever returning from system settings or LSPosed
    LifecycleResumeEffect(Unit) {
        onAction(AppUiAction.RefreshEnvironment)
        onPauseOrDispose { }
    }

    // Collect one-shot ViewModel effects once at the app root
    LaunchedEffect(effects) {
        effects.collect { effect ->
            when (effect) {
                is AppUiEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(message = effect.message)
                }

                is AppUiEffect.LaunchIntent -> {
                    val launched = effect.action(context)
                    if (!launched && !effect.fallbackMessage.isNullOrBlank()) {
                        snackbarHostState.showSnackbar(message = effect.fallbackMessage)
                    }
                }

                is AppUiEffect.CopyToClipboard -> {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText(effect.label, effect.text))
                    snackbarHostState.showSnackbar(message = "已复制：${effect.label}")
                }
            }
        }
    }

    val showSetup = !state.onboarded || reviewingSetup
    BackHandler(enabled = reviewingSetup) { reviewingSetup = false }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = showSetup,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "root_flow",
        ) { inSetup ->
            if (inSetup) {
                SetupScreen(
                    state = state,
                    reviewing = reviewingSetup,
                    snackbarHostState = snackbarHostState,
                    onAction = onAction,
                    onComplete = {
                        if (!state.onboarded) onAction(AppUiAction.CompleteOnboarding)
                        reviewingSetup = false
                    },
                )
            } else {
                MainShell(
                    state = state,
                    snackbarHostState = snackbarHostState,
                    onAction = onAction,
                    onOpenSetup = { reviewingSetup = true },
                    onOpenReleaseNotes = { showReleaseNotes = true },
                )
            }
        }

        // Global busy pill overlaid cleanly at the top center
        BusyBanner(
            taskTitle = state.busyTask,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 56.dp),
        )
    }

    FailureDialog(
        failure = state.failureDialog,
        onCopy = { output -> onAction(AppUiAction.CopyText("错误日志", output)) },
        onDismiss = { onAction(AppUiAction.DismissFailureDialog) },
    )

    ReleaseNotesSheet(
        update = state.update.available,
        show = showReleaseNotes,
        onDownload = { url -> onAction(AppUiAction.OpenUrl(url)) },
        onDismiss = { showReleaseNotes = false },
    )
}

@Composable
private fun MainShell(
    state: AppUiState,
    snackbarHostState: SnackbarHostState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val current = MainTab.entries[selectedTab]
    val scrollBehaviors = List(MainTab.entries.size) { MiuixScrollBehavior() }
    val activeScroll = scrollBehaviors[selectedTab]
    val needsAttention = state.isChecked && !state.environment.report.requiredOk

    val destinations = remember(needsAttention, state.update.available) {
        MainTab.entries.map { tab ->
            NavDestination(
                label = tab.label,
                icon = tab.icon,
                showBadge = (tab == MainTab.SYSTEM && (needsAttention || state.update.available != null)),
            )
        }
    }

    Scaffold(
        topBar = {
            if (current == MainTab.DASHBOARD) {
                SmallTopAppBar(
                    title = current.title,
                    subtitle = if (state.isModuleActive) "Galaxy Watch 桥接" else "",
                    actions = {
                        IconButton(onClick = onOpenSetup) {
                            Box {
                                Icon(
                                    imageVector = MiuixIcons.Ok,
                                    contentDescription = "权限检查",
                                    modifier = Modifier.size(21.dp),
                                    tint = if (needsAttention) colors.warning else colors.bridgeActive,
                                )
                                if (needsAttention) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 2.dp, y = (-2).dp)
                                            .size(7.dp)
                                            .background(colors.danger, CircleShape),
                                    )
                                }
                            }
                        }
                    },
                    scrollBehavior = activeScroll,
                )
            } else {
                TopAppBar(
                    title = current.title,
                    largeTitle = current.title,
                    scrollBehavior = activeScroll,
                )
            }
        },
        bottomBar = {
            FloatingNavCapsule(
                destinations = destinations,
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
            )
        },
        snackbarHost = {
            SnackbarHost(state = snackbarHostState)
        },
    ) { padding ->
        when (current) {
            MainTab.DASHBOARD -> DashboardScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
                onOpenSyncTab = { selectedTab = MainTab.SYNC.ordinal },
                onOpenExtensionsTab = { selectedTab = MainTab.EXTENSIONS.ordinal },
                onOpenReleaseNotes = onOpenReleaseNotes,
            )

            MainTab.SYNC -> SyncRulesScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
            )

            MainTab.EXTENSIONS -> ExtensionsScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
            )

            MainTab.SYSTEM -> SystemScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
                onOpenReleaseNotes = onOpenReleaseNotes,
            )
        }
    }
}
