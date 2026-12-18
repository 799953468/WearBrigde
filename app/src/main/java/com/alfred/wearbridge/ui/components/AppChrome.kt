package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.FloatingNavigationBar
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** Descriptor for a top-level tab inside [FloatingNavCapsule]. */
@Immutable
data class NavDestination(
    val label: String,
    val icon: ImageVector,
    val showBadge: Boolean = false,
)

/**
 * Floating capsule bottom navigation bar built on Miuix's [FloatingNavigationBar]
 * with clear icon + Chinese label pills and an animated active capsule highlight.
 */
@Composable
fun FloatingNavCapsule(
    destinations: List<NavDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors

    FloatingNavigationBar(
        modifier = modifier.padding(vertical = 6.dp),
        color = colors.card,
        cornerRadius = 28.dp,
        horizontalOutSidePadding = 20.dp,
        shadowElevation = if (colors.isDark) 6.dp else 4.dp,
        showDivider = true,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            destinations.forEachIndexed { index, dest ->
                val selected = index == selectedIndex
                val pillBg by animateColorAsState(
                    targetValue = if (selected) {
                        colors.primary.copy(alpha = if (colors.isDark) 0.22f else 0.12f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = WearBridgeTokens.gentleSpring(),
                    label = "nav_pill_bg",
                )
                val contentTint by animateColorAsState(
                    targetValue = if (selected) colors.primary else colors.inkTertiary,
                    animationSpec = WearBridgeTokens.gentleSpring(),
                    label = "nav_pill_tint",
                )

                Column(
                    modifier = Modifier
                        .widthIn(min = 66.dp)
                        .clip(WearBridgeTokens.PillShape)
                        .background(pillBg)
                        .clickable(
                            role = Role.Tab,
                            onClick = { onSelect(index) },
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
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
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = dest.label,
                        style = WearBridgeTheme.typography.caption.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = contentTint,
                        maxLines = 1,
                    )
                }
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
 * haptic scroll-end feedback, optional pull-to-refresh, and bottom clearance for
 * the floating navigation capsule.
 */
@Composable
fun PageContainer(
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    bottomExtraPadding: Dp = WearBridgeTokens.FloatingNavBottomClearance,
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
