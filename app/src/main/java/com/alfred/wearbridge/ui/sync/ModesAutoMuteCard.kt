package com.alfred.wearbridge.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.alfred.wearbridge.core.config.SyncConfig
import com.alfred.wearbridge.core.telemetry.WatchTelemetryState
import com.alfred.wearbridge.data.compat.HookCompatUiState
import com.alfred.wearbridge.presentation.AppUiAction
import com.alfred.wearbridge.ui.compat.CompatAwareSwitchPreference
import com.alfred.wearbridge.ui.components.CardDivider
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens

/**
 * Watch mode & wrist-wearing automation card:
 * - Theater mode -> phone DND/silence sync
 * - Wearing watch + phone screen off -> automatic phone notification mute & instant restore
 */
@Composable
fun ModesAutoMuteCard(
    config: SyncConfig,
    telemetry: WatchTelemetryState,
    onAction: (AppUiAction) -> Unit,
    modifier: Modifier = Modifier,
    hookCompat: HookCompatUiState = HookCompatUiState(),
    onInspectCompatPackage: ((String) -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val enabledCount = listOf(config.theaterModeSync, config.wearingAutoMutePhone).count { it }

    val theaterSummary = buildString {
        append("手表开启影院模式时同步静音手机，关闭后自动恢复")
        when (telemetry.theaterModeEnabled) {
            true -> append("（当前：开启）")
            false -> append("（当前：关闭）")
            null -> Unit
        }
    }
    val wearingSummary = buildString {
        append("佩戴手表且手机熄屏时静音通知音，亮屏或摘表后立即恢复")
        when (telemetry.isWearing) {
            true -> append("（当前：已佩戴）")
            false -> append("（当前：未佩戴）")
            null -> Unit
        }
    }

    Column(modifier = modifier) {
        SectionHeader(
            title = "影院与戴表静音",
            badgeText = "$enabledCount/2 已开",
            badgeContentColor = if (enabledCount > 0) {
                colors.onSuccessContainer
            } else {
                colors.inkTertiary
            },
            badgeContainerColor = if (enabledCount > 0) {
                colors.successContainer
            } else {
                colors.well
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard {
            CompatAwareSwitchPreference(
                title = "影院模式联动",
                summary = theaterSummary,
                checked = config.theaterModeSync,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_THEATER_MODE_SYNC,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleTheaterModeSync(checked))
                },
            )
            CardDivider()
            CompatAwareSwitchPreference(
                title = "戴表熄屏自动静音手机",
                summary = wearingSummary,
                checked = config.wearingAutoMutePhone,
                hookCompat = hookCompat,
                configSwitchKey = SyncConfig.KEY_WEARING_AUTO_MUTE_PHONE,
                onInspectPackage = onInspectCompatPackage,
                onCheckedChange = { checked ->
                    onAction(AppUiAction.ToggleWearingAutoMute(checked))
                },
            )
        }
    }
}
