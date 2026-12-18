package com.alfred.wearbridge.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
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
 * Brand emblem featuring a rounded squircle in the active theme's primary hue
 * housing a sculpted Watch face + Crescent Moon mark. Used in the Setup wizard and About card.
 */
@Composable
fun WatchMoonEmblem(
    size: Dp = 56.dp,
    modifier: Modifier = Modifier,
) {
    val colors = WearBridgeTheme.colors
    val gradientEnd = lerp(
        colors.primary,
        if (colors.isDark) colors.onPrimary else colors.onPrimaryContainer,
        0.28f,
    )
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val corner = CornerRadius(s * 0.28f, s * 0.28f)
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(colors.primary, gradientEnd),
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
