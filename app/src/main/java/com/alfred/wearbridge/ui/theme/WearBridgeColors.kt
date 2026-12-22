package com.alfred.wearbridge.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * WearBridge 2.0 ("HyperOS Precision Telemetry") semantic color palette.
 *
 * - Light mode uses a cool alabaster canvas (#F4F6F9) with borderless white cards (#FFFFFF)
 *   and recessed tonal wells (#EEF1F6).
 * - Dark mode uses true OLED black (#000000) with graphite cards (#181A1F) and wells (#232730).
 * - Monet mode overrides brand accent and surface tint ONLY; semantic status hues
 *   (`success`, `warning`, `danger`) stay strictly locked for WCAG AA (>= 4.5:1) legibility.
 */
@Immutable
data class WearBridgeColors(
    val isDark: Boolean,
    val isMonet: Boolean,
    val canvas: Color,
    val card: Color,
    val cardElevated: Color,
    val cardBorder: Color,
    val controlBorder: Color,
    val cardTinted: Color,
    val well: Color,
    val wellPressed: Color,
    val primary: Color,
    val primarySolid: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val primarySoft: Color,
    val success: Color,
    val successSolid: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val teal: Color,
    val tealContainer: Color,
    val onTealContainer: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color,
    val inkDisabled: Color,
    val divider: Color,
    val warning: Color,
    val warningSolid: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val danger: Color,
    val dangerSolid: Color,
    val onDanger: Color,
    val dangerContainer: Color,
    val onDangerContainer: Color,
    val switchTrackOff: Color,
    val switchThumb: Color,
    val gaugeTrack: Color,
    val dockBg: Color,
)

/** HyperOS Precision Telemetry Light palette (all text pairs verified >= 4.5:1 WCAG AA). */
val LightWearBridgeColors: WearBridgeColors = WearBridgeColors(
    isDark = false,
    isMonet = false,
    canvas = Color(0xFFF4F6F9),
    card = Color(0xFFFFFFFF),
    cardElevated = Color(0xFFFFFFFF),
    cardBorder = Color(0x1712161F),
    controlBorder = Color(0x2912161F),
    cardTinted = Color(0xFFEDF4FF),
    well = Color(0xFFEEF1F6),
    wellPressed = Color(0xFFE3E8F0),
    primary = Color(0xFF165DFF),
    primarySolid = Color(0xFF165DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEBF2FF),
    onPrimaryContainer = Color(0xFF124EDB),
    primarySoft = Color(0xFF8BB0FF),
    success = Color(0xFF0D7F48),
    successSolid = Color(0xFF0D7F48),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFE6F7EE),
    onSuccessContainer = Color(0xFF0A6E3E),
    teal = Color(0xFF0E7490),
    tealContainer = Color(0xFFE6F6FA),
    onTealContainer = Color(0xFF0B637C),
    inkPrimary = Color(0xFF12161F),
    inkSecondary = Color(0xFF4B5565),
    inkTertiary = Color(0xFF5E6878),
    inkDisabled = Color(0xFF94A0B2),
    divider = Color(0x1412161F),
    warning = Color(0xFFA85207),
    warningSolid = Color(0xFFC2600A),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFEF3DC),
    onWarningContainer = Color(0xFF964705),
    danger = Color(0xFFCF222E),
    dangerSolid = Color(0xFFCF222E),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFFFEECEB),
    onDangerContainer = Color(0xFFB91C1C),
    switchTrackOff = Color(0xFFD6DCE6),
    switchThumb = Color(0xFFFFFFFF),
    gaugeTrack = Color(0xFFE5EAF2),
    dockBg = Color(0xF0FFFFFF),
)

/** HyperOS Precision Telemetry OLED Dark palette (true #000000 canvas + #181A1F cards). */
val DarkWearBridgeColors: WearBridgeColors = WearBridgeColors(
    isDark = true,
    isMonet = false,
    canvas = Color(0xFF000000),
    card = Color(0xFF181A1F),
    cardElevated = Color(0xFF20232B),
    cardBorder = Color(0x17F3F5F8),
    controlBorder = Color(0x29F3F5F8),
    cardTinted = Color(0xFF12213A),
    well = Color(0xFF232730),
    wellPressed = Color(0xFF2C313D),
    primary = Color(0xFF6CA0FF),
    primarySolid = Color(0xFF2468F2),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF162847),
    onPrimaryContainer = Color(0xFF8AB4FF),
    primarySoft = Color(0xFF4472C4),
    success = Color(0xFF34D399),
    successSolid = Color(0xFF0D7F48),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFF0E2D22),
    onSuccessContainer = Color(0xFF5CE0AE),
    teal = Color(0xFF38BDF8),
    tealContainer = Color(0xFF0F2A38),
    onTealContainer = Color(0xFF67D1FC),
    inkPrimary = Color(0xFFF3F5F8),
    inkSecondary = Color(0xFFA8B2C2),
    inkTertiary = Color(0xFF96A0B2),
    inkDisabled = Color(0xFF586170),
    divider = Color(0x14F3F5F8),
    warning = Color(0xFFFBBF24),
    warningSolid = Color(0xFFD97706),
    onWarning = Color(0xFF0F172A),
    warningContainer = Color(0xFF332409),
    onWarningContainer = Color(0xFFFCD34D),
    danger = Color(0xFFF87171),
    dangerSolid = Color(0xFFD92D20),
    onDanger = Color(0xFFFFFFFF),
    dangerContainer = Color(0xFF3B1519),
    onDangerContainer = Color(0xFFFCA5A5),
    switchTrackOff = Color(0xFF353B48),
    switchThumb = Color(0xFFF3F5F8),
    gaugeTrack = Color(0xFF2A303C),
    dockBg = Color(0xF0101216),
)

