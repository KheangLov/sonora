package com.sonora.music.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.sonora.music.playback.fx.AudioFx
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.sonora.music.ui.components.Artwork
import com.sonora.music.ui.theme.LocalMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The player's heartbeat: a clock for the drifting glow and spinning vinyl, plus a smoothed
 * "energy" from the music (loudness + bass). Both are plain snapshot states read only in draw
 * and layer blocks, so the 60 fps updates redraw a couple of layers and never recompose UI.
 */
@Stable
class PlayerPulse {
    /** Seconds of "playing time" for the decorative loops (stands still while paused). */
    var time by mutableFloatStateOf(0f)
    /** 0..1, follows the beat when reactive visuals are on; 0 otherwise. */
    var energy by mutableFloatStateOf(0f)
}

/**
 * Runs the pulse clock while [running]. Pausing keeps the last frame, so the glow and the record
 * freeze in place instead of jumping. Turns the audio meter on only while it's being shown.
 */
@Composable
fun rememberPlayerPulse(running: Boolean, reactive: Boolean): PlayerPulse {
    val pulse = remember { PlayerPulse() }
    val motion = LocalMotion.current
    // Nothing runs while the app is in the background (screen off, another app on top).
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val visible = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val animate = running && motion.decorative && visible
    val listen = animate && reactive
    DisposableEffect(listen) {
        if (listen) AudioFx.meterActive = true
        onDispose { if (listen) AudioFx.meterActive = false }
    }
    LaunchedEffect(animate, listen) {
        if (!animate) {
            // Let the glow settle when paused instead of freezing mid-beat.
            val settle = Animatable(pulse.energy)
            settle.animateTo(0f, tween(400)) { pulse.energy = value }
            return@LaunchedEffect
        }
        // Let the player's opening transition finish first, so the two don't compete for frames.
        delay(START_DELAY_MS)
        var last = 0L
        var acc = 0f
        while (true) {
            withFrameNanos { now ->
                if (last != 0L) {
                    acc += ((now - last) / 1_000_000_000f).coerceAtMost(0.1f)
                    // The glow drifts slowly, so ~30 updates a second look the same as 60 or 120
                    // and cost a fraction: on a 120 Hz screen this redraws 4x less.
                    if (acc >= FRAME_STEP) {
                        pulse.time += acc
                        val target = if (listen && now - AudioFx.levelAtNanos < 400_000_000L) {
                            // Bass drives most of it; overall loudness keeps quiet songs alive.
                            (AudioFx.bass * 0.7f + AudioFx.level * 0.45f).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        // Fast attack, slow release: it kicks with the beat and eases off.
                        val k = if (target > pulse.energy) 0.6f else 0.15f
                        val next = pulse.energy + (target - pulse.energy) * k
                        // Skip tiny changes: no redraw for movement nobody could see.
                        if (kotlin.math.abs(next - pulse.energy) > 0.004f) pulse.energy = next
                        acc = 0f
                    }
                }
                last = now
            }
        }
    }
    return pulse
}

private const val FRAME_STEP = 1f / 30f
private const val START_DELAY_MS = 450L

/**
 * The Now Playing background: the artwork's color washing down into the theme background, with
 * three soft light blobs drifting slowly behind everything and swelling with the beat.
 * Drawn on its own layer, so redrawing it each frame touches nothing else on screen.
 */
@Composable
fun AuroraBackdrop(
    accent: Color,
    secondary: Color,
    tertiary: Color,
    background: Color,
    pulse: PlayerPulse,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer()
            .drawWithCache {
                // Every brush is built once per size / color change, never per frame: the blobs
                // are one unit-sized gradient each, moved and scaled with a transform.
                val base = Brush.verticalGradient(
                    listOf(lerp(accent, Color.Black, 0.3f), lerp(accent, Color.Black, 0.78f), background)
                )
                val blobA = unitBlob(accent)
                val blobB = unitBlob(secondary)
                val blobC = unitBlob(tertiary)
                val fadeTop = size.height * 0.5f
                val fade = Brush.verticalGradient(
                    0f to Color.Transparent,
                    1f to background.copy(alpha = 0.92f),
                    startY = fadeTop,
                    endY = size.height,
                )
                onDrawBehind {
                    drawRect(base)
                    val t = pulse.time
                    val e = pulse.energy
                    val w = size.width
                    val h = size.height
                    blob(blobA, 0.42f + 0.18f * e, w * (0.22f + 0.14f * sin(t * 0.31f)), h * (0.16f + 0.07f * cos(t * 0.23f)), w * (0.78f + 0.22f * e))
                    blob(blobB, 0.30f + 0.12f * e, w * (0.84f + 0.1f * cos(t * 0.27f)), h * (0.34f + 0.09f * sin(t * 0.19f)), w * (0.66f + 0.14f * e))
                    blob(blobC, 0.20f + 0.10f * e, w * (0.42f + 0.22f * sin(t * 0.17f + 1.3f)), h * (0.6f + 0.06f * cos(t * 0.29f)), w * 0.62f)
                    // Fade to the plain background at the bottom so the controls stay easy to
                    // read. Only the lower half: no need to paint over the whole screen.
                    drawRect(fade, topLeft = Offset(0f, fadeTop), size = androidx.compose.ui.geometry.Size(w, h - fadeTop))
                }
            }
    )
}

