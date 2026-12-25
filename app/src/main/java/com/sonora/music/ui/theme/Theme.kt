package com.sonora.music.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.music.AppGraph
import com.sonora.music.ui.player.rememberArtworkSwatch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val AccentState = mutableStateOf(PaletteId.ELECTRIC.accent)
private val BackgroundState = mutableStateOf(Color(0xFF09090B))

/** The current theme's accent, for drawing code outside MaterialTheme (equalizer). Follows theme changes. */
val Accent: Color get() = AccentState.value

/** The current theme's background color. Follows theme changes. */
val Background: Color get() = BackgroundState.value

private val Base = Typography()
private val SonoraTypography = Base.copy(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Black, letterSpacing = (-1).sp),
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-1).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)

/** True when Android's developer option or accessibility "Remove animations" is on. */
fun systemAnimationsOff(context: Context): Boolean =
    runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

/** The three theme colors for a palette right now (Artwork and Material You resolve at runtime). */
@Composable
fun resolveThemeColors(palette: PaletteId): ThemeColors {
    val context = LocalContext.current
    return when (palette) {
        PaletteId.ARTWORK -> {
            val thumb by remember { AppGraph.player.state.map { it.current?.thumbnail }.distinctUntilChanged() }
                .collectAsStateWithLifecycle(initialValue = AppGraph.player.state.value.current?.thumbnail)
            val art = rememberArtworkSwatch(thumb)
            remember(art) {
                if (art == null) {
                    ThemeColors(PaletteId.ELECTRIC.accent, PaletteId.ELECTRIC.secondary, PaletteId.ELECTRIC.tertiary)
                } else {
                    val a = tuneAccent(art)
                    ThemeColors(a, shiftHue(a, 48f), shiftHue(a, -64f))
                }
            }
        }
        PaletteId.SYSTEM -> remember(context) {
            if (Build.VERSION.SDK_INT >= 31) {
                val d = dynamicDarkColorScheme(context)
                ThemeColors(d.primary, d.secondary, d.tertiary)
            } else {
                ThemeColors(palette.accent, palette.secondary, palette.tertiary)
            }
        }
        else -> ThemeColors(palette.accent, palette.secondary, palette.tertiary)
    }
}

@Composable
fun SonoraTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings by ThemeStore.settings.collectAsStateWithLifecycle()

    // Re-read Android's animation switch whenever the app comes back to the front.
    var systemOff by remember { mutableStateOf(systemAnimationsOff(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { systemOff = systemAnimationsOff(context) }
    // Phones Android itself marks as low on memory get no looping effects, whatever the setting.
    val lowEnd = remember {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
    }
    val motion = remember(settings.motion, systemOff, lowEnd) {
        Motion(
            when {
                systemOff -> MotionLevel.OFF
                lowEnd && settings.motion == MotionLevel.FULL -> MotionLevel.REDUCED
                else -> settings.motion
            }
        )
    }

    val target = resolveThemeColors(settings.palette)

    // Picking a theme fades the whole app into it. The Artwork theme changing with each song
    // switches at once instead: a color fade re-draws every screen for half a second, and doing
    // that on every track change would cost smoothness on mid-range phones.
    val pickedAt = remember(settings.palette, settings.surface) { System.nanoTime() }
    val fade = settings.palette != PaletteId.ARTWORK || System.nanoTime() - pickedAt < 1_500_000_000L
    val spec: AnimationSpec<Color> = if (fade) motion.tween(450) else snap()
    val accent by animateColorAsState(target.accent, spec, label = "themeAccent")
    val secondary by animateColorAsState(target.secondary, spec, label = "themeSecondary")
    val tertiary by animateColorAsState(target.tertiary, spec, label = "themeTertiary")

    val scheme = remember(accent, secondary, tertiary, settings.surface) {
        sonoraScheme(ThemeColors(accent, secondary, tertiary), settings.surface)
    }
    SideEffect {
        AccentState.value = scheme.primary
        BackgroundState.value = scheme.background
    }

    MaterialTheme(colorScheme = scheme, typography = SonoraTypography) {
        // Without LocalContentColor, any Text/Icon outside a Surface defaults to black.
        CompositionLocalProvider(
            LocalContentColor provides scheme.onBackground,
            LocalMotion provides motion,
            content = content,
        )
    }
}
