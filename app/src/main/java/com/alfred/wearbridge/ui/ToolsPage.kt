package com.alfred.wearbridge.ui

import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.core.Bridge
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.SystemActions
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDropdown

@Composable
fun ToolsPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior, onOpenChecks: () -> Unit) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("权限") }
        item {
            Card(CardModifier) {
                SuperArrow(title = "权限检查", summary = "重新打开首次启动时的检查页", onClick = onOpenChecks)
                SuperArrow(
                    title = "授予勿扰权限",
                    summary = rootHint ?: "给本应用和手表插件授予勿扰权限（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("授予勿扰权限") { SystemActions.grantDndAccess() } },
                )
                SuperArrow(
                    title = "系统勿扰权限设置",
                    summary = "手动授予本应用勿扰权限",
                    onClick = { SystemActions.openDndAccessSettings(context) },
                )
            }
        }

        item { SmallTitle("防后台冻结") }
        item {
            Card(CardModifier) {
                SuperArrow(
                    title = "一键加入电池白名单",
                    summary = rootHint ?: "Doze 白名单 + 活跃待机分组 + 允许后台运行（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("加入电池白名单") { SystemActions.applyBatteryWhitelist() } },
                )
                SuperArrow(
                    title = "本应用省电策略",
                    summary = "在 HyperOS/MIUI 中选择「无限制」",
                    onClick = { SystemActions.openBatteryConfig(context, Pkg.MODULE, "WearBridge") },
                )
                SuperArrow(
                    title = "手表插件省电策略",
                    summary = "插件没有桌面图标，只能从这里进入",
                    onClick = { SystemActions.openBatteryConfig(context, Pkg.PLUGIN, "Galaxy Wearable 插件") },
                )
                SuperArrow(title = "自启动管理", onClick = { SystemActions.openAutostart(context) })
            }
        }

        item { SmallTitle("手表") }
        item {
            Card(CardModifier) {
                SuperArrow(
                    title = "检查手表固件更新",
                    summary = rootHint ?: "打开插件内置的固件更新页（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("打开固件更新", "已打开固件更新页") { SystemActions.openWatchSoftwareUpdate() } },
                )
                SuperArrow(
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
                SuperArrow(title = "打开 Galaxy Wearable", onClick = {
                    if (!SystemActions.openWearable(context)) {
                        Toast.makeText(context, "未安装 Galaxy Wearable", Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }

        item { SmallTitle("调试") }
        item {
            Card(CardModifier) {
                SuperArrow(
                    title = "模拟手表进入睡眠",
                    summary = "走备用链路，由本应用开启勿扰",
                    onClick = { Bridge.sendSleepState(context, true) },
                )
                SuperArrow(
                    title = "模拟手表退出睡眠",
                    summary = "走备用链路，由本应用关闭勿扰",
                    onClick = { Bridge.sendSleepState(context, false) },
                )
                SuperArrow(
                    title = "打开 LSPosed 管理器",
                    summary = rootHint ?: "查看模块作用域和日志（Root）",
                    enabled = canRoot,
                    onClick = { vm.runRoot("打开 LSPosed", "已打开 LSPosed") { SystemActions.openLsposedManager() } },
                )
            }
        }

        item { SmallTitle("外观") }
        item {
            Card(CardModifier) {
                SuperDropdown(
                    title = "主题",
                    items = ThemeLabels,
                    selectedIndex = theme,
                    onSelectedIndexChange = vm::setTheme,
                )
            }
        }

        item { SmallTitle("关于") }
        item {
            Card(CardModifier) {
                BasicComponent(title = "WearBridge", summary = "版本 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）")
                BasicComponent(
                    title = "LSPosed 作用域",
                    summary = "${Pkg.MODULE}\n${Pkg.PLUGIN}",
                )
            }
            BottomSpacer()
        }
    }
}
