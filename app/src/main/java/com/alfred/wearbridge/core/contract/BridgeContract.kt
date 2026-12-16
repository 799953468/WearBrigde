package com.alfred.wearbridge.core.contract

/** Explicit broadcast actions and extras between hooked processes and BridgeReceiver. */
object BridgeActions {
    /** Fallback DND toggle when the watch plugin process lacks notification policy access. */
    const val SLEEP_CHANGED = "${PackageNames.MODULE}.ACTION_SLEEP_CHANGED"

    /** Status and event reporting from hook processes to the companion app. */
    const val EVENT = "${PackageNames.MODULE}.ACTION_EVENT"

    const val EXTRA_SLEEPING = "sleeping"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_TIME = "time"

    const val EXTRA_KIND = "kind"
    const val EXTRA_BEDTIME = "bedtime"
    const val EXTRA_WATCH_DND = "watch_dnd"
    const val EXTRA_RESULT = "result"
    const val EXTRA_VIA_APP = "via_app"
    const val EXTRA_VERSION = "version"
}

/** Sync status event kinds reported by hook processes. */
enum class StatusKind {
    /** Hooks installed in the watch plugin process. */
    HOOK_LOADED,

    /** Raw watch bedtime / watch DND channel state changed. */
    WATCH_STATE,

    /** Watch -> phone: result of one DND transition. */
    WATCH_TO_PHONE,

    /** Phone -> watch: one reverse DND push. */
    PHONE_TO_WATCH,

    /** Watch -> phone: alarm dismiss, snooze, edit, or delete from watch. */
    ALARM_WATCH_TO_PHONE,

    /** Phone -> watch: alarm list sync or ringing alert push to watch. */
    ALARM_PHONE_TO_WATCH,
    ;

    companion object {
        fun fromName(name: String?): StatusKind? =
            name?.let { target -> entries.firstOrNull { it.name == target } }
    }
}

/** Structured sync direction for event logs and 7-day trend metrics. */
enum class SyncDirection {
    WATCH_TO_PHONE,
    PHONE_TO_WATCH,
    SYSTEM,
    ;

    companion object {
        fun fromName(name: String?): SyncDirection? =
            name?.let { target -> entries.firstOrNull { it.name == target } }

        fun fromStatusKind(kind: StatusKind?): SyncDirection = when (kind) {
            StatusKind.WATCH_TO_PHONE, StatusKind.ALARM_WATCH_TO_PHONE -> WATCH_TO_PHONE
            StatusKind.PHONE_TO_WATCH, StatusKind.ALARM_PHONE_TO_WATCH -> PHONE_TO_WATCH
            StatusKind.HOOK_LOADED, StatusKind.WATCH_STATE, null -> SYSTEM
        }
    }
}

/** Tri-state integer encoding for broadcast extras (-1 unknown, 0 off, 1 on). */
object TriState {
    const val UNKNOWN = -1
    const val OFF = 0
    const val ON = 1

    fun encode(value: Boolean?): Int = when (value) {
        null -> UNKNOWN
        true -> ON
        false -> OFF
    }

    fun decode(value: Int): Boolean? = when (value) {
        ON -> true
        OFF -> false
        else -> null
    }
}
