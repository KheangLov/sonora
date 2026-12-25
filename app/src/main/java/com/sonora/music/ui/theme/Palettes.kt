package com.sonora.music.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb

/**
 * Sonora's color themes. Each one is three colors: the accent (buttons, the playing song, the
 * nav pill), a second one for gradients and glows, and a third for highlights.
 * ARTWORK and SYSTEM work out their colors at runtime.
 */
enum class PaletteId(
    val label: String,
    val tagline: String,
    val accent: Color,
    val secondary: Color,
    val tertiary: Color,
) {
    ELECTRIC("Electric", "Sonora's lime", Color(0xFFC6F432), Color(0xFF9D8CFF), Color(0xFFFF7A9C)),
    ARTWORK("Artwork", "Follows the song that's playing", Color(0xFFC6F432), Color(0xFF9D8CFF), Color(0xFFFF7A9C)),
    SYSTEM("Material You", "Matches your wallpaper", Color(0xFFA8C7FA), Color(0xFFBFC6DC), Color(0xFFDEBCDF)),
    SUNSET("Sunset", "Coral and warm gold", Color(0xFFFF8A5B), Color(0xFFFFC857), Color(0xFFFF5E8A)),
    OCEAN("Ocean", "Cool cyan and deep blue", Color(0xFF4FD8FF), Color(0xFF5B8CFF), Color(0xFF5EEAD4)),
    NEBULA("Nebula", "Violet with a pink glow", Color(0xFFB69CFF), Color(0xFFFF7AC6), Color(0xFF7AE7FF)),
    BLOSSOM("Blossom", "Soft pink and peach", Color(0xFFFF8FB8), Color(0xFFFFB38A), Color(0xFFC9A7FF)),
    AURORA("Aurora", "Northern-lights mint", Color(0xFF5EF2B0), Color(0xFF4FC3FF), Color(0xFFD7FF6B)),
    GOLD("Gold", "Warm brass, like a hi-fi", Color(0xFFF5C451), Color(0xFFFF9F43), Color(0xFFFFE8A3)),
    CRIMSON("Crimson", "Bold red, stage lights", Color(0xFFFF5470), Color(0xFFFF9A5A), Color(0xFFB38CFF)),
}

/** Colors for one frame of the theme: what [sonoraScheme] is built from. */
data class ThemeColors(val accent: Color, val secondary: Color, val tertiary: Color)

private val BaseBg = Color(0xFF09090B)

/** Text color that reads on [c]: near-black on light colors, white on dark ones. */
fun onColor(c: Color): Color = if (c.luminance() > 0.4f) Color(0xFF0B0B0F) else Color.White

/**
 * Makes any color usable as an accent on a dark background: bright and colorful enough for
 * text and icons, never muddy. Used for the Artwork theme, whose color comes from the cover.
 */
fun tuneAccent(c: Color): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(c.toArgb(), hsl)
    hsl[1] = hsl[1].coerceIn(0.45f, 0.95f)
    hsl[2] = hsl[2].coerceIn(0.62f, 0.78f)
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/** Shifts a color's hue (degrees), keeping its lightness: secondary colors for Artwork. */
fun shiftHue(c: Color, degrees: Float): Color {
    val hsl = FloatArray(3)
    androidx.core.graphics.ColorUtils.colorToHSL(c.toArgb(), hsl)
    hsl[0] = (hsl[0] + degrees + 360f) % 360f
    return Color(androidx.core.graphics.ColorUtils.HSLToColor(hsl))
}

/** Builds the Material color scheme for a theme. Cheap enough to run every frame of a fade. */
fun sonoraScheme(colors: ThemeColors, surface: SurfaceStyle): ColorScheme {
    val a = colors.accent
    // How much the background and cards lean into the accent.
    val tint = when (surface) {
        SurfaceStyle.MIDNIGHT -> 1f
        SurfaceStyle.GRAPHITE -> 0f
        SurfaceStyle.AMOLED -> 0.35f
    }
    fun layer(base: Color, amount: Float) = lerp(base, a, amount * tint)
    val bg = if (surface == SurfaceStyle.AMOLED) Color.Black else layer(BaseBg, 0.035f)
    return darkColorScheme(
        primary = a,
        onPrimary = onColor(a),
        primaryContainer = lerp(Color(0xFF15151A), a, 0.22f),
        onPrimaryContainer = a,
        inversePrimary = lerp(a, Color.Black, 0.4f),
        secondary = colors.secondary,
        onSecondary = onColor(colors.secondary),
        secondaryContainer = lerp(Color(0xFF15151A), colors.secondary, 0.22f),
        onSecondaryContainer = colors.secondary,
        tertiary = colors.tertiary,
        onTertiary = onColor(colors.tertiary),
        background = bg,
        onBackground = Color(0xFFF4F4F5),
        surface = bg,
        onSurface = Color(0xFFF4F4F5),
        surfaceVariant = layer(Color(0xFF1C1C21), 0.06f),
        onSurfaceVariant = Color(0xFFA1A1AA),
        surfaceTint = a,
        surfaceContainerLowest = if (surface == SurfaceStyle.AMOLED) Color.Black else layer(Color(0xFF050506), 0.02f),
        surfaceContainerLow = layer(if (surface == SurfaceStyle.AMOLED) Color(0xFF0A0A0C) else Color(0xFF101013), 0.05f),
        surfaceContainer = layer(if (surface == SurfaceStyle.AMOLED) Color(0xFF0F0F12) else Color(0xFF141418), 0.06f),
        surfaceContainerHigh = layer(if (surface == SurfaceStyle.AMOLED) Color(0xFF17171B) else Color(0xFF1C1C21), 0.07f),
        surfaceContainerHighest = layer(Color(0xFF26262C), 0.08f),
        surfaceBright = layer(Color(0xFF2E2E35), 0.08f),
        surfaceDim = bg,
        outline = layer(Color(0xFF3F3F46), 0.1f),
        outlineVariant = layer(Color(0xFF27272A), 0.08f),
        error = Color(0xFFFF6B6B),
        scrim = Color.Black,
    )
}
