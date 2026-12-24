package com.alfred.wearbridge.data.config

import android.content.Context
import android.content.SharedPreferences
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.core.platform.DeviceCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reactive repository for companion app preferences (`SyncConfig`, `ThemeMode`, onboarding state,
 * and last update check timestamp).
 *
 * Uses the exact legacy SharedPreferences names (`"config"` and `"app"`) and keys so user settings
 * survive upgrades seamlessly. On fresh installations (empty `config` prefs AND `onboarded == false`),
 * seeds capability-aware defaults via [SyncConfig.defaultsFor] so non-Xiaomi devices start with
 * Xiaomi-only bridges disabled while upgrading Xiaomi users never lose their saved switches.
 */
class ConfigRepository(
    context: Context,
    initialCapabilities: DeviceCapabilities? = null,
) {

    private val appContext = context.applicationContext
    private val configPrefs: SharedPreferences = SyncConfig.sharedPrefs(appContext)
    private val uiPrefs: SharedPreferences =
        appContext.getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)

    init {
        initializeDefaultsIfFreshInstall(initialCapabilities)
    }

    private val _syncConfig = MutableStateFlow(SyncConfig.from(configPrefs))
    val syncConfig: StateFlow<SyncConfig> = _syncConfig.asStateFlow()

    private val _themeMode =
        MutableStateFlow(ThemeMode.fromPrefValue(uiPrefs.getInt(KEY_THEME, ThemeMode.SYSTEM.prefValue)))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _onboarded = MutableStateFlow(uiPrefs.getBoolean(KEY_ONBOARDED, false))
    val onboarded: StateFlow<Boolean> = _onboarded.asStateFlow()

    // Strong references prevent SharedPreferences weak listener GC.
    private val configListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        _syncConfig.value = SyncConfig.from(prefs)
    }

    private val uiListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        when (key) {
            KEY_THEME -> _themeMode.value =
                ThemeMode.fromPrefValue(prefs.getInt(KEY_THEME, ThemeMode.SYSTEM.prefValue))
            KEY_ONBOARDED -> _onboarded.value = prefs.getBoolean(KEY_ONBOARDED, false)
        }
    }

    init {
        configPrefs.registerOnSharedPreferenceChangeListener(configListener)
        uiPrefs.registerOnSharedPreferenceChangeListener(uiListener)
    }

    private fun initializeDefaultsIfFreshInstall(capabilities: DeviceCapabilities?) {
        val currentSchema = configPrefs.getInt(SyncConfig.KEY_CONFIG_SCHEMA_VERSION, 0)
        if (currentSchema >= SyncConfig.CURRENT_CONFIG_SCHEMA_VERSION) return

        val isFreshInstall = configPrefs.all.isEmpty() && !uiPrefs.getBoolean(KEY_ONBOARDED, false)
        if (isFreshInstall) {
            if (capabilities != null) {
                val seeded = SyncConfig.defaultsFor(capabilities)
                seeded.writeTo(configPrefs.edit())
                    .putInt(SyncConfig.KEY_CONFIG_SCHEMA_VERSION, SyncConfig.CURRENT_CONFIG_SCHEMA_VERSION)
                    .apply()
            }
        } else {
            // Upgrading user (either existing config keys or already completed onboarding):
            // NEVER overwrite saved or implicit legacy booleans; only record schema version.
            configPrefs.edit()
                .putInt(SyncConfig.KEY_CONFIG_SCHEMA_VERSION, SyncConfig.CURRENT_CONFIG_SCHEMA_VERSION)
                .apply()
        }
    }

    fun currentSyncConfig(): SyncConfig = SyncConfig.from(configPrefs)

    fun updateConfig(transform: (SyncConfig) -> SyncConfig) {
        val next = transform(_syncConfig.value)
        _syncConfig.value = next
        next.writeTo(configPrefs.edit()).apply()
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        uiPrefs.edit().putInt(KEY_THEME, mode.prefValue).apply()
    }

    fun setOnboarded(value: Boolean) {
        _onboarded.value = value
        uiPrefs.edit().putBoolean(KEY_ONBOARDED, value).apply()
    }

    fun lastUpdateCheckAt(): Long = uiPrefs.getLong(KEY_UPDATE_CHECK_AT, 0L)

    fun setLastUpdateCheckAt(epochMs: Long) {
        uiPrefs.edit().putLong(KEY_UPDATE_CHECK_AT, epochMs).apply()
    }

    companion object {
        private const val UI_PREFS_NAME = "app"
        private const val KEY_ONBOARDED = "onboarded"
        private const val KEY_THEME = "theme"
        private const val KEY_UPDATE_CHECK_AT = "update_check_at"
    }
}
