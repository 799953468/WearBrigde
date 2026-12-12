package com.alfred.wearbridge.core.config

/**
 * App appearance mode. Integer preference values match legacy storage (0..3) for seamless upgrades.
 */
enum class ThemeMode(val prefValue: Int, val label: String) {
    SYSTEM(0, "跟随系统"),
    LIGHT(1, "浅色"),
    DARK(2, "深色"),
    MONET(3, "动态取色"),
    ;

    companion object {
        fun fromPrefValue(value: Int): ThemeMode =
            entries.firstOrNull { it.prefValue == value } ?: SYSTEM
    }
}
