package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * Clean machined surface container with hairline border and optional press sink feedback.
 * Relies on tonal surface separation rather than decorative shadows or gradient washes.
 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = WearBridgeTokens.CardRadius,
    containerColor: Color = WearBridgeTheme.colors.card,
    borderColor: Color = WearBridgeTheme.colors.cardBorder,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val borderedModifier = modifier
        .fillMaxWidth()
        .border(WearBridgeTokens.HairlineBorder, borderColor, shape)

    if (onClick != null) {
        Card(
            modifier = borderedModifier,
            cornerRadius = cornerRadius,
            insideMargin = contentPadding,
            colors = CardDefaults.defaultColors(
                color = containerColor,
                contentColor = WearBridgeTheme.colors.inkPrimary,
            ),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onClick,
            content = content,
        )
    } else {
        Card(
            modifier = borderedModifier,
            cornerRadius = cornerRadius,
            insideMargin = contentPadding,
            colors = CardDefaults.defaultColors(
                color = containerColor,
                contentColor = WearBridgeTheme.colors.inkPrimary,
            ),
            content = content,
        )
    }
}

/**
 * Architectural section header with a slim left index bar, crisp single-line title,
 * and right-aligned status tag or custom trailing slot.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") subtitle: String? = null,
    badgeText: String? = null,
    badgeContentColor: Color = WearBridgeTheme.colors.primary,
    badgeContainerColor: Color = WearBridgeTheme.colors.primaryContainer,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(13.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.primary),
            )
            Text(
                text = title,
                modifier = Modifier.weight(1f, fill = false),
                style = type.sectionHeader,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        } else if (badgeText != null) {
            Spacer(Modifier.width(8.dp))
            StatusPill(
                text = badgeText,
                contentColor = badgeContentColor,
                containerColor = badgeContainerColor,
            )
        }
    }
}

/**
 * Precision tactile toggle switch built purely with Compose primitives so thumb motion,
 * track border, and disabled contrast stay consistent across Light, Dark, and Monet themes.
 */
@Composable
fun InstrumentSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = WearBridgeTheme.colors
    val trackBg by animateColorAsState(
        targetValue = if (checked) colors.primary else colors.well,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "switch_track",
    )
    val trackBorder by animateColorAsState(
        targetValue = if (checked) colors.primary else colors.cardBorder,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "switch_border",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "switch_thumb",
    )
    val thumbColor = if (checked) colors.onPrimary else colors.card

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .size(width = 44.dp, height = 24.dp)
            .clip(WearBridgeTokens.PillShape)
            .background(trackBg)
            .border(1.dp, trackBorder, WearBridgeTokens.PillShape)
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(18.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

/**
 * Clean switch preference row replacing stock MIUI preference chrome with exact
 * WearBridge typography, spacing, and tactile [InstrumentSwitch].
 */
@Composable
fun BridgeSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    showSummary: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.50f)
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.cardTitle,
                color = colors.inkPrimary,
            )
            if (showSummary && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
            }
        }
        InstrumentSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
        )
    }
}

/**
 * Clean interactive navigation / command row with optional end content and trailing chevron.
 */
@Composable
fun BridgeActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    showSummary: Boolean = false,
    enabled: Boolean = true,
    endActions: (@Composable () -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.cardTitle,
                color = colors.inkPrimary,
            )
            if (showSummary && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                )
            }
        }
        if (endActions != null) {
            endActions()
        }
        Icon(
            imageVector = MiuixIcons.ChevronForward,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = colors.inkTertiary,
        )
    }
}

/**
 * Grouped module directory row for two-level hub screens (Link & Ecology).
 * Displays a compact icon housing, single-line title, concise live summary,
 * optional status dot/readout, and a trailing chevron.
 */
