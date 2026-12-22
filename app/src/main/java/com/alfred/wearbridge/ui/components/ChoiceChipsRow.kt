package com.alfred.wearbridge.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.window.WindowBottomSheet

/** Option entry rendered by [ChoiceChipsRow]. */
@Immutable
data class ChoiceOption<T>(
    val value: T,
    val label: String,
)

/**
 * Clean HyperOS single-row option picker preference with a Miuix bottom-sheet radio selector.
 *
 * Replaces multi-line wrapped chip bricks inside settings cards so every preference card
 * maintains a single aligned horizontal axis and >= 54dp accessible touch targets.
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
    var showPicker by remember { mutableStateOf(false) }
    val selectedLabel = options.firstOrNull { it.value == selected }?.label.orEmpty()

    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.45f,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "choice_row_alpha",
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WearBridgeTokens.RowMinHeight)
            .alpha(contentAlpha)
            .clickable(
                enabled = enabled && options.isNotEmpty(),
                role = Role.Button,
                onClick = { showPicker = true },
            )
            .padding(
                horizontal = WearBridgeTokens.RowHorizontalPadding,
                vertical = WearBridgeTokens.RowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.rowTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showSummary && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (selectedLabel.isNotBlank()) {
                Text(
                    text = selectedLabel,
                    modifier = Modifier.widthIn(max = 156.dp),
                    style = type.label,
                    color = colors.inkSecondary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = colors.inkTertiary,
            )
        }
    }

    WindowBottomSheet(
        show = showPicker,
        title = title,
        onDismissRequest = { showPicker = false },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!summary.isNullOrBlank()) {
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            options.forEach { option ->
                val isSelected = option.value == selected
                val rowBg = if (isSelected) {
                    if (accentColor == colors.primary) {
                        colors.primaryContainer
                    } else {
                        accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.13f)
                    }
                } else {
                    colors.well.copy(alpha = if (colors.isDark) 0.55f else 0.65f)
                }
                val textColor = if (isSelected) {
                    if (accentColor == colors.primary) colors.primary else accentColor
                } else {
                    colors.inkPrimary
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(WearBridgeTokens.WellShape)
                        .background(rowBg)
                        .clickable(
                            role = Role.RadioButton,
                            onClick = {
                                showPicker = false
                                if (option.value != selected) {
                                    onSelect(option.value)
                                }
                            },
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = option.label,
                        modifier = Modifier.weight(1f),
                        style = type.rowTitle.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = MiuixIcons.Ok,
                            contentDescription = "已选中",
                            modifier = Modifier.size(18.dp),
                            tint = textColor,
                        )
                    }
                }
            }
        }
    }
}
