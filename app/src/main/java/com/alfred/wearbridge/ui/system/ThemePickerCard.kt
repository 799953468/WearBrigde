package com.alfred.wearbridge.ui.system

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.ui.components.SectionHeader
import com.alfred.wearbridge.ui.components.SurfaceCard
import com.alfred.wearbridge.ui.theme.DarkWearBridgeColors
import com.alfred.wearbridge.ui.theme.LightWearBridgeColors
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Text

/**
 * Visual 4-mode miniature UI swatch picker allowing 1-tap theme switching
 * across Silver Dial Light, Brushed Titanium Dark, System, and Monet wallpaper palettes.
 */
@Composable
fun ThemePickerCard(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors

    Column(modifier = modifier) {
        SectionHeader(
            title = "外观与主题",
            subtitle = "即刻预览银灰浅色、钛黑深色或壁纸莫奈取色",
            badgeText = selected.label,
            badgeContentColor = colors.primary,
            badgeContainerColor = colors.primaryContainer,
        )
        Spacer(Modifier.height(4.dp))
        SurfaceCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemeMode.entries.forEach { mode ->
                    ThemeSwatchTile(
                        mode = mode,
                        selected = mode == selected,
                        onClick = { onSelect(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatchTile(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.cardBorder,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "swatch_border",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.inkSecondary,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "swatch_label",
    )

    Column(
        modifier = modifier
            .clip(WearBridgeTokens.ChipShape)
            .background(if (selected) colors.primaryContainer.copy(alpha = 0.40f) else colors.well.copy(alpha = 0.65f))
            .border(
                width = if (selected) WearBridgeTokens.SelectedBorder else WearBridgeTokens.HairlineBorder,
                color = borderColor,
                shape = WearBridgeTokens.ChipShape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(0.6.dp, colors.cardBorder, RoundedCornerShape(6.dp)),
        ) {
            when (mode) {
                ThemeMode.SYSTEM -> {
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(LightWearBridgeColors.canvas),
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(DarkWearBridgeColors.canvas),
                        )
                    }
                    Box(
                        Modifier
                            .align(Alignment.Center)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(LightWearBridgeColors.cockpitSurface)
                            .border(1.5.dp, LightWearBridgeColors.cockpitAccent, CircleShape),
                    )
                }

                ThemeMode.LIGHT -> {
                    MiniInstrumentPreview(
                        bg = LightWearBridgeColors.canvas,
                        cockpit = LightWearBridgeColors.cockpitSurface,
                        card = LightWearBridgeColors.card,
                        accent = LightWearBridgeColors.cockpitAccent,
                    )
                }

                ThemeMode.DARK -> {
                    MiniInstrumentPreview(
                        bg = DarkWearBridgeColors.canvas,
                        cockpit = DarkWearBridgeColors.cockpitSurface,
                        card = DarkWearBridgeColors.card,
                        accent = DarkWearBridgeColors.cockpitAccent,
                    )
                }

                ThemeMode.MONET -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        colors.primary,
                                        colors.primarySoft,
                                    ),
                                ),
                            ),
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(width = 24.dp, height = 10.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White.copy(alpha = 0.88f)),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = when (mode) {
                ThemeMode.SYSTEM -> "系统"
                ThemeMode.LIGHT -> "浅色"
                ThemeMode.DARK -> "深色"
                ThemeMode.MONET -> "莫奈"
            },
            style = WearBridgeTheme.typography.chip.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = labelColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun MiniInstrumentPreview(
    bg: Color,
    cockpit: Color,
    card: Color,
    accent: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(cockpit)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, accent, CircleShape),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.6f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color.White.copy(alpha = 0.7f)),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(4.dp))
                .background(card),
        )
    }
}
