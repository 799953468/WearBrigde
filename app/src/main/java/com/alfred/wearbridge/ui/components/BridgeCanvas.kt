package com.alfred.wearbridge.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import com.alfred.wearbridge.ui.theme.tabular
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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

/**
 * Horological brand emblem: soft rounded housing with 12 precision bezel indices
 * and a crescent dial mark.
 */
@Composable
fun WatchMoonEmblem(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val housingBg = colors.primaryContainer
    val accent = colors.primary
    val tickColor = colors.primary.copy(alpha = 0.35f)

    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val corner = CornerRadius(s * 0.24f, s * 0.24f)
        drawRoundRect(
            color = housingBg,
            cornerRadius = corner,
        )

        val center = Offset(s / 2f, s / 2f)
        val bezelR = s * 0.36f
        val innerR = s * 0.27f

        for (i in 0 until 12) {
            val angleRad = (i * 30.0 - 90.0) * PI / 180.0
            val isCardinal = i % 3 == 0
            val startR = if (isCardinal) bezelR * 0.80f else bezelR * 0.88f
            val endR = bezelR
            drawLine(
                color = if (isCardinal) accent else tickColor,
                start = Offset(
                    center.x + (cos(angleRad) * startR).toFloat(),
                    center.y + (sin(angleRad) * startR).toFloat(),
                ),
                end = Offset(
                    center.x + (cos(angleRad) * endR).toFloat(),
                    center.y + (sin(angleRad) * endR).toFloat(),
                ),
                strokeWidth = if (isCardinal) s * 0.036f else s * 0.02f,
                cap = StrokeCap.Round,
            )
        }

        drawCircle(
            color = colors.card,
            radius = innerR,
            center = center,
        )
        drawCrescentMoon(center, innerR * 0.58f, accent)
    }
}

/** Semantic visual states for [WatchBatteryGauge]. */
enum class WatchBatteryGaugeState {
    CHARGING,
    FULL,
    NORMAL,
    POWER_SAVE,
    LOW,
    CRITICAL,
    DISCONNECTED,
    UNKNOWN,
}

/** Resolves [WatchBatteryGaugeState] from live watch telemetry flags. */
fun resolveWatchBatteryGaugeState(
    level: Int?,
    isCharging: Boolean = false,
    isFull: Boolean = false,
    isPowerSave: Boolean = false,
    isDisconnected: Boolean = false,
): WatchBatteryGaugeState {
    if (level == null) {
        return if (isDisconnected) {
            WatchBatteryGaugeState.DISCONNECTED
        } else {
            WatchBatteryGaugeState.UNKNOWN
        }
    }
    return when {
        isDisconnected -> WatchBatteryGaugeState.DISCONNECTED
        isFull -> WatchBatteryGaugeState.FULL
        isCharging -> WatchBatteryGaugeState.CHARGING
        level <= 15 -> WatchBatteryGaugeState.CRITICAL
        isPowerSave -> WatchBatteryGaugeState.POWER_SAVE
        level <= 25 -> WatchBatteryGaugeState.LOW
        else -> WatchBatteryGaugeState.NORMAL
    }
}

/**
 * Signature WearBridge 2.0 270-degree circular Galaxy Watch bezel battery gauge.
 *
 * Renders a smooth round-capped bezel arc with tabular numeral readout, charging bolt glyph,
 * subtle emerald halo when charging/full, and semantic state colors locked across Light/Dark/Monet.
 */
