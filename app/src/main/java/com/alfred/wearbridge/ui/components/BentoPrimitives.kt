package com.alfred.wearbridge.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.ExpandMore
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * Borderless Miuix SuperEllipse tonal surface card.
 *
 * Uses HyperOS canvas -> card tonal separation by default (zero border noise).
 * Pass a non-transparent [borderColor] only for explicit alert or selection emphasis.
 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = WearBridgeTokens.CardRadius,
    containerColor: Color = WearBridgeTheme.colors.card,
    borderColor: Color = Color.Transparent,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cardModifier = if (borderColor != Color.Transparent) {
        modifier
            .fillMaxWidth()
            .border(WearBridgeTokens.HairlineBorder, borderColor, RoundedCornerShape(cornerRadius))
    } else {
        modifier.fillMaxWidth()
    }

    if (onClick != null) {
        Card(
            modifier = cardModifier,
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
            modifier = cardModifier,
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
 * Recessed borderless tonal well for telemetry datums, log previews, and metric blocks.
 */
@Composable
fun TonalWell(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = WearBridgeTokens.WellRadius,
    containerColor: Color = WearBridgeTheme.colors.well,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(cornerRadius))
            .background(containerColor)
            .padding(contentPadding),
        content = content,
    )
}

/**
 * Quiet HyperOS section header positioned above a grouped [SurfaceCard].
 * Displays title, optional 1-line subtitle, and right-aligned [StatusPill] or custom [trailing].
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
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.sectionHeader,
                color = colors.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = type.caption,
                    color = colors.inkTertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
 * Native Miuix 0.9.4 tactile toggle switch aligned to WearBridge 2.0 Light/Dark/Monet tokens.
 */
@Composable
fun InstrumentSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = WearBridgeTheme.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.switchColors(
            checkedThumbColor = colors.onPrimary,
            uncheckedThumbColor = colors.switchThumb,
            disabledCheckedThumbColor = colors.onPrimary.copy(alpha = 0.65f),
            disabledUncheckedThumbColor = colors.switchThumb.copy(alpha = 0.65f),
            checkedTrackColor = colors.primarySolid,
            uncheckedTrackColor = colors.switchTrackOff,
            disabledCheckedTrackColor = colors.primarySolid.copy(alpha = 0.38f),
            disabledUncheckedTrackColor = colors.switchTrackOff.copy(alpha = 0.48f),
        ),
    )
}

/**
 * HyperOS switch preference row with readable 1-2 line summary enabled by default
 * and guaranteed >= 56dp vertical touch target.
 */
@Composable
fun BridgeSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    showSummary: Boolean = true,
    summaryMaxLines: Int = 2,
    enabled: Boolean = true,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WearBridgeTokens.RowMinHeight)
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            )
            .padding(
                horizontal = WearBridgeTokens.RowHorizontalPadding,
                vertical = WearBridgeTokens.RowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.rowTitle,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showSummary && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    maxLines = summaryMaxLines,
                    overflow = TextOverflow.Ellipsis,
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
 * HyperOS interactive navigation / command row with readable summary enabled by default,
 * optional leading icon badge, custom trailing slot, and >= 56dp vertical touch target.
 */
@Composable
fun BridgeActionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    showSummary: Boolean = true,
    summaryMaxLines: Int = 2,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    leadingIconTint: Color = WearBridgeTheme.colors.primary,
    leadingIconContainer: Color = WearBridgeTheme.colors.primaryContainer,
    showChevron: Boolean = true,
    endActions: (@Composable () -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = WearBridgeTokens.RowMinHeight)
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(
                horizontal = WearBridgeTokens.RowHorizontalPadding,
                vertical = WearBridgeTokens.RowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            IconBadge(
                icon = leadingIcon,
                contentColor = leadingIconTint,
                containerColor = leadingIconContainer,
                size = 36.dp,
                iconSize = 18.dp,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.rowTitle,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showSummary && !summary.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = colors.inkSecondary,
                    maxLines = summaryMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (endActions != null) {
            endActions()
        }
        if (showChevron) {
            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = colors.inkTertiary,
            )
        }
    }
}

