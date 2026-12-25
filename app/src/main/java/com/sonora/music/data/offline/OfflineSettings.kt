package com.sonora.music.data.offline

import android.content.Context
import android.content.SharedPreferences
import com.sonora.music.AppGraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * How Sonora saves music for offline play. Defaults aim for "it just works" without surprising
 * anyone's data plan: everything automatic happens on Wi-Fi, except finishing a song you were
 * already listening to.
 */
data class OfflineSettings(
    /** Keep songs you stream, so replays need no internet (smart cache, see [cacheLimitMb]). */
    val saveWhilePlaying: Boolean = true,
    /** On Wi-Fi, also save the next couple of songs in the queue ahead of time. */
    val preSaveUpNext: Boolean = true,
    /** Space for songs saved while playing. Downloads don't count toward it. */
    val cacheLimitMb: Int = 2048,
    /** Download every liked song automatically. */
    val autoLiked: Boolean = true,
    /** Download your most played songs (the last 90 days) automatically. */
    val autoMostPlayed: Boolean = true,
    /** Local playlists you asked to keep offline: their songs download automatically. */
    val keptPlaylists: Set<Long> = emptySet(),
    /** Automatic downloads and pre-saving wait for Wi-Fi (an unmetered network). */
    val wifiOnly: Boolean = true,
    /** Automatic downloads also wait until the phone is charging. */
    val chargingOnly: Boolean = false,
) {
    /** The cache keeps only the current song or so when saving while playing is off. */
    val effectiveCacheBytes: Long
        get() = if (saveWhilePlaying) cacheLimitMb.toLong() * MB else 64L * MB

    companion object {
        const val MB = 1024L * 1024
        val LIMIT_OPTIONS_MB = listOf(512, 1024, 2048, 4096, 8192)
        const val MOST_PLAYED_COUNT = 50
        const val MOST_PLAYED_DAYS = 90L
        const val MOST_PLAYED_MIN_PLAYS = 3
    }
}

fun limitLabel(mb: Int): String = if (mb >= 1024) "${mb / 1024} GB" else "$mb MB"

object OfflinePrefs {
    private val prefs: SharedPreferences by lazy {
        AppGraph.app.getSharedPreferences("offline", Context.MODE_PRIVATE)
    }

    private val _settings: MutableStateFlow<OfflineSettings> by lazy { MutableStateFlow(load()) }
    val settings: StateFlow<OfflineSettings> get() = _settings
    val current: OfflineSettings get() = _settings.value

    private fun load(): OfflineSettings {
        val d = OfflineSettings()
        // A smaller default on phones that are short on space.
        val defaultLimit = if (AppGraph.app.filesDir.usableSpace > 16L * 1024 * OfflineSettings.MB) 2048 else 1024
        return OfflineSettings(
            saveWhilePlaying = prefs.getBoolean("save_playing", d.saveWhilePlaying),
            preSaveUpNext = prefs.getBoolean("pre_save", d.preSaveUpNext),
            cacheLimitMb = prefs.getInt("limit_mb", defaultLimit),
            autoLiked = prefs.getBoolean("auto_liked", d.autoLiked),
            autoMostPlayed = prefs.getBoolean("auto_most_played", d.autoMostPlayed),
            keptPlaylists = prefs.getStringSet("kept_playlists", emptySet()).orEmpty()
                .mapNotNull { it.toLongOrNull() }.toSet(),
            wifiOnly = prefs.getBoolean("wifi_only", d.wifiOnly),
            chargingOnly = prefs.getBoolean("charging_only", d.chargingOnly),
        )
    }

    /** [notify] = false saves without starting a sync (used by the sync itself). */
    fun update(notify: Boolean = true, block: (OfflineSettings) -> OfflineSettings) {
        val old = _settings.value
        val new = block(old)
        if (new == old) return
        _settings.value = new
        prefs.edit()
            .putBoolean("save_playing", new.saveWhilePlaying)
            .putBoolean("pre_save", new.preSaveUpNext)
            .putInt("limit_mb", new.cacheLimitMb)
            .putBoolean("auto_liked", new.autoLiked)
            .putBoolean("auto_most_played", new.autoMostPlayed)
            .putStringSet("kept_playlists", new.keptPlaylists.map { it.toString() }.toSet())
            .putBoolean("wifi_only", new.wifiOnly)
            .putBoolean("charging_only", new.chargingOnly)
            .apply()

        if (new.effectiveCacheBytes != old.effectiveCacheBytes) {
            AppGraph.cacheEvictor.maxBytes = new.effectiveCacheBytes
            AppGraph.scope.launch { AppGraph.cacheEvictor.trim(AppGraph.playerCache) }
        }
        if (!notify) return
        val constraintsChanged = new.wifiOnly != old.wifiOnly || new.chargingOnly != old.chargingOnly
        if (constraintsChanged || new.autoLiked != old.autoLiked || new.autoMostPlayed != old.autoMostPlayed ||
            new.keptPlaylists != old.keptPlaylists
        ) {
            AutoSave.request(requeue = constraintsChanged)
        }
    }

    fun setKept(playlistId: Long, kept: Boolean) = update {
        it.copy(keptPlaylists = if (kept) it.keptPlaylists + playlistId else it.keptPlaylists - playlistId)
    }
}
