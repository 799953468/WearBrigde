package com.alfred.wearbridge.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Shape, spacing, border, and motion constants shared across all screens. */
object WearBridgeTokens {
    // Corner radii
    val HeroRadius = 28.dp
    val CardRadius = 22.dp
    val TileRadius = 16.dp
    val ChipRadius = 12.dp
    val BadgeRadius = 11.dp
    val MicroBadgeRadius = 7.dp

    val HeroShape = RoundedCornerShape(HeroRadius)
    val CardShape = RoundedCornerShape(CardRadius)
    val TileShape = RoundedCornerShape(TileRadius)
    val ChipShape = RoundedCornerShape(ChipRadius)
    val BadgeShape = RoundedCornerShape(BadgeRadius)
    val MicroBadgeShape = RoundedCornerShape(MicroBadgeRadius)
    val PillShape = CircleShape

    // Borders
    val HairlineBorder = 0.75.dp
    val SelectedBorder = 1.5.dp

    // Layout spacing
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 16.dp
    val CardGap = 12.dp
    val CardPadding = 16.dp
    val TilePadding = 14.dp
    val FloatingNavBottomClearance = 104.dp

    // Motion
    const val BridgePulseDurationMs = 3200
    const val QuickFadeDurationMs = 180

    fun <T> gentleSpring() = spring<T>(
        dampingRatio = 0.85f,
        stiffness = Spring.StiffnessMediumLow,
    )
}
