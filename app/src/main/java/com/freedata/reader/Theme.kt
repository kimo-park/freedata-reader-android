package com.freedata.reader

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Reading-first palette. The library and reader are dark by default (a reader is used in the
 * dark, and full-bleed art looks wrong on a white page); light mode exists for daylight use.
 */
private val Ink = Color(0xFF0B1220)
private val InkRaised = Color(0xFF141E2E)
private val InkHigh = Color(0xFF1E2A3D)
private val Paper = Color(0xFFF7F5F0)

private val Accent = Color(0xFF4FA3E3)
private val AccentDark = Color(0xFF1B4B72)
private val Amber = Color(0xFFE0A33E)

private val DarkColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF04121F),
    primaryContainer = AccentDark,
    onPrimaryContainer = Color(0xFFD6E9F8),
    secondary = Amber,
    onSecondary = Color(0xFF201603),
    background = Ink,
    onBackground = Color(0xFFE8ECF2),
    surface = Ink,
    onSurface = Color(0xFFE8ECF2),
    surfaceVariant = InkRaised,
    onSurfaceVariant = Color(0xFFAAB6C6),
    surfaceContainer = InkRaised,
    surfaceContainerHigh = InkHigh,
    outline = Color(0xFF3A4658),
    outlineVariant = Color(0xFF243041),
    error = Color(0xFFE5736B),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF175E8E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E7F6),
    onPrimaryContainer = Color(0xFF06263B),
    secondary = Color(0xFF8A5A00),
    onSecondary = Color.White,
    background = Paper,
    onBackground = Color(0xFF14181E),
    surface = Paper,
    onSurface = Color(0xFF14181E),
    surfaceVariant = Color(0xFFEBE7DF),
    onSurfaceVariant = Color(0xFF4A5058),
    surfaceContainer = Color(0xFFF1EEE7),
    surfaceContainerHigh = Color(0xFFE7E3DA),
    outline = Color(0xFFC2BCB1),
    outlineVariant = Color(0xFFDAD5CB),
    error = Color(0xFFB3261E),
)

private val AppTypography = Typography().let { base ->
    base.copy(
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun ReaderTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        typography = AppTypography,
        content = content)
}
