package com.alfred.wearbridge.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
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
 * HyperOS bottom navigation bar supporting 4 root tabs with outline/filled icon switching
 * and high-contrast alert badge dot.
 *
 * Avoids Miuix v0.9.4 `NavigationBarItem`'s `isPressed` alpha dimming (0.5x selected / 0.4x unselected)
 * so switching tabs never dims the newly selected tab or washes out inactive labels.
 */
@Composable
fun WearBridgeBottomBar(
    destinations: List<NavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.card)
            .navigationBarsPadding(),
    ) {
        HorizontalDivider(
            thickness = WearBridgeTokens.DividerThickness,
            color = colors.divider,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, dest ->
                val selected = index == selectedIndex
                val contentTint = if (selected) {
                    colors.primary
                } else {
                    colors.inkTertiary
                }
                val interactionSource = remember(index) { MutableInteractionSource() }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .selectable(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    onSelect(index)
                                }
                            },
                            role = Role.Tab,
                            interactionSource = interactionSource,
                            indication = null,
                        )
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box {
                        Icon(
                            imageVector = if (selected) dest.selectedIcon else dest.icon,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = contentTint,
                        )
                        if (dest.showBadge) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 3.dp, y = (-2).dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(colors.danger),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = dest.label,
                        style = type.micro.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = contentTint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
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
 * HyperOS segmented pill control with a single solid sliding thumb pill (outer 13dp tonal track,
 * 3dp inset, 10dp elevated card thumb, >= 48dp accessible touch height).
 *
 * Uses explicit `indication = null` and a sliding solid thumb so neither the clicked segment
 * nor the previously active segment ever flashes gray during tab switching.
 */
@Composable
fun SegmentedTabBar(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (tabs.isEmpty()) {
        return
    }
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val safeIndex = selectedIndex.coerceIn(0, tabs.lastIndex)
    val itemGap = 3.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(WearBridgeTokens.MinTouchTarget)
            .clip(WearBridgeTokens.SegmentOuterShape)
            .background(colors.well)
            .padding(3.dp),
    ) {
        val totalGap = itemGap * (tabs.size - 1)
        val tabWidth = ((maxWidth - totalGap) / tabs.size).coerceAtLeast(0.dp)
        val thumbOffset by animateDpAsState(
            targetValue = (tabWidth + itemGap) * safeIndex,
            animationSpec = WearBridgeTokens.crispSpring(),
            label = "seg_thumb_offset",
        )

        // Single solid elevated thumb gliding smoothly between segments
        Box(
            modifier = Modifier
                .offset { IntOffset(thumbOffset.roundToPx(), 0) }
                .width(tabWidth)
                .fillMaxHeight()
                .clip(WearBridgeTokens.SegmentInnerShape)
                .background(colors.card),
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(itemGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { index, label ->
                val selected = index == safeIndex
                val interactionSource = remember(index) { MutableInteractionSource() }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(WearBridgeTokens.SegmentInnerShape)
                        .selectable(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    onSelect(index)
                                }
                            },
                            role = Role.Tab,
                            interactionSource = interactionSource,
                            indication = null,
                        )
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = type.label.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) colors.inkPrimary else colors.inkSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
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
