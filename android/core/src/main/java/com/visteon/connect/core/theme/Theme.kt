package com.visteon.connect.core.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Cockpit palette: deep black, charcoal surfaces, gold and amber accents. */
object VcColors {
    val Black = Color(0xFF050506)
    val Charcoal = Color(0xFF111215)
    val CharcoalRaised = Color(0xFF191A1E)
    val CharcoalHigh = Color(0xFF22242A)
    val Outline = Color(0xFF33353C)
    val OutlineSoft = Color(0xFF24262C)

    val Gold = Color(0xFFD6AB52)
    val GoldBright = Color(0xFFF0CB7A)
    val GoldDim = Color(0xFF7D6230)
    val Amber = Color(0xFFF2A33A)

    val TextPrimary = Color(0xFFF3EFE7)
    val TextSecondary = Color(0xFFA19E97)
    val TextMuted = Color(0xFF6E6C68)

    val Positive = Color(0xFF5BC98F)
    val Warning = Color(0xFFF2A33A)
    val Negative = Color(0xFFE5574E)
}

private val colorScheme = darkColorScheme(
    primary = VcColors.Gold,
    onPrimary = VcColors.Black,
    primaryContainer = VcColors.GoldDim,
    onPrimaryContainer = VcColors.GoldBright,
    secondary = VcColors.Amber,
    onSecondary = VcColors.Black,
    tertiary = VcColors.GoldBright,
    background = VcColors.Black,
    onBackground = VcColors.TextPrimary,
    surface = VcColors.Charcoal,
    onSurface = VcColors.TextPrimary,
    surfaceVariant = VcColors.CharcoalRaised,
    onSurfaceVariant = VcColors.TextSecondary,
    surfaceContainerLowest = VcColors.Black,
    surfaceContainerLow = VcColors.Charcoal,
    surfaceContainer = VcColors.CharcoalRaised,
    surfaceContainerHigh = VcColors.CharcoalHigh,
    surfaceContainerHighest = VcColors.CharcoalHigh,
    outline = VcColors.Outline,
    outlineVariant = VcColors.OutlineSoft,
    error = VcColors.Negative,
    onError = VcColors.Black,
)

private val base = FontFamily.SansSerif

private val typography = Typography(
    displaySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Light, fontSize = 34.sp, letterSpacing = 0.5.sp),
    headlineMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Light, fontSize = 26.sp, letterSpacing = 0.25.sp),
    headlineSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Normal, fontSize = 22.sp),
    titleLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 20.sp, letterSpacing = 0.2.sp),
    titleMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 16.sp, letterSpacing = 0.15.sp),
    titleSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.1.sp),
    bodyLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 0.8.sp),
    labelMedium = TextStyle(fontFamily = base, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 1.4.sp),
    labelSmall = TextStyle(fontFamily = base, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 1.2.sp),
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun VisteonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
}
