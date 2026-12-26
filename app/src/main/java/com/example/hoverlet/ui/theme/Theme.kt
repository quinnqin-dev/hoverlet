package com.example.hoverlet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.material3.Shapes
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Hoverlet theme.
 *
 * The palette is a fixed, coordinated brand palette (see [Color.kt]); it is never
 * derived from the device wallpaper. Callers resolve the dark/light mode from the
 * persisted theme setting (with System following the system configuration) and
 * pass it in, so a theme change applies immediately without an activity restart.
 */
fun resolveDarkTheme(theme: String, systemDark: Boolean): Boolean = when (theme) {
    "Light" -> false
    "Dark" -> true
    else -> systemDark
}

val HoverletShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun HoverletTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Kept for source compatibility; the brand palette is fixed and does not follow
    // the wallpaper, so dynamic color is intentionally ignored.
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        shapes = HoverletShapes,
        content = content,
    )
}
