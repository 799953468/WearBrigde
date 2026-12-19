package com.alfred.wearbridge.core.contract

/**
 * IPC actions, file paths, and identifiers for the Samsung Health -> Mi Health sync pipeline.
 *
 * Legacy action names and `watchsleepdnd/` directories are intentionally preserved so existing
 * incremental import watermarks (`state.json`) and dumps remain compatible across upgrades.
 */
object HealthBridgeContract {
    const val ACTION_DUMP = "com.alfred.watchsleepdnd.ACTION_DUMP_SHEALTH"
    const val ACTION_IMPORT = "com.alfred.watchsleepdnd.ACTION_IMPORT_MIHEALTH"
    const val ACTION_SUMMARY_POKE = "com.alfred.watchsleepdnd.ACTION_SUMMARY_POKE"

    const val SHEALTH_MAIN_ACTIVITY =
        "${PackageNames.SHEALTH}/com.samsung.android.app.shealth.home.HomeMainActivity"
    const val SHEALTH_SECURE_DB = "SecureHealthData.db"

    const val DIR_NAME = "watchsleepdnd"
    const val DUMP_SUBDIR = "$DIR_NAME/dump"
    const val DUMP_STAGING_SUBDIR = "$DIR_NAME/dump_staging"

    const val SHEALTH_DUMP_DIR = "/data/data/${PackageNames.SHEALTH}/files/$DUMP_SUBDIR"
    const val SHEALTH_PUBLIC_DIR = "/sdcard/Android/data/${PackageNames.SHEALTH}/files/$DIR_NAME"

    const val MI_WORK_DIR = "/data/data/${PackageNames.MI_HEALTH}/files/$DIR_NAME"
    const val MI_QUEUE_REL_PATH = "$DIR_NAME/queue.json"
    const val MI_RESULT_REL_PATH = "$DIR_NAME/result.json"
    const val MI_STATE_REL_PATH = "$DIR_NAME/state.json"
    const val MI_RESULT_ABS_PATH = "$MI_WORK_DIR/result.json"

    const val QUEUE_FILE_NAME = "mihealth_queue.json"
    const val QUEUE_STATS_FILE_NAME = "queue_stats.json"
    const val META_FILE_NAME = "meta.json"
    const val SCHEMA_FILE_NAME = "schema.sql"
    const val TABLES_FILE_NAME = "tables.txt"
    const val ERRORS_FILE_NAME = "errors.txt"
    const val DONE_FILE_NAME = "done"

    const val SOURCE_ID = "samsung_health"
    const val DEVICE_SID = "samsung_watch"

    /** Active stage algorithm version; bumping triggers Mi Health to purge and re-import stages. */
    const val STAGE_SCHEME = 2

    // --- Headless background auto-sync ---

    const val SHEALTH_REMOTE_PROCESS = "${PackageNames.SHEALTH}:remote"
    const val MI_DEVICE_PROCESS = "${PackageNames.MI_HEALTH}:device"

    const val SHEALTH_SLEEP_PROVIDER_URI = "content://com.sec.android.app.shealth.sleepprovider"
    const val METHOD_DUMP = "__wearbridge_dump__"
    const val DUMP_MODE_QUEUE = "queue"
    const val DUMP_MODE_FULL = "full"

    const val MI_MAIN_PROVIDER_URI = "content://com.mi.health.provider.main"
    const val METHOD_IMPORT = "__wearbridge_import__"

    // --- HyperOS Converged Device Control Center (via com.mi.health:device) ---

    const val METHOD_DEVICE_CENTER_SYNC = "__wearbridge_device_center__"
    const val ACTION_DEVICE_CENTER_SYNC = "${PackageNames.MODULE}.ACTION_DEVICE_CENTER_SYNC"
    const val DEVICE_CENTER_ID_PREFIX = "wearbridge_watch_"
    const val EXTRA_DC_REMOVE = "dc_remove"
    const val EXTRA_DC_DEVICE_ID = "dc_device_id"
    const val EXTRA_DC_TITLE = "dc_title"
    const val EXTRA_DC_TITLE_B64 = "dc_title_b64"
    const val EXTRA_DC_MAC = "dc_mac"
    const val EXTRA_DC_BATTERY = "dc_battery"
    const val EXTRA_DC_CHARGING = "dc_charging"
    const val EXTRA_DC_CONNECTED = "dc_connected"

    const val BUNDLE_OK = "ok"
    const val BUNDLE_STATUS = "status"
    const val BUNDLE_DUMPED_AT = "dumped_at"
    const val BUNDLE_QUEUE_BYTES = "queue_bytes"
    const val BUNDLE_RECORD_COUNT = "record_count"
    const val BUNDLE_ERROR = "error"

    const val STATUS_OK = "ok"
    const val STATUS_STARTED = "started"
    const val STATUS_BUSY = "busy"
    const val STATUS_KEY_LOCKED = "key_locked_needs_ui"
    const val STATUS_ERROR = "error"

    const val ACTION_HEALTH_DUMP_READY = "${PackageNames.MODULE}.ACTION_HEALTH_DUMP_READY"
    const val EXTRA_DUMPED_AT = "dumped_at"
    const val EXTRA_QUEUE_BYTES = "queue_bytes"
    const val EXTRA_RECORD_COUNT = "record_count"
    const val EXTRA_AUTO = "auto"
    const val EXTRA_DUMP_MODE = "dump_mode"

    val TRACKED_SHEALTH_TYPES: Set<String> = setOf(
        "com.samsung.health.sleep",
        "com.samsung.health.sleep_stage",
        "com.samsung.health.heart_rate",
        "com.samsung.health.oxygen_saturation",
        "com.samsung.health.step_count",
        "com.samsung.health.respiratory_rate",
        "com.samsung.health.hrv",
        "com.samsung.shealth.stress",
        "com.samsung.shealth.activity.day_summary",
        "com.samsung.health.exercise",
        "com.samsung.health.weight",
        "com.samsung.health.blood_pressure",
        "com.samsung.health.skin_temperature",
        "com.samsung.health.floors_climbed",
        "com.samsung.shealth.calories_burned",
        "com.samsung.shealth.vitals.daily",
        "com.samsung.shealth.training_load.daily",
        "com.samsung.shealth.vitality_score",
        "com.samsung.shealth.vitality.nap_data",
        "com.samsung.shealth.alerted_stress",
        "com.samsung.shealth.alerted_heart_rate",
        "com.samsung.health.ihrn",
    )

    const val AUTO_DUMP_DEBOUNCE_MS = 45_000L
    const val AUTO_DUMP_COOLDOWN_MS = 120_000L
}
