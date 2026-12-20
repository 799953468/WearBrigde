package com.alfred.wearbridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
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
import androidx.compose.runtime.key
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
import com.alfred.wearbridge.ui.compat.ApkCompatDetailSheet
import com.alfred.wearbridge.ui.components.BusyBanner
import com.alfred.wearbridge.ui.components.FailureDialog
import com.alfred.wearbridge.ui.components.InstrumentBottomDock
import com.alfred.wearbridge.ui.components.NavDestination
import com.alfred.wearbridge.ui.components.ReleaseNotesSheet
import com.alfred.wearbridge.ui.dashboard.DashboardScreen
import com.alfred.wearbridge.ui.extensions.EcologyModule
import com.alfred.wearbridge.ui.extensions.ExtensionsScreen
import com.alfred.wearbridge.ui.setup.SetupScreen
import com.alfred.wearbridge.ui.sync.LinkModule
import com.alfred.wearbridge.ui.sync.SyncRulesScreen
import com.alfred.wearbridge.ui.system.SystemModule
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
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Layers
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Settings

private enum class MainTab(
    val label: String,
    val title: String,
    val icon: ImageVector,
) {
    DASHBOARD("概览", "WearBridge", MiuixIcons.GridView),
    LINK("联动", "设备联动", MiuixIcons.Link),
    ECOLOGY("生态", "生态与健康", MiuixIcons.Layers),
    SYSTEM("系统", "系统与守护", MiuixIcons.Settings),
}

