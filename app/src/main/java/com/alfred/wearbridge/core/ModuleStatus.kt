package com.alfred.wearbridge.core

/**
 * Module activation status. HookEntry replaces these two methods inside the module's own process,
 * so calls from the app return the real result. Do not make them const / inline.
 */
object ModuleStatus {
    @JvmStatic
    fun isActive(): Boolean = false

    /** Xposed API version; 0 when inactive. */
    @JvmStatic
    fun apiVersion(): Int = 0
}
