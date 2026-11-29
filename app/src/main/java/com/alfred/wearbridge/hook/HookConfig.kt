package com.alfred.wearbridge.hook

import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.core.SyncConfig
import de.robv.android.xposed.XSharedPreferences

/**
 * Hook 进程读取模块 App 的开关（LSPosed 的 XSharedPreferences，需要 manifest 里的
 * xposedsharedprefs）。每次读取前检查文件是否变化，App 里改开关后无需重启宿主即可生效。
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
}
