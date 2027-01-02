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
    const val WATCH_MANAGER = WEARABLE
    const val SAMSUNG_ACCESSORY = "com.samsung.accessory"
    const val SHM = "com.samsung.android.shealthmonitor"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val SPAY_GEAR = "com.samsung.android.samsungpay.gear"
    const val MI_HEALTH = "com.mi.health"
    const val DESKCLOCK = "com.android.deskclock"
    const val BLUETOOTH = "com.android.bluetooth"
    const val GOOGLE_BLUETOOTH = "com.google.android.bluetooth"
    const val CAMERA = "com.android.camera"
    const val COLOROS_CAMERA = "com.oplus.camera"
    const val GOOGLE_CAMERA = "com.google.android.GoogleCamera"
    const val SOUND_RECORDER = "com.android.soundrecorder"
    const val COLOROS_SOUND_RECORDER = "com.coloros.soundrecorder"
    const val FLYME_SOUND_RECORDER = "com.meizu.media.recorder"
    const val VIVO_SOUND_RECORDER = "com.android.bbksoundrecorder"
    const val PIXEL_RECORDER = "com.google.android.apps.recorder"
    const val HEALTH_CONNECT = "com.google.android.apps.healthdata"
    const val CALENDAR = "com.android.calendar"
    const val GMS = "com.google.android.gms"
    const val VOICENOTE = "com.sec.android.app.voicenote"
    const val MILINK_SERVICE = "com.milink.service"

    val BLUETOOTH_PACKAGES: List<String> = listOf(
        BLUETOOTH,
        GOOGLE_BLUETOOTH,
    )

    fun isBluetoothPackage(packageName: String): Boolean = packageName in BLUETOOTH_PACKAGES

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

    /** All 12 packages declared in META-INF/xposed/scope.list. */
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
        GOOGLE_BLUETOOTH,
    )

    /**
     * All phone-side packages inspected for installation, version range, or platform capability
     * detection (the 12 LSPosed hook scope packages plus non-hooked companion/system packages).
     */
    val ALL_INSPECTED_PACKAGES: List<String> = ALL_HOOK_SCOPES + listOf(
        WEARABLE,
        SAMSUNG_ACCESSORY,
        GMS,
        CAMERA,
        COLOROS_CAMERA,
        GOOGLE_CAMERA,
        SOUND_RECORDER,
        COLOROS_SOUND_RECORDER,
        FLYME_SOUND_RECORDER,
        VIVO_SOUND_RECORDER,
        PIXEL_RECORDER,
        HEALTH_CONNECT,
        CALENDAR,
        MILINK_SERVICE,
    )
}
