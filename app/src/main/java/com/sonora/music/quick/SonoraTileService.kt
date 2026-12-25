package com.sonora.music.quick

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.sonora.music.AppGraph
import com.sonora.music.R
import com.sonora.music.playback.PlayerState
import com.sonora.music.playback.QueueStore
import com.sonora.music.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile: shows the song and plays / pauses with one tap from the notification
 * shade. Long-press opens the player. Only listens while the shade is open, so it costs nothing
 * the rest of the time.
 */
class SonoraTileService : TileService() {

    private val scope = MainScope()
    private var job: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        AppGraph.player.connect()
        job?.cancel()
        job = scope.launch { AppGraph.player.state.collect(::render) }
    }

    override fun onStopListening() {
        job?.cancel()
        job = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val state = AppGraph.player.state.value
        val canResume = state.current != null || QueueStore.load(this) != null
        if (canResume) {
            AppGraph.player.togglePlay()
        } else {
            // Nothing to play yet: open Sonora instead.
            openApp()
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private fun render(state: PlayerState) {
        val tile = qsTile ?: return
        val song = state.current
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.label = song?.title ?: "Sonora"
        tile.state = if (state.isPlaying) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                song == null -> "Tap to play"
                state.isPlaying -> song.artist.ifBlank { "Playing" }
                else -> "Paused"
            }
        }
        tile.contentDescription = when {
            song == null -> "Sonora, tap to play"
            state.isPlaying -> "Pause ${song.title}"
            else -> "Play ${song.title}"
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
