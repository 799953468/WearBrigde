package com.alfred.wearbridge.ui.dashboard

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val INLINE_EVENT_LIMIT = 5

private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dateTimeFormatter = DateTimeFormatter.ofPattern("M/d HH:mm")

/**
 * Compact, filterable recent event log card with an inline segmented filter
 * and full-history bottom sheet.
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "最近事件",
                modifier = Modifier.weight(1f),
                style = type.tileTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )

            // Compact inline filter pill track
            if (events.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .clip(WearBridgeTokens.SegmentOuterShape)
                        .background(colors.well)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EventFilter.entries.forEach { option ->
                        val selected = filter == option
                        val shortLabel = when (option) {
                            EventFilter.ALL -> "全部"
                            EventFilter.WATCH_TO_PHONE -> "表→机"
                            EventFilter.PHONE_TO_WATCH -> "机→表"
                        }
                        Box(
                            modifier = Modifier
                                .clip(WearBridgeTokens.SegmentInnerShape)
                                .background(if (selected) colors.card else androidx.compose.ui.graphics.Color.Transparent)
                                .clickable(
                                    role = Role.Tab,
                                    onClick = { filter = option },
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = shortLabel,
                                style = type.micro.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (selected) colors.inkPrimary else colors.inkSecondary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = when {
                        !reportEventsEnabled -> "事件记录已关闭，开启后可在此查看同步历史"
                        events.isEmpty() -> "暂无联动记录，触发勿扰或闹钟同步后自动显示"
                        else -> "当前筛选方向暂无记录"
                    },
                    modifier = Modifier.weight(1f),
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
                if (!reportEventsEnabled) {
                    ActionChip(
                        text = "开启",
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
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = WearBridgeTokens.DividerThickness,
                        color = colors.divider,
                    )
                }
                EventRow(record)
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (filtered.size > INLINE_EVENT_LIMIT) {
                    Text(
                        text = "查看全部 ${filtered.size} 条",
                        style = type.label,
                        color = colors.primary,
                        modifier = Modifier
                            .clip(WearBridgeTokens.ChipShape)
                            .clickable(role = Role.Button, onClick = { showAllSheet = true })
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                } else {
                    Spacer(Modifier.width(1.dp))
                }
                Text(
                    text = "清空记录",
                    style = type.caption,
                    color = colors.inkTertiary,
                    modifier = Modifier
                        .clip(WearBridgeTokens.ChipShape)
                        .clickable(role = Role.Button, onClick = { showClearConfirm = true })
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                )
            }
        }
    }

    WindowBottomSheet(
        show = showAllSheet,
        title = "全部联动事件（${filtered.size}）",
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
                        modifier = Modifier.padding(start = 16.dp),
                        thickness = WearBridgeTokens.DividerThickness,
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
    val isFaultMessage = record.message.contains("异常") ||
        record.message.contains("失败") ||
        record.message.contains("熔断")
    val dotColor = when {
        isFaultMessage -> colors.danger
        record.direction == SyncDirection.WATCH_TO_PHONE -> colors.primary
        record.direction == SyncDirection.PHONE_TO_WATCH -> colors.teal
        else -> colors.inkTertiary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .background(dotColor, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = formatEventTime(record.time),
            modifier = Modifier
                .widthIn(min = 60.dp)
                .padding(top = 1.dp),
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
            softWrap = false,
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
