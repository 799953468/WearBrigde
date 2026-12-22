package com.alfred.wearbridge.ui.theme

import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * WearBridge 2.0 concentric corner radii, 4dp/8dp rhythm spacing,
 * accessibility touch target dimensions, and Miuix spring motion specs.
 *
 * Concentric radius hierarchy (outer = inner + padding):
 * Sheet (28dp) -> Dialog (24dp) -> Hero (22dp) -> Card (18dp) -> Well (14dp) -> Chip (10dp) -> Badge (7dp).
 */
object WearBridgeTokens {
    // Concentric SuperEllipse corner radii
    val SheetRadius = 28.dp
    val DialogRadius = 24.dp
    val HeroRadius = 22.dp
    val CardRadius = 18.dp
    val WellRadius = 14.dp
    val TileRadius = 18.dp
    val SegmentOuterRadius = 13.dp
    val SegmentInnerRadius = 10.dp
    val ChipRadius = 10.dp
    val BadgeRadius = 10.dp
    val MicroBadgeRadius = 7.dp

    val SheetShape = RoundedCornerShape(topStart = SheetRadius, topEnd = SheetRadius)
    val DialogShape = RoundedCornerShape(DialogRadius)
    val HeroShape = RoundedCornerShape(HeroRadius)
    val CardShape = RoundedCornerShape(CardRadius)
    val WellShape = RoundedCornerShape(WellRadius)
    val TileShape = RoundedCornerShape(TileRadius)
    val SegmentOuterShape = RoundedCornerShape(SegmentOuterRadius)
    val SegmentInnerShape = RoundedCornerShape(SegmentInnerRadius)
    val ChipShape = RoundedCornerShape(ChipRadius)
    val BadgeShape = RoundedCornerShape(BadgeRadius)
    val MicroBadgeShape = RoundedCornerShape(MicroBadgeRadius)
    val PillShape = CircleShape

    // Borders & hairlines (used sparingly on interactive controls & alert surfaces only)
    val HairlineBorder = 0.75.dp
    val SelectedBorder = 1.5.dp
    val DividerThickness = 0.6.dp

    // Layout spacing (4dp / 8dp rhythm)
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 20.dp
    val SectionHeaderGap = 8.dp
    val CardGap = 12.dp
    val CardPadding = 16.dp
    val RowHorizontalPadding = 16.dp
    val RowVerticalPadding = 14.dp
    val TilePadding = 14.dp
    val ChipSpacing = 8.dp

    // Accessibility touch targets & chrome dimensions
    val MinTouchTarget = 48.dp
    val RowMinHeight = 56.dp
    val DockBottomClearance = 82.dp
    val TerminalDockClearance = 72.dp

    // Motion
    const val QuickFadeDurationMs = 180
    const val EnterDurationMs = 280
    const val ExitDurationMs = 180

    fun <T> crispSpring() = spring<T>(
        dampingRatio = 0.85f,
        stiffness = 400f,
    )

    fun <T> gentleSpring() = spring<T>(
        dampingRatio = 0.90f,
        stiffness = 300f,
    )
}