/**
 * Grouped module directory / console entry row with tonal icon housing,
 * live status readout, and trailing chevron.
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
    success: Boolean = false,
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
        success -> colors.success
        active -> accentColor
        else -> colors.inkTertiary
    }
    val iconContainer = when {
        danger -> colors.dangerContainer
        warning -> colors.warningContainer
        success -> colors.successContainer
        active -> accentContainer
        else -> colors.well
    }
    val statusColor = when {
        danger -> colors.danger
        warning -> colors.warning
        success -> colors.success
        active -> accentColor
        else -> colors.inkTertiary
    }
    val showDot = active || success || warning || danger

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(
            icon = icon,
            contentColor = iconTint,
            containerColor = iconContainer,
            size = 38.dp,
            iconSize = 19.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = type.rowTitle,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!summary.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = summary,
                    style = type.cardSummary,
                    color = when {
                        danger -> colors.danger
                        warning -> colors.warning
                        else -> colors.inkSecondary
                    },
                    maxLines = 2,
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
                    style = type.chip.copy(fontWeight = FontWeight.SemiBold),
                    color = statusColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
 * Full-capsule (999dp) status pill with crisp 6dp status dot or 12dp vector leading icon.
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
                modifier = Modifier.size(12.dp),
                tint = contentColor,
            )
        }
        Text(
            text = text,
            style = WearBridgeTheme.typography.chip,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Tactile contextual action chip with >= 48dp accessible touch height and clean tonal styling.
 *
 * When [prominent] is true and [accentColor] matches `colors.primary`, automatically uses
 * `colors.primarySolid` so filled buttons maintain >= 4.5:1 contrast with white ink in Dark mode.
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
    val resolvedFill = when {
        !prominent && accentColor == colors.primary -> colors.primaryContainer
        !prominent && accentColor == colors.danger -> colors.dangerContainer
        !prominent && accentColor == colors.warning -> colors.warningContainer
        !prominent -> colors.well
        accentColor == colors.primary -> colors.primarySolid
        accentColor == colors.success -> colors.successSolid
        accentColor == colors.danger -> colors.dangerSolid
        accentColor == colors.warning -> colors.warningSolid
        else -> accentColor
    }
    val contentColor = when {
        prominent -> if (resolvedFill.luminance() > 0.50f) Color(0xFF0F172A) else Color.White
        accentColor == colors.primary -> colors.onPrimaryContainer
        accentColor == colors.danger -> colors.onDangerContainer
        accentColor == colors.warning -> colors.onWarningContainer
        accentColor == colors.inkSecondary -> colors.inkPrimary
        else -> accentColor
    }

    val borderTint = when {
        prominent -> Color.Transparent
        resolvedFill == colors.well -> colors.controlBorder
        else -> Color.Transparent
    }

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
        Row(
            modifier = Modifier
                .clip(WearBridgeTokens.ChipShape)
                .background(resolvedFill)
                .then(
                    if (borderTint != Color.Transparent) {
                        Modifier.border(WearBridgeTokens.HairlineBorder, borderTint, WearBridgeTokens.ChipShape)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 13.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = contentColor,
                )
            }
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

/** Semantic severity tone for [InlineCallout]. */
enum class CalloutTone {
    INFO,
    SUCCESS,
    WARNING,
    DANGER,
}

/**
 * Clean HyperOS tonal notice banner without harsh left rules or redundant border chrome.
 * Uses dedicated emerald `success`, amber `warning`, and crimson `danger` semantic containers.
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
    val (accent, container, textColor, border) = when (tone) {
        CalloutTone.INFO -> CalloutStyle(
            accent = colors.primary,
            container = colors.cardTinted,
            textColor = colors.inkPrimary,
            border = Color.Transparent,
        )

        CalloutTone.SUCCESS -> CalloutStyle(
            accent = colors.success,
            container = colors.successContainer,
            textColor = colors.onSuccessContainer,
            border = Color.Transparent,
        )

        CalloutTone.WARNING -> CalloutStyle(
            accent = colors.warning,
            container = colors.warningContainer,
            textColor = colors.onWarningContainer,
            border = colors.warning.copy(alpha = if (colors.isDark) 0.30f else 0.22f),
        )

        CalloutTone.DANGER -> CalloutStyle(
            accent = colors.danger,
            container = colors.dangerContainer,
            textColor = colors.onDangerContainer,
            border = colors.danger.copy(alpha = if (colors.isDark) 0.34f else 0.25f),
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(WearBridgeTokens.WellShape)
            .background(container)
            .then(
                if (border != Color.Transparent) {
                    Modifier.border(WearBridgeTokens.HairlineBorder, border, WearBridgeTokens.WellShape)
                } else {
                    Modifier
                },
            )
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
            color = textColor,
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

private data class CalloutStyle(
    val accent: Color,
    val container: Color,
    val textColor: Color,
    val border: Color,
)

/** Standard inset hairline divider used between preference rows inside a [SurfaceCard]. */
@Composable
fun CardDivider(
    modifier: Modifier = Modifier,
    inset: Dp = 16.dp,
) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = inset),
        thickness = WearBridgeTokens.DividerThickness,
        color = WearBridgeTheme.colors.divider,
    )
}

