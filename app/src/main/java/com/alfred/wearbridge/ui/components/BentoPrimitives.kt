package com.alfred.wearbridge.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * Elevated tonal card with a crisp hairline border and optional sink press feedback.
 * Replaces generic stock cards across the entire WearBridge UI.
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
 * Tracked section title with optional subtitle, status badge pill, or trailing slot.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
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
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = type.sectionHeader,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (badgeText != null) {
                    StatusPill(
                        text = badgeText,
                        contentColor = badgeContentColor,
                        containerColor = badgeContainerColor,
                    )
                }
            }
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = type.caption,
                    color = colors.inkTertiary,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/**
 * Compact capsule status badge with optional indicator dot or leading icon.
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
            .clip(WearBridgeTokens.PillShape)
            .background(containerColor)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape),
            )
        } else if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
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
 * Tactile capsule action button for contextual in-card actions (e.g. Restart plugin, Fix).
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
        else -> accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f)
    }
    val contentColor = if (prominent) {
        if (accentColor.luminance() > 0.45f) Color(0xFF06132B) else Color.White
    } else {
        accentColor
    }
    val borderColor = if (prominent) Color.Transparent else accentColor.copy(alpha = 0.25f)

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(WearBridgeTokens.PillShape)
            .background(container)
            .border(WearBridgeTokens.HairlineBorder, borderColor, WearBridgeTokens.PillShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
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
 * Tinted inline callout strip for contextual guidance, warnings, and embedded quick actions.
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
        CalloutTone.INFO -> colors.primary to colors.primaryContainer.copy(alpha = 0.6f)
        CalloutTone.SUCCESS -> colors.bridgeActive to colors.bridgeActiveContainer
        CalloutTone.WARNING -> colors.warning to colors.warningContainer
        CalloutTone.DANGER -> colors.danger to colors.dangerContainer
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(WearBridgeTokens.TileShape)
            .background(container)
            .border(WearBridgeTokens.HairlineBorder, accent.copy(alpha = 0.25f), WearBridgeTokens.TileShape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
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
        thickness = 0.5.dp,
        color = WearBridgeTheme.colors.divider,
    )
}

/** Rounded-square pillar icon container with subtle tonal tint. */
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

/** Ultra-compact badge for process telemetry flags (e.g. Doze, standby bucket, OOM adj). */
@Composable
fun MicroBadge(
    text: String,
    contentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(WearBridgeTokens.MicroBadgeShape)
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
 * Interactive Bento capability tile for the 5-pillar Galaxy Watch suite on the Dashboard.
 */
@Composable
fun CapabilityTile(
    title: String,
    value: String,
    detail: String,
    icon: ImageVector,
    accentColor: Color,
    accentContainer: Color,
    statusText: String,
    statusActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusWarning: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val pillFg = when {
        statusWarning -> colors.warning
        statusActive -> accentColor
        else -> colors.inkTertiary
    }
    val pillBg = when {
        statusWarning -> colors.warningContainer
        statusActive -> accentContainer
        else -> colors.well
    }
    val border = when {
        statusWarning -> colors.warning.copy(alpha = 0.32f)
        statusActive -> accentColor.copy(alpha = if (colors.isDark) 0.28f else 0.20f)
        else -> colors.cardBorder
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.TileRadius,
        borderColor = border,
        contentPadding = PaddingValues(WearBridgeTokens.TilePadding),
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconBadge(
                icon = icon,
                contentColor = if (statusActive || statusWarning) accentColor else colors.inkTertiary,
                containerColor = if (statusActive || statusWarning) accentContainer else colors.well,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.weight(1f))
            StatusPill(
                text = statusText,
                contentColor = pillFg,
                containerColor = pillBg,
                dotColor = if (statusActive || statusWarning) pillFg else null,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            style = type.tileTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (statusActive) accentColor else colors.inkSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = detail,
            style = type.caption,
            color = colors.inkTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Cohesive top overview/studio banner card used across feature tabs (DND, Alarm, Unlocks,
 * Health Bridge, System Environment, and Root Keep-Alive).
 */
@Composable
fun PillarHeaderCard(
    title: String,
    subtitle: String,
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
    val washAlpha = if (colors.isDark) 0.14f else 0.08f
    val border = if (borderActive) {
        accentColor.copy(alpha = if (colors.isDark) 0.34f else 0.24f)
    } else {
        colors.cardBorder
    }

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.CardRadius,
        borderColor = border,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (borderActive) washAlpha else 0f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(16.dp),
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
                    size = 40.dp,
                    iconSize = 20.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Row(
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
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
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
