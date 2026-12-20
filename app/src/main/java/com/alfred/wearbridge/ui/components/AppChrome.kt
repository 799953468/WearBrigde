package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** Descriptor for a top-level tab inside [InstrumentBottomDock]. */
@Immutable
data class NavDestination(
    val label: String,
    val icon: ImageVector,
    val showBadge: Boolean = false,
)

/**
 * Grounded architectural bottom dock pinned flush to the viewport bottom.
 * Replaces floating pill chrome with a precision top-edge active indicator bar.
 */
@Composable
fun InstrumentBottomDock(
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
            thickness = WearBridgeTokens.HairlineBorder,
            color = colors.cardBorder,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, dest ->
                val selected = index == selectedIndex
                val contentTint by animateColorAsState(
                    targetValue = if (selected) colors.primary else colors.inkTertiary,
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "dock_tint",
                )
                val barColor by animateColorAsState(
                    targetValue = if (selected) colors.primary else Color.Transparent,
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "dock_bar",
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable(
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(bottomStart = 2.dp, bottomEnd = 2.dp))
                            .background(barColor),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box {
                        Icon(
                            imageVector = dest.icon,
                            contentDescription = dest.label,
                            modifier = Modifier.size(21.dp),
                            tint = contentTint,
                        )
                        if (dest.showBadge) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 3.dp, y = (-2).dp)
                                    .size(7.dp)
                                    .background(colors.danger, CircleShape),
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = dest.label,
                        style = type.caption.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = contentTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Recessed architectural segmented rail for switching sub-views within a tab.
 */
@Composable
fun SegmentRail(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val outerShape = RoundedCornerShape(11.dp)
    val innerShape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(colors.well)
            .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, outerShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) colors.card else Color.Transparent,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "segment_bg",
            )
            val border by animateColorAsState(
                targetValue = if (selected) colors.cardBorder else Color.Transparent,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "segment_border",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) colors.primary else colors.inkSecondary,
                animationSpec = WearBridgeTokens.crispSpring(),
                label = "segment_text",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(innerShape)
                    .background(bg)
                    .border(WearBridgeTokens.HairlineBorder, border, innerShape)
                    .clickable(
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .padding(vertical = 9.dp, horizontal = 8.dp),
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

private val ChineseRefreshTexts = listOf(
    "下拉刷新状态",
    "松开立即刷新",
    "正在刷新…",
    "状态已更新",
)

/**
 * Standard scrolling container for top-level tabs with Miuix spring overscroll,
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