/** A soft round light of [color], 1 px in radius around (0, 0); drawn scaled into place. */
private fun unitBlob(color: Color): Brush = Brush.radialGradient(
    0f to color,
    0.55f to color.copy(alpha = color.alpha * 0.35f),
    1f to color.copy(alpha = 0f),
    center = Offset.Zero,
    radius = 1f,
)

private fun DrawScope.blob(brush: Brush, alpha: Float, cx: Float, cy: Float, radius: Float) {
    withTransform({
        translate(cx, cy)
        scale(radius, radius, pivot = Offset.Zero)
    }) {
        drawCircle(brush, radius = 1f, center = Offset.Zero, alpha = alpha.coerceIn(0f, 1f))
    }
}

/** A soft colored halo behind the artwork that breathes with the music. One cached brush. */
fun Modifier.artGlow(color: Color, pulse: PlayerPulse): Modifier = this
    .graphicsLayer()
    .drawWithCache {
        val glow = Brush.radialGradient(
            0f to color,
            0.6f to color.copy(alpha = 0.33f),
            1f to color.copy(alpha = 0f),
            center = Offset.Zero,
            radius = 1f,
        )
        val c = Offset(size.width / 2f, size.height / 2f)
        val base = size.minDimension
        onDrawBehind {
            val e = pulse.energy
            val r = base * (0.62f + 0.12f * e)
            withTransform({
                translate(c.x, c.y)
                scale(r, r, pivot = Offset.Zero)
            }) {
                drawCircle(glow, radius = 1f, center = Offset.Zero, alpha = (0.55f + 0.3f * e).coerceIn(0f, 1f))
            }
        }
    }

/**
 * Play / pause icon that morphs: the triangle splits into two halves that slide into the two
 * pause bars. Points are interpolated in the draw phase; no new objects per frame.
 */
@Composable
fun PlayPauseGlyph(isPlaying: Boolean, color: Color, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val t by animateFloatAsState(
        if (isPlaying) 1f else 0f,
        motion.spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "playPauseMorph",
    )
    val left = remember { Path() }
    val right = remember { Path() }
    Canvas(modifier) {
        val p = t.coerceIn(0f, 1f)
        val s = size.minDimension
        val ox = (size.width - s) / 2
        val oy = (size.height - s) / 2
        fun x(v: Float) = ox + v * s
        fun y(v: Float) = oy + v * s
        fun mix(a: Float, b: Float) = a + (b - a) * p
        // play (p = 0) → pause (p = 1), each half as a four-point shape
        left.reset()
        left.moveTo(x(mix(0.30f, 0.26f)), y(mix(0.18f, 0.2f)))
        left.lineTo(x(mix(0.56f, 0.43f)), y(mix(0.33f, 0.2f)))
        left.lineTo(x(mix(0.56f, 0.43f)), y(mix(0.67f, 0.8f)))
        left.lineTo(x(mix(0.30f, 0.26f)), y(mix(0.82f, 0.8f)))
        left.close()
        right.reset()
        right.moveTo(x(mix(0.56f, 0.57f)), y(mix(0.33f, 0.2f)))
        right.lineTo(x(mix(0.84f, 0.74f)), y(mix(0.5f, 0.2f)))
        right.lineTo(x(mix(0.84f, 0.74f)), y(mix(0.5f, 0.8f)))
        right.lineTo(x(mix(0.56f, 0.57f)), y(mix(0.67f, 0.8f)))
        right.close()
        val round = Stroke(width = s * 0.06f, join = StrokeJoin.Round)
        drawPath(left, color)
        drawPath(left, color, style = round)
        drawPath(right, color)
        drawPath(right, color, style = round)
    }
}

