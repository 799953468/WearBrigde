package com.alfred.wearbridge.ui.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.CollapsibleSectionCard
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.WearBridgeIcons
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.window.WindowDialog

private val silentApkMimeTypes = arrayOf(
    "application/vnd.android.package-archive",
    "application/octet-stream",
)

private data class PendingCommandConfirm(
    val title: String,
    val summary: String,
    val confirmText: String,
    val command: WatchPluginCommand,
    val args: String = "",
)

/**
 * 4 distinct collapsible accordion groups organizing all 55+ watch-side privileged actions:
 * 1. 健康监测与实验室解锁 (SHM 7 + SHealth Labs 4)
 * 2. 系统保护与应用管理 (OTA 3 + Native Apps 5 + Data Layer Silent APK & Package Manage 5)
 * 3. 省电优化与后台控制 (Power Audit/Doze 6 + Bg Suppress & Tier Debloat 7)
 * 4. 模式直控与系统调优 (Compact dual-action mode/tweak rows + segmented presets + Diagnostics 4 + CSC 5)
 *
 * Uses a unified tactile button hierarchy ([ToolkitCommandChip] & uniform [CompactSegmentButton])
 * so peer watch-plugin operations never mix arbitrary solid-blue, pale-blue, and borderless-white chips.
 */
