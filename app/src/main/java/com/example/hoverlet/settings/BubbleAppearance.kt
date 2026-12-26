package com.example.hoverlet.settings

import android.graphics.Color

/** Shared appearance values for the Compose preview and accessibility overlay. */
object BubbleAppearance {
    const val LOGO_VISIBLE_FRACTION = 0.76f
    const val LOGO_ASSET_ALPHA_BOUNDS_FRACTION = 399f / 512f
    const val LOGO_VIEW_FRACTION = LOGO_VISIBLE_FRACTION / LOGO_ASSET_ALPHA_BOUNDS_FRACTION
    const val SURFACE_ALPHA = 0.91f

    val BRAND_PINK: Int = 0xFFFF8CC8.toInt()
    const val GLASS_EDGE_ALPHA = 0x88
    val BRAND_PURPLE: Int = 0xFF6941A5.toInt()

    data class Palette(val surface: Int, val edge: Int, val accent: Int)

    fun palette(dark: Boolean): Palette {
        val accent = if (dark) BRAND_PINK else BRAND_PURPLE
        return Palette(
            surface = if (dark) 0xFF19151B.toInt() else 0xFFFFFFFF.toInt(),
            edge = (GLASS_EDGE_ALPHA shl 24) or (accent and 0x00FFFFFF),
            accent = accent,
        )
    }

    fun outputAlpha(baseAlpha: Int, opacity: Float): Int =
        (baseAlpha * AppearanceLimits.clampOpacity(opacity)).toInt().coerceIn(0, 255)

    fun withOpacity(color: Int, opacity: Float): Int = Color.argb(
        outputAlpha(Color.alpha(color), opacity),
        Color.red(color), Color.green(color), Color.blue(color),
    )
}
