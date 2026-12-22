package com.alfred.wearbridge.ui.setup

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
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
import com.alfred.wearbridge.ui.components.StatusPill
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
 * WearBridge 2.0 Onboarding & Permission Readiness Wizard.
 *
 * Presents:
 * - HyperOS readiness progress card (`readyCount / totalCount`) with emerald progress bar
 * - 3 structured requirement groups (`1. 核心前提`, `2. 勿扰权限通道`, `3. 后台防冻结`)
 * - Installed target APK compatibility summary & 11-package LSPosed scope guidance
 * - Compact bottom action bar (`Root 一键修复` + `完成返回` / `开始使用`)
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

    val progressTarget = if (report.totalCount > 0 && report.isChecked) {
        (report.readyCount.toFloat() / report.totalCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = progressTarget,
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "setup_readiness_progress",
    )

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = if (reviewing) "权限向导" else "环境配置",
                color = colors.canvas,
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
                    .background(colors.cardElevated)
                    .navigationBarsPadding(),
            ) {
                HorizontalDivider(
                    thickness = WearBridgeTokens.DividerThickness,
                    color = colors.divider,
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.isRootGranted && !report.allOk) {
                            TextButton(
                                text = if (state.busyTask != null) "修复中…" else "Root 一键修复",
                                onClick = { onAction(AppUiAction.FixAllWithRoot) },
                                enabled = state.canRunRoot,
                                modifier = Modifier.weight(1f),
                            )
                        } else if (!reviewing && !report.requiredOk) {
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
                            modifier = Modifier.weight(1.25f),
                        )
                    }

                    if (!reviewing && !report.requiredOk && state.isRootGranted && !report.allOk) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clip(WearBridgeTokens.ChipShape)
                                .clickable { showSkipConfirm = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "暂时跳过，稍后在系统页配置",
                                style = type.caption,
                                color = colors.inkTertiary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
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
            // Readiness Progress Hero Card
            item(key = "welcome_hero") {
                val heroAccent = when {
                    !report.isChecked -> colors.primary
                    report.allOk -> colors.success
                    report.requiredOk -> colors.success
                    else -> colors.warning
                }
                val heroPillBg = when {
                    !report.isChecked -> colors.primaryContainer
                    report.requiredOk -> colors.successContainer
                    else -> colors.warningContainer
                }
                val heroPillFg = when {
                    !report.isChecked -> colors.onPrimaryContainer
                    report.requiredOk -> colors.onSuccessContainer
                    else -> colors.onWarningContainer
                }

                SurfaceCard(
                    cornerRadius = WearBridgeTokens.HeroRadius,
                    contentPadding = PaddingValues(18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WatchMoonEmblem(size = 48.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "WearBridge",
                                    modifier = Modifier.weight(1f),
                                    style = type.heroTitle,
                                    color = colors.inkPrimary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (report.isChecked) {
                                    StatusPill(
                                        text = "${report.readyCount}/${report.totalCount} 项已就绪",
                                        contentColor = heroPillFg,
                                        containerColor = heroPillBg,
                                        dotColor = heroAccent,
                                    )
                                } else {
                                    StatusPill(
                                        text = "检测中…",
                                        contentColor = colors.inkSecondary,
                                        containerColor = colors.well,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "为非三星手机补全 Galaxy Watch 双向联动、21 类健康桥接、穿戴解锁与 Root 守护。",
                                style = type.cardSummary,
                                color = colors.inkSecondary,
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Readiness progress bar
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(WearBridgeTokens.PillShape)
                            .background(colors.well),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress)
                                .fillMaxHeight()
                                .clip(WearBridgeTokens.PillShape)
                                .background(heroAccent),
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SetupFeatureTag("勿扰与模式")
                        SetupFeatureTag("时钟与日历")
                        SetupFeatureTag("21 类健康桥接")
                        SetupFeatureTag("解锁与手表工具")
                        SetupFeatureTag("Root 保活与 Wi-Fi")
                    }
                }
            }

            // Group 1: Core prerequisites
            item(key = "group_required") {
                val requiredItems = CheckItem.entries.filter { it.required }
                val allRequiredOk = requiredItems.all { report[it] == true }
                CheckGroupCard(
                    title = "1. 核心前提",
                    subtitle = "以下 3 项为模块与手表桥接运行的必要条件",
                    badgeText = if (allRequiredOk) "已满足" else "必需",
                    badgeOk = allRequiredOk,
                    badgeCritical = !allRequiredOk,
                    items = requiredItems,
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Group 2: DND permission channels (either satisfies)
            item(key = "group_dnd") {
                CheckGroupCard(
                    title = "2. 勿扰权限通道",
                    subtitle = "主链路与备用链路至少满足一项即可正常工作",
                    badgeText = if (report.dndOk) "通道已就绪" else "至少一项",
                    badgeOk = report.dndOk,
                    items = listOf(CheckItem.DND_PLUGIN, CheckItem.DND_APP),
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Group 3: Background anti-freeze optimization (recommended)
            item(key = "group_battery") {
                val batteryAll = report[CheckItem.BATTERY_PLUGIN] == true &&
                    report[CheckItem.BATTERY_APP] == true
                CheckGroupCard(
                    title = "3. 后台防冻结",
                    subtitle = "推荐开启以降低 HyperOS / MIUI 后台延迟与杀进程",
                    badgeText = if (batteryAll) "已优化" else "推荐",
                    badgeOk = batteryAll,
                    items = listOf(CheckItem.BATTERY_PLUGIN, CheckItem.BATTERY_APP),
                    report = report,
                    checking = checking,
                    onFix = { item -> onAction(AppUiAction.FixCheckItem(item)) },
                )
            }

            // Installed target APK compatibility summary
            item(key = "group_compat") {
                HookCompatOverviewCard(
                    compat = state.hookCompat,
                    isModuleActive = state.isModuleActive,
                    onAction = onAction,
                    onInspectPackage = onInspectCompatPackage,
                    installedOnly = true,
                )
            }

            // Scope guidance callout
            item(key = "scope_hint") {
                InlineCallout(
                    text = "LSPosed 作用域共支持 ${PackageNames.ALL_HOOK_SCOPES.size} 个包名：必需勾选当前手表插件（${report.pluginPackage}，兼容 Watch8+/7/6/5/4）；按需勾选系统蓝牙、系统时钟、三星健康、健康监测器、智能卡与小米运动健康，修改后请重启手机。",
                    tone = CalloutTone.INFO,
                    icon = MiuixIcons.Info,
                )
            }
        }
    }

    ConfirmDialog(
        show = showSkipConfirm,
        title = "跳过环境检查？",
        summary = "核心必需项未通过时，自动同步可能不会生效。你随时可以在「系统 -> 运行环境与兼容」或总览页顶栏盾牌重新打开本页。",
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
                .size(5.dp)
                .background(colors.success, CircleShape),
        )
        Text(
            text = label,
            style = type.micro,
            color = colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
    badgeCritical: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val badgeFg = when {
        badgeOk -> colors.onSuccessContainer
        badgeCritical -> colors.onDangerContainer
        else -> colors.onWarningContainer
    }
    val badgeBg = when {
        badgeOk -> colors.successContainer
        badgeCritical -> colors.dangerContainer
        else -> colors.warningContainer
    }

    Column {
        SectionHeader(
            title = title,
            subtitle = subtitle,
            badgeText = badgeText,
            badgeContentColor = badgeFg,
            badgeContainerColor = badgeBg,
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    CardDivider()
                }
                val ok = report[item]
                val rootMissing = item.needsRoot && report[CheckItem.ROOT] != true
                val detail = when {
                    item == CheckItem.PLUGIN && report.pluginVersion != null ->
                        "已安装 ${report.pluginVersion}（${report.pluginPackage}）"

                    item == CheckItem.MODULE && ok == true ->
                        "已激活（libxposed API ${report.moduleApi}）"

                    rootMissing && ok != true ->
                        "需先授予 Root 权限以自动检测与配置"

                    else -> item.summary
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = WearBridgeTokens.RowMinHeight)
                        .clickable(enabled = ok != true) { onFix(item) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = type.rowTitle,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = detail,
                            style = type.cardSummary,
                            color = colors.inkSecondary,
                        )
                    }

                    when {
                        checking && ok == null -> {
                            InfiniteProgressIndicator(modifier = Modifier.size(20.dp))
                        }

                        ok == true -> {
                            StatusPill(
                                text = "就绪",
                                contentColor = colors.onSuccessContainer,
                                containerColor = colors.successContainer,
                                leadingIcon = MiuixIcons.Ok,
                            )
                        }

                        else -> {
                            ActionChip(
                                text = fixButtonLabel(item),
                                prominent = item.required,
                                accentColor = colors.primary,
                                onClick = { onFix(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fixButtonLabel(item: CheckItem): String {
    return when (item) {
        CheckItem.ROOT -> "检测"
        CheckItem.MODULE -> "LSPosed"
        CheckItem.PLUGIN -> "安装"
        CheckItem.DND_PLUGIN, CheckItem.DND_APP -> "去授权"
        CheckItem.BATTERY_PLUGIN, CheckItem.BATTERY_APP -> "去设置"
    }
}
