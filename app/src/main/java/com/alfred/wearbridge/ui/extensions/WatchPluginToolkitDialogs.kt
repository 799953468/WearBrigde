package com.alfred.wearbridge.ui.extensions

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

internal data class ParsedWatchPkgItem(
    val packageName: String,
    val tag: String,
)

internal fun parseWatchPackageListOutput(rawText: String): List<ParsedWatchPkgItem> {
    if (rawText.isBlank()) {
        return emptyList()
    }
    val seen = LinkedHashMap<String, String>()
    for (rawLine in rawText.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("[pkg.disabled]") -> {
                val pkgsPart = line.substringAfter("pkgs=", "").trim()
                if (pkgsPart.isNotEmpty() && pkgsPart != "none") {
                    for (pkg in pkgsPart.split(',')) {
                        val clean = pkg.trim()
                        if (clean.contains('.')) {
                            seen[clean] = "已冻结"
                        }
                    }
                }
            }

            line.startsWith("[pkg.third_party]") -> {
                val pkgsPart = line.substringAfter("pkgs=", "").trim()
                if (pkgsPart.isNotEmpty() && pkgsPart != "none") {
                    for (pkg in pkgsPart.split(',')) {
                        val clean = pkg.trim()
                        if (clean.contains('.') && !seen.containsKey(clean)) {
                            seen[clean] = "第三方"
                        }
                    }
                }
            }

            line.startsWith("[pkg.safe_state]") -> {
                val statesPart = line.substringAfter("states=", "").trim()
                if (statesPart.isNotEmpty() && statesPart != "none") {
                    for (entry in statesPart.split(',')) {
                        val eq = entry.indexOf('=')
                        if (eq > 0) {
                            val clean = entry.substring(0, eq).trim()
                            val state = entry.substring(eq + 1).trim()
                            if (clean.contains('.') && !seen.containsKey(clean)) {
                                seen[clean] = if (state == "frozen") "已冻结" else "系统可精简"
                            }
                        }
                    }
                }
            }
        }
    }
    return seen.entries.map { (pkg, tag) -> ParsedWatchPkgItem(pkg, tag) }
}

internal fun parseWatchClipboardResult(rawText: String): String? {
    if (rawText.isBlank()) {
        return null
    }
    for (rawLine in rawText.lineSequence()) {
        val line = rawLine.trim()
        if (line.startsWith("[tweak.clipboard]")) {
            val idx = line.indexOf("text=")
            if (idx >= 0) {
                return line.substring(idx + 5)
                    .replace("\\n", "\n")
                    .replace("\\r", "\r")
                    .replace("\\\\", "\\")
            }
        }
    }
    return null
}

