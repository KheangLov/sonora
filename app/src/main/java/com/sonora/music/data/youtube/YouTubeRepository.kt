package com.sonora.music.data.youtube

import android.net.Uri
import com.sonora.music.data.filter.ContentFilter
import com.sonora.music.data.model.HomeSection
import com.sonora.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class YouTubeRepository {

    data class ResolvedAudio(
        val url: String,
        val contentLength: Long,
        val suffix: String,
        val expiresAt: Long,
    )

    private val yt get() = ServiceList.YouTube
    private val audioCache = ConcurrentHashMap<String, ResolvedAudio>()
    private val relatedCache = ConcurrentHashMap<String, List<Song>>()
    private val radioCache = ConcurrentHashMap<String, Pair<Long, List<Song>>>()
    private val collectionCache = ConcurrentHashMap<String, Pair<Long, List<Song>>>()
    @Volatile private var homeCache: Pair<Long, List<HomeSection>>? = null

    // ---------------------------------------------------------------- search

    /** Paging state for one search: YouTube Music songs + regular YouTube videos, side by side. */
    class SearchSession internal constructor(
        val query: String,
        internal val songsHandler: SearchQueryHandler,
        internal val videosHandler: SearchQueryHandler,
    ) {
        internal var songsPage: Page? = null
        internal var videosPage: Page? = null
        internal val seenIds = HashSet<String>()
        internal val seenKeys = HashSet<String>()
        internal var offset = 0
        val hasMore: Boolean get() = Page.isValid(songsPage) || Page.isValid(videosPage)
    }

    data class SearchResult(
        val session: SearchSession,
        val songs: List<Song>,
        /** YouTube auto-corrected the spelling: "Showing results for …" */
        val correctedTo: String?,
        /** YouTube suggests a better spelling: "Did you mean …?" */
        val didYouMean: String?,
        /** The query itself is on the block list (Thai content). */
        val blocked: Boolean = false,
    )

    suspend fun search(query: String): List<Song> = startSearch(query).songs

    suspend fun startSearch(query: String): SearchResult = withContext(Dispatchers.IO) {
        val session = SearchSession(
            query,
            yt.searchQHFactory.fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), ""),
            yt.searchQHFactory.fromQuery(query, listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), ""),
        )
        if (ContentFilter.blocksQuery(query)) {
            return@withContext SearchResult(session, emptyList(), correctedTo = null, didYouMean = null, blocked = true)
        }
        val (songsInfo, videosInfo) = coroutineScope {
            val s = async { runCatching { SearchInfo.getInfo(yt, session.songsHandler) }.getOrNull() }
            val v = async { runCatching { SearchInfo.getInfo(yt, session.videosHandler) }.getOrNull() }
            s.await() to v.await()
        }
        if (songsInfo == null && videosInfo == null) throw IOException("Search failed")

        session.songsPage = songsInfo?.nextPage
        session.videosPage = videosInfo?.nextPage
        val songs = rankAndAppend(
            session,
            songsInfo?.relatedItems.orEmpty().filterIsInstance<StreamInfoItem>(),
            videosInfo?.relatedItems.orEmpty().filterIsInstance<StreamInfoItem>(),
        )

        val info = videosInfo ?: songsInfo
        val suggestion = info?.searchSuggestion
            ?.takeIf { it.isNotBlank() && !it.equals(query, ignoreCase = true) && !ContentFilter.blocksQuery(it) }
        SearchResult(
            session = session,
            songs = songs,
            correctedTo = suggestion?.takeIf { info?.isCorrectedSearch == true },
            didYouMean = suggestion?.takeIf { info?.isCorrectedSearch != true },
        )
    }

    /** Next page from both sources, ranked, without repeating anything already shown. */
    suspend fun loadMore(session: SearchSession): List<Song> = withContext(Dispatchers.IO) {
        val (songItems, videoItems) = coroutineScope {
            val s = async { fetchPage(session.songsHandler, session.songsPage) }
            val v = async { fetchPage(session.videosHandler, session.videosPage) }
            s.await() to v.await()
        }
        session.songsPage = songItems?.nextPage
        session.videosPage = videoItems?.nextPage
        if (songItems == null && videoItems == null) throw IOException("Couldn't load more")
        rankAndAppend(
            session,
            songItems?.items.orEmpty().filterIsInstance<StreamInfoItem>(),
            videoItems?.items.orEmpty().filterIsInstance<StreamInfoItem>(),
        )
    }

    private fun fetchPage(handler: SearchQueryHandler, page: Page?): ListExtractor.InfoItemsPage<InfoItem>? {
        if (!Page.isValid(page)) return null
        return runCatching { SearchInfo.getMoreItems(yt, handler, page) }.getOrNull()
    }

    private fun rankAndAppend(
        session: SearchSession,
        songItems: List<StreamInfoItem>,
        videoItems: List<StreamInfoItem>,
    ): List<Song> {
        val ranker = SearchRanker(session.query)
        val scored = buildList {
            songItems.forEachIndexed { i, item -> add(ranker.score(item, i + session.offset, isMusicSong = true) to item) }
            videoItems.forEachIndexed { i, item -> add(ranker.score(item, i + session.offset, isMusicSong = false) to item) }
        }
        session.offset += maxOf(songItems.size, videoItems.size)
        return scored
            .filter { it.first > SearchRanker.MIN_SCORE }
            .sortedByDescending { it.first }
            .mapNotNull { (_, item) -> item.toSongOrNull() }
            .filterNot(ContentFilter::blocks)
            .filter { song ->
                // Drop exact repeats and the same track re-uploaded under the same title/artist.
                session.seenIds.add(song.id) && session.seenKeys.add(SearchRanker.dedupeKey(song))
            }
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        if (ContentFilter.blocksQuery(query)) return@withContext emptyList()
        yt.suggestionExtractor.suggestionList(query).filterNot(ContentFilter::blocksQuery).take(8)
    }

    // ---------------------------------------------------------------- streams

    /**
     * Resolves a playable audio URL. Blocking — call from a background thread
     * (ExoPlayer loader thread or Dispatchers.IO).
     */
    fun resolveAudio(id: String, forceFresh: Boolean = false): ResolvedAudio {
        if (!forceFresh) {
            audioCache[id]?.takeIf { it.expiresAt > System.currentTimeMillis() + 60_000 }?.let { return it }
        }
        val info = StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$id")
        val stream = info.audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.score() }
            ?: throw IOException("No audio stream available for $id")

        val url = stream.content
        val uri = Uri.parse(url)
        val resolved = ResolvedAudio(
            url = url,
            contentLength = uri.getQueryParameter("clen")?.toLongOrNull() ?: -1L,
            suffix = stream.format?.suffix ?: "m4a",
            expiresAt = uri.getQueryParameter("expire")?.toLongOrNull()?.times(1000)
                ?: (System.currentTimeMillis() + 5 * 60 * 60 * 1000L),
        )
        audioCache[id] = resolved
        relatedCache[id] = info.relatedItems.filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toSongOrNull() }
            .distinctBy { it.id }
        return resolved
    }

    fun invalidate(id: String) {
        audioCache.remove(id)
    }

    private fun AudioStream.score(): Int {
        val br = if (averageBitrate > 0) averageBitrate else bitrate
        return br.coerceAtLeast(0)
    }

    /** "Radio" — songs YouTube considers related. Powers autoplay. */
    suspend fun related(id: String): List<Song> = withContext(Dispatchers.IO) {
        val list = relatedCache[id] ?: run {
            resolveAudio(id)
            relatedCache[id].orEmpty()
        }
        ContentFilter.filterSongs(list)
    }

    /**
     * YouTube Music's radio for a song (music only, personalised when signed in), falling back to
     * YouTube's "related" videos. Cached for 30 minutes. The raw material for [com.sonora.music.data.recs.Recommender].
     */
    suspend fun radio(id: String): List<Song> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        radioCache[id]?.takeIf { now - it.first < 30 * 60 * 1000L }?.let { return@withContext it.second }
        val list = runCatching { com.sonora.music.AppGraph.ytMusic.radio(id) }.getOrDefault(emptyList())
            .ifEmpty { runCatching { related(id) }.getOrDefault(emptyList()) }
            .let(ContentFilter::filterSongs)
        if (list.isNotEmpty()) radioCache[id] = now to list
        list
    }

    // ---------------------------------------------------------------- collections

    /**
     * Songs of a YouTube Music playlist / album / mix, or of a mix Sonora made ("sonora:mix:…").
     * Cached for 20 minutes so a card you saw on Home opens instantly. Throws on network errors.
     */
    suspend fun collectionSongs(collection: YtCollection, force: Boolean = false): List<Song> = withContext(Dispatchers.IO) {
        if (collection.id.startsWith(com.sonora.music.data.recs.Recommender.MIX_PREFIX)) {
            return@withContext com.sonora.music.data.recs.Recommender.mixSongs(collection.id)
        }
        val now = System.currentTimeMillis()
        if (!force) {
            collectionCache[collection.id]?.takeIf { now - it.first < 20 * 60 * 1000L }?.let { return@withContext it.second }
        }
        val songs = com.sonora.music.AppGraph.ytMusic.collectionSongs(collection)
        collectionCache[collection.id] = now to songs
        songs
    }

    private fun isPlaylistLike(c: YtCollection): Boolean =
        c.isQueue || c.id.startsWith("VL") || c.id.startsWith("RD") || c.id.startsWith("PL") || c.id.startsWith("OLAK")

    /**
     * Opens every playlist / mix card on a home feed ahead of time and removes the ones that turn
     * out to have no songs, then drops any shelf left with nothing in it. Cards that fail to load
     * (a network hiccup) stay, since they may well work when tapped. Results are cached, so opening
     * a card afterwards is instant.
     */
    suspend fun withoutEmptyCollections(sections: List<HomeSection>): List<HomeSection> = coroutineScope {
        val gate = Semaphore(6)
        val toCheck = sections.flatMap { it.collections }.filter(::isPlaylistLike).distinctBy { it.id }
        val empty = toCheck.map { c ->
            async {
                gate.withPermit {
                    val songs = runCatching { collectionSongs(c) }.getOrNull()
                    c.id.takeIf { songs != null && ContentFilter.filterSongs(songs).isEmpty() }
                }
            }
        }.awaitAll().filterNotNull().toHashSet()
        if (empty.isEmpty()) return@coroutineScope sections
        val cleaned = sections.mapNotNull { section ->
            val kept = section.collections.filterNot { it.id in empty }
            section.copy(collections = kept).takeIf { it.songs.isNotEmpty() || it.collections.isNotEmpty() }
        }
        homeCache?.let { (ts, data) -> if (data === sections) homeCache = ts to cleaned }
        cleaned
    }

    // ---------------------------------------------------------------- home feed

    private class Spec(val title: String, val subtitle: String?, val load: suspend () -> List<Song>)

    fun clearHomeCache() {
        homeCache = null
    }

    suspend fun home(seed: Song?, force: Boolean = false): List<HomeSection> {
        homeCache?.let { (ts, data) ->
            if (!force && System.currentTimeMillis() - ts < 30 * 60 * 1000L && data.isNotEmpty()) return data
        }
        // Signed in: your personal YouTube Music home (Quick picks, Listen again, Mixed for you…)
        if (com.sonora.music.AppGraph.account.state.value != null) {
            val personal = runCatching { withContext(Dispatchers.IO) { com.sonora.music.AppGraph.ytMusic.home() } }
                .getOrNull()
                .orEmpty()
                .let(ContentFilter::filterSections)
            if (personal.isNotEmpty()) {
                homeCache = System.currentTimeMillis() to personal
                return personal
            }
        }
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val cambodia = TimeZone.getDefault().id == "Asia/Phnom_Penh" || Locale.getDefault().country == "KH"

        val specs = buildList {
            add(Spec("Quick picks", if (seed != null) "Picked for your taste" else "Start listening") {
                com.sonora.music.data.recs.Recommender.quickPicks()
                    ?: seed?.let { radio(it.id) }?.takeIf { it.isNotEmpty() }
                    ?: search("top hits this week")
            })
            add(Spec("Trending now", "What everyone's playing") { search("trending songs $year") })
            if (cambodia) add(Spec("Khmer hits", "Fresh from Cambodia") { search("khmer new songs $year") })
            add(Spec("Viral right now", null) { search("viral songs $year") })
            add(Spec("Chill vibes", "Slow down for a bit") { search("chill vibes songs") })
            add(Spec("Feel-good pop", null) { search("feel good pop hits") })
            add(Spec("Hip-hop heat", null) { search("hip hop hits $year") })
            add(Spec("Throwback", "Hits you still know every word to") { search("2010s throwback hits") })
        }

        val sections = coroutineScope {
            specs.map { spec ->
                async {
                    runCatching { spec.load() }.getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                        ?.let { HomeSection(spec.title, spec.subtitle, it.take(20)) }
                }
            }.awaitAll().filterNotNull()
        }
        if (sections.isNotEmpty()) homeCache = System.currentTimeMillis() to sections
        return sections
    }

    // ---------------------------------------------------------------- mapping

    private fun StreamInfoItem.toSongOrNull(): Song? {
        val id = runCatching { yt.streamLHFactory.getId(url) }.getOrNull() ?: return null
        return Song(
            id = id,
            title = name.orEmpty(),
            artist = uploaderName.orEmpty().removeSuffix(" - Topic"),
            thumbnail = bestThumbnail(thumbnails, id),
            durationSec = duration.coerceAtLeast(0),
        )
    }

    private fun bestThumbnail(images: List<Image>, id: String): String {
        val best = images.maxByOrNull { it.width.toLong() * it.height.toLong() }?.url
            ?: return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        // YouTube Music art is served at tiny sizes by default — request a crisp one.
        return if ("googleusercontent.com" in best || "ggpht.com" in best) {
            best.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
        } else best
    }
}
