package com.zenith.assistant.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.web.ZenithLiveAgentBus
import kotlin.math.cos
import kotlin.math.sin

private val ProCyan = Color(0xFF00F5FF)
private val ProPurple = Color(0xFF9D4EDD)
private val ProPink = Color(0xFFFF2E93)
private val ProDarkBg = Color(0xFF0C1326)

@Composable
fun ProOrbitalSpinner(modifier: Modifier = Modifier.size(26.dp)) {
    val transition = rememberInfiniteTransition(label = "pro_orbital")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "angle"
    )
    Canvas(modifier = modifier) {
        val r = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)

        rotate(degrees = angle, pivot = center) {
            drawCircle(
                brush = Brush.sweepGradient(listOf(ProCyan, ProPurple, ProPink, Color.Transparent)),
                radius = r * 0.86f,
                center = center,
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        rotate(degrees = -angle * 1.4f, pivot = center) {
            drawCircle(
                brush = Brush.sweepGradient(listOf(ProPurple, ProCyan, Color.Transparent)),
                radius = r * 0.54f,
                center = center,
                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        val rad = Math.toRadians(angle.toDouble())
        drawCircle(
            color = ProCyan,
            radius = 2.3.dp.toPx(),
            center = Offset(
                center.x + (r * 0.86f * cos(rad)).toFloat(),
                center.y + (r * 0.86f * sin(rad)).toFloat()
            )
        )
    }
}

@Composable
fun ProSearchModeToggleBar(modifier: Modifier = Modifier) {
    val searchOn by ZenithLiveAgentBus.searchModeEnabled.collectAsStateWithLifecycle()
    val deepOn by ZenithLiveAgentBus.deepThinkEnabled.collectAsStateWithLifecycle()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            selected = searchOn,
            onClick = { ZenithLiveAgentBus.toggleSearchMode() },
            label = { Text("Search Mode", style = MaterialTheme.typography.labelMedium) },
            leadingIcon = {
                Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = ProCyan.copy(alpha = 0.20f),
                selectedLabelColor = ProCyan,
                selectedLeadingIconColor = ProCyan
            )
        )
        FilterChip(
            selected = deepOn,
            onClick = { ZenithLiveAgentBus.toggleDeepThinkMode() },
            label = { Text("Deep Think", style = MaterialTheme.typography.labelMedium) },
            leadingIcon = {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = ProPurple.copy(alpha = 0.24f),
                selectedLabelColor = Color(0xFFD5A6FF),
                selectedLeadingIconColor = Color(0xFFD5A6FF)
            )
        )
    }
}

@Composable
fun ProLiveSearchCard(modifier: Modifier = Modifier) {
    val progress by ZenithLiveAgentBus.liveProgress.collectAsStateWithLifecycle()

    AnimatedVisibility(visible = progress.isActive || progress.sources.isNotEmpty()) {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(16.dp),
            color = ProDarkBg,
            border = BorderStroke(
                width = 1.dp,
                brush = Brush.horizontalGradient(listOf(ProCyan.copy(alpha = 0.7f), ProPurple.copy(alpha = 0.7f)))
            )
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (progress.isActive) {
                        ProOrbitalSpinner()
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (progress.isActive) progress.modeLabel else "Sources Analyzed (${progress.sources.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = ProCyan,
                            fontWeight = FontWeight.Bold
                        )
                        if (progress.headline.isNotBlank() && progress.isActive) {
                            Text(
                                text = progress.headline,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFD8E4FF),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (progress.isActive && progress.steps.size > 1) {
                    Spacer(modifier = Modifier.height(6.dp))
                    progress.steps.takeLast(3).forEach { step ->
                        Text(
                            text = "• $step",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A8D0),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (progress.sources.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        progress.sources.forEach { src ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF16213E),
                                border = BorderStroke(0.8.dp, ProCyan.copy(alpha = 0.35f))
                            ) {
                                Text(
                                    text = src.domain,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ProCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