@Composable
fun ModuleNavigationRow(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    statusText: String? = null,
    active: Boolean = false,
    warning: Boolean = false,
    danger: Boolean = false,
    accentColor: Color = WearBridgeTheme.colors.primary,
    accentContainer: Color = WearBridgeTheme.colors.primaryContainer,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val iconTint = when {
        danger -> colors.danger
        warning -> colors.warning
        active -> accentColor
        else -> colors.inkTertiary
    }
    val iconContainer = when {
        danger -> colors.dangerContainer
        warning -> colors.warningContainer
        active -> accentContainer
        else -> colors.well
    }
    val statusColor = when {
        danger -> colors.danger
        warning -> colors.warning
        active -> accentColor
        else -> colors.inkTertiary
    }
    val showDot = active || warning || danger

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(
            icon = icon,
            contentColor = iconTint,
            containerColor = iconContainer,
            size = 34.dp,
            iconSize = 18.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.cardTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!summary.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = type.caption,
                    color = when {
                        danger -> colors.danger
                        warning -> colors.warning
                        else -> colors.inkSecondary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!statusText.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (showDot) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(statusColor, CircleShape),
                    )
                }
                Text(
                    text = statusText,
                    style = type.microBadge.copy(fontWeight = FontWeight.SemiBold),
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = MiuixIcons.ChevronForward,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = colors.inkTertiary,
        )
    }
}

/**
 * Crisp rectangular technical tag for live status and counts.
 * Uses a restrained 6dp corner radius so status markers read like instrument labels rather than bubbles.
 */
@Composable
fun StatusPill(
    text: String,
    contentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
    dotColor: Color? = null,
    leadingIcon: ImageVector? = null,
) {
    Row(
        modifier = modifier
            .clip(WearBridgeTokens.MicroBadgeShape)
            .background(containerColor)
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(5.5.dp)
                    .background(dotColor, CircleShape),
            )
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = contentColor,
            )
        }
        Text(
            text = text,
            style = WearBridgeTheme.typography.chip,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Tactile machined button for contextual in-card actions (Restart plugin, Sync now, Check update).
 */
@Composable
fun ActionChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    prominent: Boolean = false,
    accentColor: Color = WearBridgeTheme.colors.primary,
) {
    val colors = WearBridgeTheme.colors
    val container = when {
        prominent -> accentColor
        else -> colors.well
    }
    val contentColor = if (prominent) {
        if (accentColor.luminance() > 0.45f) Color(0xFF072122) else Color.White
    } else {
        if (accentColor == colors.inkSecondary) colors.inkPrimary else accentColor
    }
    val borderColor = if (prominent) {
        Color.Transparent
    } else if (accentColor == colors.inkSecondary) {
        colors.cardBorder
    } else {
        accentColor.copy(alpha = 0.35f)
    }

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.42f)
            .clip(WearBridgeTokens.ChipShape)
            .background(container)
            .border(WearBridgeTokens.HairlineBorder, borderColor, WearBridgeTokens.ChipShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = contentColor,
            )
        }
        Text(
            text = text,
            style = WearBridgeTheme.typography.label,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Semantic severity tone for [InlineCallout]. */
enum class CalloutTone {
    INFO,
    SUCCESS,
    WARNING,
    DANGER,
}

/**
 * Architectural left-rule notice block for guidance, warnings, and contextual actions.
 */
@Composable
fun InlineCallout(
    text: String,
    tone: CalloutTone,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val (accent, container) = when (tone) {
        CalloutTone.INFO -> colors.primary to colors.card
        CalloutTone.SUCCESS -> colors.primary to colors.primaryContainer.copy(alpha = if (colors.isDark) 0.55f else 0.7f)
        CalloutTone.WARNING -> colors.warning to colors.warningContainer.copy(alpha = if (colors.isDark) 0.72f else 0.85f)
        CalloutTone.DANGER -> colors.danger to colors.dangerContainer.copy(alpha = if (colors.isDark) 0.72f else 0.85f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(WearBridgeTokens.ChipShape)
            .background(container)
            .drawBehind {
                drawRect(
                    color = accent,
                    topLeft = Offset.Zero,
                    size = Size(3.5.dp.toPx(), size.height),
                )
            }
            .border(WearBridgeTokens.HairlineBorder, accent.copy(alpha = 0.28f), WearBridgeTokens.ChipShape)
            .padding(start = 15.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
                tint = accent,
            )
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = WearBridgeTheme.typography.cardSummary,
            color = colors.inkPrimary,
        )
        if (actionLabel != null && onAction != null) {
            ActionChip(
                text = actionLabel,
                onClick = onAction,
                enabled = actionEnabled,
                accentColor = accent,
            )
        }
    }
}

/** Standard inset hairline divider used between preference rows inside a [SurfaceCard]. */
@Composable
fun CardDivider(
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = inset),
        thickness = 0.6.dp,
        color = WearBridgeTheme.colors.divider,
    )
}

