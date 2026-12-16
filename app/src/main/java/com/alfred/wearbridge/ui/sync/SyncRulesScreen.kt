package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.presentation.AppUiState
import com.alfred.wearbridge.ui.components.CalloutTone
import com.alfred.wearbridge.ui.components.InlineCallout
import com.alfred.wearbridge.ui.components.PageContainer
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * Sync Studio ("同步") screen: direct-manipulation configuration for master sync,
 * Watch→Phone, Phone→Watch, event notifications, and sleep simulation.
 */
@Composable
fun SyncRulesScreen(
    state: AppUiState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    onAction: (AppUiAction) -> Unit,
    onOpenSetup: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val config = state.config

    PageContainer(
        contentPadding = contentPadding,
        scrollBehavior = scrollBehavior,
    ) {
        if (state.isChecked && !state.isModuleActive) {
            item(key = "inactive_warning") {
                InlineCallout(
                    text = "模块未激活：以下开关仍会保存，但在 LSPosed 启用并重启手机后才会生效。",
                    tone = CalloutTone.DANGER,
                    icon = MiuixIcons.Info,
                    actionLabel = "去检查",
                    onAction = onOpenSetup,
                )
            }
        }

        item(key = "master_switch") {
            SurfaceCard(
                containerColor = if (config.syncEnabled) colors.cardTinted else colors.card,
                borderColor = if (config.syncEnabled) {
                    colors.primary.copy(alpha = 0.35f)
                } else {
                    colors.cardBorder
                },
            ) {
                SwitchPreference(
                    title = "启用双向勿扰同步",
                    summary = if (config.syncEnabled) {
                        "手表与手机的睡眠及勿扰状态将按下方规则自动同步"
                    } else {
                        "所有自动同步已暂停，手动开关勿扰不受影响"
                    },
                    checked = config.syncEnabled,
                    onCheckedChange = { checked ->
                        onAction(AppUiAction.UpdateConfig { it.copy(syncEnabled = checked) })
                    },
                )
            }
        }

        item(key = "watch_to_phone") {
            WatchToPhoneCard(config = config, onAction = onAction)
        }

        item(key = "phone_to_watch") {
            PhoneToWatchCard(
                config = config,
                canRunRoot = state.canRunRoot,
                rootGranted = state.isRootGranted,
                onAction = onAction,
            )
        }

        item(key = "alarm_sync") {
            AlarmSyncCard(
                config = config,
                canRunRoot = state.canRunRoot,
                rootGranted = state.isRootGranted,
                onAction = onAction,
            )
        }

        item(key = "sync_extras") {
            SyncExtrasCard(config = config, onAction = onAction)
        }
    }
}
