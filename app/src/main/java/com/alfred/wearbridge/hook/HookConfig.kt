package com.alfred.wearbridge.hook

import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.SyncConfig
import de.robv.android.xposed.XSharedPreferences

/**
 * Hook processes read the module app's switches (LSPosed XSharedPreferences, which requires
 * xposedsharedprefs in the manifest). The file is checked for changes before each read, so switch changes take effect without restarting the host.
 */
internal object HookConfig {
    private val prefs by lazy { XSharedPreferences(Pkg.MODULE, SyncConfig.PREFS_NAME) }
    @Volatile private var cached: SyncConfig? = null

    fun current(): SyncConfig = runCatching {
        val p = prefs
        cached?.takeUnless { p.hasFileChanged() } ?: run {
            p.reload()
            SyncConfig.from(p).also { cached = it }
        }
    }.getOrElse { cached ?: SyncConfig() }

    fun suppressUntil(): Long = runCatching {
        val p = prefs
        p.reload()
        p.getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L)
    }.getOrDefault(0L)
}
