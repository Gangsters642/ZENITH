package com.zenith.assistant.ui.components.neumorphic

import android.graphics.BlurMaskFilter
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenith.assistant.ui.theme.NeuHighlight
import com.zenith.assistant.ui.theme.NeuShadowDark
import com.zenith.assistant.ui.theme.NeuSurface

/**
 * Renders realistic soft dual-source neumorphic elevation:
 * top-left specular white light + bottom-right cool periwinkle drop shadow.
 */
fun Modifier.neumorphicRaised(
    cornerRadius: Dp = 22.dp,
    elevation: Dp = 7.dp,
    backgroundColor: Color = NeuSurface,
    lightShadowColor: Color = NeuHighlight.copy(alpha = 0.94f),
    darkShadowColor: Color = NeuShadowDark.copy(alpha = 0.78f),
    borderHighlightAlpha: Float = 0.85f
): Modifier = this.drawBehind {
    val radiusPx = cornerRadius.toPx()
    val offsetPx = elevation.toPx()
    val blurPx = (offsetPx * 1.85f).coerceAtLeast(1f)

    drawIntoCanvas { canvas ->
        val lightPaint = Paint().apply {
            asFrameworkPaint().apply {
                isAntiAlias = true
                color = lightShadowColor.toArgb()
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }
        canvas.drawRoundRect(
            left = -offsetPx * 0.75f,
            top = -offsetPx * 0.75f,
            right = size.width - offsetPx * 0.75f,
            bottom = size.height - offsetPx * 0.75f,
            radiusX = radiusPx,
            radiusY = radiusPx,
            paint = lightPaint
        )

        val darkPaint = Paint().apply {
            asFrameworkPaint().apply {
                isAntiAlias = true
                color = darkShadowColor.toArgb()
                maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
        }
        canvas.drawRoundRect(
            left = offsetPx * 0.85f,
            top = offsetPx * 0.95f,
            right = size.width + offsetPx * 0.85f,
            bottom = size.height + offsetPx * 0.95f,
            radiusX = radiusPx,
            radiusY = radiusPx,
            paint = darkPaint
        )
    }

    drawRoundRect(
        color = backgroundColor,
        cornerRadius = CornerRadius(radiusPx, radiusPx)
    )

    if (borderHighlightAlpha > 0f) {
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    NeuHighlight.copy(alpha = borderHighlightAlpha),
                    NeuHighlight.copy(alpha = 0.25f),
                    NeuShadowDark.copy(alpha = 0.28f)
                ),
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height)
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx),
            style = Stroke(width = 1.1.dp.toPx())
        )
    }
}

/**
 * Renders a soft recessed / inset neumorphic surface for inputs and active controls.
 */
fun Modifier.neumorphicRecessed(
    cornerRadius: Dp = 18.dp,
    backgroundColor: Color = Color(0xFFE4ECFE)
): Modifier = this.drawWithContent {
    val radiusPx = cornerRadius.toPx()

    drawRoundRect(
        color = backgroundColor,
        cornerRadius = CornerRadius(radiusPx, radiusPx)
    )

    drawContent()

    drawRoundRect(
        brush = Brush.linearGradient(
            colors = listOf(
                NeuShadowDark.copy(alpha = 0.65f),
                Color.Transparent,
                NeuHighlight.copy(alpha = 0.9f)
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height)
        ),
        topLeft = Offset(0.5.dp.toPx(), 0.5.dp.toPx()),
        size = Size(size.width - 1.dp.toPx(), size.height - 1.dp.toPx()),
        cornerRadius = CornerRadius(radiusPx, radiusPx),
        style = Stroke(width = 1.4.dp.toPx())
    )
}
