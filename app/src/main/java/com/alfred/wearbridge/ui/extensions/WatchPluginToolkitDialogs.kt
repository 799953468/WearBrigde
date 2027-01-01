package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

@Composable
internal fun CustomPackageDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (action: String, pkg: String) -> Unit,
) {
    var pkg by remember(show) { mutableStateOf("") }
    val valid = pkg.trim().contains('.')
    WindowDialog(
        show = show,
        title = "管理手表指定应用",
        summary = "输入完整包名执行冻结、启用或卸载（核心系统组件已受保护拦截）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolkitInputField(
                value = pkg,
                onValueChange = { pkg = it },
                placeholder = "例如 com.samsung.android.bixby.agent",
            )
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
