package com.alfred.wearbridge.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** 任意进程 → 模块 App 的显式广播。 */
object Bridge {
    private val receiver = ComponentName(Pkg.MODULE, "${Pkg.MODULE}.BridgeReceiver")

    private fun send(context: Context, action: String, fill: Intent.() -> Unit) {
        runCatching {
            context.sendBroadcast(Intent(action).apply {
                component = receiver
                // 模块 App 可能从未打开过（stopped 状态）
                addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                fill()
            })
        }
    }

    fun sendSleepState(context: Context, sleeping: Boolean) =
        send(context, Actions.SLEEP_CHANGED) { putExtra(Actions.EXTRA_SLEEPING, sleeping) }

    /**
     * 上报同步状态。[message] 不为空时同时写入「最近事件」（App 里的「记录同步事件」开关决定）。
     * 状态总是上报，首页的同步状态不受该开关影响。
     */
    fun status(context: Context, kind: StatusKind, message: String? = null, fill: Intent.() -> Unit = {}) =
        send(context, Actions.EVENT) {
            putExtra(Actions.EXTRA_KIND, kind.name)
            message?.let { putExtra(Actions.EXTRA_MESSAGE, it) }
            putExtra(Actions.EXTRA_TIME, System.currentTimeMillis())
            fill()
        }

    /** Boolean? → Int，广播里用 -1 表示未知。 */
    fun tri(value: Boolean?): Int = when (value) { null -> -1; true -> 1; false -> 0 }
}
