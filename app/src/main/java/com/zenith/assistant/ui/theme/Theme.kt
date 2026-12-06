package com.zenith.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.zenith.assistant.domain.model.ZenithThemeStyle

val ObsidianVoid = Color(0xFF050811)
val DeepSurface = Color(0xFF0C1324)
val ElevatedSurface = Color(0xFF141E36)
val NeonCyan = Color(0xFF00F0FF)
val ElectricBlue = Color(0xFF2979FF)
val QuantumPurple = Color(0xFF9D4EDD)
val TextPrimary = Color(0xFFECF3FF)
val TextSecondary = Color(0xFF91A4C4)
val ErrorCrimson = Color(0xFFFF5277)

private val ZenithTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = TextPrimary),
    headlineMedium = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp, color = TextPrimary),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, color = TextPrimary),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, color = TextSecondary),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp, color = TextSecondary)
)

@Composable
fun ZenithTheme(
    themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN,
    content: @Composable () -> Unit
) {
    val (primary, secondary, tertiary) = when (themeStyle) {
        ZenithThemeStyle.NEON_CYAN -> Triple(NeonCyan, ElectricBlue, QuantumPurple)
        ZenithThemeStyle.ELECTRIC_BLUE -> Triple(ElectricBlue, NeonCyan, QuantumPurple)
        ZenithThemeStyle.QUANTUM_PURPLE -> Triple(QuantumPurple, NeonCyan, ElectricBlue)
    }

    val colorScheme = darkColorScheme(
        primary = primary,
        onPrimary = ObsidianVoid,
        secondary = secondary,
        onSecondary = ObsidianVoid,
        tertiary = tertiary,
        onTertiary = TextPrimary,
        background = ObsidianVoid,
        onBackground = TextPrimary,
        surface = DeepSurface,
        onSurface = TextPrimary,
        surfaceVariant = ElevatedSurface,
        onSurfaceVariant = TextSecondary,
        error = ErrorCrimson,
        onError = TextPrimary
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ZenithTypography,
        content = content
    )
}
