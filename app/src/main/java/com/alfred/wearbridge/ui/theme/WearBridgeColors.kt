package com.alfred.wearbridge.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Unified single-accent theme palette layered on top of Miuix's color scheme.
 *
 * Within any active theme (Light, Dark, or Monet), all feature pillars and active
 * indicators share one cohesive [primary] hue (with [primarySoft] as a softer same-hue
 * tone for secondary chart series and directional markers). [warning] and [danger] are
 * reserved strictly for abnormal status feedback.
 */
@Immutable
data class WearBridgeColors(
    val isDark: Boolean,
    val canvas: Color,
    val card: Color,
    val cardBorder: Color,
    val cardTinted: Color,
    val well: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val primarySoft: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val divider: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
)

/** Light palette: "Porcelain & Cobalt Mist" (unified Cobalt accent). */
val LightWearBridgeColors = WearBridgeColors(
    isDark = false,
    canvas = Color(0xFFF3F5F9),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE4E9F2),
    cardTinted = Color(0xFFEEF3FC),
    well = Color(0xFFE8EDF5),
    primary = Color(0xFF2B6CF6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE3ECFF),
    onPrimaryContainer = Color(0xFF133B8F),
    primarySoft = Color(0xFF8CB4FC),
    inkPrimary = Color(0xFF0E1525),
    inkSecondary = Color(0xFF546076),
    inkTertiary = Color(0xFF8A95A8),
    divider = Color(0xFFE6EBF3),
    warning = Color(0xFFD97706),
    warningContainer = Color(0xFFFEF3E2),
    danger = Color(0xFFDC2626),
    dangerContainer = Color(0xFFFEEAEA),
)

/** Dark palette: "Obsidian Nocturne" (unified Luminous Cobalt accent). */
val DarkWearBridgeColors = WearBridgeColors(
    isDark = true,
    canvas = Color(0xFF0B0E14),
    card = Color(0xFF141923),
    cardBorder = Color(0xFF232B3B),
    cardTinted = Color(0xFF1A2233),
    well = Color(0xFF0F141E),
    primary = Color(0xFF5B93FF),
    onPrimary = Color(0xFF06132B),
    primaryContainer = Color(0xFF1C3159),
    onPrimaryContainer = Color(0xFFD3E3FF),
    primarySoft = Color(0xFF3B63AD),
    inkPrimary = Color(0xFFF0F4FA),
    inkSecondary = Color(0xFF97A3B8),
    inkTertiary = Color(0xFF606C82),
    divider = Color(0xFF202838),
    warning = Color(0xFFF59E0B),
    warningContainer = Color(0xFF382A14),
    danger = Color(0xFFF87171),
    dangerContainer = Color(0xFF3B1A1D),
)

/**
 * Derives a fully Monet-adapted [WearBridgeColors] from the active Miuix dynamic scheme
 * so every surface, primary accent, and tonal chart shade follows the wallpaper cohesively.
 */
fun monetWearBridgeColors(miuix: Colors, isDark: Boolean): WearBridgeColors {
    val base = if (isDark) DarkWearBridgeColors else LightWearBridgeColors
    return base.copy(
        isDark = isDark,
        canvas = miuix.surface,
        card = miuix.surfaceContainer,
        cardBorder = miuix.outline.copy(alpha = if (isDark) 0.55f else 0.7f),
        cardTinted = miuix.tertiaryContainer,
        well = miuix.surfaceContainerHigh,
        primary = miuix.primary,
        onPrimary = miuix.onPrimary,
        primaryContainer = miuix.tertiaryContainer,
        onPrimaryContainer = miuix.onTertiaryContainer,
        primarySoft = lerp(miuix.primary, miuix.surfaceContainer, if (isDark) 0.48f else 0.52f),
        inkPrimary = miuix.onSurface,
        inkSecondary = miuix.onSurfaceVariantSummary,
        inkTertiary = miuix.onSurfaceContainerVariant,
        divider = miuix.dividerLine,
        danger = miuix.error,
        dangerContainer = miuix.errorContainer,
    )
}

