package com.zenith.assistant.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenith.assistant.ui.components.neumorphic.neumorphicRaised
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuNavy

@Composable
fun ZenithLogo(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp
) {
    val corner = size * 0.28f
    Box(
        modifier = modifier
            .size(size)
            .neumorphicRaised(
                cornerRadius = corner,
                elevation = 6.dp,
                backgroundColor = Color(0xFFD9ECFF),
                darkShadowColor = Color(0xFFB3CAE8).copy(alpha = 0.85f)
            )
            .clip(RoundedCornerShape(corner))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFB4E0FF),
                        Color(0xFFD6EEFF),
                        Color(0xFF9ED0FF)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(140f, 140f)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size * 0.62f)) {
            val w = this.size.width
            val h = this.size.height
            val strokeWidth = w * 0.17f

            val zBrush = Brush.linearGradient(
                colors = listOf(Color(0xFF2FA4FF), NeuAccentBlue, NeuNavy),
                start = Offset(w * 0.1f, h * 0.1f),
                end = Offset(w * 0.9f, h * 0.95f)
            )

            val zPath = Path().apply {
                moveTo(w * 0.16f, h * 0.18f)
                lineTo(w * 0.84f, h * 0.18f)
                lineTo(w * 0.18f, h * 0.82f)
                lineTo(w * 0.84f, h * 0.82f)
            }
            drawPath(
                path = zPath,
                brush = zBrush,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