/** Clean squared-off icon housing for headers and notices. */
@Composable
fun IconBadge(
    icon: ImageVector,
    contentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(WearBridgeTokens.BadgeShape)
            .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(iconSize),
            tint = contentColor,
        )
    }
}

/** Ultra-compact rectangular technical tag for process flags and version tags. */
@Composable
fun MicroBadge(
    text: String,
    contentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(5.dp))
            .background(containerColor)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = WearBridgeTheme.typography.microBadge,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Refined architectural capability module cell for the Dashboard matrix.
 * Cuts duplicate badge/icon-box chrome in favor of a clean status line, crisp title, and live readout.
 */
@Composable
fun CapabilityTile(
    title: String,
    value: String,
    @Suppress("UNUSED_PARAMETER") detail: String,
    icon: ImageVector,
    accentColor: Color,
    @Suppress("UNUSED_PARAMETER") accentContainer: Color,
    statusText: String,
    statusActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusWarning: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val indicatorColor = when {
        statusWarning -> colors.warning
        statusActive -> accentColor
        else -> colors.inkTertiary
    }
    val border = if (statusWarning) colors.warning.copy(alpha = 0.42f) else colors.cardBorder

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.CardRadius,
        borderColor = border,
        contentPadding = PaddingValues(WearBridgeTokens.TilePadding),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = if (statusActive || statusWarning) indicatorColor else colors.inkTertiary,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(indicatorColor, CircleShape),
                )
                Text(
                    text = statusText,
                    style = type.microBadge.copy(fontWeight = FontWeight.SemiBold),
                    color = indicatorColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            style = type.tileTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (statusWarning) colors.warning else if (statusActive) accentColor else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Left-accent architectural instrument header for feature sections.
 */
@Composable
fun PillarHeaderCard(
    title: String,
    @Suppress("UNUSED_PARAMETER") subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    accentContainer: Color,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
    badgeContentColor: Color = accentColor,
    badgeContainerColor: Color = accentContainer,
    badgeDotColor: Color? = null,
    borderActive: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val railColor = if (borderActive) accentColor else colors.cardBorder

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.CardRadius,
        borderColor = if (borderActive) accentColor.copy(alpha = if (colors.isDark) 0.35f else 0.25f) else colors.cardBorder,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        color = railColor,
                        topLeft = Offset.Zero,
                        size = Size(4.dp.toPx(), size.height),
                    )
                }
                .padding(start = 18.dp, end = 15.dp, top = 14.dp, bottom = 14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconBadge(
                    icon = icon,
                    contentColor = accentColor,
                    containerColor = accentContainer,
                    size = 36.dp,
                    iconSize = 18.dp,
                )
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = type.cardTitle,
                        color = colors.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (badgeText != null && trailing == null) {
                        StatusPill(
                            text = badgeText,
                            contentColor = badgeContentColor,
                            containerColor = badgeContainerColor,
                            dotColor = badgeDotColor,
                        )
                    }
                }
                if (trailing != null) {
                    trailing()
                }
            }
            if (footer != null) {
                Spacer(Modifier.height(12.dp))
                footer()
            }
        }
    }
}
