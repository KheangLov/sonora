package com.sonora.music.ui.components

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext

/**
 * Frosted glass, the way iOS does it: whatever scrolls under a bar shows through it, blurred.
 *
 * The screen content is recorded once into a [GraphicsLayer] (it is drawn exactly as before, so
 * this costs almost nothing), and a glass surface draws that same layer again, shifted to its own
 * spot and blurred on the GPU with a RenderEffect. Because a layer only holds a reference to the
 * content's display list, scrolling updates the glass without redrawing the bar.
 *
 * Blur needs Android 12 (API 31). Older phones, and phones Android itself calls low on memory,
 * get [Backdrop.enabled] false and a cheap see-through tint instead.
 */
@Stable
class Backdrop internal constructor(internal val layer: GraphicsLayer?) {
    val enabled: Boolean get() = layer != null

    /** Where the recorded content sits on screen. */
    internal var sourceInRoot by mutableStateOf(Offset.Zero)
}

/** True where real blur is worth it: Android 12+ and not a low-memory phone. */
fun glassBlurSupported(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    return am?.isLowRamDevice != true
}

@Composable
fun rememberBackdrop(): Backdrop {
    val context = LocalContext.current
    val supported = remember { glassBlurSupported(context) }
    val layer = if (supported) rememberGraphicsLayer() else null
    return remember(layer) { Backdrop(layer) }
}

/** Marks the content that glass surfaces show through. Draws it unchanged. */
fun Modifier.backdropSource(backdrop: Backdrop): Modifier {
    val layer = backdrop.layer ?: return this
    return this
        .onGloballyPositioned { backdrop.sourceInRoot = it.positionInRoot() }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
}

/**
 * Holds the second layer a glass surface blurs into. Create it with [rememberGlass], put
 * [glassSurface] on the surface and call [drawGlassBackdrop] from its draw block (after its clip).
 */
@Stable
class Glass internal constructor(
    internal val backdrop: Backdrop,
    internal val blurLayer: GraphicsLayer?,
) {
    internal var surfaceInRoot by mutableStateOf(Offset.Zero)

    val enabled: Boolean get() = backdrop.enabled && blurLayer != null
}

/** Tells [glass] where this surface is, so the content behind it lines up. */
fun Modifier.glassSurface(glass: Glass): Modifier =
    if (!glass.enabled) this else onGloballyPositioned { glass.surfaceInRoot = it.positionInRoot() }

/** Draws the blurred content under this surface. Does nothing without blur support. */
fun DrawScope.drawGlassBackdrop(glass: Glass, radiusPx: Float) {
    val source = glass.backdrop.layer ?: return
    val blur = glass.blurLayer ?: return
    blur.renderEffect = BlurEffect(radiusPx, radiusPx, TileMode.Clamp)
    val dx = glass.backdrop.sourceInRoot.x - glass.surfaceInRoot.x
    val dy = glass.backdrop.sourceInRoot.y - glass.surfaceInRoot.y
    blur.record {
        translate(dx, dy) { drawLayer(source) }
    }
    drawLayer(blur)
}

@Composable
fun rememberGlass(backdrop: Backdrop): Glass {
    val layer = if (backdrop.enabled) rememberGraphicsLayer() else null
    return remember(backdrop, layer) { Glass(backdrop, layer) }
}
