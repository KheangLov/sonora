package com.sonora.music.playback

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.session.SessionCommand
import android.os.Bundle
import com.sonora.music.AppGraph
import com.sonora.music.data.filter.ContentFilter
import com.sonora.music.data.model.Song
import com.sonora.music.data.recs.Recommender
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import com.sonora.music.data.db.toSong

@Immutable
data class PlayerState(
    val current: Song? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val queue: List<Song> = emptyList(),
    val index: Int = 0,
    val hasNext: Boolean = false,
    val hasPrevious: Boolean = false,
)

/** UI-facing wrapper around a MediaController bound to [PlaybackService]. Main thread only. */
class PlayerConnection(private val context: Context) {

    private val scope = MainScope()
    private var controller: MediaController? = null
    private var connecting = false
    private val pending = ArrayDeque<(MediaController) -> Unit>()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _sleepAt = MutableStateFlow<Long?>(null)
    val sleepAt: StateFlow<Long?> = _sleepAt.asStateFlow()
    private var sleepJob: Job? = null

    /** Sleep timer set to "End of this song". */
    private val _sleepAtEndOfSong = MutableStateFlow(false)
    val sleepAtEndOfSong: StateFlow<Boolean> = _sleepAtEndOfSong.asStateFlow()

    private var cachedQueue: List<Song> = emptyList()
    private var errorStreak = 0
    private var extending = false

    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            connecting = false
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            sync(rebuildQueue = true)
            while (pending.isNotEmpty()) pending.removeFirst().invoke(c)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else {
            pending.addLast(block)
            connect()
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            sync(rebuildQueue = events.contains(Player.EVENT_TIMELINE_CHANGED))
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            errorStreak = 0
            // AUTO = the next song started by itself; REPEAT = the same song started over (Repeat one).
            if (_sleepAtEndOfSong.value &&
                (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            ) {
                _sleepAtEndOfSong.value = false
                sleepJob?.cancel()
                controller?.run {
                    pause()
                    seekTo(0L)
                    volume = 1f
                }
                _messages.tryEmit("Sleep timer: paused at the end of the song")
            }
            // Never play a song you disliked, even if it was already sitting in the queue.
            val c = controller
            if (c != null && mediaItem != null && ContentFilter.isDisliked(mediaItem.mediaId) && c.hasNextMediaItem()) {
                c.seekToNextMediaItem()
                return
            }
            maybeExtendQueue()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // The queue ran out before the song ended: nothing left for the timer to do.
            if (playbackState == Player.STATE_ENDED && _sleepAtEndOfSong.value) {
                _sleepAtEndOfSong.value = false
                sleepJob?.cancel()
                controller?.volume = 1f
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            errorStreak++
            if (errorStreak == 1 && !isOffline()) {
                // Usually an expired stream URL — one silent retry fetches a fresh one.
                c.prepare()
                c.play()
                return
            }
            _messages.tryEmit(
                if (isOffline()) "You're offline — downloaded songs still play"
                else "Couldn't play this song, skipping"
            )
            if (c.hasNextMediaItem() && errorStreak < 6) {
                c.seekToNextMediaItem()
                c.prepare()
                c.play()
            }
        }
    }

    private fun sync(rebuildQueue: Boolean) {
        val c = controller ?: return
        if (rebuildQueue || cachedQueue.size != c.mediaItemCount) {
            cachedQueue = List(c.mediaItemCount) { c.getMediaItemAt(it).toSong() }
        }
        _state.value = PlayerState(
            current = c.currentMediaItem?.toSong(),
            isPlaying = c.isPlaying,
            isBuffering = c.playbackState == Player.STATE_BUFFERING,
            durationMs = c.duration.let { if (it == C.TIME_UNSET || it < 0) 0L else it },
            shuffle = c.shuffleModeEnabled,
            repeatMode = c.repeatMode,
            queue = cachedQueue,
            index = c.currentMediaItemIndex,
            hasNext = c.hasNextMediaItem(),
            hasPrevious = c.hasPreviousMediaItem(),
        )
    }

    // ------------------------------------------------------------ commands

    fun play(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) = withController { c ->
        if (songs.isEmpty()) return@withController
        c.shuffleModeEnabled = shuffle
        val start = if (shuffle) songs.indices.random() else startIndex.coerceIn(songs.indices)
        c.setMediaItems(songs.map { it.toMediaItem() }, start, 0L)
        c.prepare()
        c.play()
    }

    /** Play one song, then keep going with songs picked for your taste (Spotify-style autoplay). */
    fun playRadio(song: Song) {
        play(listOf(song))
        scope.launch {
            val next = fetchUpNext(song, listOf(song), count = 20)
            withController { c ->
                if (c.currentMediaItem?.mediaId == song.id) appendUnique(c, next)
            }
        }
    }

    fun startRadioFrom(song: Song) = playRadio(song)

    /** Shuffles your liked songs (launcher shortcut). False when you haven't liked anything yet. */
    suspend fun shuffleLiked(): Boolean {
        val songs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            AppGraph.db.songDao().observeLiked().first()
        }.map { it.toSong() }
        if (songs.isEmpty()) return false
        play(songs, shuffle = true)
        return true
    }

