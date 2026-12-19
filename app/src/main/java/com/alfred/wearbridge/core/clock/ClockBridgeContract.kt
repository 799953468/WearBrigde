package com.alfred.wearbridge.core.clock

import com.alfred.wearbridge.core.contract.AlarmBridgeContract
import com.alfred.wearbridge.core.contract.PackageNames

/**
 * IPC and configuration contract for Timer Bidirectional Sync, World Clock Sync,
 * and Calendar Enhancement between Xiaomi DeskClock (`com.android.deskclock`) and
 * Samsung Watch plugins (`watchuniteplugin` / `watch7plugin` / `waterplugin`).
 *
 * Uses DeskClock's exported `AdditionProvider` (`content://com.android.deskclock.additionProvider`)
 * with a dedicated [METHOD_PREFIX] that does not overlap with [AlarmBridgeContract.METHOD_PREFIX].
 */
object ClockBridgeContract {
    /** Exported DeskClock ContentProvider URI reused for headless Binder IPC. */
    const val DESKCLOCK_BRIDGE_URI = AlarmBridgeContract.DESKCLOCK_BRIDGE_URI

    /** Distinct method prefix so `DeskClockAlarmHook` and `DeskClockTimerHook` never collide. */
    const val METHOD_PREFIX = "__wearbridge_clock_"
    const val METHOD_TIMER_DISMISS = "${METHOD_PREFIX}timer_dismiss__"
    const val METHOD_TIMER_RESTART = "${METHOD_PREFIX}timer_restart__"
    const val METHOD_TIMER_PAUSE = "${METHOD_PREFIX}timer_pause__"
    const val METHOD_TIMER_RESUME = "${METHOD_PREFIX}timer_resume__"
    const val METHOD_TIMER_CANCEL = "${METHOD_PREFIX}timer_cancel__"
    const val METHOD_TIMER_STATE = "${METHOD_PREFIX}timer_state__"
    const val METHOD_WORLDCLOCK_LIST = "${METHOD_PREFIX}worldclock_list__"

    /** Remote preference keys coordinated with `SyncConfig`. */
    const val KEY_TIMER_SYNC_ENABLED = "timer_sync_enabled"
    const val KEY_WORLD_CLOCK_SYNC_ENABLED = "world_clock_sync_enabled"
    const val KEY_CALENDAR_ENHANCE_ENABLED = "calendar_enhance_enabled"

    /** DeskClock -> Watch plugin broadcasts for timer lifecycle and alert sync. */
    const val ACTION_TIMER_STATE_CHANGED = "${PackageNames.MODULE}.ACTION_TIMER_STATE_CHANGED"
    const val ACTION_TIMER_ALERT_STARTED = "${PackageNames.MODULE}.ACTION_TIMER_ALERT_STARTED"
    const val ACTION_TIMER_ALERT_STOPPED = "${PackageNames.MODULE}.ACTION_TIMER_ALERT_STOPPED"
    const val ACTION_TIMER_ALERT_MUTED = "${PackageNames.MODULE}.ACTION_TIMER_ALERT_MUTED"

    /** Watch notification action -> Watch plugin internal broadcast for remote timer controls. */
    const val ACTION_WATCH_TIMER_CONTROL = "${PackageNames.MODULE}.ACTION_WATCH_TIMER_CONTROL"

    /** DeskClock / companion -> Watch plugin broadcasts for world clock city sync. */
    const val ACTION_WORLDCLOCK_LIST_CHANGED = "${PackageNames.MODULE}.ACTION_WORLDCLOCK_LIST_CHANGED"
    const val ACTION_WORLDCLOCK_SYNC_NOW = "${PackageNames.MODULE}.ACTION_WORLDCLOCK_SYNC_NOW"

    const val EXTRA_TIMER_JSON = "timer_json"
    const val EXTRA_WORLDCLOCKS_JSON = "worldclocks_json"
    const val EXTRA_DURATION_MS = "duration_ms"
    const val EXTRA_LABEL = "label"
    const val EXTRA_REASON = "reason"
    const val EXTRA_OK = "ok"
    const val EXTRA_ERROR = "error"
    const val EXTRA_TIMER_CONTROL_CMD = "timer_control_cmd"

    const val CMD_TIMER_PAUSE = "pause"
    const val CMD_TIMER_RESUME = "resume"
    const val CMD_TIMER_CANCEL = "cancel"

    /**
     * Marker extra attached to live countdown notifications posted by `WatchTimerHook`.
     * Allows `:persist` bridge hooks to pass them through when `timer_sync_enabled` is on.
     */
    const val EXTRA_WEARBRIDGE_TIMER_LIVE = "wearbridge.timer_live.bridged"

    /**
     * Samsung `NotificationChecker.NOTIFICATION_TAG_WEARABLE_SYNC` tag used by the watch plugin
     * for notifications explicitly intended to bridge to the watch.
     */
    const val TIMER_NOTIFICATION_TAG = "wearable_sync"

    /** Android 16+ promoted ongoing extra & flag so Wear OS promotes timer cards into live ongoing chips. */
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    const val FLAG_PROMOTED_ONGOING = 0x40000

    /** Verified Wear OS DataLayer path used by Samsung `NowbarMessageSender`. */
    const val WEAR_DATALAYER_NOWBAR_SETTINGS_PATH = "/wcs_extension/sysui/nowbar/settings"

    /**
     * Spoofed Samsung Clock versionCode for WorldClock `ClockPackageInfo`.
     * Above `1201021000` (enables full world clock sync) and below `1255016100`
     * (uses standard add/manage city hooks that we redirect to Xiaomi DeskClock).
     */
    const val SPOOFED_WORLDCLOCK_VERSION_CODE = 1210000000
    const val SPOOFED_WORLDCLOCK_LONG_VERSION_CODE = 1210000000L
}
