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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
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
                    style = type.sectionHeader,
                    color = colors.inkSecondary,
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
    val contentColor = if (prominent) colors.onPrimary else accentColor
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

/**
 * Compact Bento KPI tile displaying a headline metric, label, and optional micro-detail.
 */
@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    accentColor: Color = WearBridgeTheme.colors.primary,
    onClick: (() -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.TileRadius,
        contentPadding = PaddingValues(WearBridgeTokens.TilePadding),
        onClick = onClick,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(accentColor, CircleShape),
            )
            Text(
                text = label,
                style = type.label,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = value,
            style = type.metricCompact,
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail != null) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = detail,
                style = type.caption,
                color = colors.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
