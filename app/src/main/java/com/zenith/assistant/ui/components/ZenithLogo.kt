package com.zenith.assistant.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun ZenithLogo(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = w * 0.085f

        val crownBrush = Brush.linearGradient(
            colors = listOf(tertiary, primary),
            start = Offset(0f, 0f),
            end = Offset(w, h * 0.35f)
        )
        val zBrush = Brush.linearGradient(
            colors = listOf(primary, secondary, tertiary),
            start = Offset(w * 0.15f, h * 0.3f),
            end = Offset(w * 0.85f, h * 0.9f)
        )

        // Crown-inspired crest above Z
        val crownPath = Path().apply {
            moveTo(w * 0.22f, h * 0.27f)
            lineTo(w * 0.34f, h * 0.12f)
            lineTo(w * 0.50f, h * 0.23f)
            lineTo(w * 0.66f, h * 0.12f)
            lineTo(w * 0.78f, h * 0.27f)
        }
        drawPath(
            path = crownPath,
            brush = crownBrush,
            style = Stroke(width = strokeWidth * 0.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Futuristic Z glyph
        val zPath = Path().apply {
            moveTo(w * 0.22f, h * 0.38f)
            lineTo(w * 0.78f, h * 0.38f)
            lineTo(w * 0.22f, h * 0.86f)
            lineTo(w * 0.78f, h * 0.86f)
        }
        drawPath(
            path = zPath,
            brush = zBrush,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}