@Composable
fun WatchPluginToolkitSections(
    state: AppUiState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val plugin = state.watchPlugin
    val canSend = plugin.connected &&
        !plugin.executing &&
        !plugin.silentApkUploading &&
        plugin.securityError == null

    var pendingConfirm by remember { mutableStateOf<PendingCommandConfirm?>(null) }
    var showPkgDialog by remember { mutableStateOf(false) }
    var showDpiDialog by remember { mutableStateOf(false) }
    var showPermDialog by remember { mutableStateOf(false) }
    var showGestureDialog by remember { mutableStateOf(false) }
    var showBgSuppressDialog by remember { mutableStateOf(false) }

    val silentApkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            onAction(AppUiAction.SilentInstallWatchApk(uri = uri, downgrade = true, grantAll = false))
        }
    }

    fun dispatch(command: WatchPluginCommand, args: String = "") {
        onAction(AppUiAction.RunWatchPluginCommand(command, args))
    }

    fun askConfirm(
        title: String,
        summary: String,
        confirmText: String,
        command: WatchPluginCommand,
        args: String = "",
    ) {
        pendingConfirm = PendingCommandConfirm(
            title = title,
            summary = summary,
            confirmText = confirmText,
            command = command,
            args = args,
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.CardGap),
    ) {
        // =====================================================================
        // Accordion 1: 健康监测与实验室解锁 (SHM + Watch SHealth Labs + Apnea)
        // =====================================================================
        CollapsibleSectionCard(
            title = "健康监测与实验室解锁",
            subtitle = "心电图、血压、睡眠呼吸暂停与健康实验室",
            icon = WearBridgeIcons.HeartPulse,
            iconTint = colors.primary,
            iconContainer = colors.primaryContainer,
            initiallyExpanded = false,
        ) {
            ToolkitSubBlock(
                title = "三星健康监测器 (SHM)",
            ) {
                ToolkitCommandChip(
                    text = "SHM 状态",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.SHM_TOOLKIT, argsObj("action" to "status")) },
                )
                ToolkitCommandChip(
                    text = "SHM 全家桶解锁",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "一键解锁 SHM 全套功能？",
                            summary = "同时解锁睡眠呼吸暂停、IHRN、BP/ECG 与年龄限制，并补授所需传感器权限。",
                            confirmText = "全套解锁",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = argsObj("action" to "unlock_all"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "解锁睡眠呼吸暂停",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "解锁睡眠呼吸暂停？",
                            summary = "将在手表端使用 SHM 原生密钥写入 VERSION_1_AND_2 并补授血氧/传感器权限。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.UNLOCK_SLEEP_APNEA,
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "解锁 IHRN 心律",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "解锁 IHRN 不规则心律？",
                            summary = "写入手表端 IHRN 启用标记并补授后台传感器权限。",
                            confirmText = "解锁 IHRN",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = argsObj("action" to "unlock_ihrn"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "解锁 BP / ECG",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "解锁手表端 BP / ECG？",
                            summary = "写入手表端血压与心电图服务可用及条款标记，并补授传感器权限。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = argsObj("action" to "unlock_bp_ecg"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "血压校准续期",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "续期血压 28 天校准？",
                            summary = "将手表端上次血压校准时间戳刷新为当前时间（需已完成过首次血压计校准）。",
                            confirmText = "立即续期",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = argsObj("action" to "renew_bp_cal"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "解除 22 岁限制",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "解除手表端 22 岁限制？",
                            summary = "将在手表 SHM 档案中写入合规出生年份并放行年龄校验。",
                            confirmText = "解除限制",
                            command = WatchPluginCommand.SHM_TOOLKIT,
                            args = argsObj("action" to "bypass_age"),
                        )
                    },
                )
            }

            CardDivider()

            ToolkitSubBlock(
                title = "手表端三星健康实验室",
                subtitle = "抗氧化 · 血管负荷 · 睡眠肤温",
            ) {
                ToolkitCommandChip(
                    text = "检查配置",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.SHEALTH_LABS, argsObj("action" to "status")) },
                )
                ToolkitCommandChip(
                    text = "解锁实验室功能",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "解锁手表三星健康实验室？",
                            summary = "将备份原配置并开启抗氧化指数、血管负荷、睡眠/经期肤温开关（需硬件支持）。",
                            confirmText = "开始解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = argsObj("action" to "unlock_labs"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "解锁（含血压趋势）",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "含血压趋势一起解锁？",
                            summary = "注意：三星健康中「血压趋势」与「血管负荷」存在互斥逻辑，请按需选择。",
                            confirmText = "继续解锁",
                            command = WatchPluginCommand.SHEALTH_LABS,
                            args = argsObj("action" to "unlock_labs", "includeBpTrend" to true),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "恢复默认配置",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.SHEALTH_LABS, argsObj("action" to "restore_labs")) },
                )
            }
        }

        // =====================================================================
        // Accordion 2: 系统保护与应用管理 (OTA + Native Apps + Data Layer APK/Pkg)
        // =====================================================================
        CollapsibleSectionCard(
            title = "系统保护与应用管理",
            subtitle = "OTA 更新保护、预装应用管理与静默安装",
            icon = WearBridgeIcons.PackageInstall,
            iconTint = colors.primary,
            iconContainer = colors.primaryContainer,
            initiallyExpanded = false,
        ) {
            ToolkitSubBlock(
                title = "OTA 更新保护",
            ) {
                ToolkitCommandChip(
                    text = "检查状态",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.FOTA_GUARD, argsObj("action" to "status")) },
                )
                ToolkitCommandChip(
                    text = "一键冻结 OTA",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "冻结手表 OTA 系统更新？",
                            summary = "将冻结 wssyncmldm、SOAgent 与向导 FOTA 组件，重启后保持生效，随时可一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.FOTA_GUARD,
                            args = argsObj("action" to "freeze"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "恢复 OTA",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.FOTA_GUARD, argsObj("action" to "restore")) },
                )
            }

            CardDivider()

            ToolkitSubBlock(
                title = "原生隐藏应用解锁",
            ) {
                ToolkitCommandChip(
                    text = "检查状态",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.NATIVE_APPS, argsObj("action" to "status")) },
                )
                ToolkitCommandChip(
                    text = "一键全部启用",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.NATIVE_APPS, argsObj("action" to "enable_all")) },
                )
                ToolkitCommandChip(
                    text = "仅相机控制器",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            argsObj("action" to "enable", "pkg" to "com.samsung.android.watch.cameracontroller"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "仅人像表盘",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            argsObj("action" to "enable", "pkg" to "com.samsung.android.watch.watchface.portrait"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "仅生活助手",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.NATIVE_APPS,
                            argsObj("action" to "enable", "pkg" to "com.samsung.android.app.sreminder"),
                        )
                    },
                )
            }

            CardDivider()

            ToolkitSubBlock(
                title = "Data Layer 静默安装与精简",
                subtitle = "支持覆盖降级（独立于三星插件）",
            ) {
                ToolkitCommandChip(
                    text = if (plugin.silentApkUploading) {
                        val pct = plugin.silentApkUploadProgress?.let { "${(it * 100).toInt()}%" } ?: "…"
                        "传输中 $pct"
                    } else {
                        "选 APK 静默安装"
                    },
                    enabled = canSend,
                    onClick = { silentApkPicker.launch(silentApkMimeTypes) },
                )
                ToolkitCommandChip(
                    text = "应用清单",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.PACKAGE_MANAGE, argsObj("action" to "list")) },
                )
                ToolkitCommandChip(
                    text = "一键安全精简",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "执行安全精简？",
                            summary = "将冻结诊断遥测 (DiagMon/DQAgent)、自检工具与 Bixby 语音唤醒以省电，可随时一键恢复。",
                            confirmText = "开始精简",
                            command = WatchPluginCommand.PACKAGE_MANAGE,
                            args = argsObj("action" to "debloat_safe"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "恢复精简项",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.PACKAGE_MANAGE, argsObj("action" to "restore_safe")) },
                )
                ToolkitCommandChip(
                    text = "管理指定包名",
                    enabled = canSend,
                    onClick = { showPkgDialog = true },
                )
            }
        }

        // =====================================================================
        // Accordion 3: 省电与后台压制 (Power Optimize)
        // =====================================================================
        CollapsibleSectionCard(
            title = "省电优化与后台控制",
            subtitle = "耗电诊断、深度休眠调优与后台唤醒限制",
            icon = WearBridgeIcons.BatteryBolt,
            iconTint = colors.primary,
            iconContainer = colors.primaryContainer,
            initiallyExpanded = false,
        ) {
            ToolkitSubBlock(
                title = "耗电体检与一键省电",
                subtitle = "健康与传感器组件自动豁免",
            ) {
                ToolkitCommandChip(
                    text = "耗电体检",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.POWER_OPTIMIZE, argsObj("action" to "audit")) },
                )
                ToolkitCommandChip(
                    text = "一键无痛省电",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "执行一键无痛省电？",
                            summary = "关闭 Wi-Fi/BLE 常驻扫描与位置自动时区，启用 15 秒缓存进程冻结器，冻结 L1 遥测/画像并温和压制冗余跨设备后台（重启保留，可随时还原）。",
                            confirmText = "立即生效",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "apply_safe"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "深度省电 + Doze",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "执行深度省电与 Doze 调优？",
                            summary = "在无痛省电基础上：将夜间 Deep Doze 维护间隔从 28 分钟拉长至 1~3 小时（健康与传感器监测应用自动豁免），冻结 Bixby 语音套件并精简非核心系统白名单，可随时一键还原。",
                            confirmText = "深度优化",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "apply_deep", "includeBixby" to true),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "仅调优 Doze/冻结器",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.POWER_OPTIMIZE,
                            argsObj("action" to "tune_doze", "mode" to "optimize"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "还原 Doze/扫描",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.POWER_OPTIMIZE,
                            argsObj("action" to "tune_doze", "mode" to "reset"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "一键全部还原",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "还原全部省电与后台改动？",
                            summary = "将恢复所有分级精简包、解除预设与应用后台限制，并重置 Doze 参数、射频扫描与系统白名单。",
                            confirmText = "全部还原",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "restore_all"),
                        )
                    },
                )
            }

            CardDivider()

            ToolkitSubBlock(
                title = "后台压制与分级精简",
            ) {
                ToolkitCommandChip(
                    text = "压制第三方后台",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "批量压制非核心应用后台？",
                            summary = "将非核心第三方应用的待机分桶设为 restricted 并禁止后台唤醒与 WakeLock；自动跳过三星健康、SHM、Health Services、跌倒检测、所有声明体征/健康传感器权限的应用及闹钟/支付/WearBridge。",
                            confirmText = "开始压制",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "suppress_third_party"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "指定包压制 / 解除",
                    enabled = canSend,
                    onClick = { showBgSuppressDialog = true },
                )
                ToolkitCommandChip(
                    text = "冻 L1 遥测广告",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "冻结 L1 遥测与广告组件？",
                            summary = "冻结 DiagMon、DQAgent、SelfDiagnostics、Runestone 行为画像及 Android 广告/联邦学习组件。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "debloat_tier", "tier" to "l1", "mode" to "freeze"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "冻 Bixby 语音",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "冻结 Bixby 语音套件？",
                            summary = "冻结 Bixby 主体、语音唤醒与智能语音服务并清除抬腕助手绑定，释放约 110 MB 内存。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "debloat_tier", "tier" to "bixby", "mode" to "freeze"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "冻 L2 跨设备协同",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "冻结 L2 跨设备协同组件？",
                            summary = "冻结非三星手机基本无用的 MCFDS、MDEC、SCloud、SmartThings、Buds 控制器与眼镜扩展，可随时一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "debloat_tier", "tier" to "l2", "mode" to "freeze"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "冻 SMT 语音合成",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "冻结三星语音合成 (SMT)？",
                            summary = "不使用手表朗读/语音播报时可冻结，可释放约 160 MB 常驻内存；需要时可一键恢复。",
                            confirmText = "立即冻结",
                            command = WatchPluginCommand.POWER_OPTIMIZE,
                            args = argsObj("action" to "debloat_tier", "tier" to "tts", "mode" to "freeze"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "恢复精简包",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.POWER_OPTIMIZE,
                            argsObj("action" to "debloat_tier", "tier" to "all", "mode" to "restore"),
                        )
                    },
                )
            }
        }

        // =====================================================================
        // Accordion 4: 模式直控、参数调优与 CSC 伪装 (Modes + Tweaks + Diag + CSC)
        // =====================================================================
        CollapsibleSectionCard(
            title = "模式直控与系统调优",
            subtitle = "模式开关、显示参数调优、日志诊断与地区伪装",
            icon = WearBridgeIcons.WatchTerminal,
            iconTint = colors.primary,
            iconContainer = colors.primaryContainer,
            initiallyExpanded = false,
        ) {
            // Sub-block A: Watch Mode Direct Control with compact dual-action rows
            ToolkitStructuredBlock(
                title = "手表模式直控",
                headerAction = {
                    ToolkitCommandChip(
                        text = "读取模式",
                        enabled = canSend,
                        onClick = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "status")) },
                    )
                },
            ) {
                DualCommandControlRow(
                    title = "睡眠模式",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "bedtime", "value" to "on")) },
                    onDisable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "bedtime", "value" to "off")) },
                )
                DualCommandControlRow(
                    title = "影院模式",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "theater", "value" to "on")) },
                    onDisable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "theater", "value" to "off")) },
                )
                DualCommandControlRow(
                    title = "勿扰模式",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "dnd", "value" to "priority")) },
                    onDisable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "dnd", "value" to "off")) },
                )
                DualCommandControlRow(
                    title = "省电模式",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "battery_saver", "value" to "on")) },
                    onDisable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "battery_saver", "value" to "off")) },
                )
                DualCommandControlRow(
                    title = "水中锁定",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "water_lock", "value" to "on")) },
                    onDisable = { dispatch(WatchPluginCommand.MODE_CONTROL, argsObj("action" to "water_lock", "value" to "off")) },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "飞行模式",
                        modifier = Modifier.weight(1f),
                        style = WearBridgeTheme.typography.label.copy(fontWeight = FontWeight.Medium),
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ToolkitCommandChip(
                        text = "开启飞行模式",
                        enabled = canSend,
                        caution = true,
                        onClick = {
                            askConfirm(
                                title = "开启手表飞行模式？",
                                summary = "开启飞行模式后会立即断开蓝牙与无线连接，需在手表端手动关闭恢复。",
                                confirmText = "确认开启",
                                command = WatchPluginCommand.MODE_CONTROL,
                                args = argsObj("action" to "airplane", "value" to "on"),
                            )
                        },
                    )
                }
            }

            CardDivider()

            // Sub-block B: System Tweaks with segmented presets + dual-action rows + custom dialogs
            ToolkitStructuredBlock(
                title = "系统参数调优",
                headerAction = {
                    ToolkitCommandChip(
                        text = "读取参数",
                        enabled = canSend,
                        onClick = { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "status")) },
                    )
                },
            ) {
                PresetActionRow(
                    title = "动画倍率",
                    enabled = canSend,
                    options = listOf(
                        "0x" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "anim", "scale" to "0")) },
                        "0.5x" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "anim", "scale" to "0.5")) },
                        "1.0x" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "anim", "scale" to "1.0")) },
                    ),
                )
                PresetActionRow(
                    title = "息屏超时",
                    enabled = canSend,
                    options = listOf(
                        "15秒" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "timeout", "ms" to 15_000)) },
                        "2分" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "timeout", "ms" to 120_000)) },
                        "5分" to { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "timeout", "ms" to 300_000)) },
                    ),
                )
                DualCommandControlRow(
                    title = "无线 ADB",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "adb", "enabled" to true)) },
                    onDisable = { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "adb", "enabled" to false)) },
                )
                DualCommandControlRow(
                    title = "离腕静音",
                    enabled = canSend,
                    onEnable = { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "wrist", "muteOffBody" to true)) },
                    onDisable = { dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "wrist", "muteOffBody" to false)) },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                    verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                ) {
                    ToolkitCommandChip(
                        text = "调整 DPI",
                        enabled = canSend,
                        onClick = { showDpiDialog = true },
                    )
                    ToolkitCommandChip(
                        text = "助手 / 手势绑定",
                        enabled = canSend,
                        onClick = { showGestureDialog = true },
                    )
                }
            }

            CardDivider()

            // Sub-block C: Diagnostics & Permission Grant
            ToolkitSubBlock(
                title = "免电脑诊断与权限工具",
            ) {
                ToolkitCommandChip(
                    text = "系统快照",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.DIAGNOSTICS, argsObj("action" to "snapshot")) },
                )
                ToolkitCommandChip(
                    text = "抓取 Logcat (150 行)",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.DIAGNOSTICS, argsObj("action" to "logcat", "lines" to 150)) },
                )
                ToolkitCommandChip(
                    text = "三星健康配置清单",
                    enabled = canSend,
                    onClick = {
                        dispatch(
                            WatchPluginCommand.DIAGNOSTICS,
                            argsObj("action" to "prefs_list", "pkg" to "com.samsung.android.wear.shealth"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "授予权限 / 通知监听",
                    enabled = canSend,
                    onClick = { showPermDialog = true },
                )
            }

            CardDivider()

            // Sub-block D: Runtime CSC Spoof (Experimental)
            ToolkitSubBlock(
                title = "运行时 CSC 地区伪装（实验性）",
                subtitle = "仅改内存，重启手表自动复原",
            ) {
                ToolkitCommandChip(
                    text = "查看当前 CSC",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.CSC_SPOOF, argsObj("action" to "status")) },
                )
                ToolkitCommandChip(
                    text = "新加坡 XSP/SG",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "运行时伪装为新加坡 (XSP/SG)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码并重启手表健康应用，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = argsObj("action" to "spoof", "salesCode" to "XSP", "countryIso" to "SG"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "美版 XAA/US",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "运行时伪装为美版 (XAA/US)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = argsObj("action" to "spoof", "salesCode" to "XAA", "countryIso" to "US"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "韩版 KOO/KR",
                    enabled = canSend,
                    onClick = {
                        askConfirm(
                            title = "运行时伪装为韩版 (KOO/KR)？",
                            summary = "仅在内存中替换 ro.csc 销售代码与国家码，重启手表即自动复原。",
                            confirmText = "立即伪装",
                            command = WatchPluginCommand.CSC_SPOOF,
                            args = argsObj("action" to "spoof", "salesCode" to "KOO", "countryIso" to "KR"),
                        )
                    },
                )
                ToolkitCommandChip(
                    text = "还原出厂 CSC",
                    enabled = canSend,
                    onClick = { dispatch(WatchPluginCommand.CSC_SPOOF, argsObj("action" to "restore")) },
                )
            }
        }
    }

    // Confirm Dialog for sensitive actions
    val activeConfirm = pendingConfirm
    ConfirmDialog(
        show = activeConfirm != null,
        title = activeConfirm?.title.orEmpty(),
        summary = activeConfirm?.summary.orEmpty(),
        confirmText = activeConfirm?.confirmText ?: "确认",
        onConfirm = {
            val target = pendingConfirm
            pendingConfirm = null
            if (target != null) {
                dispatch(target.command, target.args)
            }
        },
        onDismiss = { pendingConfirm = null },
    )

    // Dialog 1: Custom Package Manager
    CustomPackageDialog(
        show = showPkgDialog,
        onDismiss = { showPkgDialog = false },
        onExecute = { action, pkg ->
            showPkgDialog = false
            dispatch(WatchPluginCommand.PACKAGE_MANAGE, argsObj("action" to action, "pkg" to pkg))
        },
    )

    // Dialog 2: Custom DPI
    CustomDpiDialog(
        show = showDpiDialog,
        onDismiss = { showDpiDialog = false },
        onExecute = { value ->
            showDpiDialog = false
            dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "dpi", "value" to value))
        },
    )

    // Dialog 3: Permission & Notification Listener Grant
    CustomPermissionDialog(
        show = showPermDialog,
        onDismiss = { showPermDialog = false },
        onGrantPermission = { pkg, perm ->
            showPermDialog = false
            dispatch(WatchPluginCommand.DIAGNOSTICS, argsObj("action" to "grant_perm", "pkg" to pkg, "perm" to perm))
        },
        onEnableNotiListener = { comp ->
            showPermDialog = false
            dispatch(WatchPluginCommand.DIAGNOSTICS, argsObj("action" to "enable_noti_listener", "component" to comp))
        },
    )

    // Dialog 4: Assistant / Gesture App Binding
    CustomGestureDialog(
        show = showGestureDialog,
        onDismiss = { showGestureDialog = false },
        onSetAssistant = { comp ->
            showGestureDialog = false
            dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "assistant", "component" to comp))
        },
        onSetGestureApp = { comp ->
            showGestureDialog = false
            dispatch(WatchPluginCommand.SYSTEM_TWEAKS, argsObj("action" to "gesture", "launchApp" to comp))
        },
    )

    // Dialog 5: Single-Package Background Suppression
    CustomBgSuppressDialog(
        show = showBgSuppressDialog,
        onDismiss = { showBgSuppressDialog = false },
        onExecute = { action, pkg ->
            showBgSuppressDialog = false
            dispatch(WatchPluginCommand.POWER_OPTIMIZE, argsObj("action" to action, "pkg" to pkg))
        },
    )
}

