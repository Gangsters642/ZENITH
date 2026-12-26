package com.zenith.assistant.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zenith.assistant.ui.components.neumorphic.NeumorphicCard
import com.zenith.assistant.ui.theme.NeuSurface

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    borderColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f),
    contentPadding: Dp = 16.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    NeumorphicCard(
        modifier = modifier,
        cornerRadius = 22.dp,
        elevation = 6.dp,
        backgroundColor = NeuSurface,
        contentPadding = PaddingValues(contentPadding),
        onClick = onClick,
        content = content
    )
}
