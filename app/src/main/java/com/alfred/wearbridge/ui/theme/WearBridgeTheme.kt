package com.alfred.wearbridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import com.alfred.wearbridge.core.config.ThemeMode
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

/**
 * Root WearBridge theme wrapping [MiuixTheme] with curated Light/Dark/Monet palettes
 * and providing [WearBridgeColors] and [WearBridgeTypography] via CompositionLocals.
 */
@Composable
fun WearBridgeTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM, ThemeMode.MONET -> systemDark
    }

    val controller = remember(themeMode) {
        val schemeMode = when (themeMode) {
            ThemeMode.SYSTEM -> ColorSchemeMode.System
            ThemeMode.LIGHT -> ColorSchemeMode.Light
            ThemeMode.DARK -> ColorSchemeMode.Dark
            ThemeMode.MONET -> ColorSchemeMode.MonetSystem
        }
        ThemeController(
            colorSchemeMode = schemeMode,
            lightColors = wearBridgeMiuixLightColors(),
            darkColors = wearBridgeMiuixDarkColors(),
            colorSpec = ThemeColorSpec.Spec2025,
            paletteStyle = ThemePaletteStyle.TonalSpot,
        )
    }

    val typography = remember { WearBridgeTypography() }

    MiuixTheme(controller = controller) {
        val miuixColors = MiuixTheme.colorScheme
        val palette = when (themeMode) {
            ThemeMode.MONET -> monetWearBridgeColors(miuixColors, isDark = effectiveDark)
            ThemeMode.DARK -> DarkWearBridgeColors
            ThemeMode.LIGHT -> LightWearBridgeColors
            ThemeMode.SYSTEM -> if (effectiveDark) DarkWearBridgeColors else LightWearBridgeColors
        }

        CompositionLocalProvider(
            LocalWearBridgeColors provides palette,
            LocalWearBridgeTypography provides typography,
            content = content,
        )
    }
}

/** Convenient accessor for WearBridge semantic tokens inside Composables. */
object WearBridgeTheme {
    val colors: WearBridgeColors
        @Composable
        @ReadOnlyComposable
        get() = LocalWearBridgeColors.current

    val typography: WearBridgeTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalWearBridgeTypography.current
}
