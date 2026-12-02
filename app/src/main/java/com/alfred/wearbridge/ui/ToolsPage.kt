package com.alfred.wearbridge.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.CheckReport
import com.alfred.wearbridge.data.SystemActions
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference

enum class ToolSection(val title: String) {
    PERMISSION("权限"),
    BATTERY("防后台冻结"),
    WATCH("手表"),
    SPAY("三星智能卡"),
    DEBUG("调试"),
    ABOUT("关于"),
}

private const val REPO_URL = "https://github.com/799953468/WearBrigde"

private fun permissionSummary(report: CheckReport): String = when {
    report.results.isEmpty() -> "检查中…"
    report[CheckItem.ROOT] != true -> "需要 Root 权限"
    report.dndOk -> "Root、勿扰权限已就绪"
    else -> "勿扰权限未完全授予"
}

private fun batterySummary(report: CheckReport): String {
    if (report.results.isEmpty()) return "检查中…"
    val items = listOf(CheckItem.BATTERY_APP, CheckItem.BATTERY_PLUGIN)
    val ok = items.count { report[it] == true }
    return when {
        ok == items.size -> "已加入电池白名单"
        report[CheckItem.ROOT] != true -> "需要 Root 权限"
        else -> "还有 ${items.size - ok} 项未加入白名单"
    }
}

private fun watchSummary(report: CheckReport): String =
    report.pluginVersion?.let { "插件版本 $it" } ?: "未检测到 Galaxy Wearable 插件"

@Composable
fun ToolsPage(
    vm: MainViewModel,
    padding: PaddingValues,
    scroll: ScrollBehavior,
    section: ToolSection?,
    onOpenChecks: () -> Unit,
    onOpen: (ToolSection) -> Unit,
) {
    when (section) {
        null -> ToolsHome(vm, padding, scroll, onOpenChecks, onOpen)
        ToolSection.PERMISSION -> PermissionPage(vm, padding, scroll, onOpenChecks)
        ToolSection.BATTERY -> BatteryPage(vm, padding, scroll)
        ToolSection.WATCH -> WatchPage(vm, padding, scroll)
        ToolSection.SPAY -> SpayPage(vm, padding, scroll)
        ToolSection.DEBUG -> DebugPage(vm, padding, scroll)
        ToolSection.ABOUT -> AboutPage(vm, padding, scroll)
    }
}

@Composable
private fun ToolsHome(
    vm: MainViewModel,
    padding: PaddingValues,
    scroll: ScrollBehavior,
    onOpenChecks: () -> Unit,
    onOpen: (ToolSection) -> Unit,
) {
    val report by vm.report.collectAsStateWithLifecycle()

    Page(padding, scroll) {
        item {
            Card(CardModifier.padding(top = 6.dp)) {
                ArrowPreference(
                    title = ToolSection.PERMISSION.title,
                    summary = permissionSummary(report),
                    onClick = { onOpen(ToolSection.PERMISSION) },
                )
                ArrowPreference(
                    title = ToolSection.BATTERY.title,
                    summary = batterySummary(report),
                    onClick = { onOpen(ToolSection.BATTERY) },
                )
                ArrowPreference(
                    title = ToolSection.WATCH.title,
                    summary = watchSummary(report),
                    onClick = { onOpen(ToolSection.WATCH) },
                )
                ArrowPreference(
                    title = ToolSection.SPAY.title,
                    summary = "初始化数据库、修复旧版启动闪退",
                    onClick = { onOpen(ToolSection.SPAY) },
                )
                ArrowPreference(
                    title = ToolSection.DEBUG.title,
                    summary = "模拟睡眠状态、打开 LSPosed 管理器",
                    onClick = { onOpen(ToolSection.DEBUG) },
                )
                ArrowPreference(
                    title = ToolSection.ABOUT.title,
                    summary = "WearBridge ${BuildConfig.VERSION_NAME}",
                    onClick = { onOpen(ToolSection.ABOUT) },
                )
            }
            Hint("部分操作需要 Root；手表相关操作需要安装并连接过 Galaxy Wearable。")
            BottomSpacer()
        }
    }
}

@Composable
private fun PermissionPage(
    vm: MainViewModel,
    padding: PaddingValues,
    scroll: ScrollBehavior,
    onOpenChecks: () -> Unit,
) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("Root 与勿扰") }
        item {
            Card(CardModifier) {
                ArrowPreference(
                    title = "权限检查",
                    summary = "重新打开首次启动时的检查页",
                    onClick = onOpenChecks,
                )
                ArrowPreference(
                    title = "授予勿扰权限",
                    summary = rootHint ?: "给本应用和手表插件授予勿扰权限（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("授予勿扰权限") { SystemActions.grantDndAccess() } },
                )
                ArrowPreference(
                    title = "系统勿扰权限设置",
                    summary = "手动授予本应用勿扰权限",
                    onClick = { SystemActions.openDndAccessSettings(context) },
                )
            }
        }
        item {
            Hint("没有 Root 时，可以在系统设置里手动授予本应用勿扰权限。")
            BottomSpacer()
        }
    }
}

