package com.alfred.wearbridge.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.core.Pkg
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.CheckReport
import com.alfred.wearbridge.data.SystemActions
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * First-run permission screen (also reachable later from "Tools").
 * "Get started" requires all required items to pass, or can be skipped after confirmation.
 */
@Composable
fun PermissionScreen(vm: MainViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var confirmSkip by remember { mutableStateOf(false) }
    val scroll = MiuixScrollBehavior()

    // Re-check automatically when returning from system settings/LSPosed
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = { TopAppBar(title = "权限检查", largeTitle = "欢迎使用 WearBridge", scrollBehavior = scroll) },
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = if (busy != null) "正在执行…" else "一键授权（Root）",
                    onClick = vm::fixAllWithRoot,
                    enabled = busy == null && report[CheckItem.ROOT] == true && !report.allOk,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    text = "开始使用",
                    onClick = onDone,
                    enabled = report.requiredOk,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    text = "暂时跳过",
                    onClick = { confirmSkip = true },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxHeight().overScrollVertical().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
        ) {
            item {
                Card(CardModifier.padding(top = 6.dp)) {
                    Text(
                        text = "让 Galaxy Watch 在非三星手机上也能和勿扰模式双向同步：" +
                            "手表进入睡眠时手机自动勿扰，手机勿扰也会同步到手表。\n\n" +
                            "开始前请完成下面的检查，点击未通过的项目即可去授权。",
                        modifier = Modifier.padding(16.dp),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            item { SmallTitle("必需") }
            item { CheckCard(CheckItem.entries.filter { it.required }, report, checking, vm, context) }
            item {
                SmallTitle("勿扰权限（至少一项）")
            }
            item { CheckCard(listOf(CheckItem.DND_PLUGIN, CheckItem.DND_APP), report, checking, vm, context) }
            item { SmallTitle("推荐") }
            item { CheckCard(listOf(CheckItem.BATTERY_PLUGIN, CheckItem.BATTERY_APP), report, checking, vm, context) }
            item {
                Hint(
                    "LSPosed 作用域至少勾选 ${Pkg.PLUGIN}；扩展功能还需勾选对应的三星健康 / 健康监测器 / 小米运动健康。" +
                        "启用或修改作用域后需要重启手机。"
                )
                BottomSpacer()
            }
        }
    }

    ConfirmDialog(
        show = confirmSkip,
        title = "跳过权限检查？",
        summary = "必需项未通过时，同步功能可能不会生效。之后可以在「工具 → 权限检查」里重新打开本页。",
        confirmText = "跳过",
        onConfirm = { confirmSkip = false; onDone() },
        onDismiss = { confirmSkip = false },
    )
}

@Composable
private fun CheckCard(
    items: List<CheckItem>,
    report: CheckReport,
    checking: Boolean,
    vm: MainViewModel,
    context: Context,
) {
    Card(CardModifier) {
        items.forEach { item ->
            val ok = report[item]
            val rootMissing = item.needsRoot && report[CheckItem.ROOT] != true
            BasicComponent(
                title = item.title,
                summary = when {
                    item == CheckItem.PLUGIN && report.pluginVersion != null -> "已安装 ${report.pluginVersion}"
                    item == CheckItem.MODULE && ok == true -> "已激活（libxposed API ${report.moduleApi}）"
                    rootMissing && ok != true -> "需要先授予 Root 权限才能检查"
                    else -> item.summary
                },
                endActions = { StatusIcon(if (checking && ok == null) null else ok ?: false) },
                onClick = if (ok == true) null else ({ fix(item, vm, context) }),
            )
        }
    }
}

private fun fix(item: CheckItem, vm: MainViewModel, context: Context) {
    when (item) {
        CheckItem.ROOT -> vm.refresh() // re-running su triggers the authorization prompt again
        CheckItem.MODULE -> vm.runRoot("打开 LSPosed", "请启用模块并勾选作用域，然后重启手机") {
            SystemActions.openLsposedManager()
        }
        CheckItem.PLUGIN -> SystemActions.openStore(context, Pkg.WEARABLE)
        CheckItem.DND_PLUGIN -> vm.runRoot("授予插件勿扰权限") { SystemActions.grantDndAccess() }
        CheckItem.DND_APP -> SystemActions.openDndAccessSettings(context)
        CheckItem.BATTERY_PLUGIN -> vm.runRoot("加入电池白名单") { SystemActions.applyBatteryWhitelist() }
        CheckItem.BATTERY_APP -> SystemActions.requestIgnoreBatteryOptimizations(context)
    }
}
