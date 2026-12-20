package com.example.nikonbridge.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Nikon-yellow accent on a dark, camera-oriented canvas. */
val NikonYellow = Color(0xFFFDE804)
val NikonYellowDark = Color(0xFFC9B800)

private val DarkColors = darkColorScheme(
    primary = NikonYellow,
    onPrimary = Color(0xFF1A1A1A),
    secondary = NikonYellowDark,
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
    onBackground = Color(0xFFF5F5F5),
    onSurface = Color(0xFFF5F5F5)
)

private val LightColors = lightColorScheme(
    primary = NikonYellowDark,
    onPrimary = Color(0xFF1A1A1A),
    secondary = NikonYellow,
    background = Color(0xFFFAFAFA),
    surface = Color.White
)

@Composable
fun NikonBridgeTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
