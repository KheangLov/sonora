package com.sonora.music.data.recs

import com.sonora.music.AppGraph
import com.sonora.music.data.db.SongEntity
import com.sonora.music.data.db.toSong
import com.sonora.music.data.filter.ContentFilter
import com.sonora.music.data.model.Song
import com.sonora.music.data.youtube.SearchRanker
import com.sonora.music.data.youtube.YtCollection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** One list of suggestions and how much we trust it (1 = the main radio). */
data class SuggestionSource(val songs: List<Song>, val weight: Double)

/** A mix Sonora built on the phone from your listening. Never empty: mixes under [Recommender.MIN_MIX_SONGS] are dropped. */
data class LocalMix(val collection: YtCollection, val songs: List<Song>)

/**
 * Ranks candidate songs against your [TasteProfile]. No Android or network code, so it's easy to test.
 *
 * A song's score adds up: its place in YouTube Music's radio, how much you like the artist, whether
 * it's in the language you usually play, the versions you go for (remix, acoustic…), how close it is
 * to your usual song length, and penalties for things you skip or just heard. Then a diversity pass
 * keeps the same artist from playing back to back or taking over the list.
 */
object TasteRanker {
    private const val HOUR = 60 * 60 * 1000L

    data class Scored(val song: Song, val score: Double)

    fun score(song: Song, sourceScore: Double, p: TasteProfile, random: Random): Double {
        var s = sourceScore
        s += 1.5 * p.artistAffinity(song.artist)
        if (!p.isEmpty && !p.knowsArtist(song.artist)) s += 0.15 // a little room for discovery
        s += 1.2 * (p.scriptAffinity(song) - 0.4).coerceIn(-0.4, 0.6)
        s += 0.7 * p.tagAffinity(song)
        s += TasteProfile.durationFit(song.durationSec, p.typicalDurationSec)
        p.signal(song.id)?.let { sig ->
            if (sig.liked) s += 0.35
            if (sig.skipCount >= 2 && !sig.liked) s -= 0.5 * min(sig.skipCount, 4)
        }
        when {
            p.playedWithin(song.id, 3 * HOUR) -> s -= 2.5
            p.playedWithin(song.id, 24 * HOUR) -> s -= 0.6
        }
        s += random.nextDouble() * 0.2 // keeps repeat visits fresh
        return s
    }

    /** Never suggest these, whatever else they have going for them. */
    fun isHardBlocked(song: Song, p: TasteProfile): Boolean =
        song.title.isBlank() ||
            ContentFilter.blocks(song) ||
            p.artistAffinity(song.artist) <= -0.7 ||
            song.durationSec > 15 * 60

    fun primaryArtist(song: Song): String =
        TasteProfile.artistKeys(song.artist).firstOrNull() ?: song.artist.lowercase()

    fun rank(
        sources: List<SuggestionSource>,
        profile: TasteProfile,
        excludeIds: Set<String>,
        excludeKeys: Set<String>,
        count: Int,
        maxPerArtist: Int = 2,
        seed: Long = System.nanoTime(),
    ): List<Song> {
        val random = Random(seed)
        // Merge sources. A song several radios agree on gets a small bonus.
        val merged = LinkedHashMap<String, Pair<Song, Double>>()
        for (src in sources) {
            val n = max(1, src.songs.size)
            src.songs.forEachIndexed { i, song ->
                val position = src.weight * (1.0 - i.toDouble() / n)
                val prev = merged[song.id]
                merged[song.id] = if (prev == null) song to position else prev.first to (max(prev.second, position) + 0.25)
            }
        }
        val seenKeys = HashSet(excludeKeys)
        val pool = merged.values
            .filter { (song, _) -> song.id !in excludeIds && !isHardBlocked(song, profile) }
            .map { (song, position) -> Scored(song, score(song, position, profile, random)) }
            .sortedByDescending { it.score }
            // The same track uploaded twice: keep only the better scored copy.
            .filter { seenKeys.add(SearchRanker.dedupeKey(it.song)) }
            .toMutableList()

        val artists = pool.associate { it.song.id to primaryArtist(it.song) }
        val picked = ArrayList<Song>(count)
        val perArtist = HashMap<String, Int>()
        var lastArtist: String? = null
        while (picked.size < count && pool.isNotEmpty()) {
            var bestIndex = -1
            var bestValue = Double.NEGATIVE_INFINITY
            for (i in pool.indices) {
                val artist = artists.getValue(pool[i].song.id)
                val already = perArtist[artist] ?: 0
                if (already >= maxPerArtist) continue
                val value = pool[i].score - 0.9 * already - (if (artist == lastArtist) 1.5 else 0.0)
                if (value > bestValue) {
                    bestValue = value
                    bestIndex = i
                }
            }
            if (bestIndex < 0) break
            val chosen = pool.removeAt(bestIndex).song
            val artist = artists.getValue(chosen.id)
            perArtist[artist] = (perArtist[artist] ?: 0) + 1
            lastArtist = artist
            picked += chosen
        }
        return picked
    }
}

