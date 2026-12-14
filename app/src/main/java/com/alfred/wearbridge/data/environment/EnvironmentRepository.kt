package com.alfred.wearbridge.data.environment

import android.content.Context
import com.alfred.wearbridge.core.ModuleStatus
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.core.dnd.DndController
import com.alfred.wearbridge.core.dnd.DndPolicyEngine
import com.alfred.wearbridge.data.shell.SystemGateway

/** Readiness check items displayed on the Setup Wizard and System screen. */
enum class CheckItem(
    val title: String,
    val summary: String,
    val required: Boolean,
    val needsRoot: Boolean = false,
) {
    ROOT("Root 权限", "用于授予权限、加入电池白名单、打开手表固件更新", true),
    MODULE("LSPosed 模块", "在 LSPosed 中启用本模块并勾选手表插件作用域，然后重启手机", true),
    PLUGIN("Galaxy Wearable 手表插件", "需要安装 Galaxy Wearable 并连接过手表", true),
    DND_PLUGIN("手表插件 · 勿扰权限", "主链路：插件进程内直接切换勿扰，不受后台冻结影响", false, needsRoot = true),
    DND_APP("本应用 · 勿扰权限", "备用链路：插件没有权限时由本应用切换勿扰", false),
    BATTERY_PLUGIN("手表插件 · 电池白名单", "防止 HyperOS/MIUI 冻结插件导致同步延迟", false, needsRoot = true),
    BATTERY_APP("本应用 · 电池优化白名单", "让备用链路和事件记录及时送达", false),
}

/** Snapshot of all 7 environment readiness checks plus detected runtime metadata. */
data class CheckReport(
    val results: Map<CheckItem, Boolean> = emptyMap(),
    val pluginPackage: String = PackageNames.PLUGIN,
    val pluginVersion: String? = null,
    val moduleApi: Int = 0,
    val dndFilter: Int = DndPolicyEngine.FILTER_UNKNOWN,
) {
    operator fun get(item: CheckItem): Boolean? = results[item]

    val isChecked: Boolean
        get() = results.isNotEmpty()

    /** At least one DND path (plugin primary or app fallback) is granted. */
    val dndOk: Boolean
        get() = results[CheckItem.DND_PLUGIN] == true || results[CheckItem.DND_APP] == true

    /** All required prerequisites plus at least one DND path pass. */
    val requiredOk: Boolean
        get() = CheckItem.entries.filter { it.required }.all { results[it] == true } && dndOk

    val allOk: Boolean
        get() = results.size == CheckItem.entries.size && results.values.all { it }

    val readyCount: Int
        get() = results.values.count { it }

    val totalCount: Int
        get() = CheckItem.entries.size
}

/** Collects environment readiness checks using a single batched Root query. */
class EnvironmentRepository(
    private val context: Context,
    private val gateway: SystemGateway,
) {
    /** Blocking; call from an IO dispatcher. */
    fun collect(): CheckReport {
        val pluginPkg = gateway.activePluginPackage()
        val rootChecks = gateway.collectBatchedRootChecks()
        val version = gateway.pluginVersion()
        val results = linkedMapOf(
            CheckItem.ROOT to rootChecks.rootGranted,
            CheckItem.MODULE to ModuleStatus.isActive(),
            CheckItem.PLUGIN to (version != null),
            CheckItem.DND_PLUGIN to rootChecks.pluginHasDndAccess,
            CheckItem.DND_APP to DndController.hasAccess(context),
            CheckItem.BATTERY_PLUGIN to rootChecks.pluginInDozeWhitelist,
            CheckItem.BATTERY_APP to gateway.isIgnoringBatteryOptimizations(),
        )
        return CheckReport(
            results = results,
            pluginPackage = pluginPkg,
            pluginVersion = version,
            moduleApi = ModuleStatus.apiVersion(),
            dndFilter = DndController.currentFilter(context),
        )
    }
}
