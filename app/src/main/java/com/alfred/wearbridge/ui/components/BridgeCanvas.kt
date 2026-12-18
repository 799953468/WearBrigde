package com.alfred.wearbridge.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** High-level visual state of the Watch ↔ Phone bridge diagram. */
enum class BridgeVisualState {
    ACTIVE,
    PAUSED,
    INACTIVE,
    CHECKING,
}

/**
 * Bespoke precision diagram visualizing the live Galaxy Watch ↔ Android Phone bridge:
 * - Left node: circular Galaxy Watch with straps and live sleep/DND dial glyph.
 * - Center: dual curved signal arcs (Watch→Phone Indigo top, Phone→Watch Amber bottom)
 *   with traveling pulse packets when [state] is [BridgeVisualState.ACTIVE].
 * - Right node: sleek Android phone bezel with live DND status glyph.
 */
@Composable
fun BridgeSignalCanvas(
    state: BridgeVisualState,
    watchSleeping: Boolean,
    watchDndOn: Boolean,
    phoneDndOn: Boolean,
    watchToPhoneEnabled: Boolean,
    phoneToWatchEnabled: Boolean,
    modifier: Modifier = Modifier,
    suiteChannelsActive: Boolean = false,
) {
    val colors = WearBridgeTheme.colors
    val topActive = watchToPhoneEnabled || suiteChannelsActive
    val bottomActive = phoneToWatchEnabled || suiteChannelsActive
    val shouldPulse = state == BridgeVisualState.ACTIVE && (topActive || bottomActive)
    val phase = if (shouldPulse) {
        val transition = rememberInfiniteTransition(label = "bridge_pulse")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = WearBridgeTokens.BridgePulseDurationMs,
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Restart,
            ),
            label = "signal_phase",
        )
        animated
    } else {
        0f
    }

    val watchAccent = when {
        state == BridgeVisualState.INACTIVE -> colors.danger
        watchSleeping -> colors.watchToPhone
        watchDndOn -> colors.phoneToWatch
        state == BridgeVisualState.ACTIVE -> colors.bridgeActive
        else -> colors.inkTertiary
    }
    val phoneAccent = when {
        state == BridgeVisualState.INACTIVE -> colors.danger
        phoneDndOn -> colors.phoneToWatch
        state == BridgeVisualState.ACTIVE -> colors.primary
        else -> colors.inkTertiary
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cy = h * 0.5f

        val watchCenter = Offset(w * 0.17f, cy)
        val phoneCenter = Offset(w * 0.83f, cy)
        val watchRadius = minOf(h * 0.30f, w * 0.11f).coerceAtLeast(18.dp.toPx())
        val phoneW = watchRadius * 1.18f
        val phoneH = watchRadius * 1.92f

        val arcStartX = watchCenter.x + watchRadius + 10.dp.toPx()
        val arcEndX = phoneCenter.x - phoneW / 2f - 10.dp.toPx()
        val arcLift = (h * 0.25f).coerceIn(14.dp.toPx(), 28.dp.toPx())

        // Ambient node halos
        if (state == BridgeVisualState.ACTIVE) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(watchAccent.copy(alpha = 0.22f), Color.Transparent),
                    center = watchCenter,
                    radius = watchRadius * 1.85f,
                ),
                radius = watchRadius * 1.85f,
                center = watchCenter,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(phoneAccent.copy(alpha = 0.20f), Color.Transparent),
                    center = phoneCenter,
                    radius = watchRadius * 1.85f,
                ),
                radius = watchRadius * 1.85f,
                center = phoneCenter,
            )
        }

        // Dual directional arcs between watch and phone
        if (arcEndX > arcStartX + 16.dp.toPx()) {
            val midX = (arcStartX + arcEndX) * 0.5f
            val topStart = Offset(arcStartX, cy - 6.dp.toPx())
            val topEnd = Offset(arcEndX, cy - 6.dp.toPx())
            val topControl = Offset(midX, cy - 6.dp.toPx() - arcLift)

            val botStart = Offset(arcEndX, cy + 6.dp.toPx())
            val botEnd = Offset(arcStartX, cy + 6.dp.toPx())
            val botControl = Offset(midX, cy + 6.dp.toPx() + arcLift)

            val broken = state == BridgeVisualState.INACTIVE
            val dashed = state != BridgeVisualState.ACTIVE

            drawSignalArc(
                start = topStart,
                control = topControl,
                end = topEnd,
                color = if (broken) {
                    colors.danger.copy(alpha = 0.45f)
                } else if (watchToPhoneEnabled) {
                    colors.watchToPhone
                } else if (suiteChannelsActive) {
                    colors.bridgeActive
                } else {
                    colors.inkTertiary.copy(alpha = 0.35f)
                },
                dashed = dashed || !topActive,
                pulsePhase = if (shouldPulse && topActive) phase else null,
                pointRight = true,
            )

            drawSignalArc(
                start = botStart,
                control = botControl,
                end = botEnd,
                color = if (broken) {
                    colors.danger.copy(alpha = 0.35f)
                } else if (phoneToWatchEnabled) {
                    colors.phoneToWatch
                } else if (suiteChannelsActive) {
                    colors.primary
                } else {
                    colors.inkTertiary.copy(alpha = 0.35f)
                },
                dashed = dashed || !bottomActive,
                pulsePhase = if (shouldPulse && bottomActive) (phase + 0.5f) % 1f else null,
                pointRight = false,
            )

            // Center status pip (break indicator when inactive, calm pulse node when active)
            if (broken) {
                val r = 9.dp.toPx()
                drawCircle(color = colors.dangerContainer, radius = r, center = Offset(midX, cy))
                drawCircle(
                    color = colors.danger.copy(alpha = 0.7f),
                    radius = r,
                    center = Offset(midX, cy),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
                val cross = 3.5.dp.toPx()
                drawLine(
                    color = colors.danger,
                    start = Offset(midX - cross, cy - cross),
                    end = Offset(midX + cross, cy + cross),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = colors.danger,
                    start = Offset(midX + cross, cy - cross),
                    end = Offset(midX - cross, cy + cross),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }

        // Watch node (left)
        drawWatchNode(
            center = watchCenter,
            radius = watchRadius,
            accent = watchAccent,
            surface = colors.card,
            bezel = colors.cardBorder,
            ink = colors.inkPrimary,
            sleeping = watchSleeping,
            dndOn = watchDndOn,
        )

        // Phone node (right)
        drawPhoneNode(
            center = phoneCenter,
            width = phoneW,
            height = phoneH,
            accent = phoneAccent,
            surface = colors.card,
            bezel = colors.cardBorder,
            ink = colors.inkPrimary,
            dndOn = phoneDndOn,
        )
    }
}

private fun DrawScope.drawSignalArc(
    start: Offset,
    control: Offset,
    end: Offset,
    color: Color,
    dashed: Boolean,
    pulsePhase: Float?,
    pointRight: Boolean,
) {
    val path = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(control.x, control.y, end.x, end.y)
    }
    val stroke = Stroke(
        width = 2.dp.toPx(),
        cap = StrokeCap.Round,
        pathEffect = if (dashed) {
            PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()), 0f)
        } else {
            null
        },
    )
    drawPath(path = path, color = color.copy(alpha = if (dashed) 0.55f else 0.40f), style = stroke)

    // Small directional chevron at curve apex (t = 0.5)
    val apex = quadraticPoint(start, control, end, 0.5f)
    val dir = if (pointRight) 1f else -1f
    val chevSize = 3.5.dp.toPx()
    val chevron = Path().apply {
        moveTo(apex.x - dir * chevSize, apex.y - chevSize * 0.8f)
        lineTo(apex.x + dir * chevSize * 0.6f, apex.y)
        lineTo(apex.x - dir * chevSize, apex.y + chevSize * 0.8f)
    }
    drawPath(
        path = chevron,
        color = color.copy(alpha = if (dashed) 0.5f else 0.85f),
        style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
    )

    // Traveling luminous pulse packet along the quadratic curve
    if (pulsePhase != null) {
        val pos = quadraticPoint(start, control, end, pulsePhase)
        val fade = sin(pulsePhase * PI).toFloat().coerceIn(0f, 1f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = 0.55f * fade), Color.Transparent),
                center = pos,
                radius = 9.dp.toPx(),
            ),
            radius = 9.dp.toPx(),
            center = pos,
        )
        drawCircle(
            color = color.copy(alpha = 0.95f * fade),
            radius = 3.2.dp.toPx(),
            center = pos,
        )
    }
}

