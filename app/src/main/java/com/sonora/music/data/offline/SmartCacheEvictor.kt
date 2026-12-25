package com.sonora.music.data.offline

import androidx.media3.common.C
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata

/**
 * Keeps the "saved while playing" cache under [maxBytes], removing whole songs (never half of
 * one) in this order:
 *  1. songs you also downloaded (the cached copy is redundant)
 *  2. songs only partly saved
 *  3. other songs, least recently played first
 *  4. liked songs and songs in playlists you keep offline, least recently played first
 * The song that's playing is never removed.
 *
 * Lock order is always cache → evictor: Cache calls us while holding its own lock, and
 * [trim] takes the cache lock before ours.
 */
class SmartCacheEvictor(@Volatile var maxBytes: Long) : CacheEvictor {

    private class Entry(var bytes: Long = 0L, var lastTouch: Long = 0L)

    private val entries = HashMap<String, Entry>()
    private var total = 0L

    /** Called (under the cache lock) whenever songs are added or removed. Must not block. */
    @Volatile var onChange: (() -> Unit)? = null

    val usedBytes: Long get() = synchronized(this) { total }

    override fun requiresCacheSpanTouches(): Boolean = true

    override fun onCacheInitialized() = Unit

    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length != C.LENGTH_UNSET.toLong()) evict(cache, length, keep = key)
    }

    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        synchronized(this) {
            val e = entries.getOrPut(span.key) { Entry() }
            e.bytes += span.length
            e.lastTouch = maxOf(e.lastTouch, span.lastTouchTimestamp)
            total += span.length
        }
        onChange?.invoke()
    }

    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        synchronized(this) {
            val e = entries[span.key]
            if (e != null) {
                e.bytes -= span.length
                if (e.bytes <= 0L) entries.remove(span.key)
            }
            total -= span.length
        }
        onChange?.invoke()
    }

    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        synchronized(this) {
            entries[newSpan.key]?.let { it.lastTouch = maxOf(it.lastTouch, newSpan.lastTouchTimestamp) }
        }
    }

    /** Applies a new [maxBytes] right away. Call off the main thread. */
    fun trim(cache: Cache) {
        synchronized(cache) { evict(cache, 0L, keep = null) }
    }

    private fun evict(cache: Cache, required: Long, keep: String?) {
        while (true) {
            var before = 0L
            val victim: String = synchronized(this) {
                before = total
                if (total + required <= maxBytes) return
                val pinned = OfflineIndex.pinnedKey
                entries.entries
                    .filter { it.key != keep && it.key != pinned }
                    .minWithOrNull(compareBy<Map.Entry<String, Entry>>({ rank(cache, it.key, it.value) }, { it.value.lastTouch }))
                    ?.key
            } ?: return
            cache.removeResource(victim)
            // Nothing could be removed (e.g. spans still being written): stop rather than spin.
            if (synchronized(this) { total } >= before) return
        }
    }

    private fun rank(cache: Cache, key: String, e: Entry): Int {
        if (key in OfflineIndex.downloadedIds) return 0
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        if (length <= 0 || e.bytes < length) return 1
        if (key in OfflineIndex.protectedIds) return 3
        return 2
    }
}
