package com.alfred.wearbridge.ui.extensions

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.health.PureJson
import com.alfred.wearbridge.core.watchlink.WatchPluginCommand
import com.alfred.wearbridge.core.watchlink.WatchTargetSupport
import com.alfred.wearbridge.ui.components.MicroBadge
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Close

internal data class PendingCommandConfirm(
    val title: String,
    val summary: String,
    val confirmText: String,
    val command: WatchPluginCommand,
    val args: String = "",
)

/**
 * Unified stateless command trigger button for all watch-plugin toolkit actions.
 *
 * Renders a crisp bordered tonal button (`colors.well` + `colors.controlBorder` + `colors.inkPrimary`)
 * with >= 48dp accessible touch height, avoiding arbitrary blue-vs-white style mixing across peer actions.
 * Set [caution] = true only for actions with immediate connectivity side-effects (e.g. Airplane Mode).
 */
@Composable
internal fun ToolkitCommandChip(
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
internal fun ToolkitPresetChip(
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

/**
 * Stateful multi-select chip used inside unlock option sheets.
 */
@Composable
internal fun ToolkitMultiSelectChip(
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
                role = Role.Checkbox,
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
                text = if (selected) "✓ $text" else text,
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
internal fun toolkitRestrictionBadgeColors(
    support: WatchTargetSupport,
): Pair<Color, Color> {
    val colors = WearBridgeTheme.colors
    return when (support) {
        WatchTargetSupport.SUPPORTED_AZJ3 -> colors.onPrimaryContainer to colors.primaryContainer
        WatchTargetSupport.UNSUPPORTED_DEVICE,
        WatchTargetSupport.LEGACY_PLUGIN_MISSING_METADATA,
        -> colors.onWarningContainer to colors.warningContainer

        else -> colors.inkSecondary to colors.well
    }
}

@Composable
internal fun ToolkitSubBlock(
    title: String,
    subtitle: String? = null,
    restrictionBadge: String? = null,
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = type.tileTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!restrictionBadge.isNullOrBlank()) {
                    MicroBadge(
                        text = restrictionBadge,
                        contentColor = colors.onWarningContainer,
                        containerColor = colors.warningContainer,
                    )
                }
            }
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
internal fun ToolkitStructuredBlock(
    title: String,
    subtitle: String? = null,
    restrictionBadge: String? = null,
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.tileTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!restrictionBadge.isNullOrBlank()) {
                        MicroBadge(
                            text = restrictionBadge,
                            contentColor = colors.onWarningContainer,
                            containerColor = colors.warningContainer,
                        )
                    }
                }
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
internal fun DualCommandControlRow(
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
internal fun PresetActionRow(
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
internal fun CompactSegmentButton(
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
internal fun ToolkitInputField(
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

internal fun watchPluginArgsObj(vararg pairs: Pair<String, Any>): String {
    return watchPluginArgsList(pairs.asList())
}

internal fun watchPluginArgsList(entries: List<Pair<String, Any>>): String {
    return buildString(128) {
        append('{')
        entries.forEachIndexed { idx, (key, value) ->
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
