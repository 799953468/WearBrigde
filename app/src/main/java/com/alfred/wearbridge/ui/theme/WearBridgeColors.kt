package com.alfred.wearbridge.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Semantic theme palette derived directly from Xiaomi HyperOS's native Miuix color scheme
 * (`lightColorScheme()`, `darkColorScheme()`, and Monet system dynamic colors).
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

/**
 * Maps any active Miuix [Colors] (Xiaomi HyperOS Light, Dark, or Monet dynamic scheme)
 * onto [WearBridgeColors] so every surface, switch, chart, and cockpit gauge follows
 * the system default palette cohesively.
 */
fun miuixWearBridgeColors(miuix: Colors, isDark: Boolean): WearBridgeColors {
    val surfaceCard = miuix.surfaceContainer
    val wellBg = lerp(surfaceCard, miuix.onSurface, if (isDark) 0.08f else 0.055f)
    val tintedCard = lerp(surfaceCard, miuix.primary, if (isDark) 0.12f else 0.07f)
    val primaryContainer = miuix.primary.copy(alpha = if (isDark) 0.22f else 0.12f)
    val onPrimaryContainer = if (isDark) lerp(miuix.primary, Color.White, 0.45f) else miuix.primary

    val cockpitBg = if (isDark) {
        lerp(surfaceCard, miuix.primary, 0.06f)
    } else {
        lerp(Color(0xFF151921), miuix.primary, 0.12f)
    }
    val cockpitAccent = if (isDark) {
        miuix.primary
    } else {
        lerp(miuix.primary, Color.White, 0.26f)
    }

    return WearBridgeColors(
        isDark = isDark,
        canvas = miuix.surface,
        card = surfaceCard,
        cardBorder = miuix.outline.copy(alpha = if (isDark) 0.48f else 0.65f),
        cardTinted = tintedCard,
        well = wellBg,
        primary = miuix.primary,
        onPrimary = miuix.onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        primarySoft = lerp(miuix.primary, surfaceCard, if (isDark) 0.44f else 0.48f),
        inkPrimary = miuix.onSurface,
        inkSecondary = miuix.onSurfaceVariantSummary,
        inkTertiary = miuix.onSurfaceContainerVariant,
        divider = miuix.dividerLine,
        warning = if (isDark) Color(0xFFF5A524) else Color(0xFFD97706),
        warningContainer = if (isDark) Color(0xFF382914) else Color(0xFFFEF3E2),
        danger = miuix.error,
        dangerContainer = miuix.errorContainer,
        cockpitSurface = cockpitBg,
        cockpitBorder = lerp(cockpitBg, Color.White, 0.13f),
        cockpitInkPrimary = Color(0xFFF4F6FA),
        cockpitInkSecondary = Color(0xFFA7B2C2),
        cockpitAccent = cockpitAccent,
        cockpitTrack = lerp(cockpitBg, Color.White, 0.11f),
    )
}

/** Xiaomi HyperOS default Light palette (from Miuix [lightColorScheme]). */
val LightWearBridgeColors: WearBridgeColors = miuixWearBridgeColors(
    miuix = lightColorScheme(),
    isDark = false,
)

/** Xiaomi HyperOS default Dark palette (from Miuix [darkColorScheme]). */
val DarkWearBridgeColors: WearBridgeColors = miuixWearBridgeColors(
    miuix = darkColorScheme(),
    isDark = true,
)

val LocalWearBridgeColors = staticCompositionLocalOf { LightWearBridgeColors }
