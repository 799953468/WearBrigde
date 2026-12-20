package com.alfred.wearbridge.hook.runtime

import android.content.pm.ApplicationInfo

/** Immutable descriptor of the package/process a hook is being installed into. */
internal data class HookTarget(
    val packageName: String,
    val processName: String,
    val classLoader: ClassLoader,
    val applicationInfo: ApplicationInfo? = null,
    val fastKey: String = "",
    val isFirstPackage: Boolean = true,
)
