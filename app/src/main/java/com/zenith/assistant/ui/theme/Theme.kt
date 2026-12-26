package com.zenith.assistant.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.zenith.assistant.domain.model.ZenithThemeStyle

// Primary Neumorphic Design System Tokens
val NeuBackground = Color(0xFFEAF0FF)
val NeuBackgroundSecondary = Color(0xFFF3F6FF)
val NeuSurface = Color(0xFFEDF2FF)
val NeuNavy = Color(0xFF142B59)
val NeuAccentBlue = Color(0xFF258BEB)
val NeuAccentViolet = Color(0xFF8175E8)
val NeuMutedText = Color(0xFF647493)
val NeuSuccessGreen = Color(0xFF22B887)
val NeuSuccessContainer = Color(0xFFD8F5EC)
val NeuSuccessOnContainer = Color(0xFF0F7F5B)
val NeuHighlight = Color(0xFFFFFFFF)
val NeuShadowDark = Color(0xFFC3D2EC)
val NeuShadowSoft = Color(0xFFD3DFF4)
val NeuError = Color(0xFFE04868)
val NeuWarning = Color(0xFFD9821E)

// Backwards-compatible aliases mapped to the Light Neumorphic palette
val ObsidianVoid = NeuBackground
val DeepSurface = NeuSurface
val ElevatedSurface = NeuBackgroundSecondary
val NeonCyan = NeuAccentBlue
val ElectricBlue = NeuAccentBlue
val QuantumPurple = NeuAccentViolet
val TextPrimary = NeuNavy
val TextSecondary = NeuMutedText
val ErrorCrimson = NeuError

private val ZenithTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 0.6.sp,
        color = NeuNavy
    ),
    headlineMedium = TextStyle(
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp,
        color = NeuNavy
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        color = NeuNavy
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.SemiBold,
        color = NeuNavy
    ),
    titleSmall = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        color = NeuNavy
    ),
    bodyLarge = TextStyle(
        fontSize = 15.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.Normal,
        color = NeuNavy
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Normal,
        color = NeuMutedText
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Normal,
        color = NeuMutedText
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        color = NeuNavy
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
        color = NeuMutedText
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        color = NeuMutedText
    )
)

@Composable
fun ZenithTheme(
    themeStyle: ZenithThemeStyle = ZenithThemeStyle.NEON_CYAN,
    content: @Composable () -> Unit
) {
    val (primary, secondary, tertiary) = when (themeStyle) {
        ZenithThemeStyle.NEON_CYAN -> Triple(NeuAccentBlue, NeuAccentViolet, NeuSuccessGreen)
        ZenithThemeStyle.ELECTRIC_BLUE -> Triple(NeuAccentBlue, Color(0xFF4267E6), NeuAccentViolet)
        ZenithThemeStyle.QUANTUM_PURPLE -> Triple(NeuAccentViolet, NeuAccentBlue, NeuSuccessGreen)
    }

    val colorScheme = lightColorScheme(
        primary = primary,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFDCEBFF),
        onPrimaryContainer = NeuNavy,
        secondary = secondary,
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE7E4FF),
        onSecondaryContainer = NeuNavy,
        tertiary = tertiary,
        onTertiary = Color.White,
        background = NeuBackground,
        onBackground = NeuNavy,
        surface = NeuSurface,
        onSurface = NeuNavy,
        surfaceVariant = NeuBackgroundSecondary,
        onSurfaceVariant = NeuMutedText,
        outline = NeuShadowDark,
        outlineVariant = NeuShadowSoft,
        error = NeuError,
        onError = Color.White
    )

    MaterialTheme(
        colorScheme = colorScheme,
        typography = ZenithTypography,
        content = content
    )
}
