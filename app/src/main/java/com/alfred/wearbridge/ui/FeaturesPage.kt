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
import com.alfred.wearbridge.extra.SHealthData
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Secondary pages of the Features tab, in the same order as the home entries. */
enum class FeatureSection(val title: String) {
    APPEARANCE("外观与主题"),
    NOTIFY("通知与记录"),
    UNLOCK("功能解锁"),
    HEALTH("运动数据"),
    MODE("模式"),
}

private fun delayLabel(ms: Long) = if (ms == 0L) "立即" else "${ms / 1000.0} 秒".replace(".0 ", " ")

private val delayLabels = SyncConfig.OFF_DELAY_CHOICES.map(::delayLabel)

private val suppressLabels = SyncConfig.SUPPRESS_WINDOW_CHOICES.map { ms ->
    if (ms <= 0L) "不过滤" else "${ms / 1000} 秒"
}

private fun notifySummary(config: SyncConfig): String {
    val on = buildList {
        if (config.reportEvents) add("记录事件")
        if (config.syncToast) add("同步提示")
    }
    return if (on.isEmpty()) "全部关闭" else on.joinToString(" · ")
}

private fun unlockSummary(config: SyncConfig): String {
    val on = listOf(
        config.shmRegionUnlock, config.shealthRegionUnlock, config.watchVendorSpoof,
        config.wearableDeviceUnlock, config.wearableRegionUnlock,
        config.spayUpdateCheckDisabled, config.spaySkipAccountCheck,
    ).count { it }
    return when (on) {
        0 -> "已全部关闭"
        7 -> "地区解锁、厂商伪装已开启"
        else -> "已开启 $on/7 项"
    }
}

private fun healthSummary(config: SyncConfig): String =
    if (config.miHealthSync) "三星健康数据导出已开启" else "已关闭"

private fun modeSummary(config: SyncConfig): String = when {
    !config.syncEnabled -> "同步已暂停"
    config.sleepToDnd || config.watchDndToDnd || config.phoneDndToWatch ->
        "${config.dndLevel.label} · 双向同步"
    else -> "所有同步方向已关闭"
}

@Composable
fun FeaturesPage(
    vm: MainViewModel,
    padding: PaddingValues,
    scroll: ScrollBehavior,
    section: FeatureSection?,
    onOpen: (FeatureSection) -> Unit,
) {
    when (section) {
        null -> FeaturesHome(vm, padding, scroll, onOpen)
        FeatureSection.APPEARANCE -> AppearancePage(vm, padding, scroll)
        FeatureSection.NOTIFY -> NotifyPage(vm, padding, scroll)
        FeatureSection.UNLOCK -> UnlockPage(vm, padding, scroll)
        FeatureSection.HEALTH -> HealthDataPage(vm, padding, scroll)
        FeatureSection.MODE -> ModePage(vm, padding, scroll)
    }
}

@Composable
private fun FeaturesHome(
    vm: MainViewModel,
    padding: PaddingValues,
    scroll: ScrollBehavior,
    onOpen: (FeatureSection) -> Unit,
) {
    val config by vm.config.collectAsStateWithLifecycle()
    val report by vm.report.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()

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

        item {
            Card(CardModifier.padding(top = 6.dp)) {
                ArrowPreference(
                    title = FeatureSection.APPEARANCE.title,
                    summary = ThemeLabels.getOrElse(theme) { ThemeLabels.first() },
                    onClick = { onOpen(FeatureSection.APPEARANCE) },
                )
                ArrowPreference(
                    title = FeatureSection.NOTIFY.title,
                    summary = notifySummary(config),
                    onClick = { onOpen(FeatureSection.NOTIFY) },
                )
                ArrowPreference(
                    title = FeatureSection.UNLOCK.title,
                    summary = unlockSummary(config),
                    onClick = { onOpen(FeatureSection.UNLOCK) },
                )
                ArrowPreference(
                    title = FeatureSection.HEALTH.title,
                    summary = healthSummary(config),
                    onClick = { onOpen(FeatureSection.HEALTH) },
                )
                ArrowPreference(
                    title = FeatureSection.MODE.title,
                    summary = modeSummary(config),
                    onClick = { onOpen(FeatureSection.MODE) },
                )
            }
            Hint("功能解锁、运动数据的开关会在对应应用启动时读取，改动后需要重新打开该应用。")
            BottomSpacer()
        }
    }
}

