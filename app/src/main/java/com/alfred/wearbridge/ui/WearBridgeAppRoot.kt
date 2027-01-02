package com.alfred.wearbridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.health.connect.client.PermissionController
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import com.alfred.wearbridge.core.compat.adaptation.AppAdaptationState
import com.alfred.wearbridge.core.compat.adaptation.HostPlatform
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiEffect
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.ApkCompatDetailSheet
import com.alfred.wearbridge.ui.compat.AppAdaptationDetailSheet
import com.alfred.wearbridge.ui.components.BusyBanner
import com.alfred.wearbridge.ui.components.FailureDialog
import com.alfred.wearbridge.ui.components.LogExportReadySheet
import com.alfred.wearbridge.ui.components.NavDestination
import com.alfred.wearbridge.ui.components.ReleaseNotesSheet
import com.alfred.wearbridge.ui.components.WearBridgeBottomBar
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.dashboard.DashboardScreen
import com.alfred.wearbridge.ui.extensions.ExtensionsScreen
import com.alfred.wearbridge.ui.setup.SetupScreen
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
import top.yukonga.miuix.kmp.icon.extended.Settings

private enum class MainTab(
    val label: String,
    val title: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
) {
    DASHBOARD(
        label = "总览",
        title = "WearBridge",
        icon = WearBridgeIcons.WatchCockpit,
        selectedIcon = WearBridgeIcons.WatchCockpitFilled,
    ),
    LINK(
        label = "联动",
        title = "设备联动",
        icon = WearBridgeIcons.SyncBidirectional,
        selectedIcon = WearBridgeIcons.SyncBidirectionalFilled,
    ),
    ECOLOGY(
        label = "生态",
        title = "生态与健康",
        icon = WearBridgeIcons.EcosystemHub,
        selectedIcon = WearBridgeIcons.EcosystemHubFilled,
    ),
    SYSTEM(
        label = "系统",
        title = "系统与守护",
        icon = MiuixIcons.Settings,
        selectedIcon = MiuixIcons.Settings,
    ),
}

