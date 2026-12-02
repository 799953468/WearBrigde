package com.alfred.wearbridge.core

/** Package names and cross-process conventions shared by Hook processes and the module app. */
object Pkg {
    /** This module's applicationId (see app/build.gradle.kts). */
    const val MODULE = "cn.com.nameidi.wearbridge"

    /** Java package of this app's own classes; the source tree keeps the original namespace. */
    const val MODULE_CLASS = "com.alfred.wearbridge"

    /** Galaxy Wearable's background plugin (no launcher icon); most hooks run inside it. */
    const val PLUGIN = "com.samsung.wearable.watchuniteplugin"
    const val WEARABLE = "com.samsung.android.app.watchmanager"
    const val SHM = "com.samsung.android.shealthmonitor"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val SPAY_GEAR = "com.samsung.android.samsungpay.gear"
    const val MI_HEALTH = "com.mi.health"
}

object Actions {
    /** When the plugin process lacks DND access, the module app toggles DND instead. */
    const val SLEEP_CHANGED = "${Pkg.MODULE}.ACTION_SLEEP_CHANGED"

    /** Events reported by Hook processes; the module app records them as "recent events". */
    const val EVENT = "${Pkg.MODULE}.ACTION_EVENT"

    const val EXTRA_SLEEPING = "sleeping"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_TIME = "time"

    /** Used for sync status reporting ([StatusKind]). */
    const val EXTRA_KIND = "kind"
    const val EXTRA_BEDTIME = "bedtime"
    const val EXTRA_WATCH_DND = "watch_dnd"
    const val EXTRA_RESULT = "result"
    const val EXTRA_VIA_APP = "via_app"
    const val EXTRA_VERSION = "version"
}

/** Sync status kinds reported by Hook processes; the module app uses them to update the home page status. */
enum class StatusKind {
    /** Hooks installed in the plugin process. */
    HOOK_LOADED,

    /** Raw watch sleep/DND state changed. */
    WATCH_STATE,

    /** Watch → phone: result of one DND toggle. */
    WATCH_TO_PHONE,

    /** Phone → watch: one DND push. */
    PHONE_TO_WATCH,
}

const val LOG_TAG = "WearBridge"