@Composable
internal fun CustomPackageDialog(
    show: Boolean,
    isExecuting: Boolean = false,
    lastResultText: String = "",
    onRequestPackageList: () -> Unit = {},
    onDismiss: () -> Unit,
    onExecute: (action: String, pkg: String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var pkg by remember(show) { mutableStateOf("") }
    val parsedPackages = remember(lastResultText) { parseWatchPackageListOutput(lastResultText) }
    val query = pkg.trim().lowercase()
    val filteredPackages = remember(parsedPackages, query) {
        if (query.isEmpty()) {
            parsedPackages.take(24)
        } else {
            parsedPackages.filter { item -> item.packageName.lowercase().contains(query) }.take(24)
        }
    }
    val valid = pkg.trim().contains('.')
    WindowDialog(
        show = show,
        title = "管理手表指定应用",
        summary = "输入包名或点击「读取手表包列表」直接点选，执行冻结、启用或卸载（核心系统组件自动保护拦截）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolkitInputField(
                value = pkg,
                onValueChange = { pkg = it },
                placeholder = "输入包名搜索或直接填写，如 com.samsung.android.bixby.agent",
            )
            TextButton(
                text = if (isExecuting) "正在读取手表应用清单…" else "读取手表已装 / 已冻结包列表",
                enabled = !isExecuting,
                onClick = onRequestPackageList,
                modifier = Modifier.fillMaxWidth(),
            )
            if (filteredPackages.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 170.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "点击填入包名（已匹配 ${filteredPackages.size} 项）：",
                        style = type.caption,
                        color = colors.inkSecondary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        filteredPackages.forEach { item ->
                            ToolkitPresetChip(
                                text = "${item.packageName.substringAfterLast('.')} (${item.tag})",
                                selected = pkg.trim() == item.packageName,
                                onClick = { pkg = item.packageName },
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "冻结",
                    enabled = valid,
                    onClick = { onExecute("disable", pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "启用",
                    enabled = valid,
                    onClick = { onExecute("enable", pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "卸载",
                    enabled = valid,
                    onClick = { onExecute("uninstall", pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CustomDpiDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (value: String) -> Unit,
) {
    var dpi by remember(show) { mutableStateOf("320") }
    WindowDialog(
        show = show,
        title = "调整手表显示密度 (DPI)",
        summary = "数值越小单屏内容越多，允许范围 240 ~ 440，可随时恢复默认。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolkitInputField(
                value = dpi,
                onValueChange = { dpi = it.filter(Char::isDigit).take(3) },
                placeholder = "240 ~ 440，例如 300 / 320 / 340",
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("280", "300", "320", "340").forEach { preset ->
                    ToolkitPresetChip(
                        text = preset,
                        selected = dpi == preset,
                        onClick = { dpi = preset },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "恢复默认",
                    onClick = { onExecute("reset") },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用 DPI",
                    enabled = (dpi.toIntOrNull() ?: 0) in 240..440,
                    onClick = { onExecute(dpi) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun CustomPermissionDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onGrantPermission: (pkg: String, perm: String) -> Unit,
    onEnableNotiListener: (component: String) -> Unit,
) {
    var pkg by remember(show) { mutableStateOf("") }
    var perm by remember(show) { mutableStateOf("android.permission.WRITE_SECURE_SETTINGS") }

    WindowDialog(
        show = show,
        title = "手表应用授权与通知监听",
        summary = "填包名与权限名可直接授予；若包名栏填写 包名/Service类名，可点击启用通知监听。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolkitInputField(
                value = pkg,
                onValueChange = { pkg = it },
                placeholder = "包名（或 包名/Service类名）",
            )
            ToolkitInputField(
                value = perm,
                onValueChange = { perm = it },
                placeholder = "权限名，如 android.permission.WRITE_SECURE_SETTINGS",
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    "WRITE_SECURE_SETTINGS" to "android.permission.WRITE_SECURE_SETTINGS",
                    "后台传感器" to "android.permission.BODY_SENSORS_BACKGROUND",
                    "悬浮窗" to "android.permission.SYSTEM_ALERT_WINDOW",
                    "修改系统设置" to "android.permission.WRITE_SETTINGS",
                ).forEach { (label, fullPerm) ->
                    ToolkitPresetChip(
                        text = label,
                        selected = perm == fullPerm,
                        onClick = { perm = fullPerm },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "通知监听",
                    enabled = pkg.trim().contains('/'),
                    onClick = { onEnableNotiListener(pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "授予权限",
                    enabled = pkg.trim().contains('.') && !pkg.trim().contains('/') && perm.trim().length >= 4,
                    onClick = { onGrantPermission(pkg.trim(), perm.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CustomGestureDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onSetAssistant: (component: String) -> Unit,
    onSetGestureApp: (component: String) -> Unit,
) {
    var component by remember(show) { mutableStateOf("") }
    WindowDialog(
        show = show,
        title = "自定义抬腕助手与手势启动",
        summary = "输入目标应用包名或组件名（留空并提交表示清除当前绑定）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolkitInputField(
                value = component,
                onValueChange = { component = it },
                placeholder = "例如 com.eg.android.AlipayGphone 或留空清除",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "抬腕助手",
                    onClick = { onSetAssistant(component.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "手势启动",
                    onClick = { onSetGestureApp(component.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CustomBgSuppressDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (action: String, pkg: String) -> Unit,
) {
    var pkg by remember(show) { mutableStateOf("") }
    val valid = pkg.trim().contains('.')
    WindowDialog(
        show = show,
        title = "手表应用后台压制 / 解除",
        summary = "压制后台会将应用设为 restricted 分桶并禁止后台运行与 WakeLock（不影响前台手动打开，核心系统及健康传感器监测应用自动拦截）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolkitInputField(
                value = pkg,
                onValueChange = { pkg = it },
                placeholder = "例如 com.tencent.watchwechat",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "压制后台",
                    enabled = valid,
                    onClick = { onExecute("suppress_bg", pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
                TextButton(
                    text = "解除限制",
                    enabled = valid,
                    onClick = { onExecute("release_bg", pkg.trim()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun WatchClipboardDialog(
    show: Boolean,
    isExecuting: Boolean,
    lastResultText: String,
    onDismiss: () -> Unit,
    onSendToWatch: (text: String) -> Unit,
    onReadFromWatch: () -> Unit,
    onCopyToPhone: (text: String) -> Unit,
) {
    val context = LocalContext.current
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var draft by remember(show) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        val initial = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        mutableStateOf(initial)
    }
    val watchClipboard = remember(lastResultText) { parseWatchClipboardResult(lastResultText) }

    WindowDialog(
        show = show,
        title = "跨端剪贴板同步",
        summary = "无需开启远程控屏即可直接向手表剪贴板推送密码/文本，或读取手表当前剪贴板。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolkitInputField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = "输入要写入手表剪贴板的文字或密码…",
            )
            if (!watchClipboard.isNullOrEmpty()) {
                Text(
                    text = "手表当前剪贴板：${watchClipboard.take(120)}",
                    style = type.caption,
                    color = colors.inkSecondary,
                )
                TextButton(
                    text = "复制手表剪贴板到手机",
                    onClick = { onCopyToPhone(watchClipboard) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = if (isExecuting) "读取中…" else "读手表剪贴板",
                    enabled = !isExecuting,
                    onClick = onReadFromWatch,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "推送到手表",
                    enabled = draft.isNotEmpty() && !isExecuting,
                    onClick = { onSendToWatch(draft) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            TextButton(
                text = "关闭",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
internal fun CustomLogcatDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (lines: Int, tag: String) -> Unit,
) {
    var rawLines by remember(show) { mutableStateOf("300") }
    var tag by remember(show) { mutableStateOf("") }
    val parsedLines = rawLines.toIntOrNull()
    val validLines = parsedLines != null && parsedLines in 30..500

    WindowDialog(
        show = show,
        title = "过滤抓取手表 Logcat",
        summary = "自定义抓取行数（30 ~ 500 行）与可选 Tag 过滤（留空表示抓取全部 Tag）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolkitInputField(
                value = rawLines,
                onValueChange = { rawLines = it.filter(Char::isDigit).take(3) },
                placeholder = "行数 30 ~ 500，例如 150 / 300 / 500",
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("100", "200", "300", "500").forEach { preset ->
                    ToolkitPresetChip(
                        text = "${preset}行",
                        selected = rawLines == preset,
                        onClick = { rawLines = preset },
                    )
                }
            }
            ToolkitInputField(
                value = tag,
                onValueChange = { tag = it },
                placeholder = "可选 Tag（如 DirtyFrag / WatchLink，留空抓取全部）",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "开始抓取",
                    enabled = validLines,
                    onClick = {
                        if (parsedLines != null) {
                            onExecute(parsedLines, tag.trim())
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