@Composable
private fun BatteryPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("后台保活") }
        item {
            Card(CardModifier) {
                ArrowPreference(
                    title = "一键加入电池白名单",
                    summary = rootHint ?: "Doze 白名单 + 活跃待机分组 + 允许后台运行（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("加入电池白名单") { SystemActions.applyBatteryWhitelist() } },
                )
                ArrowPreference(
                    title = "本应用省电策略",
                    summary = "在 HyperOS/MIUI 中选择「无限制」",
                    onClick = { SystemActions.openBatteryConfig(context, Pkg.MODULE, "WearBridge") },
                )
                ArrowPreference(
                    title = "手表插件省电策略",
                    summary = "插件没有桌面图标，只能从这里进入",
                    onClick = { SystemActions.openBatteryConfig(context, Pkg.PLUGIN, "Galaxy Wearable 插件") },
                )
                ArrowPreference(
                    title = "自启动管理",
                    onClick = { SystemActions.openAutostart(context) },
                )
            }
        }
        item {
            Hint("HyperOS/MIUI 可能冻结后台进程；加入电池白名单并允许自启动可以减少同步延迟。")
            BottomSpacer()
        }
    }
}

@Composable
private fun WatchPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("插件与固件") }
        item {
            Card(CardModifier) {
                ArrowPreference(
                    title = "检查手表固件更新",
                    summary = rootHint ?: "打开插件内置的固件更新页（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("打开固件更新", "已打开固件更新页") { SystemActions.openWatchSoftwareUpdate() } },
                )
                ArrowPreference(
                    title = "重启手表插件",
                    summary = rootHint ?: "结束插件进程并重新拉起，让 Hook 重新安装（Root）",
                    enabled = canRoot,
                    onClick = {
                        vm.runRoot(
                            "重启手表插件",
                            "插件已停止，打开 Galaxy Wearable 重新拉起",
                            onSuccess = { SystemActions.openWearable(context) },
                        ) { SystemActions.stopPlugin() }
                    },
                )
                ArrowPreference(
                    title = "打开 Galaxy Wearable",
                    onClick = {
                        if (!SystemActions.openWearable(context)) {
                            Toast.makeText(context, "未安装 Galaxy Wearable", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
        item {
            Hint("重启插件后需要打开一次 Galaxy Wearable，插件才会被重新拉起。")
            BottomSpacer()
        }
    }
}

@Composable
private fun SpayPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("数据库") }
        item {
            Card(CardModifier) {
                ArrowPreference(
                    title = "初始化三星智能卡数据库",
                    summary = rootHint ?: "补建 inbox_message 表并保留原有数据；会先停止三星智能卡（Root）",
                    enabled = canRoot,
                    onClick = {
                        vm.runRoot(
                            "初始化三星智能卡数据库",
                            "已初始化，重新打开三星智能卡即可",
                        ) { SystemActions.initGearDatabase(context) }
                    },
                )
            }
        }
        item {
            Hint("旧版（5.x）覆盖安装或从 8.x 降级后，数据库缺少 inbox_message 表会导致启动闪退；此操作不会清除卡片和账号数据。")
            BottomSpacer()
        }
    }
}

@Composable
private fun DebugPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("测试工具") }
        item {
            Card(CardModifier) {
                ArrowPreference(
                    title = "模拟手表进入睡眠",
                    summary = "走备用链路，由本应用开启勿扰",
                    onClick = { Bridge.sendSleepState(context, true) },
                )
                ArrowPreference(
                    title = "模拟手表退出睡眠",
                    summary = "走备用链路，由本应用关闭勿扰",
                    onClick = { Bridge.sendSleepState(context, false) },
                )
                ArrowPreference(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint ?: "查看模块作用域和日志（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("打开 LSPosed", "已打开 LSPosed") { SystemActions.openLsposedManager() } },
                )
            }
        }
        item {
            Hint("模拟睡眠只走本应用备用链路，用于验证勿扰切换，不会影响手表。")
            BottomSpacer()
        }
    }
}

@Composable
private fun AboutPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val updateChecking by vm.updateChecking.collectAsStateWithLifecycle()
    val updateStatus by vm.updateStatus.collectAsStateWithLifecycle()
    val moduleState = when (report[CheckItem.MODULE]) {
        true -> "已激活"
        false -> "未激活"
        null -> "检查中…"
    }

    Page(padding, scroll) {
        item { SmallTitle("应用信息") }
        item {
            Card(CardModifier) {
                BasicComponent(
                    title = "WearBridge",
                    summary = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
                )
                ArrowPreference(
                    title = "检查更新",
                    summary = when {
                        updateChecking -> "正在检查…"
                        update != null -> "发现新版本 ${update!!.tag}，点按前往 GitHub 下载"
                        else -> updateStatus ?: "当前 ${BuildConfig.VERSION_NAME}"
                    },
                    onClick = {
                        val info = update
                        if (info != null) {
                            if (!SystemActions.openUrl(context, info.releaseUrl)) {
                                Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            vm.checkUpdate(manual = true)
                        }
                    },
                )
                BasicComponent(title = "模块状态", summary = moduleState)
                ArrowPreference(
                    title = "GitHub 仓库",
                    summary = REPO_URL,
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)))
                        }.onFailure {
                            Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                BasicComponent(
                    title = "LSPosed 作用域",
                    summary = "${Pkg.PLUGIN}（必需）\n" +
                        "${Pkg.SHEALTH} · ${Pkg.SHM} · ${Pkg.SPAY_GEAR} · ${Pkg.MI_HEALTH}（扩展）",
                )
            }
            BottomSpacer()
        }
    }
}
