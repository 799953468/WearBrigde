package com.alfred.wearbridge.data

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.SyncConfig

object AppPrefs {
    private const val UI_PREFS = "app"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_THEME = "theme"
    private const val KEY_UPDATE_CHECK_AT = "update_check_at"

    /** Feature switches: uses MODE_WORLD_READABLE when LSPosed is active (LSPosed exposes the file to Hook processes); falls back to private mode otherwise. */
    fun config(context: Context): SharedPreferences = SyncConfig.sharedPrefs(context)

    fun syncConfig(context: Context): SyncConfig = SyncConfig.from(config(context))

    fun saveSyncConfig(context: Context, value: SyncConfig) {
        value.writeTo(config(context).edit()).apply()
    }

    fun ui(context: Context): SharedPreferences = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)

    fun isOnboarded(context: Context) = ui(context).getBoolean(KEY_ONBOARDED, false)
    fun setOnboarded(context: Context, value: Boolean) = ui(context).edit().putBoolean(KEY_ONBOARDED, value).apply()

    /** 0 follow system, 1 light, 2 dark, 3 Monet colors. */
    fun theme(context: Context) = ui(context).getInt(KEY_THEME, 0)
    fun setTheme(context: Context, value: Int) = ui(context).edit().putInt(KEY_THEME, value).apply()

    fun lastUpdateCheck(context: Context) = ui(context).getLong(KEY_UPDATE_CHECK_AT, 0L)
    fun setLastUpdateCheck(context: Context, value: Long) =
        ui(context).edit().putLong(KEY_UPDATE_CHECK_AT, value).apply()
}
