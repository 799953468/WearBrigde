package com.alfred.wearbridge.ui.extensions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.watchlink.WatchRestoreProfile
import com.alfred.wearbridge.ui.components.BridgeSwitchRow
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.TonalWell
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog

private data class SelectableGroupOption(
    val id: String,
    val label: String,
)

private val SHEALTH_COMPONENT_OPTIONS = listOf(
    SelectableGroupOption("medication", "药物追踪"),
    SelectableGroupOption("multisport", "铁人三项 / 多项目"),
    SelectableGroupOption("route", "GPX 运动路线"),
    SelectableGroupOption("meditation", "正念冥想"),
    SelectableGroupOption("together", "Together 挑战"),
    SelectableGroupOption("bp_trend", "血压趋势（与血管负荷互斥）"),
)

private val DEFAULT_SHEALTH_SELECTED_IDS = setOf(
    "medication",
    "multisport",
    "route",
    "meditation",
    "together",
)

private val GMS_COMPONENT_GROUP_OPTIONS = listOf(
    SelectableGroupOption("active_unlock", "Watch Unlock 自动解锁手机"),
    SelectableGroupOption("digital_car_key", "Google 数字车钥匙 (DCK)"),
    SelectableGroupOption("wallet", "Google Wallet 快捷支付"),
    SelectableGroupOption("find_my_device", "查找我的设备"),
    SelectableGroupOption("fast_pair", "Fast Pair 与音频切换"),
    SelectableGroupOption("backup", "云备份与 Health Connect"),
    SelectableGroupOption("location_sharing", "Google 位置共享"),
    SelectableGroupOption("contacts_sync", "联系人同步适配器"),
)

private val OMC_FONT_OPTIONS = listOf(
    SelectableGroupOption("samsungone", "SamsungOne"),
    SelectableGroupOption("applemint", "Applemint"),
    SelectableGroupOption("chococooky", "Chococooky"),
    SelectableGroupOption("cooljazz", "Cooljazz"),
    SelectableGroupOption("foundation", "Foundation"),
    SelectableGroupOption("rosemary", "Rosemary"),
    SelectableGroupOption("tinkerbell", "Tinkerbell"),
)

private val OMC_OVERLAY_OPTIONS = listOf(
    SelectableGroupOption("wcs_contacts_sync", "Wear 联系人同步 (WcsRRO)"),
    SelectableGroupOption("legacy_watchfaces", "旧版非 WFF 表盘支持"),
    SelectableGroupOption("perm_sync", "装包自动同步权限"),
    SelectableGroupOption("burn_in_protection", "系统级防烧屏保护"),
    SelectableGroupOption("cmiit_disable", "禁用国行 CMIIT 监管覆盖层"),
)

private val HOME_LONG_PRESS_PRESETS = listOf(
    "unchanged" to "不修改",
    "gemini" to "Gemini / Google 助手",
    "google_wallet" to "Google 钱包",
    "samsung_pay" to "三星钱包",
    "home_assistant" to "Home Assistant",
    "bixby" to "Bixby (默认)",
    "none" to "清空",
    "custom" to "自定义包名",
)

private val HOME_DOUBLE_PRESS_PRESETS = listOf(
    "unchanged" to "不修改",
    "lastapp" to "最近应用 (默认)",
    "google_wallet" to "Google 钱包",
    "samsung_pay" to "三星钱包",
    "gemini" to "Gemini / Google 助手",
    "home_assistant" to "Home Assistant",
    "bixby" to "Bixby",
    "none" to "清空",
    "custom" to "自定义包名",
)

private val ASSISTANT_ROLE_PRESETS = listOf(
    "gemini" to "Gemini / Google 助手",
    "bixby" to "Bixby",
    "home_assistant" to "Home Assistant",
    "custom" to "自定义包名",
)

