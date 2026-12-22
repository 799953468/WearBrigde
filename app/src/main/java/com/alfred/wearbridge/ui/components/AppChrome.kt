package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** Descriptor for a top-level tab inside [WearBridgeBottomBar]. */
@Immutable
data class NavDestination(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val showBadge: Boolean = false,
)

/**
 * Native Miuix 0.9.4 HyperOS bottom navigation bar supporting 4 root tabs with
 * outline/filled icon switching and high-contrast alert badge dot.
 */
@Composable
fun WearBridgeBottomBar(
    destinations: List<NavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val itemColors = NavigationBarDefaults.navigationBarItemColors(
        unselectedContentColor = colors.inkTertiary,
        selectedContentColor = colors.primary,
    )

    NavigationBar(
        modifier = modifier,
        color = colors.card,
        showDivider = true,
        defaultWindowInsetsPadding = true,
        mode = NavigationBarDisplayMode.IconAndText,
    ) {
        destinations.forEachIndexed { index, dest ->
            val selected = index == selectedIndex
            val badgeSlot: (@Composable () -> Unit)? = if (dest.showBadge) {
                {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.danger),
                    )
                }
            } else {
                null
            }

            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(index) },
                icon = if (selected) dest.selectedIcon else dest.icon,
                label = dest.label,
                colors = itemColors,
                badge = badgeSlot,
            )
        }
    }
}

/** Backward-compatible alias forwarding to [WearBridgeBottomBar]. */
@Composable
fun InstrumentBottomDock(
    destinations: List<NavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    WearBridgeBottomBar(
        destinations = destinations,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
    )
}

/**
 * HyperOS segmented pill control (outer 13dp tonal track, 3dp inset, 10dp elevated white/card thumb).
 * Designed for flat segmented workbenches in Tab 2 (`联动`) and Tab 3 (`生态`).
 */
@Composable
fun SegmentedTabBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(WearBridgeTokens.SegmentOuterShape)
            .background(colors.well)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) colors.card else Color.Transparent,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "seg_tab_bg",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) colors.inkPrimary else colors.inkSecondary,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "seg_tab_text",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .clip(WearBridgeTokens.SegmentInnerShape)
                    .background(bg)
                    .clickable(
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = type.label.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Backward-compatible alias forwarding to [SegmentedTabBar]. */
@Composable
fun SegmentRail(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    SegmentedTabBar(
        tabs = tabs,
        selectedIndex = selectedIndex,
        onSelect = onSelect,
        modifier = modifier,
    )
}

private val ChineseRefreshTexts = listOf(
    "下拉刷新状态",
    "松开立即刷新",
    "正在刷新…",
    "状态已更新",
)

/**
 * Standard scrolling container for tabs and subpages with Miuix spring overscroll,
 * haptic scroll-end feedback, optional pull-to-refresh, and clean bottom clearance.
 */
@Composable
fun PageContainer(
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    bottomExtraPadding: Dp = 20.dp,
    content: LazyListScope.() -> Unit,
) {
    val listPadding = PaddingValues(
        start = WearBridgeTokens.ScreenHorizontalPadding,
        end = WearBridgeTokens.ScreenHorizontalPadding,
        top = contentPadding.calculateTopPadding() + 8.dp,
        bottom = contentPadding.calculateBottomPadding() + bottomExtraPadding,
    )

    val listContent: @Composable () -> Unit = {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = listPadding,
            verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap),
            content = content,
        )
    }

    if (onRefresh != null) {
        val pullState = rememberPullToRefreshState()
        PullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            pullToRefreshState = pullState,
            contentPadding = PaddingValues(top = contentPadding.calculateTopPadding()),
            topAppBarScrollBehavior = scrollBehavior,
            color = WearBridgeTheme.colors.primary,
            refreshTexts = ChineseRefreshTexts,
            content = listContent,
        )
    } else {
        listContent()
    }
}
