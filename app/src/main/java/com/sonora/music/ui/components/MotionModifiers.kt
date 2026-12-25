package com.sonora.music.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.sonora.music.ui.theme.EmphasizedDecelerate
import com.sonora.music.ui.theme.LocalMotion
import kotlinx.coroutines.delay
import android.os.SystemClock

/**
 * Squishes a card a little while your finger is on it and springs it back on release.
 * The scale is read in the layer, so pressing never recomposes the card's content.
 */
@Composable
fun Modifier.pressScale(interaction: InteractionSource, pressedScale: Float = 0.95f): Modifier {
    val motion = LocalMotion.current
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && motion.enabled) pressedScale else 1f,
        motion.spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
        label = "pressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Remembers which items already made their entrance, so the "rise in" plays once when a screen
 * first fills, not again every time a row scrolls back into view.
 */
class EntranceTracker {
    private val seen = HashSet<Any>()
    private var startedAt = 0L

    /** True the first time [key] shows, during the screen's first second of content. */
    fun shouldAnimate(key: Any): Boolean {
        val now = SystemClock.uptimeMillis()
        if (startedAt == 0L) startedAt = now
        val first = seen.add(key)
        return first && now - startedAt < 1_000
    }

    /** Content that arrives now (say, after a network load) gets its entrance too. */
    fun openWindow() {
        startedAt = SystemClock.uptimeMillis()
    }

    /** Lets the next load (pull to refresh) make its entrance again. */
    fun reset() {
        seen.clear()
        startedAt = 0L
    }
}

@Composable
fun rememberEntranceTracker(): EntranceTracker = remember { EntranceTracker() }

/**
 * Staggered entrance: the item fades in and rises into place, [index] steps after the first.
 * Only alpha / translation / scale on its own layer, so it's cheap even in long lists.
 */
@Composable
fun Modifier.riseIn(tracker: EntranceTracker, key: Any, index: Int): Modifier {
    val motion = LocalMotion.current
    val animate = remember(key) { motion.decorative && tracker.shouldAnimate(key) }
    val progress = remember(key) { Animatable(if (animate) 0f else 1f) }
    if (animate) {
        LaunchedEffect(key) {
            delay(index.coerceIn(0, 7) * 55L)
            progress.animateTo(1f, tween(560, easing = EmphasizedDecelerate))
        }
    }
    return graphicsLayer {
        val p = progress.value
        if (p < 1f) {
            alpha = p
            translationY = (1f - p) * 44.dp.toPx()
            val s = 0.97f + 0.03f * p
            scaleX = s
            scaleY = s
        }
    }
}