/**
 * Top-level Compose root orchestrating:
 * - Onboarding/Setup flow vs 4-tab InstrumentBottomDock main shell
 * - One-shot [AppUiEffect] handling (Snackbar, external Intents, Clipboard, ShareFile)
 * - Global overlays: [BusyBanner], [FailureDialog], [ReleaseNotesSheet], [ApkCompatDetailSheet]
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
    var inspectedCompatPackage by rememberSaveable { mutableStateOf<String?>(null) }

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

                is AppUiEffect.ShareFile -> {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = effect.mimeType
                        putExtra(Intent.EXTRA_STREAM, effect.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    try {
                        context.startActivity(
                            Intent.createChooser(shareIntent, effect.title).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            },
                        )
                    } catch (_: Throwable) {
                        snackbarHostState.showSnackbar(message = "未找到可分享诊断文件的应用")
                    }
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
                    onInspectCompatPackage = { inspectedCompatPackage = it },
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
                    onInspectCompatPackage = { inspectedCompatPackage = it },
                )
            }
        }

        // Global busy indicator overlaid cleanly at top center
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
        downloadState = state.update.download,
        show = showReleaseNotes,
        onDownload = { forceRedownload ->
            onAction(AppUiAction.DownloadUpdate(forceRedownload = forceRedownload))
        },
        onCancelDownload = { onAction(AppUiAction.CancelUpdateDownload) },
        onInstall = { onAction(AppUiAction.InstallDownloadedUpdate) },
        onDismiss = { showReleaseNotes = false },
    )

    ApkCompatDetailSheet(
        pkg = inspectedCompatPackage?.let { state.hookCompat.packageSummary(it) },
        isModuleActive = state.isModuleActive,
        canRunRoot = state.canRunRoot,
        show = inspectedCompatPackage != null,
        onAction = onAction,
        onDismiss = { inspectedCompatPackage = null },
    )
}

@Composable
private fun MainShell(
    state: AppUiState,
    snackbarHostState: SnackbarHostState,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
    onOpenReleaseNotes: () -> Unit,
    onInspectCompatPackage: (String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var activeLinkModule by rememberSaveable { mutableStateOf<LinkModule?>(null) }
    var activeEcologyModule by rememberSaveable { mutableStateOf<EcologyModule?>(null) }
    var activeSystemModule by rememberSaveable { mutableStateOf<SystemModule?>(null) }
    val current = MainTab.entries[selectedTab]
    val inDetailPage = (current == MainTab.LINK && activeLinkModule != null) ||
        (current == MainTab.ECOLOGY && activeEcologyModule != null) ||
        (current == MainTab.SYSTEM && activeSystemModule != null)

    val popDetailPage: () -> Unit = {
        when (current) {
            MainTab.LINK -> activeLinkModule = null
            MainTab.ECOLOGY -> activeEcologyModule = null
            MainTab.SYSTEM -> activeSystemModule = null
            else -> Unit
        }
    }
    BackHandler(enabled = inDetailPage, onBack = popDetailPage)

    val scrollBehaviors = List(MainTab.entries.size) { MiuixScrollBehavior() }
    val detailScrollBehavior = key(current, activeLinkModule, activeEcologyModule, activeSystemModule) {
        MiuixScrollBehavior()
    }
    val activeScroll = if (inDetailPage) detailScrollBehavior else scrollBehaviors[selectedTab]
    val topBarTitle = when (current) {
        MainTab.LINK -> activeLinkModule?.title ?: current.title
        MainTab.ECOLOGY -> activeEcologyModule?.title ?: current.title
        MainTab.SYSTEM -> activeSystemModule?.title ?: current.title
        else -> current.title
    }
    val needsAttention = state.isChecked && !state.environment.report.requiredOk
    val systemHasAlert = needsAttention ||
        state.update.available != null ||
        state.keepAlive.frozenCount > 0 ||
        state.hookCompat.totalAutoDisabledUnits > 0

    val destinations = remember(systemHasAlert) {
        MainTab.entries.map { tab ->
            NavDestination(
                label = tab.label,
                icon = tab.icon,
                showBadge = (tab == MainTab.SYSTEM && systemHasAlert),
            )
        }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = topBarTitle,
                navigationIcon = {
                    if (inDetailPage) {
                        IconButton(onClick = popDetailPage) {
                            Icon(
                                imageVector = MiuixIcons.Back,
                                contentDescription = "返回",
                                modifier = Modifier.size(22.dp),
                                tint = colors.inkPrimary,
                            )
                        }
                    }
                },
                actions = {
                    if (current == MainTab.DASHBOARD) {
                        IconButton(onClick = onOpenSetup) {
                            Box {
                                Icon(
                                    imageVector = MiuixIcons.Ok,
                                    contentDescription = "权限检查",
                                    modifier = Modifier.size(21.dp),
                                    tint = if (needsAttention) colors.warning else colors.primary,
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
                    }
                },
                scrollBehavior = activeScroll,
            )
        },
        bottomBar = {
            if (!inDetailPage) {
                InstrumentBottomDock(
                    destinations = destinations,
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                )
            }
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
                onOpenDndSync = {
                    activeLinkModule = LinkModule.DND_SLEEP
                    selectedTab = MainTab.LINK.ordinal
                },
                onOpenAlarmSync = {
                    activeLinkModule = LinkModule.ALARM_SYNC
                    selectedTab = MainTab.LINK.ordinal
                },
                onOpenUnlocks = {
                    activeEcologyModule = null
                    selectedTab = MainTab.ECOLOGY.ordinal
                },
                onOpenHealthBridge = {
                    activeEcologyModule = EcologyModule.HEALTH_BRIDGE
                    selectedTab = MainTab.ECOLOGY.ordinal
                },
                onOpenKeepAlive = {
                    activeSystemModule = SystemModule.KEEP_ALIVE
                    selectedTab = MainTab.SYSTEM.ordinal
                },
                onOpenCompat = {
                    activeSystemModule = SystemModule.ENVIRONMENT
                    selectedTab = MainTab.SYSTEM.ordinal
                },
                onOpenReleaseNotes = onOpenReleaseNotes,
            )

            MainTab.LINK -> SyncRulesScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
                onInspectCompatPackage = onInspectCompatPackage,
                activeModule = activeLinkModule,
                onOpenModule = { activeLinkModule = it },
            )

            MainTab.ECOLOGY -> ExtensionsScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onInspectCompatPackage = onInspectCompatPackage,
                activeModule = activeEcologyModule,
                onOpenModule = { activeEcologyModule = it },
            )

            MainTab.SYSTEM -> SystemScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onOpenSetup = onOpenSetup,
                onOpenReleaseNotes = onOpenReleaseNotes,
                onInspectCompatPackage = onInspectCompatPackage,
                activeModule = activeSystemModule,
                onOpenModule = { activeSystemModule = it },
            )
        }
    }
}
