package com.alfred.wearbridge.core

import android.app.NotificationManager
import android.content.SharedPreferences

/** 勿扰级别：手表睡眠时手机切到哪种勿扰。 */
enum class DndLevel(val filter: Int, val label: String) {
    PRIORITY(NotificationManager.INTERRUPTION_FILTER_PRIORITY, "仅限优先打扰"),
    ALARMS(NotificationManager.INTERRUPTION_FILTER_ALARMS, "仅限闹钟"),
    NONE(NotificationManager.INTERRUPTION_FILTER_NONE, "完全静音"),
}

/**
 * 功能开关。模块 App 写入，Hook 进程通过 XSharedPreferences 读取。
 * 文件不可读（模块未激活）时全部取默认值，行为与旧版一致。
 */
data class SyncConfig(
    /** 手表睡眠模式 → 手机勿扰。 */
    val sleepToDnd: Boolean = true,
    /** 手表手动开关勿扰 → 手机勿扰。 */
    val watchDndToDnd: Boolean = true,
    /** 手机勿扰 → 手表（需要重启插件才能完全生效/失效）。 */
    val phoneDndToWatch: Boolean = true,
    val dndLevel: DndLevel = DndLevel.PRIORITY,
    /** 关闭勿扰前的防抖延迟。 */
    val offDelayMs: Long = 1500L,
    /** 只关闭由本模块打开、且用户没有改动过的勿扰。 */
    val onlyRestoreOwn: Boolean = true,
    /** 把同步事件上报给模块 App 显示。 */
    val reportEvents: Boolean = true,
) {
    companion object {
        const val PREFS_NAME = "config"

        const val KEY_SLEEP_TO_DND = "sleep_to_dnd"
        const val KEY_WATCH_DND_TO_DND = "watch_dnd_to_dnd"
        const val KEY_PHONE_DND_TO_WATCH = "phone_dnd_to_watch"
        const val KEY_DND_LEVEL = "dnd_level"
        const val KEY_OFF_DELAY_MS = "off_delay_ms"
        const val KEY_ONLY_RESTORE_OWN = "only_restore_own"
        const val KEY_REPORT_EVENTS = "report_events"

        val OFF_DELAY_CHOICES = longArrayOf(0L, 1500L, 3000L, 5000L, 10_000L)

        private val DEFAULT = SyncConfig()

        fun from(p: SharedPreferences) = SyncConfig(
            sleepToDnd = p.getBoolean(KEY_SLEEP_TO_DND, DEFAULT.sleepToDnd),
            watchDndToDnd = p.getBoolean(KEY_WATCH_DND_TO_DND, DEFAULT.watchDndToDnd),
            phoneDndToWatch = p.getBoolean(KEY_PHONE_DND_TO_WATCH, DEFAULT.phoneDndToWatch),
            dndLevel = p.getString(KEY_DND_LEVEL, null)
                ?.let { name -> DndLevel.entries.firstOrNull { it.name == name } }
                ?: DEFAULT.dndLevel,
            offDelayMs = p.getLong(KEY_OFF_DELAY_MS, DEFAULT.offDelayMs).coerceIn(0L, 60_000L),
            onlyRestoreOwn = p.getBoolean(KEY_ONLY_RESTORE_OWN, DEFAULT.onlyRestoreOwn),
            reportEvents = p.getBoolean(KEY_REPORT_EVENTS, DEFAULT.reportEvents),
        )
    }

    fun writeTo(editor: SharedPreferences.Editor): SharedPreferences.Editor = editor
        .putBoolean(KEY_SLEEP_TO_DND, sleepToDnd)
        .putBoolean(KEY_WATCH_DND_TO_DND, watchDndToDnd)
        .putBoolean(KEY_PHONE_DND_TO_WATCH, phoneDndToWatch)
        .putString(KEY_DND_LEVEL, dndLevel.name)
        .putLong(KEY_OFF_DELAY_MS, offDelayMs)
        .putBoolean(KEY_ONLY_RESTORE_OWN, onlyRestoreOwn)
        .putBoolean(KEY_REPORT_EVENTS, reportEvents)
}
