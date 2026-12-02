package com.alfred.wearbridge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.MainViewModel
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Check-result icon: null = checking. */
@Composable
fun StatusIcon(ok: Boolean?, modifier: Modifier = Modifier) {
    when (ok) {
        null -> InfiniteProgressIndicator(modifier = modifier.size(20.dp))
        true -> Icon(MiuixIcons.Ok, "正常", modifier.size(22.dp), tint = MiuixTheme.colorScheme.primary)
        false -> Icon(MiuixIcons.Close, "未通过", modifier.size(22.dp), tint = MiuixTheme.colorScheme.error)
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = 28.dp, vertical = 8.dp),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
fun BottomSpacer() = Spacer(Modifier.height(16.dp))

val CardModifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 6.dp)

/** Output dialog for a failed Root operation. */
@Composable
fun FailureDialog(failure: MainViewModel.Failure?, onDismiss: () -> Unit) {
    OverlayDialog(
        show = failure != null,
        title = failure?.title?.let { "$it 失败" },
        onDismissRequest = onDismiss,
    ) {
        Text(
            text = failure?.output.orEmpty(),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(16.dp))
        TextButton(text = "知道了", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    OverlayDialog(show = show, title = title, summary = summary, onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
            TextButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

fun dndFilterLabel(filter: Int): String = when (filter) {
    android.app.NotificationManager.INTERRUPTION_FILTER_ALL -> "关闭"
    android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "仅限优先打扰"
    android.app.NotificationManager.INTERRUPTION_FILTER_ALARMS -> "仅限闹钟"
    android.app.NotificationManager.INTERRUPTION_FILTER_NONE -> "完全静音"
    else -> "未知"
}