/**
 * Suggestions that follow your taste: "Up next" for autoplay and radio, Quick picks on Home,
 * and the "Made for you" mixes. Built from YouTube Music's radio (music only, personalised when
 * signed in), re-ranked on the phone with [TasteRanker] using your likes, plays, skips and dislikes.
 */
object Recommender {
    const val MIN_MIX_SONGS = 8
    const val MIX_PREFIX = "sonora:mix:"

    private const val HOUR = 60 * 60 * 1000L
    private const val DAY = 24 * HOUR

    @Volatile private var profileCache: Pair<Long, TasteProfile>? = null
    @Volatile private var mixesCache: Pair<Long, List<LocalMix>>? = null
    private val mixes = ConcurrentHashMap<String, LocalMix>()
    private val mixLock = Mutex()

    suspend fun profile(force: Boolean = false): TasteProfile = withContext(Dispatchers.IO) {
        val cached = profileCache
        val now = System.currentTimeMillis()
        if (!force && cached != null && now - cached.first < 60_000) return@withContext cached.second
        val signals = runCatching { AppGraph.db.songDao().tasteSignals() }.getOrDefault(emptyList()).map { it.toSignal() }
        TasteProfile.build(signals, now).also { profileCache = now to it }
    }

    /** Call after a like / dislike so the next suggestion already knows. */
    fun invalidate() {
        profileCache = null
    }

    private suspend fun radio(id: String): List<Song> =
        runCatching { AppGraph.youtube.radio(id) }.getOrDefault(emptyList())

    /** The next [count] songs to play after [seed], skipping anything already in [queue]. */
    suspend fun upNext(seed: Song, queue: List<Song>, count: Int = 15): List<Song> = withContext(Dispatchers.Default) {
        val p = profile()
        val anchor = p.anchorFor(seed)
        val main = async { radio(seed.id) }
        val personal = anchor?.let { a -> async { radio(a.song.id).take(25) } }
        val sources = buildList {
            add(SuggestionSource(main.await(), 1.0))
            personal?.await()?.let { add(SuggestionSource(it, 0.6)) }
        }
        val excludeIds = queue.mapTo(HashSet()) { it.id }.apply { add(seed.id) }
        val excludeKeys = (queue.takeLast(200) + seed).mapTo(HashSet()) { SearchRanker.dedupeKey(it) }
        TasteRanker.rank(sources, p, excludeIds, excludeKeys, count, seed = seed.id.hashCode().toLong() xor System.currentTimeMillis())
    }

    /** Home's Quick picks: a blend of radios from what you've loved and played lately. Null until we know you. */
    suspend fun quickPicks(count: Int = 20): List<Song>? = withContext(Dispatchers.Default) {
        val p = profile()
        if (p.isEmpty) return@withContext null
        val seeds = seedsFrom(p, 4)
        val sources = seeds.mapIndexed { i, s -> async { SuggestionSource(radio(s.song.id), if (i == 0) 1.0 else 0.85) } }.awaitAll()
        val excludeIds = seeds.mapTo(HashSet()) { it.song.id }
        TasteRanker.rank(sources, p, excludeIds, emptySet(), count).takeIf { it.size >= 4 }
    }

    /** Most recent strong songs first, then all-time favourites. */
    private fun seedsFrom(p: TasteProfile, n: Int): List<ListenSignal> {
        val recent = p.anchors.sortedByDescending { it.lastPlayedAt }.take((n + 1) / 2)
        return (recent + p.anchors).distinctBy { it.song.id }.take(n)
    }

    fun cachedMix(id: String): LocalMix? = mixes[id]

    /** Songs of a local mix, rebuilding the mixes if this one was dropped from memory. */
    suspend fun mixSongs(id: String): List<Song> {
        mixes[id]?.let { return it.songs }
        madeForYou(force = true)
        return mixes[id]?.songs.orEmpty()
    }

    /** "Made for you": Your Mix, a mix for each favourite artist, Discover and On repeat. */
    suspend fun madeForYou(force: Boolean = false): List<LocalMix> = mixLock.withLock {
        val cached = mixesCache
        if (!force && cached != null && System.currentTimeMillis() - cached.first < 30 * 60 * 1000L) {
            return@withLock cached.second
        }
        val built = runCatching { buildMixes() }.getOrDefault(emptyList())
        mixes.clear()
        built.forEach { mixes[it.collection.id] = it }
        // Offline or brand new: try again soon instead of holding on to an almost empty result.
        val stamp = System.currentTimeMillis() - if (built.size <= 1) 27 * 60 * 1000L else 0L
        mixesCache = stamp to built
        built
    }

