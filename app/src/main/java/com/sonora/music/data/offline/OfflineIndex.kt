package com.sonora.music.data.offline

import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import com.sonora.music.AppGraph
import com.sonora.music.data.db.SongEntity
import com.sonora.music.data.download.Downloads
import com.sonora.music.data.youtube.YouTubeRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

/** Which songs play without internet: downloaded files, plus songs fully saved while playing. */
object OfflineIndex {

    data class Status(
        val online: Boolean = true,
        val cached: Set<String> = emptySet(),
        val downloaded: Set<String> = emptySet(),
    ) {
        fun isSaved(id: String) = id in downloaded || id in cached
        val savedCount: Int get() = (cached + downloaded).size
    }

    // Read by the cache evictor and the player, so plain volatile sets (no locks).
    @Volatile var downloadedIds: Set<String> = emptySet()
        private set
    /** Liked songs and songs in playlists kept offline: the last to leave the cache. */
    @Volatile var protectedIds: Set<String> = emptySet()
        private set
    /** The song that's playing: never evicted. */
    @Volatile var pinnedKey: String? = null

    private val cached = MutableStateFlow<Set<String>>(emptySet())
    private val downloaded = MutableStateFlow<Set<String>>(emptySet())
    private val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val status: StateFlow<Status> by lazy {
        combine(Connectivity.state, cached, downloaded) { net, c, d -> Status(net.online, c, d) }
            .stateIn(AppGraph.scope, SharingStarted.Eagerly, Status())
    }

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    fun start() {
        val scope = AppGraph.scope
        val songs = AppGraph.db.songDao()
        val playlists = AppGraph.db.playlistDao()
        scope.launch {
            songs.observeDownloadedIds().distinctUntilChanged().collect { ids ->
                val set = ids.toHashSet()
                downloadedIds = set
                downloaded.value = set
            }
        }
        scope.launch {
            val kept = OfflinePrefs.settings.map { it.keptPlaylists }.distinctUntilChanged()
                .flatMapLatest { ids -> if (ids.isEmpty()) flowOf(emptyList()) else playlists.observeSongIdsIn(ids.toList()) }
            combine(songs.observeLikedIds().distinctUntilChanged(), kept.distinctUntilChanged()) { liked, inKept -> (liked + inKept).toHashSet() }
                .collect { protectedIds = it }
        }
        scope.launch {
            refresh.onStart { emit(Unit) }.debounce(1_500).collect { refreshNow() }
        }
        AppGraph.cacheEvictor.onChange = { refresh.tryEmit(Unit) }
    }

    fun requestRefresh() {
        refresh.tryEmit(Unit)
    }

    private fun refreshNow() {
        val cache = runCatching { AppGraph.playerCache }.getOrNull() ?: return
        cached.value = cache.keys.filterTo(HashSet()) { isFullyCached(cache, it) }
    }

    fun isFullyCached(id: String): Boolean = isFullyCached(AppGraph.playerCache, id)

    private fun isFullyCached(cache: Cache, id: String): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        return length > 0 && cache.isCached(id, 0, length)
    }

    /** Share of the song saved so far, 0..1. */
    fun savedFraction(id: String): Float {
        val cache = AppGraph.playerCache
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        if (length <= 0) return 0f
        return cache.getCachedBytes(id, 0, length).toFloat() / length
    }

    /** True if [id] plays with no internet. Fast; safe on the player thread. */
    fun isAvailable(id: String): Boolean = id in downloadedIds || isFullyCached(id)

    /** Songs that play offline, most recently played first. */
    fun observeSavedSongs(): Flow<List<SongEntity>> =
        combine(AppGraph.db.songDao().observeOfflineCandidates(), status) { list, st ->
            list.filter { st.isSaved(it.id) }
        }

    suspend fun savedSongs(): List<SongEntity> = withContext(Dispatchers.IO) {
        AppGraph.db.songDao().offlineCandidates().filter { isAvailable(it.id) }
    }

    data class Storage(val downloadsBytes: Long, val cacheBytes: Long, val freeBytes: Long)

    suspend fun storage(): Storage = withContext(Dispatchers.IO) {
        val dir = Downloads.dir(AppGraph.app)
        Storage(
            downloadsBytes = dir.listFiles()?.sumOf { it.length() } ?: 0L,
            cacheBytes = AppGraph.playerCache.cacheSpace,
            freeBytes = AppGraph.app.filesDir.usableSpace,
        )
    }

    /** Removes every song saved while playing (downloads stay). */
    suspend fun clearCache() = withContext(Dispatchers.IO) {
        val cache = AppGraph.playerCache
        val pinned = pinnedKey
        cache.keys.toList().forEach { if (it != pinned) runCatching { cache.removeResource(it) } }
        refreshNow()
    }
}

/** Stream facts kept beside cached audio. */
object StreamMeta {
    /** File extension of the cached stream (webm / m4a), so a cached song can become a download. */
    const val KEY_EXT = "sonora_ext"

    /**
     * Records the stream's length before caching. If the cache holds bytes of a different stream
     * (another format or bitrate), those are dropped first: mixing them would corrupt the song.
     * Returns false (and changes nothing) when that would mean dropping the song now playing.
     */
    fun prepare(cache: Cache, id: String, audio: YouTubeRepository.ResolvedAudio, isPlayer: Boolean): Boolean {
        val known = ContentMetadata.getContentLength(cache.getContentMetadata(id))
        if (known > 0 && audio.contentLength > 0 && known != audio.contentLength) {
            if (!isPlayer && id == OfflineIndex.pinnedKey) return false
            cache.removeResource(id)
        }
        val mutations = ContentMetadataMutations()
        if (audio.contentLength > 0) ContentMetadataMutations.setContentLength(mutations, audio.contentLength)
        mutations.set(KEY_EXT, audio.suffix)
        cache.applyContentMetadataMutations(id, mutations)
        return true
    }

    fun extension(cache: Cache, id: String): String? =
        cache.getContentMetadata(id).get(KEY_EXT, null as String?)
}
