package com.alfred.wearbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.alfred.wearbridge.core.Actions
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.StatusKind
import com.alfred.wearbridge.data.AppPrefs
import com.alfred.wearbridge.data.EventLog
import com.alfred.wearbridge.data.SyncStatus

/** 接收 Hook 进程的显式广播：备用勿扰链路 + 同步状态/事件上报。 */
class BridgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Actions.SLEEP_CHANGED -> onFallback(context, intent)
            Actions.EVENT -> onStatus(context, intent)
        }
    }

    /** 插件没有勿扰权限时，由本应用切换勿扰。 */
    private fun onFallback(context: Context, intent: Intent) {
        if (!intent.hasExtra(Actions.EXTRA_SLEEPING)) return
        val sleeping = intent.getBooleanExtra(Actions.EXTRA_SLEEPING, false)
        val config = AppPrefs.syncConfig(context)
        val result = DndController.apply(context, sleeping, config)
        SyncStatus.updateFallback(context, sleeping, result)
        val message = when (result) {
            DndController.Result.TURNED_ON -> "备用链路：已开启手机勿扰（${config.dndLevel.label}）"
            DndController.Result.TURNED_OFF -> "备用链路：已关闭手机勿扰"
            DndController.Result.UNCHANGED -> "备用链路：勿扰状态无需改变"
            DndController.Result.NO_ACCESS -> "备用链路：本应用没有勿扰权限，无法切换"
        }
        if (config.reportEvents) EventLog.add(context, message)
    }

    private fun onStatus(context: Context, intent: Intent) {
        val time = intent.getLongExtra(Actions.EXTRA_TIME, System.currentTimeMillis())
        intent.getStringExtra(Actions.EXTRA_KIND)
            ?.let { k -> StatusKind.entries.firstOrNull { it.name == k } }
            ?.let { SyncStatus.update(context, it, intent) }
        val message = intent.getStringExtra(Actions.EXTRA_MESSAGE) ?: return
        if (AppPrefs.syncConfig(context).reportEvents) EventLog.add(context, message, time)
    }
}
