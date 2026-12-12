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
}