/**
 * A burst of sparks and a ring when a song gets liked. [liked] is null while the like state is
 * still loading, so opening the player on a liked song doesn't set it off.
 */
@Composable
fun Modifier.likeBurst(liked: Boolean?, key: Any?, color: Color, second: Color): Modifier {
    val motion = LocalMotion.current
    val progress = remember(key) { Animatable(1f) }
    var previous by remember(key) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(liked, key) {
        val before = previous
        previous = liked
        if (before == false && liked == true && motion.decorative) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(700, easing = LinearEasing))
        }
    }
    return drawWithContent {
        drawContent()
        val p = progress.value
        if (p >= 1f) return@drawWithContent
        val base = size.minDimension / 2
        val ease = 1f - (1f - p) * (1f - p)
        // ring
        drawCircle(
            color.copy(alpha = (1f - p) * 0.8f),
            radius = base * (0.5f + 1.1f * ease),
            center = center,
            style = Stroke(width = base * 0.16f * (1f - p)),
        )
        // sparks
        for (i in 0 until 10) {
            val angle = (i / 10f) * 2f * PI.toFloat() + 0.3f
            val dist = base * (0.7f + 1.3f * ease)
            val c = Offset(center.x + cos(angle) * dist, center.y + sin(angle) * dist)
            drawCircle(
                (if (i % 2 == 0) color else second).copy(alpha = 1f - p),
                radius = base * 0.12f * (1f - p * 0.8f),
                center = c,
            )
        }
    }
}

/**
 * The "Vinyl" player style: the cover as the label of a record that turns while the song plays.
 * Rotation is a layer property, so spinning costs a matrix change per frame, not a redraw.
 */
@Composable
fun VinylArt(url: String?, pulse: PlayerPulse, modifier: Modifier = Modifier, labelModifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = pulse.time * 28f % 360f }
                .clip(CircleShape)
                .drawBehind { drawRecord() },
            contentAlignment = Alignment.Center,
        ) {
            Artwork(url, labelModifier.fractionSize(0.6f), corner = 999.dp, sizePx = 720)
            // spindle hole
            Box(Modifier.fractionSize(0.05f).clip(CircleShape).drawBehind { drawCircle(Color(0xFF0B0B0D)) })
        }
        // A fixed sheen across the record sells the spin (it stays put while the grooves turn).
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .drawBehind {
                    drawRect(
                        Brush.linearGradient(
                            0f to Color.Transparent,
                            0.45f to Color.White.copy(alpha = 0.07f),
                            0.5f to Color.White.copy(alpha = 0.14f),
                            0.55f to Color.White.copy(alpha = 0.07f),
                            1f to Color.Transparent,
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        )
                    )
                }
        )
    }
}

private fun DrawScope.drawRecord() {
    val r = size.minDimension / 2
    drawCircle(Brush.radialGradient(listOf(Color(0xFF1A1A1E), Color(0xFF050506)), center, r), r, center)
    // grooves
    var gr = r * 0.97f
    var i = 0
    while (gr > r * 0.33f) {
        drawCircle(
            Color.White.copy(alpha = if (i % 3 == 0) 0.05f else 0.025f),
            radius = gr,
            center = center,
            style = Stroke(width = 1f),
        )
        gr -= r * 0.028f
        i++
    }
}

/** Square of [fraction] × the parent's smaller side, centered. */
private fun Modifier.fractionSize(fraction: Float): Modifier = this.then(
    Modifier.layoutFraction(fraction)
)

private fun Modifier.layoutFraction(fraction: Float): Modifier =
    this.layout { measurable, constraints ->
        val side = (min(constraints.maxWidth, constraints.maxHeight) * fraction).toInt().coerceAtLeast(0)
        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(side, side))
        layout(side, side) { placeable.place(0, 0) }
    }
