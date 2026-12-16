package com.alfred.wearbridge.core.contract

/**
 * IPC contract shared between `com.android.deskclock` (DeskClockAlarmHook),
 * `com.samsung.wearable.watchuniteplugin` (WatchAlarmHook), and the companion app.
 *
 * - Synchronous commands from Watch plugin -> DeskClock travel over `ContentResolver.call()`
 *   against DeskClock's exported `AdditionProvider` (auto-wakes DeskClock when cold).
 * - Asynchronous notifications from DeskClock -> Watch plugin and manual sync triggers from the
 *   companion app travel as explicit package broadcasts to `PackageNames.PLUGIN`.
 */
object AlarmBridgeContract {
    /** Exported DeskClock ContentProvider authority used for headless Binder IPC. */
    const val DESKCLOCK_BRIDGE_AUTHORITY = "com.android.deskclock.additionProvider"
    const val DESKCLOCK_BRIDGE_URI = "content://$DESKCLOCK_BRIDGE_AUTHORITY"

    const val METHOD_PREFIX = "__wearbridge_alarm_"
    const val METHOD_LIST = "${METHOD_PREFIX}list__"
    const val METHOD_GET = "${METHOD_PREFIX}get__"
    const val METHOD_UPDATE = "${METHOD_PREFIX}update__"
    const val METHOD_DELETE = "${METHOD_PREFIX}delete__"
    const val METHOD_DISMISS = "${METHOD_PREFIX}dismiss__"
    const val METHOD_SNOOZE = "${METHOD_PREFIX}snooze__"

    /** DeskClock -> Watch plugin: alarm table changed (insert/update/delete). */
    const val ACTION_ALARM_LIST_CHANGED = "${PackageNames.MODULE}.ACTION_ALARM_LIST_CHANGED"

    /** DeskClock -> Watch plugin: phone alarm started ringing. */
    const val ACTION_ALARM_ALERT_STARTED = "${PackageNames.MODULE}.ACTION_ALARM_ALERT_STARTED"

    /** DeskClock -> Watch plugin: phone alarm stopped ringing (dismissed/snoozed/timeout). */
    const val ACTION_ALARM_ALERT_STOPPED = "${PackageNames.MODULE}.ACTION_ALARM_ALERT_STOPPED"

    /** Companion app -> Watch plugin: user requested an immediate full alarm sync. */
    const val ACTION_ALARM_SYNC_NOW = "${PackageNames.MODULE}.ACTION_ALARM_SYNC_NOW"

    const val EXTRA_ALARMS_JSON = "alarms_json"
    const val EXTRA_ALARM_JSON = "alarm_json"
    const val EXTRA_ALARM_ID = "alarm_id"
    const val EXTRA_HOUR = "hour"
    const val EXTRA_MINUTES = "minutes"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_OK = "ok"
    const val EXTRA_ERROR = "error"
    const val EXTRA_REASON = "reason"

    /**
     * Spoofed Samsung Clock versionCode sent in `/c_alarm/clockpackage_info`.
     * Intentionally below `MIN_MULTI_BED_TIME_SUPPORTED_VERSION` (1220021000) and
     * `MIN_ALARM_GROUPS_IN_WATCH_SUPPORTED_VERSION` (1250010000) so the watch uses the core
     * `AlarmItemModel` schema without requiring Samsung Routines or alarm groups.
     */
    const val SPOOFED_CLOCK_VERSION_CODE = 1210000000
    const val SPOOFED_CLOCK_LONG_VERSION_CODE = 1210000000L
}