/**
 * Top-level Compose root orchestrating:
 * - Onboarding/Setup flow vs 4-tab HyperOS Miuix main shell
 * - One-shot [AppUiEffect] handling (Snackbar, external Intents, Clipboard, ShareFile)
 * - Global overlays: [BusyBanner] (safe statusBar inset), [FailureDialog], [ReleaseNotesSheet], [ApkCompatDetailSheet]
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
    var pendingNavigateToWatchPlugin by rememberSaveable { mutableStateOf(false) }

    val saveLogZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            onAction(AppUiAction.SaveReadyLogExportToUri(uri))
        }
    }

    val healthConnectPermissionLauncher = rememberLauncherForActivityResult(
        contract = PermissionController.createRequestPermissionResultContract(),
    ) { granted ->
        onAction(AppUiAction.OnHealthConnectPermissionsResult(granted))
    }

    val handleInspectCompatPackage: (String) -> Unit = { pkg ->
        val matchedAppId = state.adaptationState?.evaluationByPackage(pkg)?.appId
        if (matchedAppId != null) {
            onAction(AppUiAction.InspectSupportedApp(matchedAppId))
        } else {
            inspectedCompatPackage = pkg
        }
    }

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

                is AppUiEffect.RequestHealthConnectPermissions -> {
                    try {
                        healthConnectPermissionLauncher.launch(effect.permissions)
                    } catch (_: Throwable) {
                        snackbarHostState.showSnackbar(message = "无法打开系统 Health Connect 授权页面")
                    }
                }
            }
        }
    }

    val showSetup = !state.onboarded || reviewingSetup
    BackHandler(enabled = reviewingSetup) {
        reviewingSetup = false
    }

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
                    onInspectCompatPackage = handleInspectCompatPackage,
                    onComplete = {
                        if (!state.onboarded) {
                            onAction(AppUiAction.CompleteOnboarding)
                        }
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
                    onInspectCompatPackage = handleInspectCompatPackage,
                    pendingNavigateToWatchPlugin = pendingNavigateToWatchPlugin,
                    onConsumedWatchPluginNavigation = { pendingNavigateToWatchPlugin = false },
                )
            }
        }

        // Global busy indicator anchored cleanly beneath status bars (zero TopAppBar overlap)
        BusyBanner(
            taskTitle = state.busyTask,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }

    FailureDialog(
        failure = state.failureDialog,
        onCopy = { output -> onAction(AppUiAction.CopyText("错误日志", output)) },
        onDismiss = { onAction(AppUiAction.DismissFailureDialog) },
    )

    LogExportReadySheet(
        exportState = state.readyLogExport,
        onShare = { onAction(AppUiAction.ShareReadyLogExport) },
        onSaveLocal = {
            val fileName = state.readyLogExport?.fileName ?: "wearbridge_logs.zip"
            saveLogZipLauncher.launch(fileName)
        },
        onDismiss = { onAction(AppUiAction.DismissReadyLogExport) },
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

    val selectedEval = state.selectedAdaptationAppId?.let { appId ->
        state.adaptationState?.evaluationById(appId)
    }
    val selectedPkgSummary = selectedEval?.spec
        ?.takeIf { it.platform == HostPlatform.PHONE_ANDROID }
        ?.let { state.hookCompat.packageSummary(it.packageName) }

    AppAdaptationDetailSheet(
        evaluation = selectedEval,
        pkgSummary = selectedPkgSummary,
        isModuleActive = state.isModuleActive,
        canRunRoot = state.canRunRoot,
        show = selectedEval != null,
        onAction = onAction,
        isXiaomiRom = state.isXiaomiRom,
        onOpenWatchPlugin = {
            if (!state.onboarded) {
                onAction(AppUiAction.CompleteOnboarding)
            }
            reviewingSetup = false
            pendingNavigateToWatchPlugin = true
        },
        onDismiss = { onAction(AppUiAction.DismissSupportedAppDetail) },
    )

    ApkCompatDetailSheet(
        pkg = inspectedCompatPackage?.let { state.hookCompat.packageSummary(it) },
        isModuleActive = state.isModuleActive,
        canRunRoot = state.canRunRoot,
        show = inspectedCompatPackage != null && selectedEval == null,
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
    pendingNavigateToWatchPlugin: Boolean,
    onConsumedWatchPluginNavigation: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedLinkSegment by rememberSaveable { mutableIntStateOf(0) }
    var selectedEcologySegment by rememberSaveable { mutableIntStateOf(0) }
    var activeSystemModule by rememberSaveable { mutableStateOf<SystemModule?>(null) }

    LaunchedEffect(pendingNavigateToWatchPlugin) {
        if (pendingNavigateToWatchPlugin) {
            selectedEcologySegment = if (state.showHealthBridge) 2 else 1
            selectedTab = MainTab.ECOLOGY.ordinal
            onConsumedWatchPluginNavigation()
        }
    }

    val current = MainTab.entries[selectedTab]
    val inDetailPage = current == MainTab.SYSTEM && activeSystemModule != null

    val popDetailPage: () -> Unit = {
        if (current == MainTab.SYSTEM) {
            activeSystemModule = null
        }
    }
    BackHandler(enabled = inDetailPage, onBack = popDetailPage)

    val dashboardScroll = MiuixScrollBehavior()
    val linkScroll = MiuixScrollBehavior()
    val ecologyScroll = MiuixScrollBehavior()
    val systemScroll = MiuixScrollBehavior()
    val detailScrollBehavior = key(current, activeSystemModule) {
        MiuixScrollBehavior()
    }
    val activeScroll = if (inDetailPage) {
        detailScrollBehavior
    } else {
        when (current) {
            MainTab.DASHBOARD -> dashboardScroll
            MainTab.LINK -> linkScroll
            MainTab.ECOLOGY -> ecologyScroll
            MainTab.SYSTEM -> systemScroll
        }
    }
    val topBarTitle = if (current == MainTab.SYSTEM) {
        activeSystemModule?.title ?: current.title
    } else {
        current.title
    }

    val needsAttention = state.isChecked && !state.environment.report.requiredOk
    val hasCompatFault = state.adaptationState?.visibleEvaluations?.any {
        it.state == AppAdaptationState.RUNTIME_CIRCUIT_OPEN ||
            it.state == AppAdaptationState.INCOMPATIBLE_BYTECODE ||
            it.state == AppAdaptationState.INCOMPATIBLE_VERSION ||
            it.state == AppAdaptationState.NOT_INSTALLED_REQUIRED
    } ?: (state.hookCompat.totalAutoDisabledUnits > 0 || state.hookCompat.totalRuntimeFailedUnits > 0)
    val shieldHasAlert = needsAttention || hasCompatFault
    val systemHasAlert = needsAttention ||
        state.update.available != null ||
        state.keepAlive.frozenCount > 0 ||
        hasCompatFault

    val destinations = remember(systemHasAlert) {
        MainTab.entries.map { tab ->
            NavDestination(
                label = tab.label,
                icon = tab.icon,
                selectedIcon = tab.selectedIcon,
                showBadge = (tab == MainTab.SYSTEM && systemHasAlert),
            )
        }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = topBarTitle,
                color = colors.canvas,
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
                    if (!inDetailPage && current == MainTab.DASHBOARD) {
                        val shieldTint = when {
                            hasCompatFault -> colors.danger
                            needsAttention -> colors.warning
                            else -> colors.inkSecondary
                        }
                        IconButton(onClick = onOpenSetup) {
                            Box {
                                Icon(
                                    imageVector = WearBridgeIcons.ShieldCheck,
                                    contentDescription = "环境检查",
                                    modifier = Modifier.size(21.dp),
                                    tint = shieldTint,
                                )
                                if (shieldHasAlert) {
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
                WearBridgeBottomBar(
                    destinations = destinations,
                    selectedIndex = selectedTab,
                    onSelect = { index ->
                        selectedTab = index
                    },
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
                onOpenWatchTelemetry = {
                    activeSystemModule = SystemModule.WATCH_TELEMETRY
                    selectedTab = MainTab.SYSTEM.ordinal
                },
                onOpenDndSync = {
                    selectedLinkSegment = 0
                    selectedTab = MainTab.LINK.ordinal
                },
                onOpenAlarmSync = {
                    selectedLinkSegment = 1
                    selectedTab = MainTab.LINK.ordinal
                },
                onOpenUnlocks = {
                    selectedEcologySegment = 0
                    selectedTab = MainTab.ECOLOGY.ordinal
                },
                onOpenHealthBridge = {
                    selectedEcologySegment = 1
                    selectedTab = MainTab.ECOLOGY.ordinal
                },
                onOpenToolsPlugin = {
                    selectedEcologySegment = if (state.showHealthBridge) 2 else 1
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
                selectedSegment = selectedLinkSegment,
                onSelectSegment = { selectedLinkSegment = it },
            )

            MainTab.ECOLOGY -> ExtensionsScreen(
                state = state,
                contentPadding = padding,
                scrollBehavior = activeScroll,
                onAction = onAction,
                onInspectCompatPackage = onInspectCompatPackage,
                selectedSegment = selectedEcologySegment,
                onSelectSegment = { selectedEcologySegment = it },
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
