package com.alfred.wearbridge.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.wearbridge.data.telemetry.DailySyncStat
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.tabular
import top.yukonga.miuix.kmp.basic.Text

/**
 * Interactive 7-day stacked bidirectional sync telemetry bar chart.
 *
 * Uses Compose [rememberTextMeasurer] with tabular numerals (`tnum`),
 * primary blue bars for Watch -> Phone, and semantic teal bars for Phone -> Watch.
 * Tapping any day column highlights it and shows the exact directional split.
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

    val a11ySummary = if (focused != null) {
        "近 7 天联动统计，已选 ${focused.label}，手表到手机 ${focused.watchToPhone} 次，手机到手表 ${focused.phoneToWatch} 次"
    } else {
        "近 7 天联动统计，共 $total 次"
    }

    SurfaceCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "近 7 天联动统计",
                modifier = Modifier.weight(1f),
                style = type.cardTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )

            if (focused != null) {
                StatusPill(
                    text = "${focused.label} · 表${focused.watchToPhone} / 机${focused.phoneToWatch}",
                    contentColor = colors.onPrimaryContainer,
                    containerColor = colors.primaryContainer,
                )
            } else {
                StatusPill(
                    text = if (total > 0) {
                        "共 $total 次"
                    } else {
                        "暂无记录"
                    },
                    contentColor = colors.inkSecondary,
                    containerColor = colors.well,
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LegendMark(color = colors.primary, label = "手表到手机")
            LegendMark(color = colors.teal, label = "手机到手表")
        }

        Spacer(Modifier.height(14.dp))

        TrendBarCanvas(
            days = days,
            selectedIndex = selectedIndex,
            onSelectIndex = { idx ->
                selectedIndex = if (selectedIndex == idx) {
                    -1
                } else {
                    idx
                }
            },
            watchColor = colors.primary,
            phoneColor = colors.teal,
            highlightBg = colors.primaryContainer.copy(
                alpha = if (colors.isDark) {
                    0.58f
                } else {
                    0.72f
                },
            ),
            gridColor = colors.divider,
            labelColor = colors.inkTertiary,
            todayColor = colors.primary,
            valueTextStyle = type.micro.tabular().copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            dayTextStyle = type.micro.tabular().copy(
                fontSize = 10.5.sp,
            ),
            emptyTextStyle = type.caption,
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp)
                .semantics {
                    contentDescription = a11ySummary
                },
        )
    }
}

@Composable
private fun LegendMark(
    color: Color,
    label: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = WearBridgeTheme.typography.caption,
            color = WearBridgeTheme.colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
    valueTextStyle: TextStyle,
    dayTextStyle: TextStyle,
    emptyTextStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val count = days.size.coerceAtLeast(1)
    val textMeasurer = rememberTextMeasurer()

    Canvas(
        modifier = modifier.pointerInput(days.size) {
            detectTapGestures { offset ->
                if (days.isEmpty()) {
                    return@detectTapGestures
                }
                val side = 4.dp.toPx()
                val plotW = (size.width - side * 2f).coerceAtLeast(1f)
                val slotW = plotW / count
                val tapped = ((offset.x - side) / slotW).toInt().coerceIn(0, days.lastIndex)
                onSelectIndex(tapped)
            }
        },
    ) {
        val side = 4.dp.toPx()
        val topPad = 20.dp.toPx()
        val bottomPad = 24.dp.toPx()
        val plotH = (size.height - topPad - bottomPad).coerceAtLeast(1f)
        val plotW = (size.width - side * 2f).coerceAtLeast(1f)
        val slotW = plotW / count
        val barW = minOf(slotW * 0.44f, 18.dp.toPx())
        val baseY = topPad + plotH
        val maxTotal = days.maxOfOrNull { it.total }?.coerceAtLeast(1) ?: 1
        val segmentGap = 2.dp.toPx()
        val barCorner = 4.dp.toPx()

        // Horizontal reference rules
        for (i in 0..2) {
            val y = baseY - plotH * (i / 2f)
            val lineAlpha = if (i == 0) {
                0.95f
            } else {
                0.55f
            }
            val lineWidth = if (i == 0) {
                1.dp.toPx()
            } else {
                0.75.dp.toPx()
            }
            drawLine(
                color = gridColor.copy(alpha = lineAlpha),
                start = Offset(side, y),
                end = Offset(size.width - side, y),
                strokeWidth = lineWidth,
            )
        }

        days.forEachIndexed { index, day ->
            val cx = side + slotW * (index + 0.5f)
            val isSelected = index == selectedIndex

            if (isSelected) {
                val highlightInset = 3.dp.toPx()
                drawRoundRect(
                    color = highlightBg,
                    topLeft = Offset(side + slotW * index + highlightInset, 0f),
                    size = Size((slotW - highlightInset * 2f).coerceAtLeast(1f), size.height),
                    cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                )
            }

            val dimAlpha = if (selectedIndex >= 0 && !isSelected) {
                0.38f
            } else {
                1f
            }
            val hasBoth = day.watchToPhone > 0 && day.phoneToWatch > 0
            val usableH = if (hasBoth) {
                (plotH - segmentGap).coerceAtLeast(1f)
            } else {
                plotH
            }
            val watchH = if (day.watchToPhone > 0) {
                maxOf(day.watchToPhone / maxTotal.toFloat() * usableH, 4.dp.toPx())
            } else {
                0f
            }
            val phoneH = if (day.phoneToWatch > 0) {
                maxOf(day.phoneToWatch / maxTotal.toFloat() * usableH, 4.dp.toPx())
            } else {
                0f
            }

            // Clamp combined visual height so stacked bars never exceed plotH
            val rawGap = if (hasBoth) {
                segmentGap
            } else {
                0f
            }
            val rawCombined = watchH + phoneH + rawGap
            val scale = if (rawCombined > plotH && rawCombined > 0f) {
                plotH / rawCombined
            } else {
                1f
            }
            val drawWatchH = watchH * scale
            val drawPhoneH = phoneH * scale
            val drawGap = if (hasBoth) {
                segmentGap * scale
            } else {
                0f
            }

            var cursorTop = baseY
            if (drawWatchH > 0f) {
                cursorTop -= drawWatchH
                val radius = minOf(barCorner, drawWatchH / 2f, barW / 2f)
                drawRoundRect(
                    color = watchColor.copy(alpha = dimAlpha),
                    topLeft = Offset(cx - barW / 2f, cursorTop),
                    size = Size(barW, drawWatchH),
                    cornerRadius = CornerRadius(radius, radius),
                )
                cursorTop -= drawGap
            }
            if (drawPhoneH > 0f) {
                cursorTop -= drawPhoneH
                val radius = minOf(barCorner, drawPhoneH / 2f, barW / 2f)
                drawRoundRect(
                    color = phoneColor.copy(alpha = dimAlpha),
                    topLeft = Offset(cx - barW / 2f, cursorTop),
                    size = Size(barW, drawPhoneH),
                    cornerRadius = CornerRadius(radius, radius),
                )
            }

            if (day.total > 0) {
                val valColor = if (isSelected) {
                    todayColor
                } else {
                    labelColor
                }
                val measured = textMeasurer.measure(
                    text = day.total.toString(),
                    style = valueTextStyle.copy(color = valColor),
                )
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset(
                        x = cx - measured.size.width / 2f,
                        y = (cursorTop - measured.size.height - 3.dp.toPx()).coerceAtLeast(0f),
                    ),
                )
            }

            val dayColor = if (day.isToday || isSelected) {
                todayColor
            } else {
                labelColor
            }
            val dayWeight = if (day.isToday || isSelected) {
                FontWeight.SemiBold
            } else {
                FontWeight.Normal
            }
            val labelMeasured = textMeasurer.measure(
                text = day.label,
                style = dayTextStyle.copy(
                    color = dayColor,
                    fontWeight = dayWeight,
                ),
            )
            drawText(
                textLayoutResult = labelMeasured,
                topLeft = Offset(
                    x = cx - labelMeasured.size.width / 2f,
                    y = baseY + 6.dp.toPx(),
                ),
            )
        }

        if (days.sumOf { it.total } == 0) {
            val emptyMeasured = textMeasurer.measure(
                text = "最近 7 天暂无同步记录",
                style = emptyTextStyle.copy(color = labelColor),
            )
            drawText(
                textLayoutResult = emptyMeasured,
                topLeft = Offset(
                    x = (size.width - emptyMeasured.size.width) / 2f,
                    y = topPad + (plotH - emptyMeasured.size.height) / 2f,
                ),
            )
        }
    }
}
