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
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
 * Direct-manipulation single-select choice tiles for DND level, off-delay,
 * echo suppression window, and cadence — crisp rectangular geometry with immediate visibility.
 */
@Composable
fun <T> ChoiceChipsRow(
    title: String,
    options: List<ChoiceOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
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
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Text(
            text = title,
            style = type.cardTitle,
            color = colors.inkPrimary,
        )
        if (summary != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = summary,
                style = type.cardSummary,
                color = colors.inkSecondary,
            )
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                val isSelected = option.value == selected
                val bg by animateColorAsState(
                    targetValue = if (isSelected) {
                        accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.13f)
                    } else {
                        colors.well
                    },
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_bg",
                )
                val borderColor by animateColorAsState(
                    targetValue = if (isSelected) accentColor else colors.cardBorder,
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_border",
                )
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) accentColor else colors.inkSecondary,
                    animationSpec = WearBridgeTokens.crispSpring(),
                    label = "chip_text",
                )

                Box(
                    modifier = Modifier
                        .clip(WearBridgeTokens.ChipShape)
                        .background(bg)
                        .border(
                            width = if (isSelected) 1.25.dp else WearBridgeTokens.HairlineBorder,
                            color = borderColor,
                            shape = WearBridgeTokens.ChipShape,
                        )
                        .clickable(
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { onSelect(option.value) },
                        )
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = option.label,
                        style = type.chip.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = textColor,
                    )
                }
            }
        }
    }
}
