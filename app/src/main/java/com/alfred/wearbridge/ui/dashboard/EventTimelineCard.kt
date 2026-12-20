package com.alfred.wearbridge.ui.dashboard

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.contract.SyncDirection
import com.alfred.wearbridge.data.telemetry.EventRecord
import com.alfred.wearbridge.presentation.EventFilter
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val INLINE_EVENT_LIMIT = 8

private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dateTimeFormatter = DateTimeFormatter.ofPattern("M/d HH:mm")

/**
 * Filterable live event log with direction markers, tabular monospace timestamps,
 * full-log bottom sheet expansion, and clear-records confirmation.
 */
@Composable
fun EventTimelineCard(
    events: List<EventRecord>,
    reportEventsEnabled: Boolean,
    onEnableEventReporting: () -> Unit,
    onClearEvents: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var filter by remember { mutableStateOf(EventFilter.ALL) }
    var showAllSheet by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val filtered = remember(events, filter) {
        when (filter) {
            EventFilter.ALL -> events
            EventFilter.WATCH_TO_PHONE -> events.filter { it.direction == SyncDirection.WATCH_TO_PHONE }
            EventFilter.PHONE_TO_WATCH -> events.filter { it.direction == SyncDirection.PHONE_TO_WATCH }
        }
    }

    SurfaceCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "联动事件日志",
                style = type.cardTitle,
                color = colors.inkPrimary,
            )
            if (events.isNotEmpty()) {
                ActionChip(
                    text = "清空",
                    icon = MiuixIcons.Delete,
                    accentColor = colors.inkSecondary,
                    onClick = { showClearConfirm = true },
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Crisp rectangular direction filter strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EventFilter.entries.forEach { option ->
                val selected = filter == option
                Box(
                    modifier = Modifier
                        .clip(WearBridgeTokens.ChipShape)
                        .background(
                            if (selected) {
                                colors.primary.copy(alpha = if (colors.isDark) 0.22f else 0.13f)
                            } else {
                                colors.well
                            },
                        )
                        .border(
                            width = if (selected) 1.dp else WearBridgeTokens.HairlineBorder,
                            color = if (selected) colors.primary else colors.cardBorder,
                            shape = WearBridgeTokens.ChipShape,
                        )
                        .clickable { filter = option }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = option.label,
                        style = type.chip.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (selected) colors.primary else colors.inkSecondary,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(WearBridgeTokens.ChipShape)
                    .background(colors.well.copy(alpha = 0.72f))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (events.isEmpty()) "暂无同步事件" else "该方向下暂无记录",
                    style = type.cardTitle,
                    color = colors.inkPrimary,
                )
                Text(
                    text = if (reportEventsEnabled) {
                        "手表睡眠、勿扰切换或闹钟同步触发后，记录会实时出现在这里。"
                    } else {
                        "当前已关闭「记录联动事件」，开启后可在此追踪每次联动。"
                    },
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
                if (!reportEventsEnabled) {
                    ActionChip(
                        text = "开启事件记录",
                        prominent = true,
                        onClick = onEnableEventReporting,
                    )
                }
            }
        } else {
            val preview = filtered.take(INLINE_EVENT_LIMIT)
            preview.forEachIndexed { index, record ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 18.dp),
                        thickness = 0.5.dp,
                        color = colors.divider,
                    )
                }
                EventRow(record)
            }

            if (filtered.size > INLINE_EVENT_LIMIT) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(WearBridgeTokens.ChipShape)
                        .background(colors.well)
                        .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.ChipShape)
                        .clickable { showAllSheet = true }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "查看全部 ${filtered.size} 条记录",
                        style = type.label,
                        color = colors.primary,
                    )
                }
            }
        }
    }

    WindowBottomSheet(
        show = showAllSheet,
        title = "全部同步事件（${filtered.size}）",
        onDismissRequest = { showAllSheet = false },
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .padding(bottom = 20.dp),
        ) {
            itemsIndexed(filtered) { index, record ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 18.dp),
                        thickness = 0.5.dp,
                        color = colors.divider,
                    )
                }
                EventRow(record)
            }
        }
    }

    ConfirmDialog(
        show = showClearConfirm,
        title = "清空同步记录？",
        summary = "将清除事件日志与近期同步统计，不影响任何功能开关。",
        confirmText = "清空",
        onConfirm = {
            showClearConfirm = false
            onClearEvents()
        },
        onDismiss = { showClearConfirm = false },
    )
}

@Composable
private fun EventRow(record: EventRecord) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val dotColor = when (record.direction) {
        SyncDirection.WATCH_TO_PHONE -> colors.primary
        SyncDirection.PHONE_TO_WATCH -> colors.primarySoft
        SyncDirection.SYSTEM -> colors.inkTertiary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.5.dp)
                .background(dotColor, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatEventTime(record.time),
            modifier = Modifier
                .width(68.dp)
                .padding(top = 1.dp),
            style = type.monoMeta,
            color = colors.inkTertiary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = record.message,
            modifier = Modifier.weight(1f),
            style = type.body,
            color = colors.inkPrimary,
        )
    }
}

private fun formatEventTime(epochMs: Long): String {
    val zoned = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    return if (DateUtils.isToday(epochMs)) {
        clockFormatter.format(zoned)
    } else {
        dateTimeFormatter.format(zoned)
    }
}
