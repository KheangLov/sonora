package com.sonora.music.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.sonora.music.ui.theme.EmphasizedDecelerate
import com.sonora.music.ui.theme.LocalMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Squishes a card a little while your finger is on it and springs it back on release.
 *
 * Written as a modifier node rather than a composable: it adds no composition work to the card
 * (no state, no animation objects per card while you scroll a long carousel), only listens for
 * presses, and the scale changes on the card's own layer without redrawing or recomposing it.
 */
fun Modifier.pressScale(interaction: InteractionSource, pressedScale: Float = 0.95f): Modifier =
    this then PressScaleElement(interaction, pressedScale)

private data class PressScaleElement(
    val interaction: InteractionSource,
    val pressedScale: Float,
) : ModifierNodeElement<PressScaleNode>() {
    override fun create() = PressScaleNode(interaction, pressedScale)
    override fun update(node: PressScaleNode) = node.update(interaction, pressedScale)
}

private class PressScaleNode(
    private var interaction: InteractionSource,
    private var pressedScale: Float,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {

    private val scale = Animatable(1f)
    private var job: Job? = null

    override fun onAttach() = listen()

    override fun onDetach() {
        job = null
    }

    fun update(interaction: InteractionSource, pressedScale: Float) {
        this.pressedScale = pressedScale
        if (interaction != this.interaction) {
            this.interaction = interaction
            job?.cancel()
            if (isAttached) listen()
        }
    }

    private fun listen() {
        job = coroutineScope.launch {
            val presses = ArrayList<PressInteraction.Press>(1)
            interaction.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> presses += event
                    is PressInteraction.Release -> presses -= event.press
                    is PressInteraction.Cancel -> presses -= event.press
                    else -> return@collect
                }
                val motion = currentValueOf(LocalMotion)
                val target = if (presses.isNotEmpty() && motion.enabled) pressedScale else 1f
                launch { scale.animateTo(target, motion.spring(0.5f, Spring.StiffnessMedium)) }
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
        }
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
 * Items that don't animate (scrolled in later, motion reduced) get no extra layer at all, and
 * an animated item drops its layer once it has landed.
 */
@Composable
fun Modifier.riseIn(tracker: EntranceTracker, key: Any, index: Int): Modifier {
    val motion = LocalMotion.current
    val animate = remember(key) { motion.decorative && tracker.shouldAnimate(key) }
    var done by remember(key) { mutableStateOf(!animate) }
    val progress = remember(key) { Animatable(if (animate) 0f else 1f) }
    if (animate && !done) {
        LaunchedEffect(key) {
            delay(index.coerceIn(0, 6) * 45L)
            progress.animateTo(1f, tween(420, easing = EmphasizedDecelerate))
            done = true
        }
    }
    if (done) return this
    return graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * 32.dp.toPx()
    }
}
