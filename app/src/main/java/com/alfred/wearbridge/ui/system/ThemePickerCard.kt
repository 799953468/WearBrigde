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
 * right inside the System tab (no buried sub-page).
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
            subtitle = "即刻预览浅色、星夜深色或壁纸莫奈取色",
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
            Spacer(Modifier.height(8.dp))
            Text(
                text = "当前：${selected.label}",
                style = WearBridgeTheme.typography.caption,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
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
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "swatch_border",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.inkSecondary,
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "swatch_label",
    )

    Column(
        modifier = modifier
            .clip(WearBridgeTokens.TileShape)
            .background(if (selected) colors.primaryContainer.copy(alpha = 0.35f) else colors.well.copy(alpha = 0.55f))
            .border(
                width = if (selected) WearBridgeTokens.SelectedBorder else WearBridgeTokens.HairlineBorder,
                color = borderColor,
                shape = WearBridgeTokens.TileShape,
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(0.5.dp, colors.cardBorder, RoundedCornerShape(10.dp)),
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
                            .background(LightWearBridgeColors.primary),
                    )
                }

                ThemeMode.LIGHT -> {
                    MiniCardPreview(
                        bg = LightWearBridgeColors.canvas,
                        card = LightWearBridgeColors.card,
                        accent = LightWearBridgeColors.primary,
                    )
                }

                ThemeMode.DARK -> {
                    MiniCardPreview(
                        bg = DarkWearBridgeColors.canvas,
                        card = DarkWearBridgeColors.card,
                        accent = DarkWearBridgeColors.primary,
                    )
                }

                ThemeMode.MONET -> {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFF5B93FF),
                                        Color(0xFF818CF8),
                                        Color(0xFF34D399),
                                    ),
                                ),
                            ),
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(width = 26.dp, height = 12.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.85f)),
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
            style = WearBridgeTheme.typography.chip,
            color = labelColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun MiniCardPreview(
    bg: Color,
    card: Color,
    accent: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .padding(6.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.55f)
                .height(6.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(card),
        )
    }
}