@Composable
internal fun SHealthComponentsSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (enable: Boolean, groupsCsv: String, includeBpTrend: Boolean) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var selectedIds by remember(show) { mutableStateOf(DEFAULT_SHEALTH_SELECTED_IDS) }

    WindowBottomSheet(
        show = show,
        title = "三星健康隐藏组件管理",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "选择要解锁或恢复禁用的三星健康国行隐藏组件（药物追踪、多项目运动、GPX 路线、正念冥想与 Together 默认勾选）。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                SHEALTH_COMPONENT_OPTIONS.forEach { option ->
                    val isSelected = option.id in selectedIds
                    ToolkitMultiSelectChip(
                        text = option.label,
                        selected = isSelected,
                        onClick = {
                            selectedIds = if (isSelected) {
                                selectedIds - option.id
                            } else {
                                selectedIds + option.id
                            }
                        },
                    )
                }
            }

            if ("bp_trend" in selectedIds) {
                InlineCallout(
                    text = "三星健康中「血压趋势卡片」与「血管负荷」存在互斥逻辑，请按需勾选。",
                    tone = CalloutTone.WARNING,
                    icon = MiuixIcons.Info,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "默认推荐",
                    onClick = { selectedIds = DEFAULT_SHEALTH_SELECTED_IDS },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "全选",
                    onClick = { selectedIds = SHEALTH_COMPONENT_OPTIONS.map { it.id }.toSet() },
                    modifier = Modifier.weight(1f),
                )
            }

            val orderedIds = SHEALTH_COMPONENT_OPTIONS.map { it.id }.filter { it in selectedIds }
            val hasSelection = orderedIds.isNotEmpty()
            val groupsCsv = orderedIds.joinToString(",")
            val includeBp = "bp_trend" in selectedIds

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "禁用所选",
                    enabled = hasSelection,
                    onClick = { onExecute(false, groupsCsv, includeBp) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "解锁所选",
                    enabled = hasSelection,
                    onClick = { onExecute(true, groupsCsv, includeBp) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun GmsComponentsSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (enable: Boolean, groupsCsv: String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val allIds = remember { GMS_COMPONENT_GROUP_OPTIONS.map { it.id }.toSet() }
    var selectedIds by remember(show) { mutableStateOf(allIds) }

    WindowBottomSheet(
        show = show,
        title = "GMS 扩展组件分组管理",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "按功能分组启用或禁用国行固件中被关闭的 GMS 组件（Watch Unlock、数字车钥匙、快捷支付、查找设备、Fast Pair 等，仅 AZL2）。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                GMS_COMPONENT_GROUP_OPTIONS.forEach { option ->
                    val isSelected = option.id in selectedIds
                    ToolkitMultiSelectChip(
                        text = option.label,
                        selected = isSelected,
                        onClick = {
                            selectedIds = if (isSelected) {
                                selectedIds - option.id
                            } else {
                                selectedIds + option.id
                            }
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "全选",
                    onClick = { selectedIds = allIds },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "清空",
                    onClick = { selectedIds = emptySet() },
                    modifier = Modifier.weight(1f),
                )
            }

            val orderedIds = GMS_COMPONENT_GROUP_OPTIONS.map { it.id }.filter { it in selectedIds }
            val hasSelection = orderedIds.isNotEmpty()
            val groupsCsv = if (orderedIds.size == GMS_COMPONENT_GROUP_OPTIONS.size) {
                "all"
            } else {
                orderedIds.joinToString(",")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "禁用所选",
                    enabled = hasSelection,
                    onClick = { onExecute(false, groupsCsv) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "启用所选",
                    enabled = hasSelection,
                    onClick = { onExecute(true, groupsCsv) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun OmcCscPatchSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onApply: (
        enableGoogle: Boolean,
        removeChinaNal: Boolean,
        restoreWifiText: Boolean,
        weatherGlobal: Boolean,
        removeChnAgps: Boolean,
        unlockSettingsCountryIso: Boolean,
        cleanCnWifi: Boolean,
        enableWorldClockWeather: Boolean,
        restart: Boolean,
    ) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var enableGoogle by remember(show) { mutableStateOf(true) }
    var removeChinaNal by remember(show) { mutableStateOf(true) }
    var restoreWifiText by remember(show) { mutableStateOf(false) }
    var weatherGlobal by remember(show) { mutableStateOf(false) }
    var removeChnAgps by remember(show) { mutableStateOf(false) }
    var unlockSettingsCountryIso by remember(show) { mutableStateOf(true) }
    var cleanCnWifi by remember(show) { mutableStateOf(true) }
    var enableWorldClockWeather by remember(show) { mutableStateOf(true) }
    var restart by remember(show) { mutableStateOf(true) }

    WindowBottomSheet(
        show = show,
        title = "覆写 OMC cscfeature.xml",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "仅在 PID 1 挂载命名空间中覆写 /optics 下的 cscfeature.xml，不改只读分区、不触 Knox，冷重启自动还原。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "解除 Google 生态限制",
                    summary = "关闭 DisableGoogle 与日历/时钟 Google 地图和定位限制",
                    checked = enableGoogle,
                    onCheckedChange = { enableGoogle = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "移除 ChinaNalSecurity 限制",
                    summary = "移除国行本地安全策略标记（如通知/权限二次限制）",
                    checked = removeChinaNal,
                    onCheckedChange = { removeChinaNal = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "还原 Wi-Fi 文案（WLAN → Wi-Fi）",
                    summary = "移除 ReplaceStringWifi 并挂载空 unique_text.xml",
                    checked = restoreWifiText,
                    onCheckedChange = { restoreWifiText = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "切换全球天气数据源 (TWC)",
                    summary = "将天气 CP 切换为 The Weather Channel（国内使用谨慎开启）",
                    checked = weatherGlobal,
                    onCheckedChange = { weatherGlobal = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "移除国行 AGPS 配置",
                    summary = "移除 CscFeature_GPS_ConfigAgpsSetting，改用默认 SUPL",
                    checked = removeChnAgps,
                    onCheckedChange = { removeChnAgps = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "同步解锁手表设置菜单 (XSP/SG)",
                    summary = "同步覆写 CountryISO 并伪装运行时地区，解除设置中 Google/密码/位置服务隐藏",
                    checked = unlockSettingsCountryIso,
                    onCheckedChange = { unlockSettingsCountryIso = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "清理国行 WLAN 安全管控标签",
                    summary = "移除国行 SecureSvcIntegration 与字符集覆写限制",
                    checked = cleanCnWifi,
                    onCheckedChange = { cleanCnWifi = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "开启世界时钟天气联动",
                    summary = "启用 CscFeature_Clock_ConfigDefStatusWorldclockWeather",
                    checked = enableWorldClockWeather,
                    onCheckedChange = { enableWorldClockWeather = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "写入后立即软重启 zygote",
                    summary = "约 3 秒后软重启系统框架使 cscfeature 立即生效",
                    checked = restart,
                    onCheckedChange = { restart = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = if (restart) "覆写并软重启" else "仅挂载覆写",
                    onClick = {
                        onApply(
                            enableGoogle,
                            removeChinaNal,
                            restoreWifiText,
                            weatherGlobal,
                            removeChnAgps,
                            unlockSettingsCountryIso,
                            cleanCnWifi,
                            enableWorldClockWeather,
                            restart,
                        )
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun OmcFontsSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onUnlock: (fontsCsv: String, restart: Boolean) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val allIds = remember { OMC_FONT_OPTIONS.map { it.id }.toSet() }
    var selectedIds by remember(show) { mutableStateOf(allIds) }
    var restart by remember(show) { mutableStateOf(true) }

    WindowBottomSheet(
        show = show,
        title = "解锁预装三星官方字体",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "放行 /system/app 中被国行跳过名单屏蔽的三星原厂字体，软重启后即可在手表「显示 → 字体样式」中切换。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                OMC_FONT_OPTIONS.forEach { option ->
                    val isSelected = option.id in selectedIds
                    ToolkitMultiSelectChip(
                        text = option.label,
                        selected = isSelected,
                        onClick = {
                            selectedIds = if (isSelected) {
                                selectedIds - option.id
                            } else {
                                selectedIds + option.id
                            }
                        },
                    )
                }
            }

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "放行后软重启 zygote",
                    summary = "需要 PackageManager 重新扫描 /system 才能激活字体包",
                    checked = restart,
                    onCheckedChange = { restart = it },
                )
            }

            val orderedIds = OMC_FONT_OPTIONS.map { it.id }.filter { it in selectedIds }
            val hasSelection = orderedIds.isNotEmpty()
            val fontsCsv = if (orderedIds.size == OMC_FONT_OPTIONS.size) {
                "all"
            } else {
                orderedIds.joinToString(",")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "全选",
                    onClick = { selectedIds = allIds },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "清空",
                    onClick = { selectedIds = emptySet() },
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "解锁所选字体",
                    enabled = hasSelection,
                    onClick = { onUnlock(fontsCsv, restart) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun OmcOverlaysSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onExecute: (apply: Boolean, overlaysCsv: String) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val allIds = remember { OMC_OVERLAY_OPTIONS.map { it.id }.toSet() }
    var selectedIds by remember(show) { mutableStateOf(allIds) }

    WindowBottomSheet(
        show = show,
        title = "原生系统 RRO 覆盖项",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "通过 Android 原生 cmd overlay fabricate 覆写国行/OEM 固化布尔值（无需修改分区或软重启，随时可移除还原）。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            ) {
                OMC_OVERLAY_OPTIONS.forEach { option ->
                    val isSelected = option.id in selectedIds
                    ToolkitMultiSelectChip(
                        text = option.label,
                        selected = isSelected,
                        onClick = {
                            selectedIds = if (isSelected) {
                                selectedIds - option.id
                            } else {
                                selectedIds + option.id
                            }
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "全选",
                    onClick = { selectedIds = allIds },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "清空",
                    onClick = { selectedIds = emptySet() },
                    modifier = Modifier.weight(1f),
                )
            }

            val orderedIds = OMC_OVERLAY_OPTIONS.map { it.id }.filter { it in selectedIds }
            val hasSelection = orderedIds.isNotEmpty()
            val overlaysCsv = if (orderedIds.size == OMC_OVERLAY_OPTIONS.size) {
                "all"
            } else {
                orderedIds.joinToString(",")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "移除所选",
                    enabled = hasSelection,
                    onClick = { onExecute(false, overlaysCsv) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用所选",
                    enabled = hasSelection,
                    onClick = { onExecute(true, overlaysCsv) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun CustomChargeLimitDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onApply: (percent: Int) -> Unit,
    onReset: () -> Unit,
) {
    var rawPercent by remember(show) { mutableStateOf("85") }
    val parsed = rawPercent.toIntOrNull()
    val valid = parsed != null && parsed in 60..100

    WindowDialog(
        show = show,
        title = "自定义手表充电保护上限",
        summary = "允许范围 60% ~ 100%（写入 sec-battery sysfs 节点，冷重启后自动恢复系统默认）。",
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ToolkitInputField(
                value = rawPercent,
                onValueChange = { rawPercent = it.filter(Char::isDigit).take(3) },
                placeholder = "60 ~ 100，例如 80 / 85 / 90",
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("70", "80", "85", "90", "95").forEach { preset ->
                    ToolkitPresetChip(
                        text = "$preset%",
                        selected = rawPercent == preset,
                        onClick = { rawPercent = preset },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "取消上限",
                    onClick = onReset,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用上限",
                    enabled = valid,
                    onClick = {
                        if (parsed != null) {
                            onApply(parsed)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun BtAudioConfigSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onApply: (
        ldac: Boolean,
        aptxHd: Boolean,
        aptx: Boolean,
        lhdcv5: Boolean,
        maxDevices: Int,
        restartBt: Boolean,
    ) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var ldac by remember(show) { mutableStateOf(true) }
    var aptxHd by remember(show) { mutableStateOf(true) }
    var aptx by remember(show) { mutableStateOf(true) }
    var lhdcv5 by remember(show) { mutableStateOf(false) }
    var maxDevices by remember(show) { mutableIntStateOf(2) }
    var restartBt by remember(show) { mutableStateOf(false) }

    WindowBottomSheet(
        show = show,
        title = "自定义蓝牙高清音频参数",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "按需放开 A2DP 高清编码优先级与最大并发蓝牙音频设备数（仅 AZL2）。默认不主动重启蓝牙以免断开当前连接。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "LDAC",
                    summary = "优先级 5001（高通 SW6100P 硬件支持）",
                    checked = ldac,
                    onCheckedChange = { ldac = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "aptX HD",
                    summary = "优先级 4001",
                    checked = aptxHd,
                    onCheckedChange = { aptxHd = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "aptX",
                    summary = "优先级 3001",
                    checked = aptx,
                    onCheckedChange = { aptx = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "LHDC v5（可选）",
                    summary = "优先级 6001（需耳机支持）",
                    checked = lhdcv5,
                    onCheckedChange = { lhdcv5 = it },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "最大并发蓝牙音频设备数",
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(1, 2, 3, 4, 5).forEach { count ->
                        ToolkitPresetChip(
                            text = "${count} 台",
                            selected = maxDevices == count,
                            onClick = { maxDevices = count },
                        )
                    }
                }
            }

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "写入后自动重启蓝牙协议栈",
                    summary = "约 2 秒后重启蓝牙立即生效，期间手机连接会短暂断开并自动重连",
                    checked = restartBt,
                    onCheckedChange = { restartBt = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用蓝牙音频设置",
                    onClick = { onApply(ldac, aptxHd, aptx, lhdcv5, maxDevices, restartBt) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun HomeKeysRemapSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onReadCurrent: () -> Unit,
    onRestoreFactory: () -> Unit,
    onApply: (longPress: String?, doublePress: String?, actionButton: String?) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    var longPreset by remember(show) { mutableStateOf("unchanged") }
    var longCustom by remember(show) { mutableStateOf("") }
    var doublePreset by remember(show) { mutableStateOf("unchanged") }
    var doubleCustom by remember(show) { mutableStateOf("") }
    var actionCustom by remember(show) { mutableStateOf("") }

    val resolvedLong: String? = when (longPreset) {
        "unchanged" -> null
        "custom" -> longCustom.trim().takeIf { it.isNotEmpty() }
        else -> longPreset
    }
    val resolvedDouble: String? = when (doublePreset) {
        "unchanged" -> null
        "custom" -> doubleCustom.trim().takeIf { it.isNotEmpty() }
        else -> doublePreset
    }
    val resolvedAction: String? = actionCustom.trim().takeIf { it.isNotEmpty() }
    val hasChanges = resolvedLong != null || resolvedDouble != null || resolvedAction != null

    WindowBottomSheet(
        show = show,
        title = "实体按键自定义映射",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "自定义实体 Home 键长按、双击或动作键触发的应用（手表端会自动校验目标是否已安装，随时可一键还原出厂）。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Home 键长按",
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HOME_LONG_PRESS_PRESETS.forEach { (key, label) ->
                        ToolkitPresetChip(
                            text = label,
                            selected = longPreset == key,
                            onClick = { longPreset = key },
                        )
                    }
                }
                if (longPreset == "custom") {
                    ToolkitInputField(
                        value = longCustom,
                        onValueChange = { longCustom = it },
                        placeholder = "输入包名或 包名/类名",
                    )
                }
            }

            CardDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Home 键双击",
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HOME_DOUBLE_PRESS_PRESETS.forEach { (key, label) ->
                        ToolkitPresetChip(
                            text = label,
                            selected = doublePreset == key,
                            onClick = { doublePreset = key },
                        )
                    }
                }
                if (doublePreset == "custom") {
                    ToolkitInputField(
                        value = doubleCustom,
                        onValueChange = { doubleCustom = it },
                        placeholder = "输入包名或 包名/类名",
                    )
                }
            }

            CardDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "动作键 / 快捷按钮（可选）",
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                )
                ToolkitInputField(
                    value = actionCustom,
                    onValueChange = { actionCustom = it },
                    placeholder = "留空不改，或填 gemini / google_wallet / 包名",
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    text = "读取当前",
                    onClick = onReadCurrent,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "还原出厂",
                    onClick = onRestoreFactory,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "取消",
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "应用映射",
                    enabled = hasChanges,
                    onClick = { onApply(resolvedLong, resolvedDouble, resolvedAction) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun AssistantRoleSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onTakeover: (target: String, bindLongPress: Boolean, bindRaiseToTalk: Boolean) -> Unit,
    onClear: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var preset by remember(show) { mutableStateOf("gemini") }
    var customTarget by remember(show) { mutableStateOf("") }
    var bindLongPress by remember(show) { mutableStateOf(true) }
    var bindRaiseToTalk by remember(show) { mutableStateOf(false) }

    val resolvedTarget = if (preset == "custom") {
        customTarget.trim()
    } else {
        preset
    }
    val valid = resolvedTarget.isNotEmpty() && (preset != "custom" || resolvedTarget.contains('.'))

    WindowBottomSheet(
        show = show,
        title = "接管默认语音助手角色",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "授予目标应用 android.app.role.ASSISTANT 角色并写入语音交互服务，可选同步绑定长按 Home 键与抬腕语音。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ASSISTANT_ROLE_PRESETS.forEach { (key, label) ->
                    ToolkitPresetChip(
                        text = label,
                        selected = preset == key,
                        onClick = { preset = key },
                    )
                }
            }

            if (preset == "custom") {
                ToolkitInputField(
                    value = customTarget,
                    onValueChange = { customTarget = it },
                    placeholder = "输入助手包名或 包名/VoiceService类名",
                )
            }

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "同步绑定长按 Home 键",
                    summary = "将长按 Home 键一并指向所选助手",
                    checked = bindLongPress,
                    onCheckedChange = { bindLongPress = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "同步绑定抬腕语音助手",
                    summary = "写入 raise_trigger_default_assistant",
                    checked = bindRaiseToTalk,
                    onCheckedChange = { bindRaiseToTalk = it },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "清除角色",
                    onClick = onClear,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "立即接管",
                    enabled = valid,
                    onClick = { onTakeover(resolvedTarget, bindLongPress, bindRaiseToTalk) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
internal fun WatchRestoreProfileSheet(
    show: Boolean,
    initialProfile: WatchRestoreProfile,
    onDismiss: () -> Unit,
    onSaveOnly: (WatchRestoreProfile) -> Unit,
    onSaveAndRunNow: (WatchRestoreProfile) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    var autoRestoreOnConnect by remember(show, initialProfile) { mutableStateOf(initialProfile.autoRestoreOnConnect) }
    var gmsPro by remember(show, initialProfile) { mutableStateOf(initialProfile.gmsPro) }
    var enableGmsComponents by remember(show, initialProfile) { mutableStateOf(initialProfile.enableGmsComponents) }
    var gmsNlp by remember(show, initialProfile) { mutableStateOf(initialProfile.gmsNlp) }
    var omcOverlays by remember(show, initialProfile) { mutableStateOf(initialProfile.omcOverlays) }
    var cleanCnCsc by remember(show, initialProfile) { mutableStateOf(initialProfile.cleanCnCsc) }
    var spoofCsc by remember(show, initialProfile) { mutableStateOf(initialProfile.spoofCsc) }
    var regionPair by remember(show, initialProfile) {
        mutableStateOf("${initialProfile.salesCode}/${initialProfile.countryIso}")
    }
    var btHdAudio by remember(show, initialProfile) { mutableStateOf(initialProfile.btHdAudio) }
    var chargeLimit by remember(show, initialProfile) { mutableIntStateOf(initialProfile.chargeLimit) }
    var dockClock by remember(show, initialProfile) { mutableStateOf(initialProfile.dockClock) }
    var allowRestart by remember(show, initialProfile) { mutableStateOf(initialProfile.allowRestart) }

    val buildUpdated: () -> WatchRestoreProfile = {
        val parts = regionPair.split('/')
        val sales = parts.getOrNull(0)?.trim()?.ifBlank { "XSP" } ?: "XSP"
        val iso = parts.getOrNull(1)?.trim()?.ifBlank { "SG" } ?: "SG"
        WatchRestoreProfile(
            autoRestoreOnConnect = autoRestoreOnConnect,
            gmsPro = gmsPro,
            enableGmsComponents = enableGmsComponents,
            gmsNlp = gmsNlp,
            omcOverlays = omcOverlays,
            cleanCnCsc = cleanCnCsc,
            spoofCsc = spoofCsc,
            salesCode = sales,
            countryIso = iso,
            btHdAudio = btHdAudio,
            chargeLimit = chargeLimit,
            dockClock = dockClock,
            allowRestart = allowRestart,
        )
    }

    WindowBottomSheet(
        show = show,
        title = "冷重启一键重放清单配置",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "手表冷重启后，内存挂载型解锁（GMS / OMC / CSC / 蓝牙高清编码 / 充电上限）会自动复原以保障系统分区零篡改。在此配置你的个人重放组合，手表端会先探测状态、跳过已生效项，并最多只触发一次合并软重启。",
                style = type.cardSummary,
                color = colors.inkSecondary,
            )

            TonalWell(
                cornerRadius = WearBridgeTokens.WellRadius,
                containerColor = colors.well,
                contentPadding = PaddingValues(0.dp),
            ) {
                BridgeSwitchRow(
                    title = "连接手表时自动检测冷重启并重放",
                    summary = "握手连接 AZL2 手表后自动探测一次，若发现重启复原则自动按此清单重放",
                    checked = autoRestoreOnConnect,
                    onCheckedChange = { autoRestoreOnConnect = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "GMS Pro 全套与预装钱包/字体",
                    summary = "去除 wear_le 国行限制并放行 Google Wallet 与 7 套官方字体",
                    checked = gmsPro,
                    onCheckedChange = { gmsPro = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "启用 GMS 8 组扩展组件",
                    summary = "Watch Unlock、数字车钥匙、快捷支付、查找设备、Fast Pair 等",
                    checked = enableGmsComponents,
                    onCheckedChange = { enableGmsComponents = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "网络定位切至 Google GMS",
                    summary = "停用百度定位改用 GMS NetworkLocation（国内日常建议关闭）",
                    checked = gmsNlp,
                    onCheckedChange = { gmsNlp = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "覆写 OMC 去国行限制 + 禁用 CMIIT 层",
                    summary = "解除 DisableGoogle、清理国行 WLAN 限制、开启世界时钟天气并禁用 CMIIT 覆盖层",
                    checked = cleanCnCsc,
                    onCheckedChange = { cleanCnCsc = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "应用原生系统 RRO 覆盖项",
                    summary = "联系人同步、旧表盘兼容、装包权限同步与系统防烧屏",
                    checked = omcOverlays,
                    onCheckedChange = { omcOverlays = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "运行时 CSC 地区伪装",
                    summary = "解锁手表设置中隐藏的 Google / 密码 / 位置服务菜单",
                    checked = spoofCsc,
                    onCheckedChange = { spoofCsc = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "解锁 LDAC / aptX HD 蓝牙高清音频",
                    summary = "放开高通高清编码优先级并将最大并发音频设备设为 2 台",
                    checked = btHdAudio,
                    onCheckedChange = { btHdAudio = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "开启充电底座常亮台钟",
                    summary = "无线充电吸附时保持微亮时钟显示",
                    checked = dockClock,
                    onCheckedChange = { dockClock = it },
                )
                CardDivider()
                BridgeSwitchRow(
                    title = "挂载变更后自动合并软重启 zygote",
                    summary = "若 GMS / OMC 挂载刚从冷重启恢复，自动触发一次软重启使其立即生效",
                    checked = allowRestart,
                    onCheckedChange = { allowRestart = it },
                )
            }

            if (spoofCsc) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "目标伪装地区",
                        style = type.tileTitle,
                        color = colors.inkPrimary,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            "XSP/SG" to "新加坡 XSP/SG",
                            "XAA/US" to "美版 XAA/US",
                            "KOO/KR" to "韩版 KOO/KR",
                        ).forEach { (code, label) ->
                            ToolkitPresetChip(
                                text = label,
                                selected = regionPair == code,
                                onClick = { regionPair = code },
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "自动重放充电保护上限",
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        0 to "不限制 (100%)",
                        80 to "80%",
                        85 to "85%",
                        90 to "90%",
                    ).forEach { (cap, label) ->
                        ToolkitPresetChip(
                            text = label,
                            selected = chargeLimit == cap,
                            onClick = { chargeLimit = cap },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(
                    text = "仅保存配置",
                    onClick = { onSaveOnly(buildUpdated()) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "保存并立即重放",
                    onClick = { onSaveAndRunNow(buildUpdated()) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
