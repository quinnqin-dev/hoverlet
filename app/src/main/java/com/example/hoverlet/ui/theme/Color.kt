package com.example.hoverlet.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Semantic brand colors are shared conceptually with the native overlay palette.
private val LightPrimary = Color(0xFF6941A5)
private val LightOnPrimary = Color(0xFFFFFFFF)
private val LightPrimaryContainer = Color(0xFFEBDDFF)
private val LightOnPrimaryContainer = Color(0xFF25005A)
private val LightSecondary = Color(0xFF72566D)
private val LightOnSecondary = Color(0xFFFFFFFF)
private val LightSecondaryContainer = Color(0xFFFAD8F0)
private val LightOnSecondaryContainer = Color(0xFF291526)
private val LightBackground = Color(0xFFFCFAFF)
private val LightOnBackground = Color(0xFF1D1A20)
private val LightSurface = Color(0xFFFFFFFF)
private val LightOnSurface = Color(0xFF1D1A20)
private val LightSurfaceVariant = Color(0xFFF1ECF4)
private val LightOnSurfaceVariant = Color(0xFF514957)
private val LightOutline = Color(0xFF817785)
private val LightOutlineVariant = Color(0xFFD2C8D7)
private val LightTertiary = Color(0xFF42665A)
private val LightOnTertiary = Color(0xFFFFFFFF)
private val LightTertiaryContainer = Color(0xFFC5EBD9)
private val LightOnTertiaryContainer = Color(0xFF002116)
private val LightError = Color(0xFFBA1A1A)
private val LightErrorContainer = Color(0xFFFFDAD6)
private val LightOnError = Color(0xFFFFFFFF)
private val LightOnErrorContainer = Color(0xFF410002)

private val DarkPrimary = Color(0xFFFF8CC8)
private val DarkOnPrimary = Color(0xFF4B1235)
private val DarkPrimaryContainer = Color(0xFF68264C)
private val DarkOnPrimaryContainer = Color(0xFFFFD8E9)
private val DarkSecondary = Color(0xFFE3BBD4)
private val DarkOnSecondary = Color(0xFF412A3A)
private val DarkSecondaryContainer = Color(0xFF594052)
private val DarkOnSecondaryContainer = Color(0xFFFFD8EC)
private val DarkBackground = Color(0xFF151217)
private val DarkOnBackground = Color(0xFFEAE0E8)
private val DarkSurface = Color(0xFF19151B)
private val DarkOnSurface = Color(0xFFEAE0E8)
private val DarkSurfaceVariant = Color(0xFF342D36)
private val DarkOnSurfaceVariant = Color(0xFFD0C3D1)
private val DarkOutline = Color(0xFF998B9B)
private val DarkOutlineVariant = Color(0xFF504652)
private val DarkTertiary = Color(0xFFA9D2BE)
private val DarkOnTertiary = Color(0xFF17372B)
private val DarkTertiaryContainer = Color(0xFF2E4E41)
private val DarkOnTertiaryContainer = Color(0xFFC5EBD9)
private val DarkError = Color(0xFFFFB4AB)
private val DarkErrorContainer = Color(0xFF93000A)
private val DarkOnError = Color(0xFF690005)
private val DarkOnErrorContainer = Color(0xFFFFDAD6)

val LightColorScheme = lightColorScheme(
    primary = LightPrimary, onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer, onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary, onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer, onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary, onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer, onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground, onBackground = LightOnBackground,
    surface = LightSurface, onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant, onSurfaceVariant = LightOnSurfaceVariant,
    outline = LightOutline, outlineVariant = LightOutlineVariant,
    error = LightError, onError = LightOnError,
    errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8F4FA),
    surfaceContainer = Color(0xFFF3EEF5),
    surfaceContainerHigh = Color(0xFFEDE7F0),
    surfaceContainerHighest = Color(0xFFE7E1E9),
    scrim = Color.Black,
)

val DarkColorScheme = darkColorScheme(
    primary = DarkPrimary, onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer, onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary, onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer, onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary, onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer, onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground, onBackground = DarkOnBackground,
    surface = DarkSurface, onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant, onSurfaceVariant = DarkOnSurfaceVariant,
    outline = DarkOutline, outlineVariant = DarkOutlineVariant,
    error = DarkError, onError = DarkOnError,
    errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer,
    surfaceContainerLowest = Color(0xFF100E12),
    surfaceContainerLow = Color(0xFF1E1A20),
    surfaceContainer = Color(0xFF231F25),
    surfaceContainerHigh = Color(0xFF2D282F),
    surfaceContainerHighest = Color(0xFF38323A),
    scrim = Color.Black,
)
