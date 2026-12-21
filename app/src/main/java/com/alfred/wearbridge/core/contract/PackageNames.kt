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
    const val PLUGIN_WATCH7 = "com.samsung.wearable.watch7plugin"

    /**
     * Per-model plugin generation shipped with the Galaxy Watch6. Same codebase as
     * [PLUGIN] (only the release flavor differs), so every hook target exists in it and
     * [PLUGIN_PACKAGES]-gated hooks accept it automatically.
     */
    const val PLUGIN_WATCH6 = "com.samsung.wearable.watch6plugin"

    /**
     * Per-model plugin generation shipped with Galaxy Watch5 / Watch5 Pro (`WearOS_heartRelease`).
     * Shares the same internal `waterplugin`/`companionservice`/`companionapps` codebase as
     * [PLUGIN], so every [PLUGIN_PACKAGES]-gated hook and DexKit catalog unit applies directly.
     */
    const val HEART_PLUGIN = "com.samsung.android.heartplugin"
    const val WATER_PLUGIN = "com.samsung.android.waterplugin"
    val PLUGIN_PACKAGES: List<String> = listOf(
        PLUGIN,
        PLUGIN_WATCH7,
        PLUGIN_WATCH6,
        HEART_PLUGIN,
        WATER_PLUGIN,
    )
    fun isWatchPlugin(packageName: String): Boolean = packageName in PLUGIN_PACKAGES
    const val WEARABLE = "com.samsung.android.app.watchmanager"
    const val SAMSUNG_ACCESSORY = "com.samsung.accessory"
    const val SHM = "com.samsung.android.shealthmonitor"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val SPAY_GEAR = "com.samsung.android.samsungpay.gear"
    const val MI_HEALTH = "com.mi.health"
    const val DESKCLOCK = "com.android.deskclock"
    const val BLUETOOTH = "com.android.bluetooth"
    const val MILINK_SERVICE = "com.milink.service"

    const val LOG_TAG = "WearBridge"

    const val REPO_URL = "https://github.com/799953468/WearBrigde"
    const val RELEASES_URL = "$REPO_URL/releases/latest"
    const val RELEASES_API_URL = "https://api.github.com/repos/799953468/WearBrigde/releases/latest"
    const val RELEASES_ATOM_URL = "$REPO_URL/releases.atom"

    const val WATCH_PLUGIN_REPO_URL = "https://github.com/799953468/WearDirtyFrag-Release"
    const val WATCH_PLUGIN_RELEASES_URL = "$WATCH_PLUGIN_REPO_URL/releases"
    const val WATCH_PLUGIN_RELEASES_API_URL =
        "https://api.github.com/repos/799953468/WearDirtyFrag-Release/releases?per_page=20"
    const val WATCH_PLUGIN_RELEASES_ATOM_URL = "$WATCH_PLUGIN_REPO_URL/releases.atom"

    /** All packages declared in META-INF/xposed/scope.list. */
    val ALL_HOOK_SCOPES: List<String> = listOf(
        PLUGIN,
        PLUGIN_WATCH7,
        PLUGIN_WATCH6,
        HEART_PLUGIN,
        WATER_PLUGIN,
        SPAY_GEAR,
        SHM,
        SHEALTH,
        MI_HEALTH,
        DESKCLOCK,
        BLUETOOTH,
    )
}
