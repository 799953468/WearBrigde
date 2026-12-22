package com.alfred.wearbridge.ui.theme

import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * WearBridge concentric corner radii, 4dp/8dp rhythm spacing,
 * accessibility touch target dimensions, and Miuix spring motion specs.
 */
object WearBridgeTokens {
    // Concentric SuperEllipse corner radii
    val SheetRadius = 28.dp
    val DialogRadius = 24.dp
    val HeroRadius = 20.dp
    val CardRadius = 18.dp
    val WellRadius = 12.dp
    val TileRadius = 18.dp
    val SegmentOuterRadius = 12.dp
    val SegmentInnerRadius = 9.dp
    val ChipRadius = 10.dp
    val BadgeRadius = 10.dp
    val MicroBadgeRadius = 6.dp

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
    val DividerThickness = 0.55.dp

    // Layout spacing (unified vertical rhythm across all screens)
    val ScreenHorizontalPadding = 16.dp
    val SectionGap = 18.dp
    val SectionHeaderGap = 6.dp
    val CardGap = 14.dp
    val CardPadding = 16.dp
    val RowHorizontalPadding = 16.dp
    val RowVerticalPadding = 13.dp
    val TilePadding = 15.dp
    val ChipSpacing = 8.dp

    // Accessibility touch targets & chrome dimensions
    val MinTouchTarget = 48.dp
    val RowMinHeight = 54.dp
    val DockBottomClearance = 82.dp
    val TerminalDockClearance = 68.dp

    // Motion
    const val QuickFadeDurationMs = 180
    const val EnterDurationMs = 260
    const val ExitDurationMs = 180

    fun <T> crispSpring() = spring<T>(
        dampingRatio = 0.86f,
        stiffness = 420f,
    )

    fun <T> gentleSpring() = spring<T>(
        dampingRatio = 0.90f,
        stiffness = 300f,
    )
}