private fun quadraticPoint(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
    val u = 1f - t
    val x = u * u * p0.x + 2f * u * t * p1.x + t * t * p2.x
    val y = u * u * p0.y + 2f * u * t * p1.y + t * t * p2.y
    return Offset(x, y)
}

private fun DrawScope.drawWatchNode(
    center: Offset,
    radius: Float,
    accent: Color,
    surface: Color,
    bezel: Color,
    ink: Color,
    sleeping: Boolean,
    dndOn: Boolean,
) {
    // Top & bottom watch strap lugs
    val strapW = radius * 0.86f
    val strapH = radius * 0.36f
    val strapCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
    val strapColor = bezel.copy(alpha = 0.85f)
    drawRoundRect(
        color = strapColor,
        topLeft = Offset(center.x - strapW / 2f, center.y - radius - strapH * 0.72f),
        size = Size(strapW, strapH),
        cornerRadius = strapCorner,
    )
    drawRoundRect(
        color = strapColor,
        topLeft = Offset(center.x - strapW / 2f, center.y + radius - strapH * 0.28f),
        size = Size(strapW, strapH),
        cornerRadius = strapCorner,
    )

    // Watch body + bezel ring
    drawCircle(color = surface, radius = radius, center = center)
    drawCircle(
        color = accent.copy(alpha = 0.78f),
        radius = radius,
        center = center,
        style = Stroke(width = 2.dp.toPx()),
    )

    // Subtle 12/3/6/9 dial ticks
    for (i in 0 until 4) {
        val angle = i * (PI / 2.0)
        val inner = radius * 0.72f
        val outer = radius * 0.84f
        drawLine(
            color = ink.copy(alpha = 0.22f),
            start = Offset(
                center.x + (cos(angle) * inner).toFloat(),
                center.y + (sin(angle) * inner).toFloat(),
            ),
            end = Offset(
                center.x + (cos(angle) * outer).toFloat(),
                center.y + (sin(angle) * outer).toFloat(),
            ),
            strokeWidth = 1.2.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }

    when {
        sleeping -> drawCrescentMoon(center, radius * 0.42f, accent)
        dndOn -> drawDndMinusCircle(center, radius * 0.42f, accent, surface)
        else -> {
            // Crisp minimalist watch hands (10:10)
            drawLine(
                color = ink.copy(alpha = 0.85f),
                start = center,
                end = Offset(center.x - radius * 0.26f, center.y - radius * 0.22f),
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = accent,
                start = center,
                end = Offset(center.x + radius * 0.34f, center.y - radius * 0.28f),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = accent, radius = 2.dp.toPx(), center = center)
        }
    }
}

private fun DrawScope.drawPhoneNode(
    center: Offset,
    width: Float,
    height: Float,
    accent: Color,
    surface: Color,
    bezel: Color,
    ink: Color,
    dndOn: Boolean,
) {
    val topLeft = Offset(center.x - width / 2f, center.y - height / 2f)
    val radius = CornerRadius(7.dp.toPx(), 7.dp.toPx())

    drawRoundRect(color = surface, topLeft = topLeft, size = Size(width, height), cornerRadius = radius)
    drawRoundRect(
        color = accent.copy(alpha = 0.78f),
        topLeft = topLeft,
        size = Size(width, height),
        cornerRadius = radius,
        style = Stroke(width = 2.dp.toPx()),
    )

    // Top camera pill & bottom gesture bar
    val notchW = width * 0.32f
    drawLine(
        color = bezel,
        start = Offset(center.x - notchW / 2f, topLeft.y + 5.dp.toPx()),
        end = Offset(center.x + notchW / 2f, topLeft.y + 5.dp.toPx()),
        strokeWidth = 1.8.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = ink.copy(alpha = 0.22f),
        start = Offset(center.x - notchW * 0.7f, topLeft.y + height - 5.dp.toPx()),
        end = Offset(center.x + notchW * 0.7f, topLeft.y + height - 5.dp.toPx()),
        strokeWidth = 1.4.dp.toPx(),
        cap = StrokeCap.Round,
    )

    // Inner phone status glyph
    val glyphRadius = width * 0.28f
    if (dndOn) {
        drawDndMinusCircle(center, glyphRadius, accent, surface)
    } else {
        // Calm check/wave indicator
        val p = Path().apply {
            moveTo(center.x - glyphRadius * 0.75f, center.y)
            lineTo(center.x - glyphRadius * 0.15f, center.y + glyphRadius * 0.55f)
            lineTo(center.x + glyphRadius * 0.8f, center.y - glyphRadius * 0.55f)
        }
        drawPath(
            path = p,
            color = accent,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

private fun DrawScope.drawCrescentMoon(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        val outer = Rect(
            left = center.x - radius,
            top = center.y - radius,
            right = center.x + radius,
            bottom = center.y + radius,
        )
        addArc(outer, startAngleDegrees = 40f, sweepAngleDegrees = 250f)
        quadraticTo(
            center.x - radius * 0.18f,
            center.y + radius * 0.18f,
            center.x + (cos(40.0 * PI / 180.0) * radius).toFloat(),
            center.y + (sin(40.0 * PI / 180.0) * radius).toFloat(),
        )
        close()
    }
    drawPath(path = path, color = color)
}

private fun DrawScope.drawDndMinusCircle(
    center: Offset,
    radius: Float,
    accent: Color,
    surface: Color,
) {
    drawCircle(color = accent, radius = radius, center = center)
    drawLine(
        color = surface,
        start = Offset(center.x - radius * 0.48f, center.y),
        end = Offset(center.x + radius * 0.48f, center.y),
        strokeWidth = (radius * 0.28f).coerceAtLeast(1.8.dp.toPx()),
        cap = StrokeCap.Round,
    )
}

/**
 * Brand emblem featuring a Cobalt-to-Indigo rounded squircle housing a sculpted
 * Watch face + Crescent Moon mark. Used in the Setup wizard and About card.
 */
@Composable
fun WatchMoonEmblem(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val corner = CornerRadius(s * 0.28f, s * 0.28f)
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(colors.primary, colors.watchToPhone),
                start = Offset.Zero,
                end = Offset(s, s),
            ),
            cornerRadius = corner,
        )

        val center = Offset(s / 2f, s / 2f)
        val dialR = s * 0.27f
        val strapW = s * 0.24f
        val strapH = s * 0.11f

        // Translucent straps
        drawRoundRect(
            color = Color.White.copy(alpha = 0.45f),
            topLeft = Offset(center.x - strapW / 2f, center.y - dialR - strapH * 0.72f),
            size = Size(strapW, strapH),
            cornerRadius = CornerRadius(s * 0.04f, s * 0.04f),
        )
        drawRoundRect(
            color = Color.White.copy(alpha = 0.45f),
            topLeft = Offset(center.x - strapW / 2f, center.y + dialR - strapH * 0.28f),
            size = Size(strapW, strapH),
            cornerRadius = CornerRadius(s * 0.04f, s * 0.04f),
        )

        // Bright watch face + crescent moon
        drawCircle(color = Color.White, radius = dialR, center = center)
        drawCrescentMoon(center, dialR * 0.56f, colors.primary)
    }
}
