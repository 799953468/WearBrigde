package com.alfred.wearbridge.core.live

import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Shared IPC contract between [com.alfred.wearbridge.data.live.LiveUpdatesListenerService],
 * [com.alfred.wearbridge.BridgeReceiver], and [com.alfred.wearbridge.hook.live.WatchNowBarHook].
 */
object LiveBridgeContract {
    /** Companion app -> Watch plugin: push or update an active HyperOS Live Update card. */
    const val ACTION_LIVE_UPDATE_PUSH = "${PackageNames.MODULE}.action.LIVE_UPDATE_PUSH"

    /** Companion app -> Watch plugin: remove a previously bridged Live Update card. */
    const val ACTION_LIVE_UPDATE_REMOVED = "${PackageNames.MODULE}.action.LIVE_UPDATE_REMOVED"

    /** Watch plugin -> Companion app: report Now Bar / Live Updates bridge capability and delivery. */
    const val ACTION_LIVE_BRIDGE_STATUS = "${PackageNames.MODULE}.action.LIVE_BRIDGE_STATUS"

    // Live update payload extras.
    const val EXTRA_LIVE_KEY = "live_key"
    const val EXTRA_SOURCE_PACKAGE = "source_package"
    const val EXTRA_CATEGORY = "category"
    const val EXTRA_SOURCE_KIND = "source_kind"
    const val EXTRA_TITLE = "title"
    const val EXTRA_TEXT = "text"
    const val EXTRA_SUB_TEXT = "sub_text"
    const val EXTRA_SHORT_CRITICAL_TEXT = "short_critical_text"
    const val EXTRA_PROGRESS = "progress"
    const val EXTRA_PROGRESS_MAX = "progress_max"
    const val EXTRA_PROGRESS_INDETERMINATE = "progress_indeterminate"
    const val EXTRA_SHOW_CHRONOMETER = "show_chronometer"
    const val EXTRA_CHRONOMETER_COUNT_DOWN = "chronometer_count_down"
    const val EXTRA_WHEN_MS = "when_ms"
    const val EXTRA_TIMESTAMP_MS = "timestamp_ms"

    // Watch plugin capability / delivery feedback extras.
    const val EXTRA_CAPABILITY = "capability"
    const val EXTRA_NODE_ID = "node_id"
    const val EXTRA_DETAIL = "detail"
    const val EXTRA_DELIVERED = "delivered"

    /**
     * Samsung `NotificationChecker.NOTIFICATION_TAG_WEARABLE_SYNC` tag used by the watch plugin
     * for notifications explicitly intended to bridge to the watch.
     */
    const val LIVE_NOTIFICATION_TAG = "wearable_sync"

    /**
     * Marker extra attached to notifications synthesized by `WatchNowBarHook` inside the plugin.
     * Used BOTH to bypass `NotificationChecker` ongoing-notification drops AND to guarantee
     * `LiveUpdatesListenerService` never re-captures its own bridged cards (zero loop invariant).
     */
    const val EXTRA_WEARBRIDGE_LIVE_BRIDGE = "wearbridge.live_update.bridged"

    /** Verified Wear OS DataLayer path used by Samsung `NowbarMessageSender`. */
    const val WEAR_DATALAYER_NOWBAR_SETTINGS_PATH = "/wcs_extension/sysui/nowbar/settings"

    /** Wear OS DataLayer path used for best-effort structured live-update payloads. */
    const val WEAR_DATALAYER_LIVE_UPDATE_PATH = "/wearbridge/live_update"

    // HyperOS Focus Notification (Super Island) extras.
    const val EXTRA_MIUI_FOCUS_PREFIX = "miui.focus."
    const val EXTRA_MIUI_FOCUS_ENABLE = "miui.focus.enable"
    const val EXTRA_MIUI_FOCUS_PARAM = "miui.focus.param"
    const val EXTRA_MIUI_FOCUS_TICKER = "miui.focus.ticker"

    // Android 16/17 (SDK >= 36) Live Updates / Promoted Ongoing notification constants.
    const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    const val EXTRA_SHORT_CRITICAL_TEXT_ANDROID = "android.shortCriticalText"
    const val FLAG_PROMOTED_ONGOING = 0x40000
}
