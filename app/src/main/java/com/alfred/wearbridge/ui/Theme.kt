package com.alfred.wearbridge.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

val ThemeLabels = listOf("跟随系统", "浅色", "深色", "莫奈取色")

@Composable
fun AppTheme(mode: Int, content: @Composable () -> Unit) {
    val controller = remember(mode) {
        ThemeController(
            when (mode) {
                1 -> ColorSchemeMode.Light
                2 -> ColorSchemeMode.Dark
                3 -> ColorSchemeMode.MonetSystem
                else -> ColorSchemeMode.System
            }
        )
    }
    MiuixTheme(controller = controller, content = content)
}
