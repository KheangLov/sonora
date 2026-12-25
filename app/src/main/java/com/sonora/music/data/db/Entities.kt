package com.sonora.music.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sonora.music.data.model.Song

const val DL_NONE = 0
const val DL_QUEUED = 1
const val DL_RUNNING = 2
const val DL_DONE = 3
const val DL_FAILED = 4

@Entity(
    tableName = "songs",
    indices = [Index("liked"), Index("lastPlayedAt"), Index("downloadState")],
)
data class SongEntity(
    @PrimaryKey val id: String,
    val title: String,
    val artist: String,
    val thumbnail: String,
    val durationSec: Long,
    val liked: Boolean = false,
    val likedAt: Long = 0,
    val lastPlayedAt: Long = 0,
    val playCount: Int = 0,
    val downloadState: Int = DL_NONE,
    val downloadProgress: Int = 0,
    val localPath: String? = null,
    val downloadedAt: Long = 0,
    @ColumnInfo(defaultValue = "0") val disliked: Boolean = false,
    @ColumnInfo(defaultValue = "0") val dislikedAt: Long = 0,
    /** Times you skipped this song in its first seconds (a "not now" signal for suggestions). */
    @ColumnInfo(defaultValue = "0") val skipCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val lastSkippedAt: Long = 0,
    /** Times this song played to the end. */
    @ColumnInfo(defaultValue = "0") val completeCount: Int = 0,
    /** Downloaded automatically (liked, most played, a playlist kept offline), not by hand. */
    @ColumnInfo(defaultValue = "0") val autoSaved: Boolean = false,
)

fun SongEntity.toSong() = Song(id, title, artist, thumbnail, durationSec)
val SongEntity.isDownloaded: Boolean get() = downloadState == DL_DONE

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

@Entity(
    tableName = "playlist_songs",
    primaryKeys = ["playlistId", "songId"],
    indices = [Index("songId")],
)
data class PlaylistSongEntity(
    val playlistId: Long,
    val songId: String,
    val addedAt: Long,
)

@Entity(tableName = "search_history")
data class SearchEntity(
    @PrimaryKey val term: String,
    val ts: Long,
)

data class PlaylistWithCount(
    @Embedded val playlist: PlaylistEntity,
    val songCount: Int,
    val cover: String?,
)

/** Cached lyrics so they show instantly next time, and offline for downloaded songs. */
@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey val id: String,
    /** LRC text with [mm:ss.xx] timestamps, if a time-synced version exists. */
    val synced: String?,
    val plain: String?,
    val source: String,
    val fetchedAt: Long,
)
