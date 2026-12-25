package com.sonora.music.ui.theme

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** How much the background leans into the theme color. */
enum class SurfaceStyle(val label: String, val blurb: String) {
    MIDNIGHT("Midnight", "Dark, tinted with your color"),
    GRAPHITE("Graphite", "Neutral dark gray"),
    AMOLED("AMOLED", "Pure black, saves battery on OLED"),
}

/** Now Playing artwork look. */
enum class PlayerStyle(val label: String, val blurb: String) {
    COVER("Cover", "Big square artwork"),
    VINYL("Vinyl", "A record that spins while it plays"),
}

/** The user's own motion setting. The system "Remove animations" switch always wins (see [Motion]). */
enum class MotionLevel(val label: String, val blurb: String) {
    FULL("Full", "Every transition, glow and bounce"),
    REDUCED("Reduced", "Quicker transitions, no looping effects"),
    OFF("Off", "No animations at all"),
}

@Immutable
data class ThemeSettings(
    val palette: PaletteId = PaletteId.ELECTRIC,
    val surface: SurfaceStyle = SurfaceStyle.MIDNIGHT,
    val player: PlayerStyle = PlayerStyle.COVER,
    val motion: MotionLevel = MotionLevel.FULL,
    /** The Now Playing glow follows the music's loudness and bass. */
    val reactive: Boolean = true,
)

/** Appearance settings: read once at startup (tiny prefs file), saved on every change. */
object ThemeStore {
    private lateinit var prefs: SharedPreferences

    private val _settings = MutableStateFlow(ThemeSettings())
    val settings: StateFlow<ThemeSettings> = _settings.asStateFlow()

    fun init(context: Context) {
        prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        _settings.value = ThemeSettings(
            palette = enumOr(prefs.getString("palette", null), PaletteId.ELECTRIC)
                .let { if (it == PaletteId.SYSTEM && Build.VERSION.SDK_INT < 31) PaletteId.ELECTRIC else it },
            surface = enumOr(prefs.getString("surface", null), SurfaceStyle.MIDNIGHT),
            player = enumOr(prefs.getString("player", null), PlayerStyle.COVER),
            motion = enumOr(prefs.getString("motion", null), MotionLevel.FULL),
            reactive = prefs.getBoolean("reactive", true),
        )
    }

    fun update(block: (ThemeSettings) -> ThemeSettings) {
        _settings.update(block)
        val s = _settings.value
        if (::prefs.isInitialized) {
            prefs.edit()
                .putString("palette", s.palette.name)
                .putString("surface", s.surface.name)
                .putString("player", s.player.name)
                .putString("motion", s.motion.name)
                .putBoolean("reactive", s.reactive)
                .apply()
        }
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
