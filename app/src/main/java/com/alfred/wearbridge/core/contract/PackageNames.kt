package com.alfred.wearbridge.core.contract

/**
 * Single source of truth for target package names, repository URLs, and logging tags
 * shared between hook processes and the companion app.
 */
object PackageNames {
    /** Module applicationId (see app/build.gradle.kts). */
    const val MODULE = "cn.com.nameidi.wearbridge"

    /** Java namespace of this app's own classes. */
    const val MODULE_CLASS = "com.alfred.wearbridge"

    /** Galaxy Wearable background plugin (no launcher icon); core sync hooks run inside it. */
    const val PLUGIN = "com.samsung.wearable.watchuniteplugin"
    const val WEARABLE = "com.samsung.android.app.watchmanager"
    const val SHM = "com.samsung.android.shealthmonitor"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val SPAY_GEAR = "com.samsung.android.samsungpay.gear"
    const val MI_HEALTH = "com.mi.health"
    const val DESKCLOCK = "com.android.deskclock"

    const val LOG_TAG = "WearBridge"

    const val REPO_URL = "https://github.com/799953468/WearBrigde"
    const val RELEASES_URL = "$REPO_URL/releases/latest"
    const val RELEASES_API_URL = "https://api.github.com/repos/799953468/WearBrigde/releases/latest"
    const val RELEASES_ATOM_URL = "$REPO_URL/releases.atom"

    /** All six packages declared in META-INF/xposed/scope.list. */
    val ALL_HOOK_SCOPES: List<String> = listOf(
        PLUGIN,
        SPAY_GEAR,
        SHM,
        SHEALTH,
        MI_HEALTH,
        DESKCLOCK,
    )
}
