package com.alfred.wearbridge.hook.runtime

/** Immutable descriptor of the package/process a hook is being installed into. */
internal data class HookTarget(
    val packageName: String,
    val processName: String,
    val classLoader: ClassLoader,
)
