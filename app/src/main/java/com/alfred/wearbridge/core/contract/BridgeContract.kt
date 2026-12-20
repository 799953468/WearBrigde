package com.alfred.wearbridge.core.contract

/** Explicit broadcast actions and extras between hooked processes and BridgeReceiver. */
object BridgeActions {
    /** Fallback DND toggle when the watch plugin process lacks notification policy access. */
    const val SLEEP_CHANGED = "${PackageNames.MODULE}.ACTION_SLEEP_CHANGED"

    /** Status and event reporting from hook processes to the companion app. */
    const val EVENT = "${PackageNames.MODULE}.ACTION_EVENT"

    /** Watch battery, charging, PSM, and connection telemetry update from watch plugin. */
    const val WATCH_TELEMETRY = "${PackageNames.MODULE}.ACTION_WATCH_TELEMETRY"

    /** Watch live wearing state and wrist-detection status update from watch plugin. */
    const val WATCH_WEARING_CHANGED = "${PackageNames.MODULE}.ACTION_WATCH_WEARING_CHANGED"

    /** Watch theater mode on/off signal from SettingsWearableListenerService. */
    const val WATCH_THEATER_MODE = "${PackageNames.MODULE}.ACTION_WATCH_THEATER_MODE"

    /** Watch disconnection alert message from SettingsWearableListenerService. */
    const val WATCH_DISCONNECT_ALERT = "${PackageNames.MODULE}.ACTION_WATCH_DISCONNECT_ALERT"

    /** Companion app -> watch plugin broadcast carrying Samsung Wi-Fi sync JSON payload. */
    const val WIFI_SYNC_PUSH = "${PackageNames.MODULE}.ACTION_WIFI_SYNC_PUSH"

    /** Watch plugin -> companion app broadcast reporting Wi-Fi sync delivery outcome. */
    const val WIFI_SYNC_RESULT = "${PackageNames.MODULE}.ACTION_WIFI_SYNC_RESULT"

    /** Companion app -> watch plugin broadcast requesting local APK push to the watch. */
    const val WATCH_APK_PUSH = "${PackageNames.MODULE}.ACTION_WATCH_APK_PUSH"

    /** Watch plugin -> companion app broadcast reporting watch APK push progress or outcome. */
    const val WATCH_APK_INSTALL_RESULT = "${PackageNames.MODULE}.ACTION_WATCH_APK_INSTALL_RESULT"

    /** Companion app / watch plugin -> `com.android.bluetooth` hook broadcast to announce watch battery. */
    const val BLUETOOTH_BATTERY_PUBLISH = "${PackageNames.MODULE}.ACTION_BLUETOOTH_BATTERY_PUBLISH"

    /** Hooked process -> companion app broadcast reporting install summary, runtime faults, or cache miss. */
    const val HOOK_COMPAT_REPORT = "${PackageNames.MODULE}.ACTION_HOOK_COMPAT_REPORT"

    const val EXTRA_SLEEPING = "sleeping"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_TIME = "time"

    const val EXTRA_KIND = "kind"
    const val EXTRA_BEDTIME = "bedtime"
    const val EXTRA_WATCH_DND = "watch_dnd"
    const val EXTRA_RESULT = "result"
    const val EXTRA_VIA_APP = "via_app"
    const val EXTRA_VERSION = "version"

    // Watch battery / charging / connection telemetry extras.
    const val EXTRA_BATTERY_LEVEL = "battery_level"
    const val EXTRA_CHARGING_STATE = "charging_state"
    const val EXTRA_REMAINING_TIME_MS = "remaining_time_ms"
    const val EXTRA_REMAINING_TIME_PSM_MS = "remaining_time_psm_ms"
    const val EXTRA_IS_PSM = "is_psm"
    const val EXTRA_IS_PROTECTED_FULL = "is_protected_full"
    const val EXTRA_CONNECTION_TYPE = "connection_type"
    const val EXTRA_DEVICE_ID = "device_id"
    const val EXTRA_DEVICE_NAME = "device_name"
    const val EXTRA_NODE_ID = "node_id"
    const val EXTRA_SOURCE = "source"
    const val EXTRA_CHARGING = "charging"
    const val EXTRA_CONNECTED = "connected"

