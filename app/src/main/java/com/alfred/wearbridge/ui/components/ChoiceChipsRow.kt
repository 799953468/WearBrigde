package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/** Option entry rendered by [ChoiceChipsRow]. */
@Immutable
data class ChoiceOption<T>(
    val value: T,
    val label: String,
)

/**
 * Direct-manipulation single-select choice chips for DND level, off-delay,
 * echo suppression window, full-charge thresholds, and sync intervals.
 *
 * Shows a 1-2 line [summary] by default, enforces >= 48dp accessible touch height,
 * and spaces chips by >= 8dp.
 */
@Composable
fun <T> ChoiceChipsRow(
    title: String,
    options: List<ChoiceOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    showSummary: Boolean = true,
    enabled: Boolean = true,
    accentColor: Color = WearBridgeTheme.colors.primary,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.45f,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "choice_row_alpha",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(contentAlpha)
            .padding(
                horizontal = WearBridgeTokens.RowHorizontalPadding,
                vertical = WearBridgeTokens.RowVerticalPadding,
            ),
    ) {
        Text(
            text = title,
            style = type.rowTitle,
            color = colors.inkPrimary,
        )
        if (showSummary && !summary.isNullOrBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = summary,
                style = type.cardSummary,
                color = colors.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(WearBridgeTokens.ChipSpacing),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEach { option ->
                val isSelected = option.value == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (accentColor == colors.primary) {
                            colors.primaryContainer
                        } else {
                            accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.13f)
                        }
                    } else {
                        colors.well
                    },
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_bg",
                )
                val borderColor by animateColorAsState(
                    targetValue = if (isSelected) accentColor else Color.Transparent,
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_border",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) {
                        if (accentColor == colors.primary) colors.onPrimaryContainer else accentColor
                    } else {
                        colors.inkSecondary
                    },
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_text",
                )

                Box(
                    modifier = Modifier
                        .heightIn(min = WearBridgeTokens.MinTouchTarget)
                        .clickable(
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { onSelect(option.value) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(WearBridgeTokens.ChipShape)
                            .background(bg)
                            .then(
                                if (borderColor != Color.Transparent) {
                                    Modifier.border(
                                        width = WearBridgeTokens.SelectedBorder,
                                        color = borderColor,
                                        shape = WearBridgeTokens.ChipShape,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = option.label,
                            style = type.chip.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = textColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
