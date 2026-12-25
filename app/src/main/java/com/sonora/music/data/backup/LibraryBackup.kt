package com.sonora.music.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.sonora.music.AppGraph
import com.sonora.music.data.db.PlaylistEntity
import com.sonora.music.data.db.PlaylistSongEntity
import com.sonora.music.data.db.SearchEntity
import com.sonora.music.data.db.SongEntity
import com.sonora.music.data.recs.Recommender
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Your library in one file: likes, dislikes, listening history (what suggestions learn from),
 * playlists and recent searches. Restoring merges into what's already here, so nothing is lost
 * and restoring the same file twice changes nothing. Downloaded audio isn't included (it would
 * be hundreds of MB): download again from Liked Songs or a playlist.
 */
object LibraryBackup {

    data class Summary(val songs: Int, val liked: Int, val playlists: Int)

    private const val FORMAT = 1

    suspend fun export(context: Context, uri: Uri): Summary = withContext(Dispatchers.IO) {
        val db = AppGraph.db
        val songs = db.songDao().backupSongs()
        val playlists = db.playlistDao().allPlaylists()
        val refs = db.playlistDao().allPlaylistSongs().groupBy { it.playlistId }
        val searches = db.searchDao().all()

        val json = JSONObject()
            .put("app", "sonora")
            .put("format", FORMAT)
            .put("exportedAt", System.currentTimeMillis())
            .put("songs", JSONArray().apply { songs.forEach { put(encodeSong(it)) } })
            .put("playlists", JSONArray().apply {
                playlists.forEach { p ->
                    put(
                        JSONObject()
                            .put("name", p.name)
                            .put("createdAt", p.createdAt)
                            .put("songs", JSONArray().apply {
                                refs[p.id].orEmpty().sortedBy { it.addedAt }.forEach { r ->
                                    put(JSONObject().put("id", r.songId).put("addedAt", r.addedAt))
                                }
                            })
                    )
                }
            })
            .put("searches", JSONArray().apply {
                searches.forEach { put(JSONObject().put("term", it.term).put("ts", it.ts)) }
            })

        val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Can't write that file")
        out.bufferedWriter().use { it.write(json.toString()) }
        Summary(songs.size, songs.count { it.liked }, playlists.size)
    }

    suspend fun restore(context: Context, uri: Uri): Summary = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            ?: error("Can't read that file")
        val json = JSONObject(text)
        require(json.optString("app") == "sonora") { "That isn't a Sonora backup" }

        val db = AppGraph.db
        val songDao = db.songDao()
        val playlistDao = db.playlistDao()
        var liked = 0
        val songs = json.optJSONArray("songs") ?: JSONArray()
        val lists = json.optJSONArray("playlists") ?: JSONArray()

        db.withTransaction {
            for (i in 0 until songs.length()) {
                val b = decodeSong(songs.getJSONObject(i)) ?: continue
                val cur = songDao.get(b.id)
                val merged = if (cur == null) b else mergeSong(cur, b)
                songDao.upsert(merged)
                if (merged.liked) liked++
            }

            val existing = playlistDao.allPlaylists()
            for (i in 0 until lists.length()) {
                val o = lists.getJSONObject(i)
                val name = o.optString("name")
                if (name.isBlank()) continue
                val createdAt = o.optLong("createdAt", System.currentTimeMillis())
                // Same playlist restored again → fill it in rather than making a copy.
                val id = existing.firstOrNull { it.name == name && it.createdAt == createdAt }?.id
                    ?: playlistDao.insert(PlaylistEntity(name = name, createdAt = createdAt))
                val refs = o.optJSONArray("songs") ?: JSONArray()
                for (j in 0 until refs.length()) {
                    val r = refs.getJSONObject(j)
                    val songId = r.optString("id")
                    if (songId.isBlank()) continue
                    if (songDao.get(songId) == null) continue // song row missing from the file
                    playlistDao.addSong(PlaylistSongEntity(id, songId, r.optLong("addedAt", createdAt)))
                }
            }

            val searches = json.optJSONArray("searches") ?: JSONArray()
            val searchDao = db.searchDao()
            for (i in 0 until searches.length()) {
                val o = searches.getJSONObject(i)
                val term = o.optString("term")
                if (term.isBlank()) continue
                searchDao.insertIgnore(SearchEntity(term, o.optLong("ts")))
            }
        }
        Recommender.invalidate()
        Summary(songs.length(), liked, lists.length())
    }

    private fun encodeSong(s: SongEntity) = JSONObject()
        .put("id", s.id).put("t", s.title).put("a", s.artist).put("th", s.thumbnail).put("d", s.durationSec)
        .put("liked", s.liked).put("likedAt", s.likedAt)
        .put("disliked", s.disliked).put("dislikedAt", s.dislikedAt)
        .put("plays", s.playCount).put("lastPlayedAt", s.lastPlayedAt)
        .put("skips", s.skipCount).put("lastSkippedAt", s.lastSkippedAt)
        .put("completes", s.completeCount)

    private fun decodeSong(o: JSONObject): SongEntity? {
        val id = o.optString("id").ifBlank { return null }
        return SongEntity(
            id = id,
            title = o.optString("t"),
            artist = o.optString("a"),
            thumbnail = o.optString("th"),
            durationSec = o.optLong("d"),
            liked = o.optBoolean("liked"),
            likedAt = o.optLong("likedAt"),
            lastPlayedAt = o.optLong("lastPlayedAt"),
            playCount = o.optInt("plays"),
            disliked = o.optBoolean("disliked"),
            dislikedAt = o.optLong("dislikedAt"),
            skipCount = o.optInt("skips"),
            lastSkippedAt = o.optLong("lastSkippedAt"),
            completeCount = o.optInt("completes"),
        )
    }

    /** Keeps the newer like / dislike decision and the larger counts; never touches downloads. */
    private fun mergeSong(cur: SongEntity, b: SongEntity): SongEntity {
        val likeFromBackup = b.likedAt > cur.likedAt
        val dislikeFromBackup = b.dislikedAt > cur.dislikedAt
        return cur.copy(
            title = cur.title.ifBlank { b.title },
            artist = cur.artist.ifBlank { b.artist },
            thumbnail = cur.thumbnail.ifBlank { b.thumbnail },
            durationSec = if (cur.durationSec > 0) cur.durationSec else b.durationSec,
            liked = if (likeFromBackup) b.liked else cur.liked,
            likedAt = maxOf(cur.likedAt, b.likedAt),
            disliked = if (dislikeFromBackup) b.disliked else cur.disliked,
            dislikedAt = maxOf(cur.dislikedAt, b.dislikedAt),
            playCount = maxOf(cur.playCount, b.playCount),
            lastPlayedAt = maxOf(cur.lastPlayedAt, b.lastPlayedAt),
            skipCount = maxOf(cur.skipCount, b.skipCount),
            lastSkippedAt = maxOf(cur.lastSkippedAt, b.lastSkippedAt),
            completeCount = maxOf(cur.completeCount, b.completeCount),
        )
    }
}