@Composable
private fun AppearancePage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val theme by vm.theme.collectAsStateWithLifecycle()

    Page(padding, scroll) {
        item { SmallTitle("主题") }
        item {
            Card(CardModifier) {
                OverlayDropdownPreference(
                    title = "外观",
                    summary = "深色模式或跟随系统壁纸取色",
                    items = ThemeLabels,
                    selectedIndex = theme,
                    onSelectedIndexChange = vm::setTheme,
                )
            }
            BottomSpacer()
        }
    }
}

@Composable
private fun NotifyPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val config by vm.config.collectAsStateWithLifecycle()

    Page(padding, scroll) {
        item { SmallTitle("通知") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "记录同步事件",
                    summary = "在首页显示最近的同步记录",
                    checked = config.reportEvents,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(reportEvents = v) } },
                )
                SwitchPreference(
                    title = "同步时弹出提示",
                    summary = "自动切换勿扰时在手机上弹出 Toast",
                    checked = config.syncToast,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(syncToast = v) } },
                )
            }
        }
        item {
            Hint("「记录同步事件」只影响首页日志；「同步时弹出提示」单独控制实时 Toast。")
            BottomSpacer()
        }
    }
}

@Composable
private fun UnlockPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val config by vm.config.collectAsStateWithLifecycle()
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null

    Page(padding, scroll) {
        item { SmallTitle("手表功能") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "三星健康监测器地区解锁",
                    summary = "绕过地区检查，让 ECG/血压设置可用；重新打开 SHM 后生效",
                    checked = config.shmRegionUnlock,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(shmRegionUnlock = v) } },
                )
                SwitchPreference(
                    title = "三星健康地区解锁",
                    summary = "忽略中国区三星账号限制，隐藏功能受限提示；重新打开三星健康后生效",
                    checked = config.shealthRegionUnlock,
                    onCheckedChange = { v ->
                        vm.updateConfig { it.copy(shealthRegionUnlock = v) }
                    },
                )
                SwitchPreference(
                    title = "手表端厂商伪装",
                    summary = "向手表报告为三星手机，避免手表端提示需要三星手机",
                    checked = config.watchVendorSpoof,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(watchVendorSpoof = v) } },
                )
                SwitchPreference(
                    title = "三星智能穿戴设备解锁",
                    summary = "让三星智能穿戴按三星手机运行，并解锁手表端钱包/智能卡；重新打开应用后生效",
                    checked = config.wearableDeviceUnlock,
                    onCheckedChange = { v ->
                        vm.updateConfig { it.copy(wearableDeviceUnlock = v) }
                    },
                )
                SwitchPreference(
                    title = "三星智能穿戴地区解锁",
                    summary = "按非中国机型处理，表盘/应用商店等走全球内容；重新打开应用后生效",
                    checked = config.wearableRegionUnlock,
                    onCheckedChange = { v ->
                        vm.updateConfig { it.copy(wearableRegionUnlock = v) }
                    },
                )
                SwitchPreference(
                    title = "去除三星智能卡更新检测",
                    summary = "跳过去启动/开通时的版本检查，避免旧版被强制更新或卡在网络错误；重新打开应用后生效",
                    checked = config.spayUpdateCheckDisabled,
                    onCheckedChange = { v ->
                        vm.updateConfig { it.copy(spayUpdateCheckDisabled = v) }
                    },
                )
                SwitchPreference(
                    title = "跳过三星智能卡账号验证",
                    summary = "旧版在已缓存账号时不会回调，会一直转圈；开启后直接进入下一步；重新打开应用后生效",
                    checked = config.spaySkipAccountCheck,
                    onCheckedChange = { v ->
                        vm.updateConfig { it.copy(spaySkipAccountCheck = v) }
                    },
                )
                ArrowPreference(
                    title = "重启手表插件",
                    summary = if (rootOk) "让地区解锁和厂商伪装重新安装（Root）" else "需要 Root 权限",
                    enabled = canRoot,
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
        item {
            Hint("ECG/血压属于医疗功能，地区未批准时使用有合规与准确性风险；厂商伪装需要重启手表插件才会生效。")
            BottomSpacer()
        }
    }
}

