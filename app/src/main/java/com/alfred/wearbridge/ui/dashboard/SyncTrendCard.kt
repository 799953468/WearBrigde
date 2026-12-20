package com.alfred.wearbridge.ui.dashboard

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.wearbridge.data.telemetry.DailySyncStat
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.Text

/**
 * Interactive 7-day stacked bidirectional sync telemetry bar chart.
 * Tapping any day column highlights it and shows the exact Watch->Phone vs Phone->Watch split.
 */
@Composable
fun SyncTrendCard(
    days: List<DailySyncStat>,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val total = days.sumOf { it.total }
    var selectedIndex by remember(days.size) { mutableIntStateOf(-1) }
    val focused = days.getOrNull(selectedIndex)

    SurfaceCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = "近 7 天联动统计",
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LegendMark(colors.primary, "手表到手机")
                    LegendMark(colors.primarySoft, "手机到手表")
                }
            }

            if (focused != null) {
                StatusPill(
                    text = "${focused.label} 表${focused.watchToPhone} / 机${focused.phoneToWatch}",
                    contentColor = colors.primary,
                    containerColor = colors.primaryContainer,
                )
            } else {
                StatusPill(
                    text = if (total > 0) "共 $total 次" else "暂无记录",
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        TrendBarCanvas(
            days = days,
            selectedIndex = selectedIndex,
            onSelectIndex = { idx ->
                selectedIndex = if (selectedIndex == idx) -1 else idx
            },
            watchColor = colors.primary,
            phoneColor = colors.primarySoft,
            highlightBg = colors.primaryContainer.copy(alpha = 0.55f),
            gridColor = colors.divider,
            labelColor = colors.inkTertiary,
            todayColor = colors.primary,
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp),
        )
    }
}

@Composable
private fun LegendMark(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(width = 8.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = WearBridgeTheme.typography.caption,
            color = WearBridgeTheme.colors.inkSecondary,
        )
    }
}

@Composable
private fun TrendBarCanvas(
    days: List<DailySyncStat>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    watchColor: Color,
    phoneColor: Color,
    highlightBg: Color,
    gridColor: Color,
    labelColor: Color,
    todayColor: Color,
    modifier: Modifier = Modifier,
) {
    val count = days.size.coerceAtLeast(1)
    val density = LocalDensity.current
    val labelPx = with(density) { 10.sp.toPx() }
    val valuePx = with(density) { 9.5.sp.toPx() }
    val emptyPx = with(density) { 12.sp.toPx() }
    val textPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER } }
    val regularTypeface = remember { Typeface.create("sans-serif", Typeface.NORMAL) }
    val mediumTypeface = remember { Typeface.create("sans-serif-medium", Typeface.NORMAL) }

    Canvas(
        modifier = modifier.pointerInput(days.size) {
            detectTapGestures { offset ->
                if (days.isEmpty()) return@detectTapGestures
                val side = 4.dp.toPx()
                val plotW = (size.width - side * 2).coerceAtLeast(1f)
                val slotW = plotW / count
                val tapped = ((offset.x - side) / slotW).toInt().coerceIn(0, days.lastIndex)
                onSelectIndex(tapped)
            }
        },
    ) {
        val side = 4.dp.toPx()
        val topPad = valuePx * 1.9f
        val bottomPad = labelPx * 2.1f
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val plotW = (size.width - side * 2).coerceAtLeast(1f)
        val slotW = plotW / count
        val barW = minOf(slotW * 0.42f, 18.dp.toPx())
        val baseY = topPad + plotH
        val maxTotal = days.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1

        // Precision horizontal reference rules
        for (i in 0..2) {
            val y = baseY - plotH * (i / 2f)
            drawLine(
                color = gridColor.copy(alpha = if (i == 0) 0.95f else 0.5f),
                start = Offset(side, y),
                end = Offset(size.width - side, y),
                strokeWidth = if (i == 0) 1.dp.toPx() else 0.75.dp.toPx(),
            )
        }

        val nativeCanvas = drawContext.canvas.nativeCanvas
        days.forEachIndexed { index, day ->
            val cx = side + slotW * (index + 0.5f)
            val isSelected = index == selectedIndex

            if (isSelected) {
                drawRoundRect(
                    color = highlightBg,
                    topLeft = Offset(side + slotW * index + 2.dp.toPx(), 0f),
                    size = Size(slotW - 4.dp.toPx(), size.height),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
            }

            val dimAlpha = if (selectedIndex >= 0 && !isSelected) 0.42f else 1f
            val watchH = day.watchToPhone / maxTotal.toFloat() * plotH
            val phoneH = day.phoneToWatch / maxTotal.toFloat() * plotH
            var top = baseY
            if (phoneH > 0f) {
                top -= phoneH
                drawBarSegment(
                    cx = cx,
                    top = top,
                    width = barW,
                    height = phoneH,
                    color = phoneColor.copy(alpha = dimAlpha),
                    roundTop = day.watchToPhone == 0,
                )
            }
            if (watchH > 0f) {
                top -= watchH
                drawBarSegment(
                    cx = cx,
                    top = top,
                    width = barW,
                    height = watchH,
                    color = watchColor.copy(alpha = dimAlpha),
                    roundTop = true,
                )
            }

            if (day.total > 0) {
                textPaint.textSize = valuePx
                textPaint.typeface = mediumTypeface
                textPaint.color = (if (isSelected) todayColor else labelColor).toArgb()
                nativeCanvas.drawText(day.total.toString(), cx, top - 4.dp.toPx(), textPaint)
            }

            textPaint.textSize = labelPx
            textPaint.typeface = if (day.isToday || isSelected) mediumTypeface else regularTypeface
            textPaint.color = (if (day.isToday || isSelected) todayColor else labelColor).toArgb()
            nativeCanvas.drawText(day.label, cx, baseY + labelPx + 6.dp.toPx(), textPaint)
        }

        if (days.sumOf { it.total } == 0) {
            textPaint.textSize = emptyPx
            textPaint.typeface = regularTypeface
            textPaint.color = labelColor.toArgb()
            nativeCanvas.drawText(
                "最近 7 天暂无同步记录",
                size.width / 2f,
                topPad + plotH / 2f,
                textPaint,
            )
        }
    }
}

/** Draws a crisp architectural bar segment with subtle 2.5dp top bevel. */
private fun DrawScope.drawBarSegment(
    cx: Float,
    top: Float,
    width: Float,
    height: Float,
    color: Color,
    roundTop: Boolean,
) {
    val half = width / 2f
    val radius = minOf(2.5.dp.toPx(), height, half)
    if (!roundTop || radius <= 0f) {
        drawRect(color = color, topLeft = Offset(cx - half, top), size = Size(width, height))
        return
    }
    val path = Path().apply {
        moveTo(cx - half, top + height)
        lineTo(cx - half, top + radius)
        quadraticTo(cx - half, top, cx - half + radius, top)
        lineTo(cx + half - radius, top)
        quadraticTo(cx + half, top, cx + half, top + radius)
        lineTo(cx + half, top + height)
        close()
    }
    drawPath(path = path, color = color)
}
