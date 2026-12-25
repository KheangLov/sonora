package com.sonora.music.playback

import android.content.Context
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.sonora.music.AppGraph
import com.sonora.music.data.db.toSong
import com.sonora.music.data.offline.AutoCache
import com.sonora.music.data.offline.Connectivity
import com.sonora.music.data.offline.OfflineIndex
import com.sonora.music.data.offline.OfflinePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The player's offline smarts:
 *  - finishes saving a song you listened to for 30 s or more, even if you skipped away
 *  - on Wi-Fi, saves the next two songs in the queue ahead of time
 *  - offline, skips songs that aren't saved instead of stopping with an error
 *  - offline, keeps the music going with your saved songs when the queue runs out
 *  - picks up again by itself when the internet comes back
 * Everything here runs on the player's (main) thread unless it hops to [Dispatchers.IO].
 */
object OfflinePlayback {
    private const val FINISH_AFTER_MS = 30_000L
    private const val PRE_SAVE_DELAY_MS = 20_000L
    private const val PRE_SAVE_COUNT = 2
    private const val OFFLINE_TOP_UP = 25

    fun attach(context: Context, player: ExoPlayer, scope: CoroutineScope) {
        val appContext = context.applicationContext
        var preSaveJob: Job? = null
        var toppingUp = false
        var lastToastAt = 0L

        fun schedulePreSave() {
            preSaveJob?.cancel()
            preSaveJob = scope.launch {
                delay(PRE_SAVE_DELAY_MS) // let the current song buffer first
                val s = OfflinePrefs.current
                val net = Connectivity.state.value
                if (!s.saveWhilePlaying || !s.preSaveUpNext || !net.online || !net.unmetered) return@launch
                upcomingIds(player, PRE_SAVE_COUNT).forEach { AutoCache.request(it, unmeteredOnly = true) }
            }
        }

        fun tellOffline(message: String) {
            val now = System.currentTimeMillis()
            if (now - lastToastAt < 15_000) return
            lastToastAt = now
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }

        /** Offline and the queue is about to end: add saved songs so the music keeps going. */
        fun topUpIfNeeded() {
            if (Connectivity.online || toppingUp) return
            if (player.repeatMode != Player.REPEAT_MODE_OFF || player.hasNextMediaItem()) return
            toppingUp = true
            scope.launch {
                try {
                    val inQueue = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toSet()
                    val saved = OfflineIndex.savedSongs().filter { it.id !in inQueue }.shuffled().take(OFFLINE_TOP_UP)
                    if (saved.isNotEmpty() && !Connectivity.online) {
                        player.addMediaItems(saved.map { it.toSong().toMediaItem() })
                    }
                } finally {
                    toppingUp = false
                }
            }
        }

        player.addListener(object : Player.Listener {
            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                val old = oldPosition.mediaItem ?: return
                if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex) return
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION || oldPosition.positionMs >= FINISH_AFTER_MS) {
                    finishSaving(old.mediaId)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                OfflineIndex.pinnedKey = mediaItem?.mediaId
                if (mediaItem == null) return
                if (!Connectivity.online && !OfflineIndex.isAvailable(mediaItem.mediaId)) {
                    if (!skipToSaved(player)) tellOffline("You're offline. This song isn't saved on your phone yet.")
                    return
                }
                topUpIfNeeded()
                schedulePreSave()
            }

            override fun onPlayerError(error: PlaybackException) {
                val networkError = error.errorCode in 2000..2999
                if (!networkError && Connectivity.online) return
                if (!skipToSaved(player)) {
                    if (!Connectivity.online) tellOffline("You're offline. Songs you've saved still play.")
                }
            }
        })

        // Back online: retry a song that failed for lack of internet, and resume pre-saving.
        scope.launch {
            Connectivity.state.map { it.online }.distinctUntilChanged().drop(1).collect { online ->
                if (online) {
                    if (player.playerError != null) player.prepare()
                    schedulePreSave()
                } else {
                    topUpIfNeeded()
                }
            }
        }
    }

    /** Saves the rest of a song you listened to a good part of. */
    private fun finishSaving(id: String) {
        AppGraph.scope.launch {
            val s = OfflinePrefs.current
            val net = Connectivity.state.value
            if (!s.saveWhilePlaying || !net.online) return@launch
            if (OfflineIndex.isAvailable(id)) return@launch
            // On mobile data, only finish songs that are already at least half saved.
            if (net.unmetered || OfflineIndex.savedFraction(id) >= 0.5f) {
                AutoCache.request(id, unmeteredOnly = false)
            }
        }
    }

    /** Jumps to the next song that plays offline. False if there's none. */
    private fun skipToSaved(player: Player): Boolean {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return false
        val repeat = if (player.repeatMode == Player.REPEAT_MODE_OFF) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
        val start = player.currentMediaItemIndex
        var index = start
        repeat(timeline.windowCount) {
            index = timeline.getNextWindowIndex(index, repeat, player.shuffleModeEnabled)
            if (index == C.INDEX_UNSET || index == start) return false
            if (OfflineIndex.isAvailable(player.getMediaItemAt(index).mediaId)) {
                player.seekToDefaultPosition(index)
                player.prepare()
                return true
            }
        }
        return false
    }

    private fun upcomingIds(player: Player, count: Int): List<String> {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return emptyList()
        val ids = ArrayList<String>(count)
        var index = player.currentMediaItemIndex
        while (ids.size < count) {
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (index == C.INDEX_UNSET) break
            ids += player.getMediaItemAt(index).mediaId
        }
        return ids
    }
}
