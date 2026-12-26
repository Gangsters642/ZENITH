package com.zenith.assistant.ui.components.neumorphic

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenith.assistant.domain.model.VoiceOrbState
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuHighlight
import com.zenith.assistant.ui.theme.NeuNavy
import com.zenith.assistant.ui.theme.NeuSurface

@Composable
fun NeumorphicMicrophoneButton(
    state: VoiceOrbState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 112.dp
) {
    val isVoiceActive = state != VoiceOrbState.IDLE
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val infinite = rememberInfiniteTransition(label = "neuMicHero")
    val breath by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isVoiceActive) 950 else 2600,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "micBreath"
    )
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isVoiceActive) 1100 else 3200,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "wavePhase"
    )

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "micPressScale"
    )

    val outerHaloSize = buttonSize + 44.dp

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        NeumorphicWaveformBars(
            phase = wavePhase,
            isActive = isVoiceActive,
            mirrorRightToLeft = false,
            modifier = Modifier
                .width(68.dp)
                .height(64.dp)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(outerHaloSize)
                .graphicsLayer {
                    val idleScale = 1f + (breath * if (isVoiceActive) 0.045f else 0.02f)
                    scaleX = pressScale * idleScale
                    scaleY = pressScale * idleScale
                },
            contentAlignment = Alignment.Center
        ) {
            // Soft luminous sky-blue depth rings behind the dome
            Canvas(modifier = Modifier.size(outerHaloSize)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.minDimension / 2f

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            NeuAccentBlue.copy(alpha = if (isVoiceActive) 0.42f else 0.28f + breath * 0.08f),
                            Color(0xFF6CC4FF).copy(alpha = 0.16f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = maxR
                    ),
                    radius = maxR,
                    center = center
                )

                // Outer frosted ripple ring
                drawCircle(
                    color = NeuHighlight.copy(alpha = 0.65f),
                    radius = maxR * (0.86f + breath * 0.03f),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )

                // Vivid soft blue collar directly hugging the central button
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color(0xFF69C5FF),
                            NeuAccentBlue,
                            Color(0xFF42A5F5),
                            Color(0xFF8FD6FF),
                            Color(0xFF69C5FF)
                        ),
                        center = center
                    ),
                    radius = (buttonSize.toPx() / 2f) + 5.dp.toPx(),
                    center = center,
                    style = Stroke(width = 7.dp.toPx())
                )
            }

            // Raised central circular microphone dome
            Box(
                modifier = Modifier
                    .size(buttonSize)
                    .neumorphicRaised(
                        cornerRadius = buttonSize / 2,
                        elevation = if (isPressed) 2.dp else 8.dp,
                        backgroundColor = NeuSurface,
                        darkShadowColor = NeuAccentBlue.copy(alpha = 0.34f)
                    )
                    .clip(CircleShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xFFF7FAFF),
                                NeuSurface,
                                Color(0xFFE0ECFF)
                            )
                        )
                    )
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = "Talk to Zenith",
                    tint = if (isVoiceActive) NeuAccentBlue else NeuNavy,
                    modifier = Modifier.size(44.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        NeumorphicWaveformBars(
            phase = wavePhase,
            isActive = isVoiceActive,
            mirrorRightToLeft = true,
            modifier = Modifier
                .width(68.dp)
                .height(64.dp)
        )
    }
}

@Composable
private fun NeumorphicWaveformBars(
    phase: Float,
    isActive: Boolean,
    mirrorRightToLeft: Boolean,
    modifier: Modifier = Modifier
) {
    val baseProfile = remember { floatArrayOf(0.16f, 0.30f, 0.54f, 0.80f, 1.0f, 0.70f, 0.42f) }

    Canvas(modifier = modifier) {
        val count = baseProfile.size
        val barWidth = 4.2.dp.toPx()
        val totalGap = (size.width - (count * barWidth)).coerceAtLeast(0f)
        val gap = if (count > 1) totalGap / (count - 1) else 0f
        val maxH = size.height * 0.86f
        val centerY = size.height / 2f

        for (i in 0 until count) {
            val profileIdx = if (mirrorRightToLeft) (count - 1 - i) else i
            val base = baseProfile[profileIdx]
            val modulation = kotlin.math.sin((phase + i * 0.85f).toDouble()).toFloat()
            val amp = if (isActive) 0.28f else 0.08f
            val fraction = (base * (1f + modulation * amp)).coerceIn(0.12f, 1f)
            val barH = maxH * fraction
            val left = i * (barWidth + gap)
            val alpha = (0.32f + base * 0.48f).coerceIn(0.25f, 0.85f)

            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF7EB4F5).copy(alpha = alpha),
                        NeuAccentBlue.copy(alpha = alpha * 0.92f)
                    ),
                    startY = centerY - barH / 2f,
                    endY = centerY + barH / 2f
                ),
                topLeft = Offset(left, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}
