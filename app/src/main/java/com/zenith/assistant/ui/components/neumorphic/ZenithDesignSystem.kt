package com.zenith.assistant.ui.components.neumorphic

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zenith.assistant.domain.model.ProviderBrand
import com.zenith.assistant.ui.theme.NeuAccentBlue
import com.zenith.assistant.ui.theme.NeuAccentViolet
import com.zenith.assistant.ui.theme.NeuError
import com.zenith.assistant.ui.theme.NeuMutedText
import com.zenith.assistant.ui.theme.NeuNavy
import com.zenith.assistant.ui.theme.NeuShadowDark
import com.zenith.assistant.ui.theme.NeuSuccessContainer
import com.zenith.assistant.ui.theme.NeuSuccessGreen
import com.zenith.assistant.ui.theme.NeuSuccessOnContainer
import com.zenith.assistant.ui.theme.NeuSurface
import com.zenith.assistant.ui.theme.NeuWarning

object ZenithDesign {
    val ScreenHorizontalPadding = 20.dp
    val SectionGap = 18.dp
    val ItemGap = 12.dp
    val CardRadius = 22.dp
    val PillRadius = 16.dp
    val BadgeIconSize = 40.dp
    val StandardIconSize = 20.dp
    const val FastAnimMs = 140
    const val StandardAnimMs = 220

    fun brandAccent(brand: ProviderBrand): Color = when (brand) {
        ProviderBrand.DEEPSEEK -> Color(0xFF2563EB)
        ProviderBrand.MINIMAX -> Color(0xFF7C3AED)
        ProviderBrand.CLAUDE -> Color(0xFFC26A3A)
        ProviderBrand.OPENAI -> Color(0xFF0F8B6D)
        ProviderBrand.GEMINI -> Color(0xFF258BEB)
        ProviderBrand.GROQ -> Color(0xFFD96B27)
        ProviderBrand.MISTRAL -> Color(0xFFD97706)
        ProviderBrand.XAI -> NeuNavy
        ProviderBrand.TOGETHER -> Color(0xFF4F46E5)
        ProviderBrand.CEREBRAS -> Color(0xFF0284C7)
        ProviderBrand.OPENROUTER -> Color(0xFF6366F1)
        ProviderBrand.OFFLINE -> NeuMutedText
        ProviderBrand.CUSTOM -> NeuAccentViolet
    }
}

@Composable
fun NeumorphicTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NeumorphicIconButton(
            icon = Icons.AutoMirrored.Rounded.ArrowBack,
            contentDescription = "Back",
            onClick = onBack,
            size = 42.dp,
            iconSize = 20.dp
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = NeuNavy,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun NeumorphicStatusBadge(
    label: String,
    tone: StatusBadgeTone = StatusBadgeTone.NEUTRAL,
    showDot: Boolean = true,
    modifier: Modifier = Modifier
) {
    val (bg, fg, dot) = when (tone) {
        StatusBadgeTone.SUCCESS -> Triple(NeuSuccessContainer, NeuSuccessOnContainer, NeuSuccessGreen)
        StatusBadgeTone.ACCENT -> Triple(Color(0xFFDCEBFF), Color(0xFF175FB8), NeuAccentBlue)
        StatusBadgeTone.VIOLET -> Triple(Color(0xFFE9E6FF), Color(0xFF5447B8), NeuAccentViolet)
        StatusBadgeTone.WARNING -> Triple(Color(0xFFFFF0DB), Color(0xFF9A5708), NeuWarning)
        StatusBadgeTone.ERROR -> Triple(Color(0xFFFFE4EA), Color(0xFFB42343), NeuError)
        StatusBadgeTone.NEUTRAL -> Triple(Color(0xFFE3EAF9), NeuMutedText, NeuMutedText)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dot)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp
            ),
            color = fg,
            maxLines = 1
        )
    }
}

enum class StatusBadgeTone {
    SUCCESS, ACCENT, VIOLET, WARNING, ERROR, NEUTRAL
}

@Composable
fun NeumorphicCategoryTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    statusLabel: String? = null,
    statusTone: StatusBadgeTone = StatusBadgeTone.NEUTRAL,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    NeumorphicCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = ZenithDesign.CardRadius,
        elevation = 6.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accentColor.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accentColor,
                    modifier = Modifier.size(21.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = NeuNavy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                    color = NeuMutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!statusLabel.isNullOrBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                NeumorphicStatusBadge(
                    label = statusLabel,
                    tone = statusTone,
                    showDot = statusTone == StatusBadgeTone.SUCCESS || statusTone == StatusBadgeTone.ERROR
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = NeuMutedText.copy(alpha = 0.8f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun NeumorphicSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color = NeuAccentBlue
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accentColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = NeuNavy
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                color = NeuMutedText
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accentColor,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = NeuShadowDark.copy(alpha = 0.75f),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
fun NeumorphicDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(NeuShadowDark.copy(alpha = 0.42f))
    )
}
