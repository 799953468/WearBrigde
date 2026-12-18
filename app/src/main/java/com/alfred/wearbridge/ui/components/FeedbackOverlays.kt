package com.alfred.wearbridge.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.BuildConfig
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.update.UpdateInfo
import com.alfred.wearbridge.presentation.TaskFailure
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog

/** Floating progress pill displayed while a Root or Health background task is running. */
@Composable
fun BusyBanner(
    taskTitle: String?,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    AnimatedVisibility(
        visible = taskTitle != null,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .clip(WearBridgeTokens.PillShape)
                .background(colors.card)
                .border(WearBridgeTokens.HairlineBorder, colors.primary.copy(alpha = 0.4f), WearBridgeTokens.PillShape)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            InfiniteProgressIndicator(modifier = Modifier.size(16.dp))
            Text(
                text = "正在执行：${taskTitle.orEmpty()}…",
                style = WearBridgeTheme.typography.label,
                color = colors.inkPrimary,
            )
        }
    }
}

/** Monospace scrollable output dialog for a failed Root or health command, with 1-tap copy. */
@Composable
fun FailureDialog(
    failure: TaskFailure?,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowDialog(
        show = failure != null,
        title = failure?.let { "${it.title} 失败" },
        onDismissRequest = onDismiss,
    ) {
        val output = failure?.output.orEmpty()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .clip(WearBridgeTokens.TileShape)
                .background(colors.well)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                text = output,
                style = type.monoMeta,
                color = colors.inkSecondary,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TextButton(
                text = "复制日志",
                onClick = { onCopy(output) },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = "知道了",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/** Reusable two-button confirmation dialog. */
@Composable
fun ConfirmDialog(
    show: Boolean,
    title: String,
    summary: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WindowDialog(
        show = show,
        title = title,
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = confirmText,
                onClick = onConfirm,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

/** Bottom sheet displaying GitHub release notes and download CTA. */
@Composable
fun ReleaseNotesSheet(
    update: UpdateInfo?,
    show: Boolean,
    onDownload: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowBottomSheet(
        show = show && update != null,
        title = update?.let { "发现新版本 ${it.tag}" },
        onDismissRequest = onDismiss,
    ) {
        if (update != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusPill(
                        text = if (update.isPrerelease) "测试版" else "正式版",
                        contentColor = if (update.isPrerelease) colors.warning else colors.bridgeActive,
                        containerColor = if (update.isPrerelease) colors.warningContainer else colors.bridgeActiveContainer,
                    )
                    StatusPill(
                        text = "当前 ${BuildConfig.VERSION_NAME}",
                        contentColor = colors.inkSecondary,
                        containerColor = colors.well,
                    )
                    StatusPill(
                        text = "最新 ${update.tag}",
                        contentColor = if (update.isPrerelease) colors.warning else colors.primary,
                        containerColor = if (update.isPrerelease) colors.warningContainer else colors.primaryContainer,
                    )
                    if (update.publishedAt.isNotBlank()) {
                        Text(
                            text = update.publishedAt.take(10),
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .clip(WearBridgeTokens.TileShape)
                        .background(colors.well)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    Text(
                        text = update.notes.ifBlank { "此版本通过 GitHub Releases 发布，点击下方按钮前往下载页查看完整更新说明。" },
                        style = type.cardSummary,
                        color = colors.inkPrimary,
                    )
                }

                TextButton(
                    text = "前往 GitHub 下载",
                    onClick = {
                        onDismiss()
                        onDownload(update.releaseUrl)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

private data class ScopeEntry(
    val name: String,
    val pkg: String,
    val role: String,
    val required: Boolean,
)

private val ScopeEntries = listOf(
    ScopeEntry(
        "Galaxy Watch 插件 (Watch8+)",
        PackageNames.PLUGIN,
        "双向勿扰/影院/时钟/日历联动、电量遥测、Wi-Fi 同步、实况/相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch7 插件",
        PackageNames.PLUGIN_WATCH7,
        "Watch7 全套双向同步、电量遥测、Wi-Fi 同步、实况/相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "Galaxy Watch 插件 (Watch4~6)",
        PackageNames.WATER_PLUGIN,
        "Watch4/5/6/FE 全套双向同步、电量遥测、Wi-Fi 同步、实况/相机/录音桥接与穿戴解锁",
        true,
    ),
    ScopeEntry(
        "系统时钟 (小米时钟)",
        PackageNames.DESKCLOCK,
        "手机闹钟、倒计时与世界时钟双向同步、响铃提醒推送与手表端控制",
        false,
    ),
    ScopeEntry(
        "三星健康",
        PackageNames.SHEALTH,
        "中国区与进阶特性解锁、21 类手表健康与运动数据无头导出",
        false,
    ),
    ScopeEntry(
        "三星健康监测器",
        PackageNames.SHM,
        "ECG 心电图与血压监测地区解锁及可选年龄限制解除",
        false,
    ),
    ScopeEntry(
        "三星智能卡 (Gear)",
        PackageNames.SPAY_GEAR,
        "设备解锁、跳过更新检测与账号令牌修复",
        false,
    ),
    ScopeEntry(
        "小米运动健康",
        PackageNames.MI_HEALTH,
        "后台无头接收并写入 21 类手表健康、运动与睡眠数据",
        false,
    ),
    ScopeEntry(
        "三星生活助手",
        PackageNames.SREMINDER,
        "解锁非三星与 GMS 限制，将 HyperOS 快递/取件码、高铁、航班与打车信息注入手表原生生活助手",
        false,
    ),
)

/** Bottom sheet listing all LSPosed scope packages with 1-tap copy actions. */
@Composable
fun ScopeInfoSheet(
    show: Boolean,
    onCopyPackage: (label: String, pkg: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    WindowBottomSheet(
        show = show,
        title = "LSPosed 作用域清单",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 500.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = "共 ${ScopeEntries.size} 个支持作用域（手表插件按已安装机型勾选其一即可）；启用模块或修改作用域后，请重启手机让 Hook 生效。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )
            Spacer(Modifier.height(12.dp))
            ScopeEntries.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = colors.divider,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = entry.name,
                                modifier = Modifier.weight(1f, fill = false),
                                style = type.cardTitle,
                                color = colors.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            StatusPill(
                                text = if (entry.required) "必需" else "扩展",
                                contentColor = if (entry.required) colors.primary else colors.inkSecondary,
                                containerColor = if (entry.required) colors.primaryContainer else colors.well,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = entry.pkg,
                            style = type.monoMeta,
                            color = colors.inkTertiary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = entry.role,
                            style = type.caption,
                            color = colors.inkSecondary,
                        )
                    }
                    ActionChip(
                        text = "复制",
                        icon = MiuixIcons.Copy,
                        onClick = { onCopyPackage(entry.name, entry.pkg) },
                    )
                }
            }
        }
    }
}