/** Miuix 0.9.4 Light color scheme calibrated to WearBridge 2.0 tokens. */
fun wearBridgeMiuixLightColors(): Colors {
    val c = LightWearBridgeColors
    return lightColorScheme(
        primary = c.primarySolid,
        onPrimary = c.onPrimary,
        primaryVariant = c.primary,
        onPrimaryVariant = c.onPrimaryContainer,
        error = c.danger,
        onError = c.onDanger,
        errorContainer = c.dangerContainer,
        onErrorContainer = c.onDangerContainer,
        primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer,
        tertiaryContainer = c.primaryContainer,
        onTertiaryContainer = c.onPrimaryContainer,
        background = c.canvas,
        onBackground = c.inkPrimary,
        surface = c.canvas,
        onSurface = c.inkPrimary,
        surfaceVariant = c.card,
        onSurfaceSecondary = c.inkSecondary,
        onSurfaceVariantSummary = c.inkSecondary,
        surfaceContainer = c.card,
        onSurfaceContainer = c.inkPrimary,
        onSurfaceContainerVariant = c.inkTertiary,
        surfaceContainerHigh = c.well,
        onSurfaceContainerHigh = c.inkSecondary,
        surfaceContainerHighest = c.wellPressed,
        onSurfaceContainerHighest = c.inkPrimary,
        outline = c.cardBorder,
        dividerLine = c.divider,
        windowDimming = Color(0x700C1018),
    )
}

/** Miuix 0.9.4 OLED Dark color scheme calibrated to WearBridge 2.0 tokens. */
fun wearBridgeMiuixDarkColors(): Colors {
    val c = DarkWearBridgeColors
    return darkColorScheme(
        primary = c.primarySolid,
        onPrimary = c.onPrimary,
        primaryVariant = c.primary,
        onPrimaryVariant = c.onPrimaryContainer,
        error = c.danger,
        onError = c.onDanger,
        errorContainer = c.dangerContainer,
        onErrorContainer = c.onDangerContainer,
        primaryContainer = c.primaryContainer,
        onPrimaryContainer = c.onPrimaryContainer,
        tertiaryContainer = c.primaryContainer,
        onTertiaryContainer = c.onPrimaryContainer,
        background = c.canvas,
        onBackground = c.inkPrimary,
        surface = c.canvas,
        onSurface = c.inkPrimary,
        surfaceVariant = c.card,
        onSurfaceSecondary = c.inkSecondary,
        onSurfaceVariantSummary = c.inkSecondary,
        surfaceContainer = c.card,
        onSurfaceContainer = c.inkPrimary,
        onSurfaceContainerVariant = c.inkTertiary,
        surfaceContainerHigh = c.cardElevated,
        onSurfaceContainerHigh = c.inkSecondary,
        surfaceContainerHighest = c.well,
        onSurfaceContainerHighest = c.inkPrimary,
        outline = c.cardBorder,
        dividerLine = c.divider,
        windowDimming = Color(0xAD000000),
    )
}

/**
 * Maps active Miuix [Colors] onto [WearBridgeColors].
 *
 * When [isMonet] is false, returns the exact curated [LightWearBridgeColors] or [DarkWearBridgeColors].
 * When [isMonet] is true, derives brand primary and subtle canvas/well tint from wallpaper Monet
 * while strictly locking `success`, `warning`, and `danger` semantic status colors.
 */
fun miuixWearBridgeColors(
    miuix: Colors,
    isDark: Boolean,
    isMonet: Boolean = false,
): WearBridgeColors {
    val base = if (isDark) {
        DarkWearBridgeColors
    } else {
        LightWearBridgeColors
    }
    if (!isMonet) {
        return base
    }

    val monetPrimary = if (isDark) {
        lerp(miuix.primary, Color.White, 0.22f)
    } else {
        miuix.primary
    }
    val monetCard = if (isDark) {
        lerp(base.card, miuix.primary, 0.04f)
    } else {
        Color.White
    }
    val monetCanvas = if (isDark) {
        Color.Black
    } else {
        lerp(base.canvas, miuix.primary, 0.045f)
    }
    val monetWell = lerp(monetCard, miuix.primary, if (isDark) 0.11f else 0.075f)
    val monetWellPressed = lerp(monetWell, base.inkPrimary, if (isDark) 0.08f else 0.06f)
    val monetTinted = lerp(monetCard, miuix.primary, if (isDark) 0.15f else 0.08f)
    val monetPrimaryContainer = lerp(monetCard, miuix.primary, if (isDark) 0.22f else 0.13f)
    val monetOnPrimaryContainer = if (isDark) {
        lerp(miuix.primary, Color.White, 0.45f)
    } else {
        lerp(miuix.primary, Color.Black, 0.18f)
    }

    return base.copy(
        isMonet = true,
        canvas = monetCanvas,
        card = monetCard,
        cardElevated = if (isDark) {
            lerp(base.cardElevated, miuix.primary, 0.05f)
        } else {
            Color.White
        },
        cardTinted = monetTinted,
        well = monetWell,
        wellPressed = monetWellPressed,
        primary = monetPrimary,
        primarySolid = miuix.primary,
        onPrimary = miuix.onPrimary,
        primaryContainer = monetPrimaryContainer,
        onPrimaryContainer = monetOnPrimaryContainer,
        primarySoft = lerp(monetPrimary, monetCard, if (isDark) 0.40f else 0.45f),
    )
}

val LocalWearBridgeColors = staticCompositionLocalOf { LightWearBridgeColors }
