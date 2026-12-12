package com.verbatim.recorder.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object VColors {
    val Background = Color(0xFF0C0D10)
    val Surface = Color(0xFF15171C)
    val SurfaceHigh = Color(0xFF1D2027)
    val Outline = Color(0xFF2A2E37)
    val Text = Color(0xFFECEDEF)
    val Muted = Color(0xFF9097A3)
    val Record = Color(0xFFFF5A5F)
    val Accent = Color(0xFF8AB4FF)
    val Good = Color(0xFF5BD69B)
    val Warn = Color(0xFFFFB547)
}

private val scheme = darkColorScheme(
    primary = VColors.Record,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF3A1E21),
    onPrimaryContainer = Color(0xFFFFD9DA),
    secondary = VColors.Accent,
    onSecondary = Color(0xFF0B1A33),
    secondaryContainer = Color(0xFF1E2A40),
    onSecondaryContainer = Color(0xFFD6E3FF),
    background = VColors.Background,
    onBackground = VColors.Text,
    surface = VColors.Background,
    onSurface = VColors.Text,
    surfaceVariant = VColors.SurfaceHigh,
    onSurfaceVariant = VColors.Muted,
    surfaceContainerLowest = VColors.Background,
    surfaceContainerLow = VColors.Surface,
    surfaceContainer = VColors.Surface,
    surfaceContainerHigh = VColors.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF252932),
    outline = VColors.Outline,
    outlineVariant = Color(0xFF22252D),
    error = Color(0xFFFF6B6B),
)

val Mono = FontFamily.Monospace

private val typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontWeight = FontWeight.Light, letterSpacing = (-1).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.Medium),
    )
}

val TimerStyle = TextStyle(fontFamily = Mono, fontWeight = FontWeight.Light, fontSize = 60.sp, letterSpacing = (-2).sp)

@Composable
fun VerbatimTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