    // Watch wearing state & theater mode extras.
    const val EXTRA_WEARING = "wearing"
    const val EXTRA_WRIST_DETECTION_ENABLED = "wrist_detection_enabled"
    const val EXTRA_THEATER_MODE = "theater_mode"

    // Wi-Fi config sync extras (EXTRA_WIFI_PAYLOAD_JSON contains credentials; NEVER log it).
    const val EXTRA_WIFI_PAYLOAD_JSON = "wifi_payload_json"
    const val EXTRA_WIFI_NETWORK_COUNT = "wifi_network_count"
    const val EXTRA_WIFI_FORCE = "wifi_force"
    const val EXTRA_WIFI_SUCCESS = "wifi_success"
    const val EXTRA_WIFI_TARGET_COUNT = "wifi_target_count"

    // Watch APK push extras.
    const val EXTRA_APK_URI = "apk_uri"
    const val EXTRA_APK_FILE_NAME = "apk_file_name"
    const val EXTRA_APK_APP_NAME = "apk_app_name"
    const val EXTRA_APK_PACKAGE_NAME = "apk_package_name"
    const val EXTRA_APK_PREFER_WIFI_DIRECT = "apk_prefer_wifi_direct"
    const val EXTRA_APK_PUSH_ID = "apk_push_id"
    const val EXTRA_APK_STAGE = "apk_stage"
    const val EXTRA_APK_TRANSPORT = "apk_transport"
    const val EXTRA_APK_SUCCESS = "apk_success"

    // Hook compatibility & scanner telemetry uplink extras (ACTION_HOOK_COMPAT_REPORT).
    const val EXTRA_COMPAT_REPORT_TYPE = "extra_report_type"
    const val EXTRA_COMPAT_PACKAGE_NAME = "extra_package_name"
    const val EXTRA_COMPAT_PROCESS_NAME = "extra_process_name"
    const val EXTRA_COMPAT_FAST_KEY = "extra_fast_key"
    const val EXTRA_COMPAT_VERSION_CODE = "extra_version_code"
    const val EXTRA_COMPAT_TIMESTAMP_MS = "extra_timestamp_ms"
    const val EXTRA_COMPAT_PAYLOAD_JSON = "extra_payload_json"
}

/**
 * Standard implicit automation broadcasts (Tasker, MacroDroid, Automate, etc.) emitted by the
 * companion app when watch telemetry or mode transitions occur.
 */
object AutomationActions {
    const val WATCH_EVENT = "${PackageNames.MODULE}.event.WATCH_EVENT"
    const val THEATER_MODE_CHANGED = "${PackageNames.MODULE}.event.THEATER_MODE_CHANGED"
    const val SLEEP_STATE_CHANGED = "${PackageNames.MODULE}.event.SLEEP_STATE_CHANGED"
    const val WEARING_STATE_CHANGED = "${PackageNames.MODULE}.event.WEARING_STATE_CHANGED"
    const val WATCH_DISCONNECTED = "${PackageNames.MODULE}.event.WATCH_DISCONNECTED"
    const val WATCH_CONNECTED = "${PackageNames.MODULE}.event.WATCH_CONNECTED"
    const val WATCH_BATTERY_FULL = "${PackageNames.MODULE}.event.WATCH_BATTERY_FULL"
    const val WATCH_PSM_CHANGED = "${PackageNames.MODULE}.event.WATCH_PSM_CHANGED"

    const val EXTRA_EVENT_TYPE = "event_type"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_BATTERY_LEVEL = "battery_level"
    const val EXTRA_PROTECTED_FULL = "protected_full"
    const val EXTRA_CONNECTION_TYPE = "connection_type"
    const val EXTRA_TIMESTAMP = "timestamp"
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
