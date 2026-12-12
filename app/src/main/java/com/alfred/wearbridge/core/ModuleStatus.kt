package com.alfred.wearbridge.core

/**
 * Module activation status.
 *
 * Two sources feed this:
 * - `com.alfred.wearbridge.hook.HookEntry` intercepts both methods inside the module's own process,
 *   but only if the module app itself is ticked in the LSPosed scope.
 * - `com.alfred.wearbridge.data.config.RemoteConfigPublisher` reports whether the framework bound
 *   the module service. The service exists only while the module is enabled, and it binds without
 *   the app needing to be in its own scope, so this is the reliable fallback.
 *
 * Do not make these methods const / inline, and keep the exact package/class name for R8 rules.
 */
object ModuleStatus {
    @Volatile
    private var serviceActive = false

    @Volatile
    private var serviceApi = 0

    /** Called by RemoteConfigPublisher when the framework service binds or dies. */
    fun updateFromService(active: Boolean, apiVersion: Int) {
        serviceActive = active
        serviceApi = if (active) apiVersion else 0
    }

    @JvmStatic
    fun isActive(): Boolean = serviceActive

    /** libxposed API version; 0 when inactive. */
    @JvmStatic
    fun apiVersion(): Int = serviceApi
}
