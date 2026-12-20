package com.alfred.wearbridge.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Precision geometry, spacing, border, and motion constants for WearBridge.
 * Radii step down deliberately by hierarchy: Cockpit (20dp) -> Panel (14dp) -> Control (10dp) -> Tag (6dp).
 */
object WearBridgeTokens {
    // Hierarchical corner radii
    val HeroRadius = 20.dp
    val CardRadius = 14.dp
    val TileRadius = 12.dp
    val ChipRadius = 9.dp
    val BadgeRadius = 8.dp
    val MicroBadgeRadius = 6.dp

    val HeroShape = RoundedCornerShape(HeroRadius)
    val CardShape = RoundedCornerShape(CardRadius)
    val TileShape = RoundedCornerShape(TileRadius)
    val ChipShape = RoundedCornerShape(ChipRadius)
    val BadgeShape = RoundedCornerShape(BadgeRadius)
    val MicroBadgeShape = RoundedCornerShape(MicroBadgeRadius)
    val PillShape = CircleShape

    // Borders
    val HairlineBorder = 0.85.dp
    val SelectedBorder = 1.5.dp

    // Layout spacing
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 16.dp
    val CardGap = 12.dp
    val CardPadding = 16.dp
    val TilePadding = 14.dp
    val DockBottomClearance = 88.dp

    // Motion
    const val QuickFadeDurationMs = 160

    fun <T> crispSpring() = spring<T>(
        dampingRatio = 0.86f,
        stiffness = Spring.StiffnessMedium,
    )

    fun <T> gentleSpring() = spring<T>(
        dampingRatio = 0.88f,
        stiffness = Spring.StiffnessMediumLow,
    )
}
