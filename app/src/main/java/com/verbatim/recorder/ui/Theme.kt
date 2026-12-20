package com.verbatim.recorder.ui

import android.app.Activity
import android.graphics.Color as AColor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.verbatim.recorder.Graph

object VColors {
    val Background = Color(0xFF0C0D10)
    val Surface = Color(0xFF15171C)
    val SurfaceHigh = Color(0xFF1D2027)
    val Outline = Color(0xFF2A2E37)
    val Text = Color(0xFFECEDEF)
    val Muted = Color(0xFF9097A3)
    val Record = Color(0xFFFF5A5F)
    val Accent = Color(0xFF8AB4FF)
    val Good = Color(0xFF3FBF82)
    val Warn = Color(0xFFF0A030)
}

/** Accent choices: (name, dark-theme colour, light-theme colour). */
val ACCENTS = listOf(
    Triple("coral", Color(0xFFFF5A5F), Color(0xFFD93D44)),
    Triple("blue", Color(0xFF8AB4FF), Color(0xFF2F6BDB)),
    Triple("green", Color(0xFF5BD69B), Color(0xFF1E8E5A)),
    Triple("amber", Color(0xFFFFB547), Color(0xFFB86E00)),
    Triple("purple", Color(0xFFC792EA), Color(0xFF7B4FC4)),
    Triple("teal", Color(0xFF4DD0C8), Color(0xFF00857E)),
)

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = accent.copy(alpha = 0.22f).compositeOver(VColors.Background),
    onPrimaryContainer = Color(0xFFFFE6E6),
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

private fun lightScheme(accent: Color) = lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = accent.copy(alpha = 0.16f).compositeOver(Color.White),
    onPrimaryContainer = Color(0xFF3A0B0D),
    secondary = Color(0xFF2F6BDB),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE6FB),
    onSecondaryContainer = Color(0xFF0B1A33),
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF16181D),
    surface = Color(0xFFF7F7F9),
    onSurface = Color(0xFF16181D),
    surfaceVariant = Color(0xFFE9EAEE),
    onSurfaceVariant = Color(0xFF5D6370),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F1F4),
    surfaceContainerHigh = Color(0xFFE9EAEE),
    surfaceContainerHighest = Color(0xFFE1E3E8),
    outline = Color(0xFFC9CCD3),
    outlineVariant = Color(0xFFE3E5EA),
    error = Color(0xFFC62828),
)

private fun Color.compositeOver(bg: Color): Color {
    val a = alpha
    return Color(red * a + bg.red * (1 - a), green * a + bg.green * (1 - a), blue * a + bg.blue * (1 - a), 1f)
}

val Mono = FontFamily.Monospace

private val typography = Typography().run {
    val c = androidx.compose.ui.text.style.TextDirection.Content
    copy(
        bodyLarge = bodyLarge.copy(textDirection = c), bodyMedium = bodyMedium.copy(textDirection = c), bodySmall = bodySmall.copy(textDirection = c),
        titleSmall = titleSmall.copy(textDirection = c), headlineSmall = headlineSmall.copy(textDirection = c),
        displayLarge = displayLarge.copy(fontWeight = FontWeight.Light, letterSpacing = (-1).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, textDirection = c),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, textDirection = c),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.Medium),
    )
}

// Tabular digits keep the timer from jittering, without monospace's wide colons
val TimerStyle = TextStyle(fontWeight = FontWeight.Light, fontSize = 64.sp, letterSpacing = (-1).sp, fontFeatureSettings = "tnum")

@Composable
fun isAppDark(): Boolean {
    val mode by Graph.settings.themeMode.collectAsStateWithLifecycle()
    return when (mode) {
        "light" -> false
        "system" -> isSystemInDarkTheme()
        else -> true
    }
}

@Composable
fun VerbatimTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isAppDark()
    val dynamic by Graph.settings.dynamicColor.collectAsStateWithLifecycle()
    val accentIdx by Graph.settings.accent.collectAsStateWithLifecycle()
    val (_, accentDark, accentLight) = ACCENTS[accentIdx.coerceIn(0, ACCENTS.size - 1)]
    val highContrast by Graph.settings.highContrast.collectAsStateWithLifecycle()
    val base: ColorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkScheme(accentDark)
        else -> lightScheme(accentLight)
    }
    // High contrast: pure black/white backgrounds, brighter secondary text, stronger outlines
    val target = if (!highContrast) base else if (dark) base.copy(
        background = Color.Black, surface = Color.Black, surfaceContainerLow = Color(0xFF0E0E0E),
        surfaceContainer = Color(0xFF141414), surfaceContainerHigh = Color(0xFF1E1E1E),
        onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color(0xFFD5D8DE),
        outline = Color(0xFF9AA0AA), outlineVariant = Color(0xFF6B7280),
    ) else base.copy(
        background = Color.White, surface = Color.White, surfaceContainerLow = Color(0xFFF4F4F4),
        onBackground = Color.Black, onSurface = Color.Black, onSurfaceVariant = Color(0xFF2A2E35),
        outline = Color(0xFF4B5160), outlineVariant = Color(0xFF6B7280),
    )
    // Smoothly animate the main colours when the theme changes
    val primary by animateColorAsState(target.primary, tween(400), label = "primary")
    val background by animateColorAsState(target.background, tween(400), label = "bg")
    val surface by animateColorAsState(target.surface, tween(400), label = "surface")
    val scheme = target.copy(primary = primary, background = background, surface = surface)

    LaunchedEffect(dark) {
        (ctx as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
            navigationBarStyle = if (dark) SystemBarStyle.dark(AColor.TRANSPARENT) else SystemBarStyle.light(AColor.TRANSPARENT, AColor.TRANSPARENT),
        )
        (ctx as? Activity)?.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(if (dark) 0xFF0C0D10.toInt() else 0xFFF7F7F9.toInt()))
    }
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