    private suspend fun buildMixes(): List<LocalMix> = withContext(Dispatchers.Default) {
        val p = profile(force = true)
        val onRepeat = async { onRepeatMix() }
        if (p.isEmpty) return@withContext listOfNotNull(onRepeat.await())

        val yourSeeds = seedsFrom(p, 5)
        val artistSeeds = p.topArtists.take(6).mapNotNull { (key, _) ->
            val songs = p.anchors.filter { key in TasteProfile.artistKeys(it.song.artist) }.take(2)
            if (songs.isEmpty()) null else key to songs
        }.take(3)

        // Fetch every radio once, in parallel.
        val seedIds = (yourSeeds.map { it.song.id } + artistSeeds.flatMap { (_, s) -> s.map { it.song.id } }).distinct()
        val radios = seedIds.map { id -> async { id to radio(id) } }.awaitAll().toMap()
        fun sourcesFor(seeds: List<ListenSignal>) = seeds.mapIndexed { i, s ->
            SuggestionSource(radios[s.song.id].orEmpty(), if (i == 0) 1.0 else 0.85)
        }

        val out = ArrayList<LocalMix>()

        // Your Mix: new songs that fit you, with a few of your favourites mixed in.
        run {
            val fresh = TasteRanker.rank(sourcesFor(yourSeeds), p, yourSeeds.mapTo(HashSet()) { it.song.id }, emptySet(), 30, maxPerArtist = 3)
            val favourites = p.anchors.filter { !p.playedWithin(it.song.id, 6 * HOUR) }.map { it.song }.shuffled().take(10)
            val songs = interleave(fresh, favourites, every = 3)
            mixOf("you", "Your Mix", "Made from your likes and plays", songs, yourSeeds.firstOrNull()?.song)?.let(out::add)
        }

        // One mix per favourite artist: their songs you love plus artists like them.
        for ((key, seeds) in artistSeeds) {
            val display = displayArtist(seeds.first().song.artist, key)
            val similar = TasteRanker.rank(sourcesFor(seeds), p, seeds.mapTo(HashSet()) { it.song.id }, emptySet(), 26, maxPerArtist = 4)
            val own = p.anchors.filter { key in TasteProfile.artistKeys(it.song.artist) }.map { it.song }.take(6)
            val songs = interleave(similar, own, every = 4)
            val others = songs.map { displayArtist(it.artist, "") }
                .filter { it.isNotBlank() && !it.equals(display, ignoreCase = true) }
                .distinct().take(2)
            val subtitle = if (others.isEmpty()) "$display and similar artists" else "$display, ${others.joinToString(", ")} and more"
            mixOf("artist:$key", "$display Mix", subtitle, songs, seeds.first().song)?.let(out::add)
        }

        // Discover: only artists you haven't played yet.
        run {
            val allSources = radios.values.map { SuggestionSource(it, 0.9) }
            val unknown = allSources.map { src -> src.copy(songs = src.songs.filter { !p.knowsArtist(it.artist) }) }
            val songs = TasteRanker.rank(unknown, p, emptySet(), emptySet(), 30, maxPerArtist = 1)
            mixOf("discover", "Discover Mix", "New artists picked for your taste", songs, songs.firstOrNull())?.let(out::add)
        }

        onRepeat.await()?.let(out::add)
        out
    }

    private suspend fun onRepeatMix(): LocalMix? {
        val since = System.currentTimeMillis() - 30 * DAY
        val songs = runCatching { AppGraph.db.songDao().mostPlayedSince(since, 3, 50) }.getOrDefault(emptyList())
            .map { it.toSong() }
            .filterNot(ContentFilter::blocks)
        return mixOf("repeat", "On Repeat", "Your most played this month", songs, songs.firstOrNull())
    }

    private fun mixOf(key: String, title: String, subtitle: String, songs: List<Song>, cover: Song?): LocalMix? {
        val list = songs.distinctBy { it.id }.filterNot(ContentFilter::blocks)
        if (list.size < MIN_MIX_SONGS) return null
        val thumb = (cover ?: list.first()).thumbnail.ifBlank { list.first().thumbnail }
        return LocalMix(YtCollection(MIX_PREFIX + key, false, title, subtitle, thumb), list)
    }

    /** a a a b a a a b … keeping both orders. */
    private fun interleave(main: List<Song>, extra: List<Song>, every: Int): List<Song> {
        if (extra.isEmpty()) return main
        val out = ArrayList<Song>(main.size + extra.size)
        val ids = HashSet<String>()
        var e = 0
        main.forEachIndexed { i, s ->
            if (ids.add(s.id)) out += s
            if ((i + 1) % every == 0 && e < extra.size) {
                val x = extra[e++]
                if (ids.add(x.id)) out += x
            }
        }
        while (e < extra.size && out.size < main.size + 3) {
            val x = extra[e++]
            if (ids.add(x.id)) out += x
        }
        return out
    }

    /** "BLACKPINK, Selena Gomez - Topic" → "BLACKPINK" (as written, not lowercased). */
    private fun displayArtist(artist: String, fallback: String): String {
        val first = artist.split(Regex("\\s*(?:,|&| x | feat\\.? | ft\\.? )\\s*", RegexOption.IGNORE_CASE)).firstOrNull().orEmpty()
            .removeSuffix(" - Topic").trim()
        return first.ifBlank { fallback.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } }
    }

    private fun SongEntity.toSignal() = ListenSignal(
        song = toSong(),
        liked = liked,
        likedAt = likedAt,
        playCount = playCount,
        lastPlayedAt = lastPlayedAt,
        skipCount = skipCount,
        lastSkippedAt = lastSkippedAt,
        completeCount = completeCount,
        disliked = disliked,
    )
}
