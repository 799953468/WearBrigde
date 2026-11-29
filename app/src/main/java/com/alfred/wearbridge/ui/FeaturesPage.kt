package com.alfred.wearbridge.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.core.DndLevel
import com.alfred.wearbridge.core.SyncConfig
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.SystemActions
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val delayLabels = SyncConfig.OFF_DELAY_CHOICES.map { if (it == 0L) "立即" else "${it / 1000.0} 秒".replace(".0 ", " ") }

@Composable
fun FeaturesPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val config by vm.config.collectAsStateWithLifecycle()
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val anyWatchToPhone = config.sleepToDnd || config.watchDndToDnd

    Page(padding, scroll) {
        if (report.results.isNotEmpty() && report[CheckItem.MODULE] != true) {
            item {
                Card(
                    CardModifier.padding(top = 6.dp),
                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.error, contentColor = Color.White),
                ) {
                    Text(
                        "模块未激活：开关会被保存，但要在 LSPosed 中启用模块并重启后才会生效。",
                        Modifier.padding(16.dp),
                        color = Color.White,
                        style = MiuixTheme.textStyles.body2,
                    )
                }
            }
        }

        item { SmallTitle("手表 → 手机") }
        item {
            Card(CardModifier) {
                SuperSwitch(
                    title = "睡眠模式同步勿扰",
                    summary = "手表进入睡眠模式时，手机自动开启勿扰",
                    checked = config.sleepToDnd,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(sleepToDnd = v) } },
                )
                SuperSwitch(
                    title = "手表勿扰同步到手机",
                    summary = "在手表上手动开关勿扰时，手机跟随",
                    checked = config.watchDndToDnd,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(watchDndToDnd = v) } },
                )
                SuperDropdown(
                    title = "勿扰级别",
                    summary = "同步开启时手机使用的勿扰模式",
                    items = DndLevel.entries.map { it.label },
                    selectedIndex = config.dndLevel.ordinal,
                    enabled = anyWatchToPhone,
                    onSelectedIndexChange = { i -> vm.updateConfig { it.copy(dndLevel = DndLevel.entries[i]) } },
                )
                SuperDropdown(
                    title = "退出延迟",
                    summary = "手表退出睡眠后等待一会再关勿扰，避免状态抖动造成闪断",
                    items = delayLabels,
                    selectedIndex = SyncConfig.OFF_DELAY_CHOICES.indexOf(config.offDelayMs).coerceAtLeast(0),
                    enabled = anyWatchToPhone,
                    onSelectedIndexChange = { i -> vm.updateConfig { it.copy(offDelayMs = SyncConfig.OFF_DELAY_CHOICES[i]) } },
                )
                SuperSwitch(
                    title = "只关闭自己开启的勿扰",
                    summary = if (config.onlyRestoreOwn) {
                        "睡眠前已手动开启、或睡眠中被改动过的勿扰保持不变"
                    } else {
                        "手表醒来时总是关闭手机勿扰"
                    },
                    checked = config.onlyRestoreOwn,
                    enabled = anyWatchToPhone,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(onlyRestoreOwn = v) } },
                )
            }
        }

        item { SmallTitle("手机 → 手表") }
        item {
            Card(CardModifier) {
                SuperSwitch(
                    title = "手机勿扰同步到手表",
                    summary = "手机开关勿扰时，手表跟随（会自动打开手表端的「同步勿扰」）",
                    checked = config.phoneDndToWatch,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(phoneDndToWatch = v) } },
                )
                SuperArrow(
                    title = "重启手表插件",
                    summary = "打开此开关后需要重启插件才会注册监听（Root）",
                    enabled = busy == null,
                    onClick = {
                        vm.runRoot(
                            "重启手表插件",
                            "插件已停止，打开 Galaxy Wearable 重新拉起",
                            onSuccess = { SystemActions.openWearable(context) },
                        ) { SystemActions.stopPlugin() }
                    },
                )
            }
        }

        item { SmallTitle("其他") }
        item {
            Card(CardModifier) {
                SuperSwitch(
                    title = "记录同步事件",
                    summary = "在首页显示最近的同步记录",
                    checked = config.reportEvents,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(reportEvents = v) } },
                )
            }
            Hint("开关改动后，手表插件会在下一次同步时读取，无需重启（「手机勿扰 → 手表」由关到开除外）。")
            BottomSpacer()
        }
    }
}
