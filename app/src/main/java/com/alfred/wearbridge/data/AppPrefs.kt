package com.alfred.wearbridge.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.SyncConfig

object AppPrefs {
    private const val UI_PREFS = "app"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_THEME = "theme"

    /**
     * 功能开关：LSPosed 激活时用 MODE_WORLD_READABLE（LSPosed 会把文件放到 Hook 进程可读的位置），
     * 未激活时系统会抛 SecurityException，退回私有模式。
     */
    @SuppressLint("WorldReadableFiles")
    @Suppress("DEPRECATION")
    fun config(context: Context): SharedPreferences = try {
        context.getSharedPreferences(SyncConfig.PREFS_NAME, Context.MODE_WORLD_READABLE)
    } catch (_: SecurityException) {
        context.getSharedPreferences(SyncConfig.PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun syncConfig(context: Context): SyncConfig = SyncConfig.from(config(context))

    fun saveSyncConfig(context: Context, value: SyncConfig) {
        value.writeTo(config(context).edit()).apply()
    }

    fun ui(context: Context): SharedPreferences = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)

    fun isOnboarded(context: Context) = ui(context).getBoolean(KEY_ONBOARDED, false)
    fun setOnboarded(context: Context, value: Boolean) = ui(context).edit().putBoolean(KEY_ONBOARDED, value).apply()

    /** 0 跟随系统，1 浅色，2 深色，3 莫奈取色。 */
    fun theme(context: Context) = ui(context).getInt(KEY_THEME, 0)
    fun setTheme(context: Context, value: Int) = ui(context).edit().putInt(KEY_THEME, value).apply()
}
