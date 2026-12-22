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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.style.TextOverflow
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
 * Inlined 4-mode visual preview swatch picker rendered directly on System Home.
 * Supports immediate 1-tap switching across System, Light, OLED Dark, and Monet wallpaper palettes.
 */
@Composable
fun ThemePickerCard(
    selected: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Column(modifier = modifier) {
        SectionHeader(
            title = "外观与主题",
            trailing = {
                Text(
                    text = "即时生效",
                    style = type.caption,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
        Spacer(Modifier.height(WearBridgeTokens.SectionHeaderGap))
        SurfaceCard(contentPadding = PaddingValues(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (mode in ThemeMode.entries) {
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
    val type = WearBridgeTheme.typography
    val ringColor by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "swatch_ring",
    )
    val tileBg by animateColorAsState(
        targetValue = if (selected) {
            colors.primaryContainer.copy(alpha = if (colors.isDark) 0.55f else 0.70f)
        } else {
            colors.well.copy(alpha = 0.65f)
        },
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "swatch_bg",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.inkSecondary,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "swatch_label",
    )
    val previewShape = RoundedCornerShape(8.dp)

    Column(
        modifier = modifier
            .heightIn(min = 84.dp)
            .clip(WearBridgeTokens.ChipShape)
            .background(tileBg)
            .then(
                if (ringColor != Color.Transparent) {
                    Modifier.border(
                        width = WearBridgeTokens.SelectedBorder,
                        color = ringColor,
                        shape = WearBridgeTokens.ChipShape,
                    )
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(previewShape)
                .border(0.6.dp, colors.cardBorder, previewShape),
        ) {
            when (mode) {
                ThemeMode.SYSTEM -> {
                    Row(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(LightWearBridgeColors.canvas),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(DarkWearBridgeColors.canvas),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(LightWearBridgeColors.primary)
                            .border(1.5.dp, Color.White, CircleShape),
                    )
                }

                ThemeMode.LIGHT -> {
                    MiniSurfacePreview(
                        canvas = LightWearBridgeColors.canvas,
                        card = LightWearBridgeColors.card,
                        accent = LightWearBridgeColors.primary,
                    )
                }

                ThemeMode.DARK -> {
                    MiniSurfacePreview(
                        canvas = DarkWearBridgeColors.canvas,
                        card = DarkWearBridgeColors.card,
                        accent = DarkWearBridgeColors.primary,
                    )
                }

                ThemeMode.MONET -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        colors.primary,
                                        colors.teal,
                                        colors.primarySoft,
                                    ),
                                ),
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(width = 24.dp, height = 10.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(Color.White.copy(alpha = 0.88f)),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Text(
            text = when (mode) {
                ThemeMode.SYSTEM -> "跟随系统"
                ThemeMode.LIGHT -> "浅色"
                ThemeMode.DARK -> "深色"
                ThemeMode.MONET -> "莫奈"
            },
            style = type.micro.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MiniSurfacePreview(
    canvas: Color,
    card: Color,
    accent: Color,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(canvas)
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(15.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(card)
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
                    .fillMaxWidth(0.62f)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent.copy(alpha = 0.60f)),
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
