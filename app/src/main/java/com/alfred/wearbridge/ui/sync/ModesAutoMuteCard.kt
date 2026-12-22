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
    val theaterSummary = when (telemetry.theaterModeEnabled) {
        true -> "手表当前处于影院模式，自动同步静音"
        else -> "手表开关影院模式时联动手机勿扰与静音"
    }
    val wearingSummary = when (telemetry.isWearing) {
        true -> "当前已佩戴手表，手机锁屏后自动静音通知"
        else -> "佩戴手表且手机锁屏时自动静音通知音量"
    }

    Column(modifier = modifier) {
        SectionHeader(title = "影院与戴表静音")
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
                title = "戴表熄屏自动静音",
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