@Composable
fun WatchBatteryGauge(
    level: Int?,
    modifier: Modifier = Modifier,
    isCharging: Boolean = false,
    isFull: Boolean = false,
    isPowerSave: Boolean = false,
    isDisconnected: Boolean = false,
    gaugeState: WatchBatteryGaugeState = resolveWatchBatteryGaugeState(
        level = level,
        isCharging = isCharging,
        isFull = isFull,
        isPowerSave = isPowerSave,
        isDisconnected = isDisconnected,
    ),
    subLabel: String? = null,
    size: Dp = 96.dp,
    strokeWidth: Dp = 8.dp,
    accentColorOverride: Color? = null,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val resolvedAccent = accentColorOverride ?: when (gaugeState) {
        WatchBatteryGaugeState.CHARGING,
        WatchBatteryGaugeState.FULL,
        WatchBatteryGaugeState.NORMAL,
        -> colors.success

        WatchBatteryGaugeState.POWER_SAVE,
        WatchBatteryGaugeState.LOW,
        -> colors.warning

        WatchBatteryGaugeState.CRITICAL,
        WatchBatteryGaugeState.DISCONNECTED,
        -> colors.danger

        WatchBatteryGaugeState.UNKNOWN -> colors.inkTertiary
    }

    val animatedAccent by animateColorAsState(
        targetValue = resolvedAccent,
        animationSpec = WearBridgeTokens.crispSpring(),
        label = "watch_bezel_accent",
    )
    val clampedFraction = if (level != null) {
        (level.coerceIn(0, 100)) / 100f
    } else {
        0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = clampedFraction,
        animationSpec = WearBridgeTokens.gentleSpring(),
        label = "watch_bezel_level",
    )

    val resolvedLabel = subLabel ?: when (gaugeState) {
        WatchBatteryGaugeState.FULL -> "已满电"
        WatchBatteryGaugeState.CHARGING -> "充电中"
        WatchBatteryGaugeState.POWER_SAVE -> "省电中"
        WatchBatteryGaugeState.LOW -> "低电量"
        WatchBatteryGaugeState.CRITICAL -> "电量告急"
        WatchBatteryGaugeState.DISCONNECTED -> "已断开"
        WatchBatteryGaugeState.NORMAL -> "手表电量"
        WatchBatteryGaugeState.UNKNOWN -> "等待电量"
    }
    val showBolt = isCharging || gaugeState == WatchBatteryGaugeState.CHARGING
    val showHalo = gaugeState == WatchBatteryGaugeState.CHARGING || gaugeState == WatchBatteryGaugeState.FULL
    val trackColor = colors.gaugeTrack

    val a11yDescription = if (level != null) {
        "手表电量 $level%，$resolvedLabel"
    } else {
        resolvedLabel
    }

    val scaleFactor = (size.value / 96f).coerceIn(0.72f, 1.45f)
    val numberSp = (23f * scaleFactor).sp
    val captionSp = (10.5f * scaleFactor).sp

    Column(
        modifier = modifier.semantics {
            contentDescription = a11yDescription
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = strokeWidth.toPx()
                val haloPad = if (showHalo) strokePx * 0.35f else 0f
                val inset = strokePx / 2f + haloPad + 1.dp.toPx()
                val arcSize = Size(
                    width = (this.size.width - inset * 2f).coerceAtLeast(1f),
                    height = (this.size.height - inset * 2f).coerceAtLeast(1f),
                )
                val topLeft = Offset(inset, inset)
                val startAngle = 135f
                val sweepMax = 270f

                if (showHalo && animatedFraction > 0.01f) {
                    drawArc(
                        color = animatedAccent.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                        startAngle = startAngle,
                        sweepAngle = sweepMax * animatedFraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx + 5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                // Background bezel track
                drawArc(
                    color = trackColor,
                    startAngle = startAngle,
                    sweepAngle = sweepMax,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                // Active progress bezel arc
                if (animatedFraction > 0.005f) {
                    drawArc(
                        color = animatedAccent,
                        startAngle = startAngle,
                        sweepAngle = sweepMax * animatedFraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }

            // Center metric readout with crisp clearance from the bezel ring
            Column(
                modifier = Modifier.padding(horizontal = strokeWidth + 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = level?.let { "$it%" } ?: "--",
                    style = type.dialNumber.tabular().copy(
                        fontSize = numberSp,
                        lineHeight = (numberSp.value + 3f).sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = if (level != null) colors.inkPrimary else colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
                if (showBolt) {
                    Spacer(Modifier.height(1.dp))
                    ChargingBoltGlyph(
                        color = animatedAccent,
                        modifier = Modifier.size(width = (10f * scaleFactor).dp, height = (13f * scaleFactor).dp),
                    )
                }
            }

            // Status caption nested cleanly inside the bottom 90-degree opening when non-empty
            if (resolvedLabel.isNotBlank()) {
                Text(
                    text = resolvedLabel,
                    style = type.micro.copy(
                        fontSize = captionSp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = if (level != null) animatedAccent else colors.inkTertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = (2f * scaleFactor).dp),
                )
            }
        }
    }
}

/** Crisp vector lightning glyph for charging indicators. */
@Composable
fun ChargingBoltGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w * 0.12f, h * 0.56f)
            lineTo(w * 0.48f, h * 0.56f)
            lineTo(w * 0.36f, h)
            lineTo(w * 0.88f, h * 0.42f)
            lineTo(w * 0.52f, h * 0.42f)
            close()
        }
        drawPath(path = path, color = color)
    }
}
