package com.alfred.wearbridge.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Chronometer Telemetry palette layered on top of Miuix's color scheme.
 *
 * - Light: "Silver Dial & Deep Marine" — anodized aluminum ground (#ECEFF1), matte dial plates (#F8FAFB),
 *   gunmetal hands (#141C24), and deep precision teal (#0F6E6E).
 * - Dark: "Brushed Titanium & Luminous Teal" — matte titanium slate (#12161A), machined plates (#1A2026),
 *   and luminous super-luminova teal (#3EC9C4).
 * - Monet: dynamically derives all surfaces and instrument accents from the active wallpaper scheme.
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
    val cockpitSurface: Color,
    val cockpitBorder: Color,
    val cockpitInkPrimary: Color,
    val cockpitInkSecondary: Color,
    val cockpitAccent: Color,
    val cockpitTrack: Color,
)

/** Light palette: "Silver Dial & Deep Marine". */
val LightWearBridgeColors = WearBridgeColors(
    isDark = false,
    canvas = Color(0xFFECEFF1),
    card = Color(0xFFF9FBFC),
    cardBorder = Color(0xFFD5DCE1),
    cardTinted = Color(0xFFE4F0F0),
    well = Color(0xFFE2E7EB),
    primary = Color(0xFF0F6E6E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6ECEC),
    onPrimaryContainer = Color(0xFF0A4344),
    primarySoft = Color(0xFF4F9D9D),
    inkPrimary = Color(0xFF141C24),
    inkSecondary = Color(0xFF4C5A66),
    inkTertiary = Color(0xFF7B8994),
    divider = Color(0xFFDBE1E6),
    warning = Color(0xFFB86B14),
    warningContainer = Color(0xFFF9ECD9),
    danger = Color(0xFFC43737),
    dangerContainer = Color(0xFFFBE6E6),
    // Signature dark anodized instrument bezel for the primary Watch–Phone Cockpit
    cockpitSurface = Color(0xFF172027),
    cockpitBorder = Color(0xFF283640),
    cockpitInkPrimary = Color(0xFFF2F6F8),
    cockpitInkSecondary = Color(0xFF9AAAB6),
    cockpitAccent = Color(0xFF42D1CB),
    cockpitTrack = Color(0xFF26333D),
)

/** Dark palette: "Brushed Titanium & Luminous Teal". */
val DarkWearBridgeColors = WearBridgeColors(
    isDark = true,
    canvas = Color(0xFF12161A),
    card = Color(0xFF1A2026),
    cardBorder = Color(0xFF2A343E),
    cardTinted = Color(0xFF1B2B2E),
    well = Color(0xFF222A32),
    primary = Color(0xFF3EC9C4),
    onPrimary = Color(0xFF072122),
    primaryContainer = Color(0xFF17383A),
    onPrimaryContainer = Color(0xFFC5F2F0),
    primarySoft = Color(0xFF2B8A88),
    inkPrimary = Color(0xFFEBF0F4),
    inkSecondary = Color(0xFF9AA8B4),
    inkTertiary = Color(0xFF677682),
    divider = Color(0xFF263039),
    warning = Color(0xFFE5A03B),
    warningContainer = Color(0xFF362815),
    danger = Color(0xFFEB6767),
    dangerContainer = Color(0xFF3A1D20),
    cockpitSurface = Color(0xFF1E262E),
    cockpitBorder = Color(0xFF32404D),
    cockpitInkPrimary = Color(0xFFF2F6F8),
    cockpitInkSecondary = Color(0xFF9BAAB6),
    cockpitAccent = Color(0xFF42D1CB),
    cockpitTrack = Color(0xFF2B3742),
)

/**
 * Derives a Monet-adapted [WearBridgeColors] from the active Miuix dynamic scheme
 * while preserving the Chronometer Telemetry contrast hierarchy.
 */
fun monetWearBridgeColors(miuix: Colors, isDark: Boolean): WearBridgeColors {
    val base = if (isDark) DarkWearBridgeColors else LightWearBridgeColors
    val cockpitBg = if (isDark) {
        lerp(miuix.surfaceContainerHigh, Color(0xFF10151A), 0.35f)
    } else {
        lerp(miuix.onSurface, miuix.primary, 0.14f)
    }
    val cockpitAccent = if (isDark) {
        miuix.primary
    } else {
        lerp(miuix.primary, Color.White, 0.38f)
    }
    return base.copy(
        isDark = isDark,
        canvas = miuix.surface,
        card = miuix.surfaceContainer,
        cardBorder = miuix.outline.copy(alpha = if (isDark) 0.55f else 0.72f),
        cardTinted = miuix.tertiaryContainer,
        well = miuix.surfaceContainerHigh,
        primary = miuix.primary,
        onPrimary = miuix.onPrimary,
        primaryContainer = miuix.tertiaryContainer,
        onPrimaryContainer = miuix.onTertiaryContainer,
        primarySoft = lerp(miuix.primary, miuix.surfaceContainer, if (isDark) 0.45f else 0.50f),
        inkPrimary = miuix.onSurface,
        inkSecondary = miuix.onSurfaceVariantSummary,
        inkTertiary = miuix.onSurfaceContainerVariant,
        divider = miuix.dividerLine,
        danger = miuix.error,
        dangerContainer = miuix.errorContainer,
        cockpitSurface = cockpitBg,
        cockpitBorder = lerp(cockpitBg, Color.White, 0.14f),
        cockpitInkPrimary = Color(0xFFF3F6F8),
        cockpitInkSecondary = Color(0xFFB5C2CC),
        cockpitAccent = cockpitAccent,
        cockpitTrack = lerp(cockpitBg, Color.White, 0.12f),
    )
}

/** Curated Miuix Light color scheme aligned with Silver Dial & Deep Marine. */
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
    onSurfaceSecondary = LightWearBridgeColors.inkPrimary.copy(alpha = 0.84f),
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

/** Curated Miuix Dark color scheme aligned with Brushed Titanium & Luminous Teal. */
fun wearBridgeMiuixDarkColors(): Colors = darkColorScheme(
    primary = DarkWearBridgeColors.primary,
    onPrimary = DarkWearBridgeColors.onPrimary,
    primaryContainer = DarkWearBridgeColors.primary,
    onPrimaryContainer = DarkWearBridgeColors.onPrimary,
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
    onSurfaceSecondary = DarkWearBridgeColors.inkPrimary.copy(alpha = 0.86f),
    onSurfaceVariantSummary = DarkWearBridgeColors.inkSecondary,
    onSurfaceVariantActions = DarkWearBridgeColors.inkTertiary,
    surfaceContainer = DarkWearBridgeColors.card,
    onSurfaceContainer = DarkWearBridgeColors.inkPrimary,
    onSurfaceContainerVariant = DarkWearBridgeColors.inkTertiary,
    surfaceContainerHigh = DarkWearBridgeColors.well,
    onSurfaceContainerHigh = DarkWearBridgeColors.inkSecondary,
    surfaceContainerHighest = DarkWearBridgeColors.cardTinted,
    onSurfaceContainerHighest = DarkWearBridgeColors.inkPrimary,
    outline = DarkWearBridgeColors.cardBorder,
    dividerLine = DarkWearBridgeColors.divider,
)

val LocalWearBridgeColors = staticCompositionLocalOf { LightWearBridgeColors }
