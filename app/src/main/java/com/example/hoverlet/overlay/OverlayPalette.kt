package com.example.hoverlet.overlay

import android.graphics.Color

/** Semantic palette for native overlay views, matched to the Compose light/dark brand. */
data class OverlayPalette(
    val background: Int,
    val surface: Int,
    val surfaceVariant: Int,
    val onSurface: Int,
    val onSurfaceVariant: Int,
    val outline: Int,
    val selectedBackground: Int,
    val selectedText: Int,
    val primary: Int,
    val onPrimary: Int,
    val error: Int,
    val errorContainer: Int,
    val onErrorContainer: Int,
    val resultBackground: Int,
) {
    companion object {
        // Stop remains a semantic danger affordance regardless of theme or bubble style.
        val STOP_RED: Int = Color.rgb(220, 38, 38)
        val STOP_WHITE: Int = Color.WHITE

        val LIGHT = OverlayPalette(
            background = Color.rgb(252, 250, 255),
            surface = Color.WHITE,
            surfaceVariant = Color.rgb(241, 236, 244),
            onSurface = Color.rgb(29, 26, 32),
            onSurfaceVariant = Color.rgb(81, 73, 87),
            outline = Color.rgb(129, 119, 133),
            selectedBackground = Color.rgb(235, 221, 255),
            selectedText = Color.rgb(37, 0, 90),
            primary = Color.rgb(105, 65, 165),
            onPrimary = Color.WHITE,
            error = Color.rgb(186, 26, 26),
            errorContainer = Color.rgb(255, 218, 214),
            onErrorContainer = Color.rgb(65, 0, 2),
            resultBackground = Color.rgb(248, 244, 250),
        )

        val DARK = OverlayPalette(
            background = Color.rgb(21, 18, 23),
            surface = Color.rgb(25, 21, 27),
            surfaceVariant = Color.rgb(52, 45, 54),
            onSurface = Color.rgb(234, 224, 232),
            onSurfaceVariant = Color.rgb(208, 195, 209),
            outline = Color.rgb(153, 139, 155),
            selectedBackground = Color.rgb(104, 38, 76),
            selectedText = Color.rgb(255, 216, 233),
            primary = Color.rgb(255, 140, 200),
            onPrimary = Color.rgb(75, 18, 53),
            error = Color.rgb(255, 180, 171),
            errorContainer = Color.rgb(147, 0, 10),
            onErrorContainer = Color.rgb(255, 218, 214),
            resultBackground = Color.rgb(35, 31, 37),
        )

        fun forDark(dark: Boolean): OverlayPalette = if (dark) DARK else LIGHT
    }
}