/**
 * Unified stateless command trigger button for all watch-plugin toolkit actions.
 *
 * Renders a crisp bordered tonal button (`colors.well` + `colors.controlBorder` + `colors.inkPrimary`)
 * with >= 48dp accessible touch height, avoiding arbitrary blue-vs-white style mixing across peer actions.
 * Set [caution] = true only for actions with immediate connectivity side-effects (e.g. Airplane Mode).
 */
@Composable
private fun ToolkitCommandChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    caution: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val containerColor = if (caution) colors.warningContainer else colors.well
    val borderColor = if (caution) {
        colors.warning.copy(alpha = if (colors.isDark) 0.34f else 0.25f)
    } else {
        colors.controlBorder
    }
    val contentColor = if (caution) colors.onWarningContainer else colors.inkPrimary

    Box(
        modifier = modifier
            .heightIn(min = WearBridgeTokens.MinTouchTarget)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(WearBridgeTokens.ChipShape)
                .background(containerColor)
                .border(WearBridgeTokens.HairlineBorder, borderColor, WearBridgeTokens.ChipShape)
                .padding(horizontal = 13.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = WearBridgeTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Stateful preset selection chip used inside custom input dialogs (`CustomDpiDialog`, `CustomPermissionDialog`).
 */
@Composable
private fun ToolkitPresetChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val containerColor = if (selected) colors.primaryContainer else colors.well
    val borderColor = if (selected) colors.primary else colors.controlBorder
    val borderWidth = if (selected) WearBridgeTokens.SelectedBorder else WearBridgeTokens.HairlineBorder
    val contentColor = if (selected) colors.onPrimaryContainer else colors.inkPrimary

    Box(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clickable(
                role = Role.RadioButton,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(WearBridgeTokens.ChipShape)
                .background(containerColor)
                .border(borderWidth, borderColor, WearBridgeTokens.ChipShape)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = WearBridgeTheme.typography.label.copy(fontWeight = FontWeight.SemiBold),
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ToolkitSubBlock(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = type.tileTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = type.caption,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

@Composable
private fun ToolkitStructuredBlock(
    title: String,
    subtitle: String? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = type.caption,
                        color = colors.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (headerAction != null) {
                headerAction()
            }
        }
        content()
    }
}

@Composable
private fun DualCommandControlRow(
    title: String,
    enabled: Boolean,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = type.label.copy(fontWeight = FontWeight.Medium),
            color = colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .clip(WearBridgeTokens.SegmentOuterShape)
                .background(colors.well)
                .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.SegmentOuterShape)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompactSegmentButton(
                label = "开启",
                enabled = enabled,
                onClick = onEnable,
            )
            CompactSegmentButton(
                label = "关闭",
                enabled = enabled,
                onClick = onDisable,
            )
        }
    }
}