    /** Continues the last song (launcher shortcut, tile). Does nothing if it's already playing. */
    fun resume() = withController { c ->
        if (!c.isPlaying && c.mediaItemCount > 0) {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    fun playNext(song: Song) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song))
        else c.addMediaItem(c.currentMediaItemIndex + 1, song.toMediaItem())
    }

    fun addToQueue(song: Song) = withController { c ->
        if (c.mediaItemCount == 0) play(listOf(song)) else c.addMediaItem(song.toMediaItem())
    }

    fun togglePlay() = withController { c ->
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition()
            c.play()
        }
    }

    /** Hide this song everywhere, drop it from the queue and skip it if it's playing. */
    fun dislike(song: Song) {
        AppGraph.scope.launch { AppGraph.library.setDisliked(song, true) }
        withController { c ->
            val currentIndex = c.currentMediaItemIndex
            for (i in c.mediaItemCount - 1 downTo 0) {
                if (i != currentIndex && c.getMediaItemAt(i).mediaId == song.id) c.removeMediaItem(i)
            }
            if (c.currentMediaItem?.mediaId == song.id) {
                if (c.hasNextMediaItem()) c.seekToNextMediaItem() else c.pause()
            }
        }
    }

    fun undislike(song: Song) {
        AppGraph.scope.launch { AppGraph.library.setDisliked(song, false) }
    }

    fun next() = withController { it.seekToNext() }
    fun previous() = withController { it.seekToPrevious() }
    fun seekTo(positionMs: Long) = withController { it.seekTo(positionMs) }
    fun skipTo(index: Int) = withController {
        it.seekToDefaultPosition(index)
        it.play()
    }
    fun removeAt(index: Int) = withController { it.removeMediaItem(index) }

    /** Moves a queued song, e.g. from the queue's up / down buttons. */
    fun moveItem(from: Int, to: Int) = withController { c ->
        if (from in 0 until c.mediaItemCount && to in 0 until c.mediaItemCount && from != to) c.moveMediaItem(from, to)
    }

    /** Removes everything after the song that's playing. Autoplay refills it when the song ends. */
    fun clearUpNext() = withController { c ->
        val from = c.currentMediaItemIndex + 1
        if (from < c.mediaItemCount) c.removeMediaItems(from, c.mediaItemCount)
    }
    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = withController {
        it.repeatMode = when (it.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** Routed through the session so it also works from the widget when the UI isn't open. */
    fun toggleLikeCurrent() = withController {
        it.sendCustomCommand(SessionCommand(PlaybackService.ACTION_LIKE, Bundle.EMPTY), Bundle.EMPTY)
    }

    fun position(): Long = controller?.currentPosition ?: 0L

    /** Pause when the current song ends, fading out over its last seconds. */
    fun setSleepTimerEndOfSong() {
        cancelSleep()
        _sleepAtEndOfSong.value = true
        sleepJob = scope.launch {
            while (_sleepAtEndOfSong.value) {
                val c = controller
                if (c != null && c.isPlaying && c.duration > 0 && c.duration != C.TIME_UNSET) {
                    val left = c.duration - c.currentPosition
                    c.volume = if (left < END_FADE_MS) (left.toFloat() / END_FADE_MS).coerceIn(0.05f, 1f) else 1f
                }
                delay(250)
            }
        }
    }

    /** Pause after [minutes], fading out gently over the last [FADE_MS] instead of a hard stop. */
    fun setSleepTimer(minutes: Int) {
        cancelSleep()
        if (minutes <= 0) return
        val delayMs = minutes * 60_000L
        _sleepAt.value = System.currentTimeMillis() + delayMs
        sleepJob = scope.launch {
            try {
                delay((delayMs - FADE_MS).coerceAtLeast(0))
                val steps = 40
                for (i in 1..steps) {
                    controller?.volume = 1f - i.toFloat() / steps
                    delay(FADE_MS / steps)
                }
                controller?.pause()
                _sleepAt.value = null
                _messages.tryEmit("Sleep timer: music paused")
            } finally {
                controller?.volume = 1f
            }
        }
    }

    private fun cancelSleep() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepAt.value = null
        _sleepAtEndOfSong.value = false
        controller?.volume = 1f
    }

    // ------------------------------------------------------------ autoplay

    private suspend fun fetchUpNext(seed: Song, queue: List<Song>, count: Int = 15): List<Song> =
        runCatching { Recommender.upNext(seed, queue, count) }.getOrDefault(emptyList())
            .ifEmpty { runCatching { AppGraph.youtube.related(seed.id) }.getOrDefault(emptyList()) }

    private fun appendUnique(c: MediaController, songs: List<Song>) {
        val existing = HashSet<String>()
        for (i in 0 until c.mediaItemCount) existing += c.getMediaItemAt(i).mediaId
        val toAdd = songs.filter { !ContentFilter.blocks(it) && existing.add(it.id) }
        if (toAdd.isNotEmpty()) c.addMediaItems(toAdd.map { it.toMediaItem() })
    }

    private fun maybeExtendQueue() {
        val c = controller ?: return
        if (extending || c.repeatMode != Player.REPEAT_MODE_OFF) return
        if (c.mediaItemCount - c.currentMediaItemIndex > 3) return
        val seed = c.currentMediaItem?.toSong() ?: return
        val queue = List(c.mediaItemCount) { c.getMediaItemAt(it).toSong() }
        extending = true
        scope.launch {
            try {
                val next = fetchUpNext(seed, queue)
                controller?.let { appendUnique(it, next) }
            } finally {
                extending = false
            }
        }
    }

    private companion object {
        const val FADE_MS = 30_000L
        const val END_FADE_MS = 6_000L
    }

    private fun isOffline(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
