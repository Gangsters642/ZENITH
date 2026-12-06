package com.zenith.assistant.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenith.assistant.domain.model.VoiceOrbState

@Composable
fun VoiceOrb(
    state: VoiceOrbState,
    modifier: Modifier = Modifier,
    size: Dp = 180.dp,
    onClick: (() -> Unit)? = null
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    val transition = rememberInfiniteTransition(label = "voice_orb")

    val pulseDuration = when (state) {
        VoiceOrbState.IDLE -> 2600
        VoiceOrbState.LISTENING -> 850
        VoiceOrbState.PROCESSING -> 1100
        VoiceOrbState.SPEAKING -> 650
    }

    val pulseScale by transition.animateFloat(
        initialValue = 0.90f,
        targetValue = if (state == VoiceOrbState.IDLE) 1.03f else 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDuration, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    val ringRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (state == VoiceOrbState.PROCESSING) 1800 else 7000,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_rotation"
    )

    val coreColors = when (state) {
        VoiceOrbState.IDLE -> listOf(primary.copy(alpha = 0.85f), secondary.copy(alpha = 0.55f), Color.Transparent)
        VoiceOrbState.LISTENING -> listOf(primary, tertiary, Color.Transparent)
        VoiceOrbState.PROCESSING -> listOf(tertiary, secondary, Color.Transparent)
        VoiceOrbState.SPEAKING -> listOf(secondary, primary, Color.Transparent)
    }

    val clickableModifier = if (onClick != null) {
        modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onClick
        )
    } else {
        modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = clickableModifier.size(size)
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val maxRadius = this.size.minDimension / 2f

            // Outer ambient glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(coreColors[0].copy(alpha = 0.28f), Color.Transparent),
                    center = center,
                    radius = maxRadius * pulseScale
                ),
                radius = maxRadius * pulseScale,
                center = center
            )

            // Rotating orbital ring
            rotate(degrees = ringRotation, pivot = center) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(primary, tertiary, secondary, primary),
                        center = center
                    ),
                    radius = maxRadius * 0.72f,
                    center = center,
                    style = Stroke(width = if (state == VoiceOrbState.IDLE) 3f else 6f)
                )
            }

            // Inner glowing core
            drawCircle(
                brush = Brush.radialGradient(
                    colors = coreColors,
                    center = center,
                    radius = maxRadius * 0.56f * pulseScale
                ),
                radius = maxRadius * 0.54f,
                center = center
            )
        }

        val icon = when (state) {
            VoiceOrbState.IDLE -> Icons.Default.Mic
            VoiceOrbState.LISTENING -> Icons.Default.GraphicEq
            VoiceOrbState.PROCESSING -> Icons.Default.AutoAwesome
            VoiceOrbState.SPEAKING -> Icons.AutoMirrored.Filled.VolumeUp
        }

        Icon(
            imageVector = icon,
            contentDescription = "Voice Orb State: ${state.name}",
            tint = Color.White,
            modifier = Modifier.size(size * 0.24f)
        )
    }
}
