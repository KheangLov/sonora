package com.sonora.music.data.recs

import com.sonora.music.data.model.Song
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

/** What the app knows about one song from your own listening. Plain data, no Android types. */
data class ListenSignal(
    val song: Song,
    val liked: Boolean,
    val likedAt: Long,
    val playCount: Int,
    val lastPlayedAt: Long,
    val skipCount: Int,
    val lastSkippedAt: Long,
    val completeCount: Int,
    val disliked: Boolean,
)

/** Writing system of a title, a cheap and surprisingly strong signal for "my kind of music". */
enum class Script { KHMER, HANGUL, JAPANESE, CHINESE, LAO, VIETNAMESE, LATIN, OTHER }

/**
 * Your taste, learned only from what's on this phone: likes, how often and how recently you play
 * things, what you finish, what you skip in the first seconds and what you dislike.
 *
 * It scores artists, writing systems (Khmer, Korean, English…), versions you go for or avoid
 * (remix, live, acoustic, slowed…) and your usual song length. [Recommender] uses it to rank
 * YouTube Music's radio so the next songs sound like you, not like the average listener.
 */
class TasteProfile private constructor(
    private val songScores: Map<String, Double>,
    private val signalsById: Map<String, ListenSignal>,
    private val artistScores: Map<String, Double>,
    private val scriptShare: Map<Script, Double>,
    private val tagScores: Map<String, Double>,
    /** Median length of the songs you like, in seconds. */
    val typicalDurationSec: Long,
    /** Your strongest songs, best first. Seeds for radios and mixes. */
    val anchors: List<ListenSignal>,
    /** Artists you love, best first, with their score (0..1). */
    val topArtists: List<Pair<String, Double>>,
    private val now: Long,
) {
    val isEmpty: Boolean get() = anchors.isEmpty()

    fun signal(id: String): ListenSignal? = signalsById[id]

    fun songScore(id: String): Double = songScores[id] ?: 0.0

    /** -1 (you avoid them) .. 0 (unknown) .. 1 (a favourite). Featured artists count too. */
    fun artistAffinity(artist: String): Double {
        val parts = artistKeys(artist)
        if (parts.isEmpty()) return 0.0
        val scores = parts.mapNotNull { artistScores[it] }
        if (scores.isEmpty()) return 0.0
        val worst = scores.min()
        return if (worst < -0.5) worst else scores.max()
    }

    fun knowsArtist(artist: String): Boolean = artistKeys(artist).any { it in artistScores }

    /** Share of your listening in this song's writing system (0..1). 0.5 when we know nothing yet. */
    fun scriptAffinity(song: Song): Double {
        if (scriptShare.isEmpty()) return 0.5
        return scriptShare[scriptOf(song)] ?: 0.0
    }

    /** Sum of how much you like / avoid the versions this title is (remix, live, 8D…). */
    fun tagAffinity(song: Song): Double = tagsOf(song.title).sumOf { tagScores[it] ?: (TAG_PRIOR[it] ?: 0.0) }

    fun playedWithin(id: String, ms: Long): Boolean {
        val s = signalsById[id] ?: return false
        return s.lastPlayedAt > 0 && now - s.lastPlayedAt < ms
    }

    /** A strong song of yours that fits [seed]: same artist first, then same writing system. */
    fun anchorFor(seed: Song): ListenSignal? {
        val seedArtists = artistKeys(seed.artist).toSet()
        val candidates = anchors.filter { it.song.id != seed.id && !playedWithin(it.song.id, 2 * HOUR) }
        return candidates.firstOrNull { a -> artistKeys(a.song.artist).any { it in seedArtists } }
            ?: candidates.firstOrNull { scriptOf(it.song) == scriptOf(seed) }
    }

    companion object {
        private const val HOUR = 60 * 60 * 1000L
        private const val DAY = 24 * HOUR

        val EMPTY = TasteProfile(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptyMap(), 210, emptyList(), emptyList(), 0)

        fun build(signals: List<ListenSignal>, now: Long = System.currentTimeMillis()): TasteProfile {
            if (signals.isEmpty()) return EMPTY
            val songScores = HashMap<String, Double>()
            val artistSums = HashMap<String, Double>()
            val scriptSums = HashMap<Script, Double>()
            val tagPos = HashMap<String, Double>()
            val tagNeg = HashMap<String, Double>()
            val likedDurations = ArrayList<Long>()

            for (s in signals) {
                val score = songScore(s, now)
                songScores[s.song.id] = score
                artistKeys(s.song.artist).forEach { artistSums[it] = (artistSums[it] ?: 0.0) + score }
                if (score > 0) {
                    val script = scriptOf(s.song)
                    scriptSums[script] = (scriptSums[script] ?: 0.0) + score
                    if (s.song.durationSec > 0) likedDurations += s.song.durationSec
                }
                tagsOf(s.song.title).forEach { tag ->
                    if (score > 0) tagPos[tag] = (tagPos[tag] ?: 0.0) + score
                    else tagNeg[tag] = (tagNeg[tag] ?: 0.0) - score
                }
            }

            val artistScores = artistSums.mapValues { (_, v) -> tanh(v / 6.0) }
            val scriptTotal = scriptSums.values.sum()
            val scriptShare = if (scriptTotal > 0) scriptSums.mapValues { (_, v) -> v / scriptTotal } else emptyMap()
            val tagScores = (tagPos.keys + tagNeg.keys).associateWith { tag ->
                val prior = TAG_PRIOR[tag] ?: 0.0
                tanh(((tagPos[tag] ?: 0.0) - (tagNeg[tag] ?: 0.0)) / 4.0 + prior)
            }
            val typical = likedDurations.sorted().let { if (it.isEmpty()) 210L else it[it.size / 2] }

            val byId = signals.associateBy { it.song.id }
            val anchors = signals
                .filter { !it.disliked && (songScores[it.song.id] ?: 0.0) > 0.8 }
                .sortedByDescending { songScores[it.song.id] }
                .take(40)
            val topArtists = artistScores.entries
                .filter { it.value > 0.25 }
                .sortedByDescending { it.value }
                .map { it.key to it.value }

            return TasteProfile(songScores, byId, artistScores, scriptShare, tagScores, typical, anchors, topArtists, now)
        }

        /** How much one song says about you. Recent listening counts more than old. */
        internal fun songScore(s: ListenSignal, now: Long): Double {
            fun decay(ts: Long, halfLifeDays: Double): Double {
                if (ts <= 0) return 0.0
                val ageDays = max(0.0, (now - ts) / DAY.toDouble())
                return exp(-ageDays * ln(2.0) / halfLifeDays)
            }
            var score = 0.0
            if (s.liked) score += 3.0 + decay(s.likedAt, 90.0)
            score += ln(1.0 + s.playCount) * (0.6 + 0.9 * decay(s.lastPlayedAt, 30.0))
            score += min(s.completeCount, 12) * 0.25
            score -= s.skipCount * 0.9 * (0.4 + 0.6 * decay(s.lastSkippedAt, 30.0))
            // One dislike pushes an artist down; a second one keeps them out of suggestions.
            if (s.disliked) score -= 4.0
            return score
        }

        // --------------------------------------------------------------- text helpers

        private val SPLIT = Regex("\\s*(?:,|&|/|\\+|\\bx\\b|\\bfeat\\.?|\\bft\\.?|\\bfeaturing\\b)\\s*")
        private val NOISE = Regex("\\s*-\\s*topic$|\\bvevo$|\\bofficial\\b|\\bmusic\\b$|\\bchannel\\b$")

        internal fun normalize(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFKC).replace(Regex("\\s+"), " ").trim()

        /** "Jisoo, Zayn & Friends - Topic" → ["jisoo", "zayn", "friends"] */
        fun artistKeys(artist: String): List<String> =
            normalize(artist).split(SPLIT)
                .map { it.replace(NOISE, "").trim() }
                .filter { it.length >= 2 }
                .distinct()

        /** The writing system most letters of the title (or artist) use. */
        fun scriptOf(song: Song): Script {
            val counts = IntArray(Script.entries.size)
            fun count(text: String) {
                for (ch in text) {
                    val c = ch.code
                    val script = when {
                        c in 0x1780..0x17FF || c in 0x19E0..0x19FF -> Script.KHMER
                        c in 0xAC00..0xD7AF || c in 0x1100..0x11FF || c in 0x3130..0x318F -> Script.HANGUL
                        c in 0x3040..0x30FF -> Script.JAPANESE
                        c in 0x4E00..0x9FFF -> Script.CHINESE
                        c in 0x0E80..0x0EFF -> Script.LAO
                        ch in VIETNAMESE_MARKS -> Script.VIETNAMESE
                        ch.isLetter() && c < 0x250 -> Script.LATIN
                        ch.isLetter() -> Script.OTHER
                        else -> null
                    } ?: continue
                    counts[script.ordinal]++
                }
            }
            count(song.title)
            if (counts.sum() == 0) count(song.artist)
            // Japanese titles mix kana with kanji: any kana means Japanese.
            if (counts[Script.JAPANESE.ordinal] > 0) return Script.JAPANESE
            // A few Vietnamese-only letters in otherwise Latin text means Vietnamese.
            if (counts[Script.VIETNAMESE.ordinal] >= 2) return Script.VIETNAMESE
            counts[Script.LATIN.ordinal] += counts[Script.VIETNAMESE.ordinal]
            counts[Script.VIETNAMESE.ordinal] = 0
            val best = counts.indices.maxByOrNull { counts[it] } ?: return Script.OTHER
            return if (counts[best] == 0) Script.OTHER else Script.entries[best]
        }

        private val VIETNAMESE_MARKS = "ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹĂÂĐÊÔƠƯ".toSet()

        /** Versions people tend to either love or avoid. */
        private val TAGS = listOf(
            "remix", "live", "acoustic", "cover", "slowed", "sped up", "reverb", "lofi", "lo-fi", "nightcore",
            "8d", "instrumental", "piano", "karaoke", "mashup", "nonstop", "edm", "speed up", "tiktok",
            "reaction", "mix", "full album", "1 hour", "playlist",
        )
        private val TAG_WORDS = TAGS.associateWith { tag ->
            Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(tag) + "(?![\\p{L}\\p{N}])")
        }

        /** What a version is worth before we know how you feel about it. */
        private val TAG_PRIOR = mapOf(
            "karaoke" to -0.8, "reaction" to -1.5, "8d" to -0.5, "nightcore" to -0.5,
            "full album" to -1.0, "1 hour" to -1.2, "playlist" to -1.0, "nonstop" to -0.6, "mix" to -0.2,
        )

        fun tagsOf(title: String): List<String> {
            val t = normalize(title)
            val found = TAG_WORDS.filter { (_, rx) -> rx.containsMatchIn(t) }.keys.toMutableList()
            if ("lo-fi" in found) { found -= "lo-fi"; if ("lofi" !in found) found += "lofi" }
            if ("speed up" in found) { found -= "speed up"; if ("sped up" !in found) found += "sped up" }
            return found
        }

        /** 0 for your usual length, more negative the further away (and hard no for 10 min+ "mixes"). */
        fun durationFit(durationSec: Long, typicalSec: Long): Double {
            if (durationSec <= 0) return 0.0
            if (durationSec > 10 * 60) return -1.6
            if (durationSec < 60) return -1.2
            val ratio = durationSec.toDouble() / max(60L, typicalSec)
            return -0.45 * abs(ln(ratio))
        }
    }
}
