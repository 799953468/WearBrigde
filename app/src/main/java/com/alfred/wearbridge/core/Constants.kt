package com.alfred.wearbridge.core

/** 包名与跨进程通信约定。Hook 进程和模块 App 共用。 */
object Pkg {
    const val MODULE = "com.alfred.wearbridge"

    /** Galaxy Wearable 的后台插件（没有桌面图标），Hook 主要运行在它里面。 */
    const val PLUGIN = "com.samsung.wearable.watchuniteplugin"
    const val WEARABLE = "com.samsung.android.app.watchmanager"
    const val SHM = "com.samsung.android.shealthmonitor"
    const val SHEALTH = "com.sec.android.app.shealth"
    const val MI_HEALTH = "com.mi.health"
}

object Actions {
    /** 插件进程没有勿扰权限时，交给模块 App 切换勿扰。 */
    const val SLEEP_CHANGED = "${Pkg.MODULE}.ACTION_SLEEP_CHANGED"

    /** Hook 进程上报的事件，模块 App 记录到「最近事件」。 */
    const val EVENT = "${Pkg.MODULE}.ACTION_EVENT"

    const val EXTRA_SLEEPING = "sleeping"
    const val EXTRA_MESSAGE = "message"
    const val EXTRA_TIME = "time"

    /** 以下用于同步状态上报（[StatusKind]）。 */
    const val EXTRA_KIND = "kind"
    const val EXTRA_BEDTIME = "bedtime"
    const val EXTRA_WATCH_DND = "watch_dnd"
    const val EXTRA_RESULT = "result"
    const val EXTRA_VIA_APP = "via_app"
    const val EXTRA_VERSION = "version"
}

/** Hook 进程上报的同步状态类型，模块 App 据此更新首页「同步状态」。 */
enum class StatusKind {
    /** 插件进程里的 Hook 已安装。 */
    HOOK_LOADED,

    /** 手表睡眠/勿扰原始状态变化。 */
    WATCH_STATE,

    /** 手表 → 手机：一次勿扰切换的结果。 */
    WATCH_TO_PHONE,

    /** 手机 → 手表：一次勿扰推送。 */
    PHONE_TO_WATCH,
}

const val LOG_TAG = "WearBridge"