/** Soft rounded icon housing for headers, tiles, and module rows. */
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

/** Compact 7dp technical micro-tag for package names, versions, OOM scores, and Beta badges. */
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
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
    ) {
        Text(
            text = text,
            style = WearBridgeTheme.typography.microBadge,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Borderless HyperOS capability matrix tile for the Dashboard 2x2 grid.
 * Renders vector icon, status indicator dot + label, title, primary readout, AND visible detail line.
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

    val indicatorColor = when {
        statusWarning -> colors.warning
        statusActive -> accentColor
        else -> colors.inkTertiary
    }
    val iconBg = when {
        statusWarning -> colors.warningContainer
        statusActive -> accentContainer
        else -> colors.well
    }
    val border = if (statusWarning) {
        colors.warning.copy(alpha = if (colors.isDark) 0.34f else 0.28f)
    } else {
        Color.Transparent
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
                contentColor = indicatorColor,
                containerColor = iconBg,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Spacer(Modifier.weight(1f))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (statusActive || statusWarning) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(indicatorColor, CircleShape),
                    )
                }
                Text(
                    text = statusText,
                    style = type.caption.copy(
                        fontWeight = if (statusActive || statusWarning) FontWeight.Medium else FontWeight.Normal,
                    ),
                    color = if (statusWarning) colors.warning else colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            style = type.tileTitle,
            color = colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = type.cardSummary,
            color = if (statusWarning) colors.warning else colors.inkSecondary,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = type.caption,
                color = colors.inkTertiary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Clean borderless HyperOS pillar header card for top-of-section summaries and master controls.
 * Displays icon badge, title, visible 1-2 line subtitle, optional status pill / trailing control, and footer.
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
    borderActive: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.CardRadius,
        borderColor = if (borderActive) {
            accentColor.copy(alpha = if (colors.isDark) 0.28f else 0.20f)
        } else {
            Color.Transparent
        },
        contentPadding = PaddingValues(16.dp),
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
                        style = type.rowTitle,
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
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = subtitle,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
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

/**
 * Reusable collapsible accordion card for progressive disclosure (Sync sleep simulation,
 * Health Bridge raw diagnostic logs, and the 4 DirtyFrag Watch Plugin command groups).
 *
 * Supports both uncontrolled ([initiallyExpanded]) and controlled ([expanded] + [onExpandedChange]) modes.
 */
@Composable
fun CollapsibleSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = WearBridgeTheme.colors.primary,
    iconContainer: Color = WearBridgeTheme.colors.primaryContainer,
    badgeText: String? = null,
    badgeContentColor: Color = WearBridgeTheme.colors.primary,
    badgeContainerColor: Color = WearBridgeTheme.colors.primaryContainer,
    initiallyExpanded: Boolean = false,
    expanded: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    var internalExpanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val isExpanded = expanded ?: internalExpanded

    val toggleExpanded: () -> Unit = {
        val next = !isExpanded
        if (onExpandedChange != null) {
            onExpandedChange(next)
        } else {
            internalExpanded = next
        }
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "accordion_chevron",
    )

    SurfaceCard(
        modifier = modifier,
        cornerRadius = WearBridgeTokens.CardRadius,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WearBridgeTokens.RowMinHeight)
                .clickable(onClick = toggleExpanded)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (icon != null) {
                IconBadge(
                    icon = icon,
                    contentColor = iconTint,
                    containerColor = iconContainer,
                    size = 36.dp,
                    iconSize = 18.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = type.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = type.cardSummary,
                        color = colors.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!badgeText.isNullOrBlank()) {
                StatusPill(
                    text = badgeText,
                    contentColor = badgeContentColor,
                    containerColor = badgeContainerColor,
                )
            }
            Icon(
                imageVector = MiuixIcons.ExpandMore,
                contentDescription = if (isExpanded) "收起" else "展开",
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation),
                tint = colors.inkTertiary,
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(animationSpec = WearBridgeTokens.crispSpring()) + fadeIn(),
            exit = shrinkVertically(animationSpec = WearBridgeTokens.crispSpring()) + fadeOut(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                CardDivider()
                content()
            }
        }
    }
}
