package com.alfred.wearbridge.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Domain-specific semantic palette layered on top of Miuix's color scheme.
 * Every signal color carries a consistent meaning across the dashboard, rules,
 * extensions, and setup screens.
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
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val divider: Color,
    val bridgeActive: Color,
    val bridgeActiveContainer: Color,
    val watchToPhone: Color,
    val watchToPhoneContainer: Color,
    val phoneToWatch: Color,
    val phoneToWatchContainer: Color,
    val healthAccent: Color,
    val healthAccentContainer: Color,
    val unlockAccent: Color,
    val unlockAccentContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val danger: Color,
    val dangerContainer: Color,
)

/** Light palette: "Porcelain & Cobalt Mist". */
val LightWearBridgeColors = WearBridgeColors(
    isDark = false,
    canvas = Color(0xFFF3F5F9),
    card = Color(0xFFFFFFFF),
    cardBorder = Color(0xFFE4E9F2),
    cardTinted = Color(0xFFEEF3FC),
    well = Color(0xFFE8EDF5),
    primary = Color(0xFF2B6CF6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE7FF),
    onPrimaryContainer = Color(0xFF133B8F),
    inkPrimary = Color(0xFF0E1525),
    inkSecondary = Color(0xFF546076),
    inkTertiary = Color(0xFF8A95A8),
    divider = Color(0xFFE6EBF3),
    bridgeActive = Color(0xFF0E9F6E),
    bridgeActiveContainer = Color(0xFFE3F7EF),
    watchToPhone = Color(0xFF4F46E5),
    watchToPhoneContainer = Color(0xFFEBEBFF),
    phoneToWatch = Color(0xFFD97706),
    phoneToWatchContainer = Color(0xFFFEF3DC),
    healthAccent = Color(0xFFE11D48),
    healthAccentContainer = Color(0xFFFFE7ED),
    unlockAccent = Color(0xFF0891B2),
    unlockAccentContainer = Color(0xFFE0F7FA),
    warning = Color(0xFFEA580C),
    warningContainer = Color(0xFFFFEFE6),
    danger = Color(0xFFDC2626),
    dangerContainer = Color(0xFFFEEAEA),
)

/** Dark palette: "Obsidian Nocturne". */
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
    inkPrimary = Color(0xFFF0F4FA),
    inkSecondary = Color(0xFF97A3B8),
    inkTertiary = Color(0xFF606C82),
    divider = Color(0xFF202838),
    bridgeActive = Color(0xFF34D399),
    bridgeActiveContainer = Color(0xFF11332A),
    watchToPhone = Color(0xFF818CF8),
    watchToPhoneContainer = Color(0xFF1F2246),
    phoneToWatch = Color(0xFFFBBF24),
    phoneToWatchContainer = Color(0xFF3A2D12),
    healthAccent = Color(0xFFFB7185),
    healthAccentContainer = Color(0xFF3B1823),
    unlockAccent = Color(0xFF22D3EE),
    unlockAccentContainer = Color(0xFF10343D),
    warning = Color(0xFFFB923C),
    warningContainer = Color(0xFF3A2313),
    danger = Color(0xFFF87171),
    dangerContainer = Color(0xFF3B1A1D),
)

/**
 * Derives a Monet-adapted [WearBridgeColors] from the active Miuix dynamic scheme while
 * keeping semantic signal hues readable and consistent.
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
        inkPrimary = miuix.onSurface,
        inkSecondary = miuix.onSurfaceVariantSummary,
        inkTertiary = miuix.onSurfaceContainerVariant,
        divider = miuix.dividerLine,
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
