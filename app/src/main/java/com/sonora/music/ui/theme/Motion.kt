package com.sonora.music.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/** Material "emphasized" curves: quick start, long soft landing. */
val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/**
 * How much the app animates, from the Appearance setting and Android's own "Remove animations"
 * switch (which always wins). Every animation in Sonora asks this before it runs, so turning
 * motion off really means no movement, and looping effects never run when they aren't wanted.
 */
@Immutable
data class Motion(val level: MotionLevel) {
    /** Transitions run at all. */
    val enabled: Boolean get() = level != MotionLevel.OFF

    /** Looping, purely decorative effects (glow, spinning vinyl, staggered list entrances). */
    val decorative: Boolean get() = level == MotionLevel.FULL

    /** Duration for this level: full length, half for Reduced, 0 when off. */
    fun ms(base: Int): Int = when (level) {
        MotionLevel.FULL -> base
        MotionLevel.REDUCED -> base / 2
        MotionLevel.OFF -> 0
    }

    fun <T> tween(base: Int, easing: Easing = Emphasized, delay: Int = 0): FiniteAnimationSpec<T> =
        if (!enabled) snap() else androidx.compose.animation.core.tween(ms(base), delayMillis = if (decorative) delay else 0, easing = easing)

    fun <T> spring(
        dampingRatio: Float = Spring.DampingRatioMediumBouncy,
        stiffness: Float = Spring.StiffnessMediumLow,
    ): FiniteAnimationSpec<T> = when (level) {
        MotionLevel.OFF -> snap()
        // Reduced: no overshoot.
        MotionLevel.REDUCED -> androidx.compose.animation.core.spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
        MotionLevel.FULL -> androidx.compose.animation.core.spring(dampingRatio, stiffness)
    }

    companion object {
        val Full = Motion(MotionLevel.FULL)
    }
}

val LocalMotion = staticCompositionLocalOf { Motion.Full }
