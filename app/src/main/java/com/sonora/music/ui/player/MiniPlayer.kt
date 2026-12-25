@file:OptIn(ExperimentalFoundationApi::class)

package com.sonora.music.ui.player

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sonora.music.AppGraph
import com.sonora.music.playback.PlayerState
import com.sonora.music.ui.components.Artwork

@Composable
fun MiniPlayer(state: PlayerState, onExpand: () -> Unit, modifier: Modifier = Modifier, shared: SharedArt? = null) {
    val song = state.current ?: return
    val conn = AppGraph.player
    val accent by rememberArtworkColor(song.thumbnail)
    val position = rememberPlaybackPosition(state.isPlaying, song.id)
    val duration = state.durationMs.takeIf { it > 0 } ?: (song.durationSec * 1000)
    var swipeX by remember { mutableFloatStateOf(0f) }
    val container = MaterialTheme.colorScheme.surfaceContainerLow
    val primary = MaterialTheme.colorScheme.primary

    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = swipeX * 0.5f }
            .shadow(12.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(lerp(accent, container, 0.62f))
            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
            .clickable(onClick = onExpand)
            .pointerInput(Unit) {
                val threshold = 80.dp.toPx()
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (swipeX < -threshold) conn.next() else if (swipeX > threshold) conn.previous()
                        swipeX = 0f
                    },
                    onDragCancel = { swipeX = 0f },
                    onHorizontalDrag = { change, amount ->
                        change.consume()
                        swipeX += amount
                    },
                )
            }
            // Swipe up to open the full player.
            .pointerInput(Unit) {
                val threshold = 40.dp.toPx()
                var dy = 0f
                detectVerticalDragGestures(
                    onDragStart = { dy = 0f },
                    onDragEnd = { if (dy < -threshold) onExpand() },
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        dy += amount
                    },
                )
            }
            // Progress line drawn in draw phase only — no recomposition per tick.
            .drawBehind {
                val p = if (duration > 0) (position.value.toFloat() / duration).coerceIn(0f, 1f) else 0f
                val h = 2.dp.toPx()
                drawRect(Color.White.copy(alpha = 0.18f), Offset(0f, size.height - h), Size(size.width, h))
                drawRect(primary, Offset(0f, size.height - h), Size(size.width * p, h))
            }
    ) {
        Row(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(song.thumbnail, Modifier.sharedArtwork(shared, song.id, RoundedCornerShape(8.dp)).size(42.dp), 8.dp, 140)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(),
                )
                Text(
                    song.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f),
                    maxLines = 1,
                )
            }
            IconButton(onClick = { conn.togglePlay() }) {
                PlayPauseGlyph(
                    state.isPlaying,
                    Color.White,
                    Modifier.size(26.dp).semantics { contentDescription = if (state.isPlaying) "Pause" else "Play" },
                )
            }
            IconButton(onClick = { conn.next() }, enabled = state.hasNext) {
                Icon(Icons.Rounded.SkipNext, "Next")
            }
        }
    }
}
