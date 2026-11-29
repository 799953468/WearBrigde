package com.alfred.wearbridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.MainViewModel
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

private enum class Tab(val label: String, val title: String, val icon: ImageVector) {
    HOME("首页", "WearBridge", MiuixIcons.GridView),
    FEATURES("功能", "功能", MiuixIcons.Tune),
    TOOLS("工具", "工具", MiuixIcons.Settings),
}

@Composable
fun MainScreen(vm: MainViewModel, onOpenChecks: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var featureTab by rememberSaveable { mutableIntStateOf(-1) }
    var toolTab by rememberSaveable { mutableIntStateOf(-1) }
    val failure by vm.failure.collectAsStateWithLifecycle()
    val current = Tab.entries[tab]
    val featureSection = if (current == Tab.FEATURES) FeatureSection.entries.getOrNull(featureTab) else null
    val toolSection = if (current == Tab.TOOLS) ToolSection.entries.getOrNull(toolTab) else null
    val sectionTitle = featureSection?.title ?: toolSection?.title
    // Per-page collapsed-title state; orders match FeatureSection / ToolSection
    val behaviors = listOf(MiuixScrollBehavior(), MiuixScrollBehavior(), MiuixScrollBehavior())
    val featureBehaviors = listOf(
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
    )
    val toolBehaviors = listOf(
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
        MiuixScrollBehavior(),
    )
    val scroll = featureSection?.let { featureBehaviors[it.ordinal] }
        ?: toolSection?.let { toolBehaviors[it.ordinal] }
        ?: behaviors[tab]

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }

    BackHandler(enabled = sectionTitle != null) {
        if (featureSection != null) featureTab = -1 else toolTab = -1
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = sectionTitle ?: current.title,
                largeTitle = sectionTitle ?: current.title,
                navigationIcon = {
                    if (sectionTitle != null) {
                        IconButton(onClick = {
                            if (featureSection != null) featureTab = -1 else toolTab = -1
                        }) {
                            Icon(
                                MiuixIcons.Back,
                                contentDescription = "返回",
                                modifier = Modifier.size(24.dp),
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
                scrollBehavior = scroll,
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = t == current,
                        onClick = { tab = t.ordinal },
                        icon = t.icon,
                        label = t.label,
                    )
                }
            }
        },
    ) { padding ->
        when (current) {
            Tab.HOME -> HomePage(vm, padding, scroll, onOpenChecks)
            Tab.FEATURES -> FeaturesPage(vm, padding, scroll, featureSection) { featureTab = it.ordinal }
            Tab.TOOLS -> ToolsPage(vm, padding, scroll, toolSection, onOpenChecks) { toolTab = it.ordinal }
        }
    }

    FailureDialog(failure, vm::dismissFailure)
}

@Composable
fun Page(padding: PaddingValues, scroll: ScrollBehavior, content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier
            .fillMaxHeight()
            .scrollEndHaptic()
            .overScrollVertical()
            .nestedScroll(scroll.nestedScrollConnection),
        contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
        content = content,
    )
}