@Composable
private fun PresetActionRow(
    title: String,
    enabled: Boolean,
    options: List<Pair<String, () -> Unit>>,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = type.label.copy(fontWeight = FontWeight.Medium),
            color = colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .clip(WearBridgeTokens.SegmentOuterShape)
                .background(colors.well)
                .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.SegmentOuterShape)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (label, action) ->
                CompactSegmentButton(
                    label = label,
                    enabled = enabled,
                    onClick = action,
                )
            }
        }
    }
}

@Composable
private fun CompactSegmentButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(WearBridgeTokens.SegmentInnerShape)
            .background(colors.card)
            .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.SegmentInnerShape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = type.chip.copy(fontWeight = FontWeight.SemiBold),
            color = colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ToolkitInputField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var focused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WearBridgeTokens.MinTouchTarget)
            .clip(WearBridgeTokens.ChipShape)
            .background(colors.well)
            .border(
                width = if (focused) WearBridgeTokens.SelectedBorder else WearBridgeTokens.HairlineBorder,
                color = if (focused) colors.primary else colors.controlBorder,
                shape = WearBridgeTokens.ChipShape,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = type.monoMeta,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = type.monoMeta.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { state -> focused = state.isFocused },
            )
        }
        if (value.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(WearBridgeTokens.PillShape)
                    .background(colors.wellPressed)
                    .clickable(
                        role = Role.Button,
                        onClick = { onValueChange("") },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Close,
                    contentDescription = "清除输入",
                    modifier = Modifier.size(14.dp),
                    tint = colors.inkSecondary,
                )
            }
        }
    }
}

@Composable
private fun CustomPackageDialog(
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
private fun CustomDpiDialog(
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
private fun CustomPermissionDialog(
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
private fun CustomGestureDialog(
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
private fun CustomBgSuppressDialog(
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

private fun argsObj(vararg pairs: Pair<String, Any>): String {
    return buildString(128) {
        append('{')
        pairs.forEachIndexed { idx, (key, value) ->
            PureJson.appendKey(this, key, first = idx == 0)
            when (value) {
                is Boolean -> append(value)
                is Number -> append(value)
                else -> PureJson.appendString(this, value.toString())
            }
        }
        append('}')
    }
}
