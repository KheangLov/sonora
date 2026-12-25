@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.sonora.music.ui.player

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape

/**
 * Lets the mini player's artwork fly into the full player (and back) as one continuous object.
 * Null when motion is off, then the player just appears.
 */
@Stable
class SharedArt(
    val transition: SharedTransitionScope,
    val visibility: AnimatedVisibilityScope,
)

@Composable
fun Modifier.sharedArtwork(shared: SharedArt?, songId: String, shape: Shape): Modifier {
    if (shared == null) return this
    return with(shared.transition) {
        this@sharedArtwork.sharedElement(
            rememberSharedContentState(key = "artwork-$songId"),
            animatedVisibilityScope = shared.visibility,
            boundsTransform = { _, _ ->
                spring(dampingRatio = 0.82f, stiffness = 340f, visibilityThreshold = Rect.VisibilityThreshold)
            },
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    }
}
