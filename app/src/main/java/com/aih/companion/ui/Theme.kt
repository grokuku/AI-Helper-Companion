package com.aih.companion.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Palette Solarized dark (celle des couleurs de l'app : colors.xml). */
object AihColors {
    val Base03 = Color(0xFF002B36)
    val Base02 = Color(0xFF073642)
    val Base01 = Color(0xFF586E75)
    val Base1 = Color(0xFF93A1A1)
    val Blue = Color(0xFF268BD2)
    val Cyan = Color(0xFF2AA198)
    val Green = Color(0xFF859900)
    val Yellow = Color(0xFFB58900)
    val Orange = Color(0xFFCB4B16)
    val Red = Color(0xFFDC322F)
    val Magenta = Color(0xFFD33682)
}

private val AihColorScheme = darkColorScheme(
    primary = AihColors.Blue,
    onPrimary = AihColors.Base03,
    primaryContainer = AihColors.Base02,
    onPrimaryContainer = AihColors.Base1,
    secondary = AihColors.Cyan,
    onSecondary = AihColors.Base03,
    background = AihColors.Base03,
    onBackground = AihColors.Base1,
    surface = AihColors.Base03,
    onSurface = AihColors.Base1,
    surfaceVariant = AihColors.Base02,
    onSurfaceVariant = AihColors.Base1,
    error = AihColors.Red,
    onError = AihColors.Base03,
)

@Composable
fun AihTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AihColorScheme, content = content)
}