@Composable
private fun HealthDataPage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val config by vm.config.collectAsStateWithLifecycle()
    val report by vm.report.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val rootOk = report[CheckItem.ROOT] == true
    val canRoot = rootOk && busy == null
    val rootHint = if (rootOk) null else "需要 Root 权限"

    Page(padding, scroll) {
        item { SmallTitle("三星健康") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "启用三星健康数据导出",
                    summary = "三星健康打开数据库时导出手表数据，供同步到小米运动健康",
                    checked = config.miHealthSync,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(miHealthSync = v) } },
                )
                ArrowPreference(
                    title = "导出手表健康数据",
                    summary = rootHint ?: if (!config.miHealthSync) {
                        "先打开上方开关"
                    } else {
                        "手动触发一次导出（Root）"
                    },
                    enabled = canRoot && config.miHealthSync,
                    onClick = { vm.runTask("导出手表健康数据") { SHealthData.requestDump() } },
                )
                ArrowPreference(
                    title = "写入小米运动健康",
                    summary = rootHint ?: if (!config.miHealthSync) {
                        "先打开上方开关"
                    } else {
                        "把最近一次导出写入小米运动健康（Root）"
                    },
                    enabled = canRoot && config.miHealthSync,
                    onClick = { vm.runTask("写入小米运动健康") { SHealthData.pushToMiHealth() } },
                )
            }
        }
        item {
            Hint("LSPosed 作用域需要勾选 com.sec.android.app.shealth 和 com.mi.health；先完成一次导出再写入。")
            BottomSpacer()
        }
    }
}

@Composable
private fun ModePage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior) {
    val config by vm.config.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val anyWatchToPhone = config.sleepToDnd || config.watchDndToDnd
    val suppressIndex = SyncConfig.SUPPRESS_WINDOW_CHOICES
        .indexOf(config.suppressWindowMs)
        .coerceAtLeast(0)

    Page(padding, scroll) {
        item { SmallTitle("同步") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "启用勿扰同步",
                    summary = if (config.syncEnabled) {
                        "手表与手机的勿扰状态会自动同步"
                    } else {
                        "所有自动同步已暂停，手动开关勿扰不受影响"
                    },
                    checked = config.syncEnabled,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(syncEnabled = v) } },
                )
            }
        }

        item { SmallTitle("手表 → 手机") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "睡眠模式同步勿扰",
                    summary = "手表进入睡眠模式时，手机自动开启勿扰",
                    checked = config.sleepToDnd,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(sleepToDnd = v) } },
                )
                SwitchPreference(
                    title = "手表勿扰同步到手机",
                    summary = "在手表上手动开关勿扰时，手机跟随",
                    checked = config.watchDndToDnd,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(watchDndToDnd = v) } },
                )
            }
        }

        item { SmallTitle("手机 → 手表") }
        item {
            Card(CardModifier) {
                SwitchPreference(
                    title = "手机勿扰同步到手表",
                    summary = "手机开关勿扰时，手表跟随（会自动打开手表端的「同步勿扰」）",
                    checked = config.phoneDndToWatch,
                    onCheckedChange = { v -> vm.updateConfig { it.copy(phoneDndToWatch = v) } },
                )
                OverlayDropdownPreference(
                    title = "回写过滤时长",
                    summary = if (config.suppressWindowMs <= 0L) {
                        "不忽略回写，可能把本模块引起的勿扰变化再推回手表"
                    } else {
                        "本模块切换手机勿扰后，这段时间内不再把变化推回手表，避免回声"
                    },
                    items = suppressLabels,
                    selectedIndex = suppressIndex,
                    enabled = config.phoneDndToWatch,
                    onSelectedIndexChange = { i ->
                        vm.updateConfig { it.copy(suppressWindowMs = SyncConfig.SUPPRESS_WINDOW_CHOICES[i]) }
                    },
                )
                ArrowPreference(
                    title = "重启手表插件",
                    summary = "从关到开需要重启插件才会注册监听（Root）",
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

        item { SmallTitle("勿扰行为") }
        item {
            Card(CardModifier) {
                OverlayDropdownPreference(
                    title = "勿扰级别",
                    summary = "同步开启时手机使用的勿扰模式",
                    items = DndLevel.entries.map { it.label },
                    selectedIndex = config.dndLevel.ordinal,
                    enabled = anyWatchToPhone,
                    onSelectedIndexChange = { i ->
                        vm.updateConfig { it.copy(dndLevel = DndLevel.entries[i]) }
                    },
                )
                OverlayDropdownPreference(
                    title = "退出延迟",
                    summary = "手表退出睡眠后等待一会再关勿扰，避免状态抖动造成闪断",
                    items = delayLabels,
                    selectedIndex = SyncConfig.OFF_DELAY_CHOICES.indexOf(config.offDelayMs).coerceAtLeast(0),
                    enabled = anyWatchToPhone,
                    onSelectedIndexChange = { i ->
                        vm.updateConfig { it.copy(offDelayMs = SyncConfig.OFF_DELAY_CHOICES[i]) }
                    },
                )
                SwitchPreference(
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

        item {
            Hint("「手机勿扰 → 手表」从关到开需要重启插件；回写过滤用于避免手表睡眠引起的手机勿扰再被推回手表。")
            BottomSpacer()
        }
    }
}
