package com.alfred.wearbridge.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import com.alfred.wearbridge.core.contract.PackageNames
import com.alfred.wearbridge.data.environment.CheckItem
import com.alfred.wearbridge.data.environment.CheckReport
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.compat.HookCompatOverviewCard
import com.alfred.wearbridge.ui.components.ActionChip
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.ConfirmDialog
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.components.WatchMoonEmblem
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.icon.extended.Refresh

/**
 * First-run Onboarding & Permission Readiness Wizard (also reachable anytime from
 * Dashboard TopBar or System -> 权限向导).
 */
@Composable
fun SetupScreen(
    state: AppUiState,
    reviewing: Boolean,
    snackbarHostState: SnackbarHostState,
    onAction: (AppUiAction) -> Unit,
    onComplete: () -> Unit,
    onInspectCompatPackage: (String) -> Unit = {},
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val report = state.environment.report
    val checking = state.environment.isChecking
    val scrollBehavior = MiuixScrollBehavior()
    var showSkipConfirm by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = if (reviewing) "权限向导" else "环境配置",
                navigationIcon = {
                    if (reviewing) {
                        IconButton(onClick = onComplete) {
                            Icon(
                                imageVector = MiuixIcons.Back,
                                contentDescription = "返回",
                                modifier = Modifier.size(22.dp),
                                tint = colors.inkPrimary,
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { onAction(AppUiAction.RefreshEnvironment) }) {
                        Icon(
                            imageVector = MiuixIcons.Refresh,
                            contentDescription = "重新检查",
                            modifier = Modifier.size(21.dp),
                            tint = colors.inkPrimary,
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = {
            SnackbarHost(state = snackbarHostState)
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.card)
                    .navigationBarsPadding(),
            ) {
                HorizontalDivider(
                    thickness = WearBridgeTokens.HairlineBorder,
                    color = colors.cardBorder,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.isRootGranted && !report.allOk) {
                        TextButton(
                            text = if (state.busyTask != null) "正在执行 ${state.busyTask}…" else "Root 一键自动授权",
                            onClick = { onAction(AppUiAction.FixAllWithRoot) },
                            enabled = state.canRunRoot,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!reviewing && !report.requiredOk) {
                            TextButton(
                                text = "暂时跳过",
                                onClick = { showSkipConfirm = true },
                                modifier = Modifier.weight(0.9f),
                            )
                        }
                        TextButton(
                            text = if (reviewing) "完成返回" else "开始使用",
                            onClick = onComplete,
                            enabled = reviewing || report.requiredOk,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1.3f),
                        )
                    }
                }
            }
        },
    ) { padding ->
        PageContainer(
            contentPadding = padding,
            scrollBehavior = scrollBehavior,
            isRefreshing = checking,
            onRefresh = { onAction(AppUiAction.RefreshEnvironment) },
            bottomExtraPadding = 24.dp,
        ) {
            // Clean welcome header matching system light/dark palette
            item(key = "welcome_hero") {
                SurfaceCard(
                    cornerRadius = WearBridgeTokens.HeroRadius,
                    containerColor = colors.card,
                    borderColor = colors.cardBorder,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WatchMoonEmblem(size = 54.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "WearBridge",
                                        style = type.heroTitle,
                                        color = colors.inkPrimary,
                                    )
                                    if (report.isChecked) {
                                        Row(
                                            modifier = Modifier
                                                .clip(WearBridgeTokens.MicroBadgeShape)
                                                .background(if (report.requiredOk) colors.primaryContainer else colors.warningContainer)
                                                .padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.5.dp)
                                                    .background(
                                                        if (report.requiredOk) colors.primary else colors.warning,
                                                        CircleShape,
                                                    ),
                                            )
                                            Text(
                                                text = "${report.readyCount}/${report.totalCount} 通过",
                                                style = type.microBadge.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (report.requiredOk) colors.primary else colors.warning,
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "为小米等非三星安卓手机补全 Galaxy Watch 全套能力：双向联动、21 类健康桥接、相机/录音与穿戴解锁、Root 保活及 Wi-Fi 同步。",
                                    style = type.cardSummary,
                                    color = colors.inkSecondary,
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider(thickness = 0.6.dp, color = colors.divider)
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SetupFeatureTag("勿扰与模式")
                            SetupFeatureTag("时钟与日历")
                            SetupFeatureTag("21 类健康桥接")
                            SetupFeatureTag("解锁与手表工具")
                            SetupFeatureTag("Root 保活与 Wi-Fi")
                        }
                    }
                }
            }

            // Group 1: Required prerequisites
            item(key = "group_required") {
                CheckGroupCard(
                    title = "核心前提",
                    badgeText = if (CheckItem.entries.filter { it.required }.all { report[it] == true }) {
                        "已满足"
                    } else {
                        "必需"
                    },
                    badgeOk = CheckItem.entries.filter { it.required }.all { report[it] == true },
                    items = CheckItem.entries.filter { it.required },
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Group 2: DND channels (at least one)
            item(key = "group_dnd") {
                CheckGroupCard(
                    title = "勿扰权限通道",
                    subtitle = "主链路与备用链路至少满足一项即可正常工作",
                    badgeText = if (report.dndOk) "通道已就绪" else "至少一项",
                    badgeOk = report.dndOk,
                    items = listOf(CheckItem.DND_PLUGIN, CheckItem.DND_APP),
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Group 3: Background keep-alive (recommended)
            item(key = "group_battery") {
                val batteryAll = report[CheckItem.BATTERY_PLUGIN] == true &&
                    report[CheckItem.BATTERY_APP] == true
                CheckGroupCard(
                    title = "后台防冻结",
                    subtitle = "推荐开启以降低 HyperOS / MIUI 后台延迟",
                    badgeText = if (batteryAll) "已优化" else "推荐",
                    badgeOk = batteryAll,
                    items = listOf(CheckItem.BATTERY_PLUGIN, CheckItem.BATTERY_APP),
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Group 4: Target APK compatibility scan summary
            item(key = "group_compat") {
                HookCompatOverviewCard(
                    compat = state.hookCompat,
                    isModuleActive = state.isModuleActive,
                    onAction = onAction,
                    onInspectPackage = onInspectCompatPackage,
                    installedOnly = true,
                )
            }

            item(key = "scope_hint") {
                InlineCallout(
                    text = "LSPosed 作用域共支持 ${PackageNames.ALL_HOOK_SCOPES.size} 个包名：必需勾选当前手表插件 (${report.pluginPackage}，兼容 Watch8+/Watch7/Watch6/Watch5/Water 插件)；按需勾选系统蓝牙 (${PackageNames.BLUETOOTH})、系统时钟 (${PackageNames.DESKCLOCK})、三星健康、健康监测器、智能卡与小米运动健康，修改后请重启手机。",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
                )
            }
        }
    }

    ConfirmDialog(
        show = showSkipConfirm,
        title = "跳过环境检查？",
        summary = "核心必需项未通过时，自动同步可能不会生效。你随时可以在「系统 -> 权限向导」或概览页顶栏重新打开本页。",
        confirmText = "仍然跳过",
        onConfirm = {
            showSkipConfirm = false
            onComplete()
        },
        onDismiss = { showSkipConfirm = false },
    )
}

@Composable
private fun SetupFeatureTag(label: String) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(4.5.dp)
                .background(colors.primary, CircleShape),
        )
        Text(
            text = label,
            style = type.microBadge,
            color = colors.inkSecondary,
        )
    }
}

@Composable
private fun CheckGroupCard(
    title: String,
    badgeText: String,
    badgeOk: Boolean,
    items: List<CheckItem>,
    report: CheckReport,
    checking: Boolean,
    onFix: (CheckItem) -> Unit,
    subtitle: String? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            badgeText = badgeText,
            badgeContentColor = if (badgeOk) colors.primary else colors.warning,
            badgeContainerColor = if (badgeOk) colors.primaryContainer else colors.warningContainer,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    CardDivider()
                }
                val ok = report[item]
                val rootMissing = item.needsRoot && report[CheckItem.ROOT] != true
                val detail = when {
                    item == CheckItem.PLUGIN && report.pluginVersion != null ->
                        "已安装 ${report.pluginVersion} (${report.pluginPackage})"
                    item == CheckItem.MODULE && ok == true -> "已激活（libxposed API ${report.moduleApi}）"
                    rootMissing && ok != true -> "需先授予 Root 权限以自动检测与配置"
                    else -> item.summary
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = ok != true) { onFix(item) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = type.cardTitle,
                            color = colors.inkPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = detail,
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    }

                    when {
                        checking && ok == null -> InfiniteProgressIndicator(modifier = Modifier.size(20.dp))
                        ok == true -> Row(
                            modifier = Modifier
                                .clip(WearBridgeTokens.MicroBadgeShape)
                                .background(colors.primaryContainer)
                                .border(
                                    WearBridgeTokens.HairlineBorder,
                                    colors.primary.copy(alpha = 0.25f),
                                    WearBridgeTokens.MicroBadgeShape,
                                )
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MiuixIcons.Ok,
                                contentDescription = "通过",
                                modifier = Modifier.size(13.dp),
                                tint = colors.primary,
                            )
                            Text(
                                text = "就绪",
                                style = type.chip,
                                color = colors.primary,
                            )
                        }
                        else -> ActionChip(
                            text = fixButtonLabel(item),
                            accentColor = if (item.required) colors.danger else colors.primary,
                            onClick = { onFix(item) },
                        )
                    }
                }
            }
        }
    }
}

private fun fixButtonLabel(item: CheckItem): String = when (item) {
    CheckItem.ROOT -> "检测"
    CheckItem.MODULE -> "LSPosed"
    CheckItem.PLUGIN -> "安装"
    CheckItem.DND_PLUGIN, CheckItem.DND_APP -> "去授权"
    CheckItem.BATTERY_PLUGIN, CheckItem.BATTERY_APP -> "去设置"
}
