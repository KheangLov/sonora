package com.sonora.music.data.offline

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.sonora.music.AppGraph
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Saves whole songs into the player's cache in the background, one at a time: the rest of a
 * song you skipped away from, and on Wi-Fi the next songs in the queue. A song saved this way
 * plays offline exactly like one that was streamed to the end.
 */
object AutoCache {
    private const val CHUNK = 1L * 1024 * 1024 // same chunk size the player uses (dodges throttling)

    private val lock = Any()
    private val queue = LinkedHashMap<String, Boolean>() // id -> needs an unmetered network
    private var worker: Job? = null

    fun request(id: String, unmeteredOnly: Boolean) {
        synchronized(lock) {
            val prev = queue[id]
            queue[id] = (prev ?: true) && unmeteredOnly
            if (worker == null) worker = AppGraph.scope.launch { drain() }
        }
    }

    private suspend fun drain() {
        while (true) {
            val next = synchronized(lock) {
                val first = queue.entries.firstOrNull()
                if (first == null) worker = null else queue.remove(first.key)
                first?.let { it.key to it.value }
            } ?: return
            val job = kotlin.coroutines.coroutineContext
            runCatching { fill(next.first, next.second) { job.isActive } }
        }
    }

    /** Blocking. Returns true if the song is fully saved afterwards. */
    private fun fill(id: String, unmeteredOnly: Boolean, active: () -> Boolean): Boolean {
        if (!OfflinePrefs.current.saveWhilePlaying) return false
        if (!allowed(unmeteredOnly)) return false
        if (OfflineIndex.isAvailable(id)) return true
        val cache = AppGraph.playerCache
        for (attempt in 0..1) {
            val audio = try {
                AppGraph.youtube.resolveAudio(id, forceFresh = attempt > 0)
            } catch (e: Exception) {
                return false
            }
            val total = audio.contentLength
            if (total <= 0) return false
            if (!StreamMeta.prepare(cache, id, audio, isPlayer = false)) return false
            val source = CacheDataSource(
                cache,
                OkHttpDataSource.Factory(AppGraph.okHttp).createDataSource(),
                CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR,
            )
            try {
                var pos = 0L
                while (pos < total) {
                    if (!active() || !allowed(unmeteredOnly)) return false
                    val len = minOf(CHUNK, total - pos)
                    if (!cache.isCached(id, pos, len)) {
                        val spec = DataSpec.Builder().setUri(audio.url).setKey(id).setPosition(pos).setLength(len).build()
                        CacheWriter(source, spec, null, null).cache()
                    }
                    pos += len
                }
                OfflineIndex.requestRefresh()
                return OfflineIndex.isFullyCached(id)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode == 403 || e.responseCode == 410) {
                    AppGraph.youtube.invalidate(id)
                    continue // expired link: try once more with a fresh one
                }
                return false
            } catch (e: IOException) {
                return false
            }
        }
        return false
    }

    private fun allowed(unmeteredOnly: Boolean): Boolean {
        val net = Connectivity.state.value
        return net.online && (!unmeteredOnly || net.unmetered)
    }
}
