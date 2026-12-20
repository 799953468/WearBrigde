package com.alfred.wearbridge.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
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
 * Horological brand emblem: machined titanium housing with 12 precision bezel indices
 * and a luminous teal crescent dial mark.
 */
@Composable
fun WatchMoonEmblem(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val housingBg = colors.primaryContainer
    val bezelStroke = colors.primary.copy(alpha = 0.28f)
    val accent = colors.primary
    val tickColor = colors.primary.copy(alpha = 0.35f)

    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val corner = CornerRadius(s * 0.22f, s * 0.22f)
        drawRoundRect(
            color = housingBg,
            cornerRadius = corner,
        )
        drawRoundRect(
            color = bezelStroke,
            cornerRadius = corner,
            style = Stroke(width = s * 0.03f),
        )

        val center = Offset(s / 2f, s / 2f)
        val bezelR = s * 0.36f
        val innerR = s * 0.27f

        // 12 precision dial indices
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
                strokeWidth = if (isCardinal) s * 0.035f else s * 0.02f,
                cap = StrokeCap.Round,
            )
        }

        // Inner dial disc and crescent moon mark
        drawCircle(
            color = colors.card,
            radius = innerR,
            center = center,
        )
        drawCrescentMoon(center, innerR * 0.58f, accent)
    }
}
