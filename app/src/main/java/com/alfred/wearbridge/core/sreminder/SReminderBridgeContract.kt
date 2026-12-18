package com.alfred.wearbridge.core.sreminder

import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Shared IPC contract between WearBridge companion app (`LiveUpdatesListenerService` /
 * `SReminderBridgeStore` / `BridgeReceiver`) and the LSPosed hook running inside Samsung
 * Assistant CN (`com.samsung.android.app.sreminder`).
 */
object SReminderBridgeContract {
    /** WearBridge -> SReminder hook: replace/push current HyperOS snapshot for a feature. */
    const val ACTION_SYNC_PUSH = "${PackageNames.MODULE}.action.SREMINDER_SYNC_PUSH"

    /** WearBridge -> SReminder hook: remove a specific injected key from a feature. */
    const val ACTION_SYNC_REMOVE = "${PackageNames.MODULE}.action.SREMINDER_SYNC_REMOVE"

    /** WearBridge -> SReminder hook: trigger immediate reconnect + resync of all 4 features. */
    const val ACTION_TRIGGER_SYNC = "${PackageNames.MODULE}.action.SREMINDER_TRIGGER_SYNC"

    /** SReminder hook -> WearBridge (`BridgeReceiver`): report connection & sync telemetry. */
    const val ACTION_STATUS_REPORT = "${PackageNames.MODULE}.action.SREMINDER_STATUS"

    /** Samsung Assistant CN native wearable sync feature names (`co.a` / `eo.a`). */
    const val FEATURE_EXPRESS = "wearable_pkg_tracking"
    const val FEATURE_TRAIN = "wearable_train"
    const val FEATURE_FLIGHT = "wearable_flight"
    const val FEATURE_TAXI = "wearable_taxi"

    val ALL_FEATURES: List<String> = listOf(
        FEATURE_EXPRESS,
        FEATURE_TRAIN,
        FEATURE_FLIGHT,
        FEATURE_TAXI,
    )

    // Broadcast extras
    const val EXTRA_FEATURE = "feature"
    const val EXTRA_ITEMS_JSON = "items_json"
    const val EXTRA_ITEM_KEY = "item_key"
    const val EXTRA_WATCH_CONNECTED = "watch_connected"
    const val EXTRA_NODE_ID = "node_id"
    const val EXTRA_NODE_NAME = "node_name"
    const val EXTRA_EXPRESS_COUNT = "express_count"
    const val EXTRA_TRAIN_COUNT = "train_count"
    const val EXTRA_FLIGHT_COUNT = "flight_count"
    const val EXTRA_TAXI_COUNT = "taxi_count"
    const val EXTRA_DETAIL = "detail"
    const val EXTRA_TIMESTAMP_MS = "timestamp_ms"

    /** Samsung `PkgTrackInfo` status codes accepted by watch `com.samsung.android.app.sreminder`. */
    const val PKG_STATUS_ORDERED = 2
    const val PKG_STATUS_IN_TRANSIT = 3
    const val PKG_STATUS_DELIVERING = 4
    const val PKG_STATUS_PICKUP_READY = 5
    const val PKG_STATUS_SIGNED = 6
}
