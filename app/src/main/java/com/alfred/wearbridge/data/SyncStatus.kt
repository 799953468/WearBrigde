package com.alfred.wearbridge.data

import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.text.format.DateUtils
import com.alfred.wearbridge.core.Actions
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.StatusKind
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * 首页「同步状态」：由 Hook 进程上报（[StatusKind]），保存在模块 App 私有目录。
 * 时间为 0 表示还没有记录。
 */
data class SyncStatus(
    /** 插件 Hook 最近一次加载的时间和插件版本。 */
    val hookLoadedAt: Long = 0,
    val pluginVersion: String? = null,

    /** 手表原始状态：-1 未知，0 关，1 开。 */
    val watchBedtime: Int = -1,
    val watchDnd: Int = -1,
    val watchStateAt: Long = 0,

    /** 最近一次 手表 → 手机。 */
    val w2pAt: Long = 0,
    val w2pSleeping: Boolean = false,
    val w2pResult: String? = null,
    val w2pViaApp: Boolean = false,

    /** 最近一次 手机 → 手表。 */
    val p2wAt: Long = 0,

    /** 今日次数（[countDay] 不是今天时视为 0）。 */
    val countDay: Long = 0,
    val w2pToday: Int = 0,
    val p2wToday: Int = 0,
) {
    val isToday get() = countDay == today()
    val w2pCount get() = if (isToday) w2pToday else 0
    val p2wCount get() = if (isToday) p2wToday else 0

    val w2pResultEnum get() = w2pResult?.let { r -> DndController.Result.entries.firstOrNull { it.name == r } }

    companion object {
        private const val PREFS = "sync_status"

        private fun today(): Long = System.currentTimeMillis().let {
            it - (it + java.util.TimeZone.getDefault().getOffset(it)) % DateUtils.DAY_IN_MILLIS
        }

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun load(context: Context): SyncStatus = prefs(context).let { p ->
            SyncStatus(
                hookLoadedAt = p.getLong("hook_at", 0),
                pluginVersion = p.getString("plugin_version", null),
                watchBedtime = p.getInt("bedtime", -1),
                watchDnd = p.getInt("watch_dnd", -1),
                watchStateAt = p.getLong("watch_at", 0),
                w2pAt = p.getLong("w2p_at", 0),
                w2pSleeping = p.getBoolean("w2p_sleeping", false),
                w2pResult = p.getString("w2p_result", null),
                w2pViaApp = p.getBoolean("w2p_via_app", false),
                p2wAt = p.getLong("p2w_at", 0),
                countDay = p.getLong("count_day", 0),
                w2pToday = p.getInt("w2p_today", 0),
                p2wToday = p.getInt("p2w_today", 0),
            )
        }

        /** 根据 Hook 上报的广播更新状态。commit：receiver 返回后进程可能马上被冻结。 */
        @Synchronized
        fun update(context: Context, kind: StatusKind, intent: Intent) {
            val time = intent.getLongExtra(Actions.EXTRA_TIME, System.currentTimeMillis())
            val p = prefs(context)
            val e = p.edit()
            when (kind) {
                StatusKind.HOOK_LOADED -> e.putLong("hook_at", time)
                    .putString("plugin_version", intent.getStringExtra(Actions.EXTRA_VERSION))
                StatusKind.WATCH_STATE -> e.putLong("watch_at", time)
                    .putInt("bedtime", intent.getIntExtra(Actions.EXTRA_BEDTIME, -1))
                    .putInt("watch_dnd", intent.getIntExtra(Actions.EXTRA_WATCH_DND, -1))
                StatusKind.WATCH_TO_PHONE -> {
                    e.putLong("w2p_at", time)
                        .putBoolean("w2p_sleeping", intent.getBooleanExtra(Actions.EXTRA_SLEEPING, false))
                        .putString("w2p_result", intent.getStringExtra(Actions.EXTRA_RESULT))
                        .putBoolean("w2p_via_app", intent.getBooleanExtra(Actions.EXTRA_VIA_APP, false))
                    bumpCount(p, e, "w2p_today")
                }
                StatusKind.PHONE_TO_WATCH -> {
                    e.putLong("p2w_at", time)
                    bumpCount(p, e, "p2w_today")
                }
            }
            e.commit()
        }

        /** 备用链路（本应用切换勿扰）的结果覆盖插件上报的 NO_ACCESS。 */
        fun updateFallback(context: Context, sleeping: Boolean, result: DndController.Result) {
            prefs(context).edit()
                .putLong("w2p_at", System.currentTimeMillis())
                .putBoolean("w2p_sleeping", sleeping)
                .putString("w2p_result", result.name)
                .putBoolean("w2p_via_app", true)
                .commit()
        }

        private fun bumpCount(p: SharedPreferences, e: SharedPreferences.Editor, key: String) {
            val day = today()
            if (p.getLong("count_day", 0) != day) {
                e.putLong("count_day", day).putInt("w2p_today", 0).putInt("p2w_today", 0)
                e.putInt(key, 1)
            } else {
                e.putInt(key, p.getInt(key, 0) + 1)
            }
        }

        fun clearRecords(context: Context) {
            val keep = setOf("hook_at", "plugin_version", "bedtime", "watch_dnd", "watch_at")
            val p = prefs(context)
            p.edit().apply { p.all.keys.filter { it !in keep }.forEach(::remove) }.apply()
        }

        fun observe(context: Context): Flow<SyncStatus> = callbackFlow {
            val p = prefs(context)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(load(context)) }
            trySend(load(context))
            p.registerOnSharedPreferenceChangeListener(listener)
            awaitClose { p.unregisterOnSharedPreferenceChangeListener(listener) }
        }
    }
}