/** Curated Miuix Light color scheme aligned with Porcelain & Cobalt Mist. */
fun wearBridgeMiuixLightColors(): Colors = lightColorScheme(
    primary = LightWearBridgeColors.primary,
    onPrimary = LightWearBridgeColors.onPrimary,
    primaryContainer = LightWearBridgeColors.primary,
    onPrimaryContainer = LightWearBridgeColors.onPrimary,
    tertiaryContainer = LightWearBridgeColors.cardTinted,
    onTertiaryContainer = LightWearBridgeColors.primary,
    error = LightWearBridgeColors.danger,
    onError = Color.White,
    errorContainer = LightWearBridgeColors.dangerContainer,
    onErrorContainer = LightWearBridgeColors.danger,
    background = LightWearBridgeColors.card,
    onBackground = LightWearBridgeColors.inkPrimary,
    onBackgroundVariant = LightWearBridgeColors.inkSecondary,
    surface = LightWearBridgeColors.canvas,
    onSurface = LightWearBridgeColors.inkPrimary,
    surfaceVariant = LightWearBridgeColors.card,
    onSurfaceSecondary = LightWearBridgeColors.inkPrimary.copy(alpha = 0.82f),
    onSurfaceVariantSummary = LightWearBridgeColors.inkSecondary,
    onSurfaceVariantActions = LightWearBridgeColors.inkTertiary,
    surfaceContainer = LightWearBridgeColors.card,
    onSurfaceContainer = LightWearBridgeColors.inkPrimary,
    onSurfaceContainerVariant = LightWearBridgeColors.inkTertiary,
    surfaceContainerHigh = LightWearBridgeColors.well,
    onSurfaceContainerHigh = LightWearBridgeColors.inkSecondary,
    surfaceContainerHighest = LightWearBridgeColors.cardTinted,
    onSurfaceContainerHighest = LightWearBridgeColors.inkPrimary,
    outline = LightWearBridgeColors.cardBorder,
    dividerLine = LightWearBridgeColors.divider,
)

/** Curated Miuix Dark color scheme aligned with Obsidian Nocturne. */
fun wearBridgeMiuixDarkColors(): Colors = darkColorScheme(
    primary = DarkWearBridgeColors.primary,
    onPrimary = Color.White,
    primaryContainer = DarkWearBridgeColors.primary,
    onPrimaryContainer = Color.White,
    tertiaryContainer = DarkWearBridgeColors.primaryContainer,
    onTertiaryContainer = DarkWearBridgeColors.onPrimaryContainer,
    error = DarkWearBridgeColors.danger,
    onError = Color.White,
    errorContainer = DarkWearBridgeColors.dangerContainer,
    onErrorContainer = DarkWearBridgeColors.danger,
    background = DarkWearBridgeColors.card,
    onBackground = DarkWearBridgeColors.inkPrimary,
    onBackgroundVariant = DarkWearBridgeColors.inkSecondary,
    surface = DarkWearBridgeColors.canvas,
    onSurface = DarkWearBridgeColors.inkPrimary,
    surfaceVariant = DarkWearBridgeColors.card,
    onSurfaceSecondary = DarkWearBridgeColors.inkPrimary.copy(alpha = 0.85f),
    onSurfaceVariantSummary = DarkWearBridgeColors.inkSecondary,
    onSurfaceVariantActions = DarkWearBridgeColors.inkTertiary,
    surfaceContainer = DarkWearBridgeColors.card,
    onSurfaceContainer = DarkWearBridgeColors.inkPrimary,
    onSurfaceContainerVariant = DarkWearBridgeColors.inkTertiary,
    surfaceContainerHigh = DarkWearBridgeColors.cardTinted,
    onSurfaceContainerHigh = DarkWearBridgeColors.inkSecondary,
    surfaceContainerHighest = Color(0xFF212B3F),
    onSurfaceContainerHighest = DarkWearBridgeColors.inkPrimary,
    outline = DarkWearBridgeColors.cardBorder,
    dividerLine = DarkWearBridgeColors.divider,
)

val LocalWearBridgeColors = staticCompositionLocalOf { LightWearBridgeColors }
