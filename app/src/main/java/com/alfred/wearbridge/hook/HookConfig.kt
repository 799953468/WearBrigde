package com.alfred.wearbridge.hook

import com.alfred.wearbridge.core.SyncConfig

/**
 * Hook processes read the switches the module app publishes as libxposed remote preferences
 * (see `RemoteConfig` on the app side). Remote preferences are live: the framework pushes changes
 * to every hooked process, so no file polling or host restart is needed.
 */
internal object HookConfig {

    fun current(): SyncConfig = runCatching {
        SyncConfig.from(HookRuntime.remotePreferences())
    }.getOrElse {
        HookLog.e("read remote preferences failed", it)
        SyncConfig()
    }

    fun suppressUntil(): Long = runCatching {
        HookRuntime.remotePreferences().getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L)
    }.getOrDefault(0L)
}
