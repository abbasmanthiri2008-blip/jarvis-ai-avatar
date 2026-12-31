package com.kvt.jarvis.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object JarvisColors {
    val Background = Color(0xFF060E1A)
    val Surface = Color(0xFF0D1B2E)
    val SurfaceElevated = Color(0xFF132640)
    val CardBorder = Color(0xFF1F3B5C)
    val Cyan = Color(0xFF56D9FF)
    val Violet = Color(0xFF9B8CFF)
    val Emerald = Color(0xFF39E5A3)
    val Amber = Color(0xFFFFC861)
    val Coral = Color(0xFFFF6B7A)
    val TextPrimary = Color(0xFFEFF6FF)
    val TextSecondary = Color(0xFF96B0CA)
}

private val JarvisDarkScheme = darkColorScheme(
    primary = JarvisColors.Cyan,
    onPrimary = Color(0xFF031420),
    secondary = JarvisColors.Violet,
    onSecondary = Color(0xFF110A2B),
    background = JarvisColors.Background,
    onBackground = JarvisColors.TextPrimary,
    surface = JarvisColors.Surface,
    onSurface = JarvisColors.TextPrimary,
    surfaceVariant = JarvisColors.SurfaceElevated,
    onSurfaceVariant = JarvisColors.TextSecondary,
    error = JarvisColors.Coral
)

@Composable
fun JarvisTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = JarvisDarkScheme,
        content = content
    )
}
