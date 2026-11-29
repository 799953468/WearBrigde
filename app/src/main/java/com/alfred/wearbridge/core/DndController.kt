package com.alfred.wearbridge.core

import android.app.NotificationManager
import android.content.Context
import android.util.Log

/**
 * 用公开 API 切换勿扰。
 *
 * 优先在 Hook 注入的手表插件进程内直接执行，不依赖模块 App 常驻，
 * HyperOS 墓碑冻结模块 App 也不影响。当前进程没有勿扰权限时返回 [Result.NO_ACCESS]，
 * 由调用方退回广播方案。
 */
object DndController {
    /** 独立文件名，避免和宿主进程（手表插件）自己的 SharedPreferences 冲突。 */
    private const val PREFS = "wearbridge_dnd"
    private const val KEY_MANAGED = "managed"
    private const val KEY_MANAGED_FILTER = "managed_filter"

    enum class Result { TURNED_ON, TURNED_OFF, UNCHANGED, NO_ACCESS }

    fun hasAccess(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

    fun currentFilter(context: Context): Int =
        context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter
            ?: NotificationManager.INTERRUPTION_FILTER_UNKNOWN

    fun apply(context: Context, sleeping: Boolean, config: SyncConfig): Result {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return Result.NO_ACCESS
        if (!nm.isNotificationPolicyAccessGranted) return Result.NO_ACCESS

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = nm.currentInterruptionFilter
        val all = NotificationManager.INTERRUPTION_FILTER_ALL

        if (sleeping) {
            // 用户已经手动开着勿扰：不接管，也不在醒来时关掉它
            if (current != all) return Result.UNCHANGED
            val target = config.dndLevel.filter
            nm.setInterruptionFilter(target)
            // commit 同步落盘：HyperOS 可能在回调后立刻冻结/回收进程
            prefs.edit().putBoolean(KEY_MANAGED, true).putInt(KEY_MANAGED_FILTER, target).commit()
            Log.i(LOG_TAG, "watch asleep -> DND on ($target) in ${context.packageName}")
            return Result.TURNED_ON
        }

        val managed = prefs.getBoolean(KEY_MANAGED, false)
        val managedFilter = prefs.getInt(KEY_MANAGED_FILTER, -1)
        if (managed) prefs.edit().putBoolean(KEY_MANAGED, false).commit()
        if (current == all) return Result.UNCHANGED

        val shouldTurnOff = if (config.onlyRestoreOwn) {
            // 睡眠期间用户改过勿扰级别，视为用户接管，保持不动
            managed && (managedFilter == -1 || managedFilter == current)
        } else {
            true
        }
        if (!shouldTurnOff) return Result.UNCHANGED
        nm.setInterruptionFilter(all)
        Log.i(LOG_TAG, "watch awake -> DND off in ${context.packageName}")
        return Result.TURNED_OFF
    }
}
