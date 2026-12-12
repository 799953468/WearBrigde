package com.alfred.wearbridge.hook.runtime

import com.alfred.wearbridge.core.config.SyncConfig

/**
 * Live configuration reader for hook processes backed by libxposed remote preferences
 * published by `RemoteConfigPublisher` on the companion app side.
 */
internal object HookConfig {

    fun current(): SyncConfig = try {
        SyncConfig.from(HookRuntime.remotePreferences())
    } catch (t: Throwable) {
        HookLog.e("read remote preferences failed", t)
        SyncConfig()
    }

    fun suppressUntil(): Long = runOrNull {
        HookRuntime.remotePreferences().getLong(SyncConfig.KEY_SUPPRESS_UNTIL, 0L)
    } ?: 0L
}
