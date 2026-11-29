package com.alfred.wearbridge.ui

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.core.DndController
import com.alfred.wearbridge.core.SyncConfig
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.CheckReport
import com.alfred.wearbridge.data.SyncStatus
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

private const val MAX_RECORDS = 20

@Composable
fun HomePage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior, onOpenChecks: () -> Unit) {
    val report by vm.report.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val status by vm.syncStatus.collectAsStateWithLifecycle()
    val context = LocalContext.current

    Page(padding, scroll) {
        item { HeroCard(report, onOpenChecks) }

        item { SmallTitle("当前状态") }
        item { EnvironmentCard(report) }

        item { SmallTitle("勿扰同步") }
        item { DndSyncCard(status, config, context) }

        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SmallTitle("勿扰同步记录", Modifier.weight(1f))
                if (events.isNotEmpty()) {
                    TextButton(
                        text = "清空",
                        onClick = vm::clearRecords,
                        modifier = Modifier.padding(end = 16.dp),
                        minHeight = 32.dp,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }
        item {
            Card(CardModifier) {
                if (events.isEmpty()) {
                    BasicComponent(
                        title = "暂无记录",
                        summary = if (config.reportEvents) {
                            "手表进入/退出睡眠、手机勿扰推送到手表后会记录在这里"
                        } else {
                            "已在「功能 → 记录同步事件」中关闭"
                        },
                    )
                }
                events.take(MAX_RECORDS).forEach { e ->
                    BasicComponent(title = e.message, summary = formatTime(context, e.time))
                }
            }
            if (events.size > MAX_RECORDS) Hint("仅显示最近 $MAX_RECORDS 条")
            BottomSpacer()
        }
    }
}

@Composable
private fun EnvironmentCard(report: CheckReport) {
    val checked = report.results.isNotEmpty()
    Card(CardModifier) {
        StatusRow("Root 权限", report[CheckItem.ROOT])
        StatusRow(
            "勿扰链路",
            report.dndOk.takeIf { checked },
            when {
                report[CheckItem.DND_PLUGIN] == true -> "插件进程直接切换（推荐）"
                report[CheckItem.DND_APP] == true -> "仅备用链路：由本应用切换"
                else -> "插件和本应用都没有勿扰权限"
            },
        )
        StatusRow(
            "电池白名单",
            (report[CheckItem.BATTERY_PLUGIN] == true && report[CheckItem.BATTERY_APP] == true).takeIf { checked },
            "插件和本应用都应不受后台限制",
        )
        BasicComponent(title = "手机勿扰", endActions = { EndText(dndFilterLabel(report.dndFilter)) })
    }
}

@Composable
private fun DndSyncCard(status: SyncStatus, config: SyncConfig, context: Context) {
    Card(CardModifier) {
        // 插件 Hook 是否加载过：没有这条说明作用域没勾或插件还没重启
        StatusRow(
            "插件 Hook",
            status.hookLoadedAt > 0,
            if (status.hookLoadedAt > 0) {
                "插件 ${status.pluginVersion ?: "未知版本"} · ${formatTime(context, status.hookLoadedAt)}加载"
            } else {
                "还没有收到插件上报，请确认作用域已勾选并重启插件"
            },
        )
        BasicComponent(
            title = "手表状态",
            summary = if (status.watchStateAt > 0) "更新于 ${formatTime(context, status.watchStateAt)}" else "等待手表上报",
            endActions = { EndText(watchStateLabel(status)) },
        )
        BasicComponent(
            title = "手表 → 手机",
            summary = when {
                !config.sleepToDnd && !config.watchDndToDnd -> "已在「功能」中关闭"
                status.w2pAt == 0L -> "还没有同步过"
                else -> "${w2pLabel(status)} · ${if (status.w2pViaApp) "备用链路" else "插件"} · " +
                    formatTime(context, status.w2pAt)
            },
            endActions = { EndText("今日 ${status.w2pCount} 次") },
        )
        BasicComponent(
            title = "手机 → 手表",
            summary = when {
                !config.phoneDndToWatch -> "已在「功能」中关闭"
                status.p2wAt == 0L -> "还没有推送过"
                else -> "已推送 · ${formatTime(context, status.p2wAt)}"
            },
            endActions = { EndText("今日 ${status.p2wCount} 次") },
        )
    }
}

private fun watchStateLabel(s: SyncStatus): String = when {
    s.watchBedtime == 1 -> "睡眠中"
    s.watchDnd == 1 -> "勿扰中"
    s.watchBedtime == 0 || s.watchDnd == 0 -> "清醒"
    else -> "未知"
}

private fun w2pLabel(s: SyncStatus): String = when (s.w2pResultEnum) {
    DndController.Result.TURNED_ON -> "已开启勿扰"
    DndController.Result.TURNED_OFF -> "已关闭勿扰"
    DndController.Result.UNCHANGED -> if (s.w2pSleeping) "勿扰已开启，未接管" else "勿扰保持不变"
    DndController.Result.NO_ACCESS -> "无勿扰权限"
    null -> "未知"
}

/** 「3 分钟前 · 17:20」；不是今天时带日期。 */
private fun formatTime(context: Context, time: Long): String {
    val now = System.currentTimeMillis()
    val relative = DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
    val flags = if (DateUtils.isToday(time)) DateUtils.FORMAT_SHOW_TIME
    else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NO_YEAR
    return "$relative · ${DateUtils.formatDateTime(context, time, flags)}"
}

@Composable
private fun EndText(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantActions,
    )
}

@Composable
private fun HeroCard(report: CheckReport, onOpenChecks: () -> Unit) {
    val checked = report.results.isNotEmpty()
    val active = report[CheckItem.MODULE] == true
    val (title, summary, good) = when {
        !checked -> Triple("检查中…", "正在读取模块状态", true)
        !active -> Triple("模块未激活", "在 LSPosed 中启用模块并重启手机，点此查看检查项", false)
        !report.requiredOk -> Triple("需要处理", "还有必需的权限未授予，点此查看", false)
        else -> Triple(
            "工作中",
            "Xposed API ${report.moduleApi} · 手表插件 ${report.pluginVersion ?: "未知"}",
            true,
        )
    }
    val bg = if (good) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error
    Card(
        modifier = CardModifier.padding(top = 6.dp),
        colors = CardDefaults.defaultColors(color = bg, contentColor = Color.White),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onOpenChecks,
    ) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(4.dp))
                Text(summary, style = MiuixTheme.textStyles.footnote1, color = Color.White.copy(alpha = 0.85f))
            }
            if (checked) {
                Icon(
                    if (good) MiuixIcons.Ok else MiuixIcons.Close,
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = Color.White,
                )
            }
        }
    }
}

@Composable
private fun StatusRow(title: String, ok: Boolean?, summary: String? = null) {
    BasicComponent(title = title, summary = summary, endActions = { StatusIcon(ok) })
}
