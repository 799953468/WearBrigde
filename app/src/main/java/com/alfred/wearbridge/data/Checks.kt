package com.alfred.wearbridge.data

import android.content.Context
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.RootShell

/** Check items for the first-run/permission screen. */
enum class CheckItem(val title: String, val summary: String, val required: Boolean, val needsRoot: Boolean = false) {
    ROOT("Root 权限", "用于授予权限、加入电池白名单、打开手表固件更新", true),
    MODULE("LSPosed 模块", "在 LSPosed 中启用本模块并勾选手表插件作用域，然后重启手机", true),
    PLUGIN("Galaxy Wearable 手表插件", "需要安装 Galaxy Wearable 并连接过手表", true),
    DND_PLUGIN("手表插件 · 勿扰权限", "主链路：插件进程内直接切换勿扰，不受后台冻结影响", false, needsRoot = true),
    DND_APP("本应用 · 勿扰权限", "备用链路：插件没有权限时由本应用切换勿扰", false),
    BATTERY_PLUGIN("手表插件 · 电池白名单", "防止 HyperOS/MIUI 冻结插件导致同步延迟", false, needsRoot = true),
    BATTERY_APP("本应用 · 电池优化白名单", "让备用链路和事件记录及时送达", false),
}

data class CheckReport(
    val results: Map<CheckItem, Boolean> = emptyMap(),
    val pluginVersion: String? = null,
    val moduleApi: Int = 0,
    val dndFilter: Int = 0,
) {
    operator fun get(item: CheckItem): Boolean? = results[item]

    /** Required items pass only when at least one DND path works. */
    val dndOk get() = results[CheckItem.DND_PLUGIN] == true || results[CheckItem.DND_APP] == true

    val requiredOk get() = CheckItem.entries.filter { it.required }.all { results[it] == true } && dndOk

    val allOk get() = results.size == CheckItem.entries.size && results.values.all { it }

    companion object {
        /** Blocking; call from a background thread. */
        fun collect(context: Context): CheckReport {
            val root = RootShell.isGranted()
            val version = SystemActions.pluginVersion(context)
            val results = mapOf(
                CheckItem.ROOT to root,
                CheckItem.MODULE to ModuleStatus.isActive(),
                CheckItem.PLUGIN to (version != null),
                CheckItem.DND_PLUGIN to (root && SystemActions.pluginHasDndAccess()),
                CheckItem.DND_APP to DndController.hasAccess(context),
                CheckItem.BATTERY_PLUGIN to (root && SystemActions.pluginInDozeWhitelist()),
                CheckItem.BATTERY_APP to SystemActions.isIgnoringBatteryOptimizations(context),
            )
            return CheckReport(results, version, ModuleStatus.apiVersion(), DndController.currentFilter(context))
        }
    }
}
