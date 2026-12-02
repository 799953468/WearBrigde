package com.alfred.wearbridge.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.MainViewModel
import com.alfred.wearbridge.data.CheckItem
import com.alfred.wearbridge.data.CheckReport
import com.alfred.wearbridge.data.EventLog
import com.alfred.wearbridge.data.SystemActions
import com.alfred.wearbridge.data.UpdateChecker
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar

private const val CHART_DAYS = 7
private const val MAX_LOG = 15

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dateTimeFormat = DateTimeFormatter.ofPattern("M/d HH:mm")
private val weekdayNames = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

@Composable
fun HomePage(vm: MainViewModel, padding: PaddingValues, scroll: ScrollBehavior, onOpenChecks: () -> Unit) {
    val context = LocalContext.current
    val report by vm.report.collectAsStateWithLifecycle()
    val config by vm.config.collectAsStateWithLifecycle()
    val events by vm.events.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()

    Page(padding, scroll) {
        item { HeroCard(report, onOpenChecks) }

        update?.let { info ->
            item {
                Card(CardModifier) {
                    ArrowPreference(
                        title = "发现新版本 ${info.tag}",
                        summary = "当前 ${BuildConfig.VERSION_NAME} · 点按前往 GitHub 下载",
                        onClick = {
                            if (!SystemActions.openUrl(context, info.releaseUrl)) {
                                Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }
            }
        }

        item { SmallTitle("同步趋势") }
        item { TrendCard(events) }

        item { SmallTitle("应用日志") }
        item {
            AppLogCard(events, config.reportEvents)
            BottomSpacer()
        }
    }
}

/** App log: recent sync events with direction markers and exact times. */
@Composable
private fun AppLogCard(events: List<EventLog.Event>, reportEvents: Boolean) {
    val primary = MiuixTheme.colorScheme.primary
    val secondary = MiuixTheme.colorScheme.onBackgroundVariant

    Card(CardModifier) {
        if (events.isEmpty()) {
            BasicComponent(
                title = "暂无日志",
                summary = if (reportEvents) {
                    "手表进入/退出睡眠、手机勿扰推送到手表后会记录在这里"
                } else {
                    "已在「功能 → 记录同步事件」中关闭"
                },
            )
        }
        events.take(MAX_LOG).forEachIndexed { index, event ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = 30.dp, end = 16.dp),
                    thickness = 0.5.dp,
                    color = MiuixTheme.colorScheme.dividerLine,
                )
            }
            val phoneToWatch = event.isPhoneToWatch()
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .padding(top = 6.dp)
                        .size(6.dp)
                        .background(if (phoneToWatch) secondary else primary, CircleShape),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = logTime(event.time),
                    modifier = Modifier.width(70.dp).padding(top = 1.dp),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = event.message,
                    modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** Sync trend: daily counts for the last 7 days, stacked by direction. */
@Composable
private fun TrendCard(events: List<EventLog.Event>) {
    val days = remember(events) { buildWeek(events) }
    val total = days.sumOf { it.total }
    val primary = MiuixTheme.colorScheme.primary
    val secondary = MiuixTheme.colorScheme.onBackgroundVariant
    val summaryColor = MiuixTheme.colorScheme.onSurfaceVariantSummary

    Card(CardModifier) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "最近 $CHART_DAYS 天",
                    modifier = Modifier.weight(1f),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (total > 0) "共 $total 次同步" else "暂无同步",
                    style = MiuixTheme.textStyles.footnote1,
                    color = summaryColor,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                LegendDot(primary, "手表 → 手机")
                LegendDot(secondary, "手机 → 手表")
            }
            Spacer(Modifier.height(10.dp))
            TrendChart(
                days = days,
                primary = primary,
                secondary = secondary,
                gridColor = MiuixTheme.colorScheme.dividerLine,
                labelColor = summaryColor,
                modifier = Modifier.fillMaxWidth().height(150.dp),
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun TrendChart(
    days: List<DayStat>,
    primary: Color,
    secondary: Color,
    gridColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val labelPx = with(density) { 10.sp.toPx() }
    val valuePx = with(density) { 9.sp.toPx() }
    val textPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    val regularTypeface = remember { Typeface.create("sans-serif", Typeface.NORMAL) }
    val mediumTypeface = remember { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    Canvas(modifier) {
        val side = 4.dp.toPx()
        val topPad = valuePx * 1.8f
        val bottomPad = labelPx * 2f
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val plotW = (size.width - side * 2).coerceAtLeast(1f)
        val slotW = plotW / CHART_DAYS
        val barW = minOf(slotW * 0.42f, 20.dp.toPx())
        val baseY = topPad + plotH
        val maxTotal = days.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1

        // Horizontal reference lines: emphasize the baseline
        for (i in 0..2) {
            val y = baseY - plotH * (i / 2f)
            drawLine(
                color = gridColor.copy(alpha = if (i == 0) 0.9f else 0.45f),
                start = Offset(side, y),
                end = Offset(size.width - side, y),
                strokeWidth = 1.dp.toPx(),
            )
        }

        val nativeCanvas = drawContext.canvas.nativeCanvas
        days.forEachIndexed { index, day ->
            val cx = side + slotW * (index + 0.5f)
            val watchH = day.watchToPhone / maxTotal.toFloat() * plotH
            val phoneH = day.phoneToWatch / maxTotal.toFloat() * plotH
            var top = baseY
            if (phoneH > 0f) {
                top -= phoneH
                drawBar(cx, top, barW, phoneH, secondary, rounded = true)
            }
            if (watchH > 0f) {
                top -= watchH
                drawBar(cx, top, barW, watchH, primary, rounded = day.phoneToWatch == 0)
            }

            textPaint.textSize = valuePx
            textPaint.typeface = mediumTypeface
            textPaint.color = labelColor.toArgb()
            if (day.total > 0) {
                nativeCanvas.drawText(day.total.toString(), cx, top - 3.dp.toPx(), textPaint)
            }

            textPaint.textSize = labelPx
            textPaint.typeface = if (day.today) mediumTypeface else regularTypeface
            textPaint.color = (if (day.today) primary else labelColor).toArgb()
            nativeCanvas.drawText(day.label, cx, baseY + labelPx + 5.dp.toPx(), textPaint)
        }

        if (days.sumOf { it.total } == 0) {
            textPaint.textSize = with(density) { 12.sp.toPx() }
            textPaint.typeface = regularTypeface
            textPaint.color = labelColor.toArgb()
            nativeCanvas.drawText(
                "最近 7 天没有同步记录",
                size.width / 2f,
                topPad + plotH / 2f,
                textPaint,
            )
        }
    }
}

/** Rounded only at the bar top; stacked lower segments stay square. */
private fun DrawScope.drawBar(cx: Float, top: Float, width: Float, height: Float, color: Color, rounded: Boolean) {
    val half = width / 2f
    val radius = minOf(4.dp.toPx(), height, half)
    if (!rounded || radius <= 0f) {
        drawRect(color, topLeft = Offset(cx - half, top), size = Size(width, height))
        return
    }
    val path = Path().apply {
        moveTo(cx - half, top + height)
        lineTo(cx - half, top + radius)
        quadraticBezierTo(cx - half, top, cx - half + radius, top)
        lineTo(cx + half - radius, top)
        quadraticBezierTo(cx + half, top, cx + half, top + radius)
        lineTo(cx + half, top + height)
        close()
    }
    drawPath(path, color)
}

private data class DayStat(
    val label: String,
    val today: Boolean,
    val watchToPhone: Int,
    val phoneToWatch: Int,
) {
    val total get() = watchToPhone + phoneToWatch
}

/** Event counts for the last [CHART_DAYS] days (including today). */
private fun buildWeek(events: List<EventLog.Event>): List<DayStat> {
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val starts = ArrayList<Long>(CHART_DAYS)
    starts.add(cal.timeInMillis)
    repeat(CHART_DAYS - 1) {
        cal.add(Calendar.DAY_OF_YEAR, -1)
        starts.add(0, cal.timeInMillis)
    }

    val watchToPhone = IntArray(CHART_DAYS)
    val phoneToWatch = IntArray(CHART_DAYS)
    for (event in events) {
        if (event.time < starts.first()) continue
        val index = starts.indexOfLast { event.time >= it }
        if (index < 0) continue
        if (event.isPhoneToWatch()) phoneToWatch[index]++ else watchToPhone[index]++
    }

    return starts.mapIndexed { index, start ->
        val weekday = Calendar.getInstance().apply { timeInMillis = start }.get(Calendar.DAY_OF_WEEK) - 1
        val today = index == CHART_DAYS - 1
        DayStat(
            label = if (today) "今天" else weekdayNames[weekday],
            today = today,
            watchToPhone = watchToPhone[index],
            phoneToWatch = phoneToWatch[index],
        )
    }
}

private fun EventLog.Event.isPhoneToWatch(): Boolean = message.startsWith("手机勿扰")

private fun logTime(time: Long): String {
    val local = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
    return if (DateUtils.isToday(time)) clockFormat.format(local) else dateTimeFormat.format(local)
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
            "libxposed API ${report.moduleApi} · 手表插件 ${report.pluginVersion ?: "未知"}",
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
