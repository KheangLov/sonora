package com.sonora.music.data.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sonora.music.AppGraph
import com.sonora.music.data.db.DL_DONE
import com.sonora.music.data.db.DL_FAILED
import com.sonora.music.data.db.DL_QUEUED
import com.sonora.music.data.db.DL_RUNNING
import com.sonora.music.data.model.Song
import com.sonora.music.data.offline.OfflineIndex
import com.sonora.music.data.offline.OfflinePrefs
import com.sonora.music.data.offline.StreamMeta
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

object Downloads {
    private const val KEY_ID = "id"

    fun dir(context: Context) = File(context.filesDir, "downloads").apply { mkdirs() }

    /**
     * Downloads [song] for offline play. [auto] = Sonora decided (liked, most played, a playlist
     * kept offline): those follow the Wi-Fi / charging choices and may be tidied up later.
     * A song already saved while playing is copied from there, with no internet needed.
     */
    fun download(context: Context, song: Song, auto: Boolean = false, replace: Boolean = false) {
        val appContext = context.applicationContext
        AppGraph.scope.launch {
            AppGraph.library.ensure(song)
            val dao = AppGraph.db.songDao()
            val existing = dao.get(song.id)
            if (!auto && existing?.autoSaved == true) dao.setAutoSaved(song.id, false) // yours now
            if (existing?.downloadState == DL_DONE) return@launch
            val inFlight = existing?.downloadState == DL_QUEUED || existing?.downloadState == DL_RUNNING
            if (auto && inFlight && !replace) return@launch

            if (copyFromCache(appContext, song.id)) {
                if (auto) dao.setAutoSaved(song.id, true)
                return@launch
            }

            val settings = OfflinePrefs.current
            val constraints = Constraints.Builder().apply {
                if (auto) {
                    setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    setRequiresCharging(settings.chargingOnly)
                    setRequiresStorageNotLow(true)
                } else {
                    setRequiredNetworkType(NetworkType.CONNECTED)
                }
            }.build()
            dao.setDownloadState(song.id, DL_QUEUED, 0)
            if (auto) dao.setAutoSaved(song.id, true)
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(KEY_ID to song.id))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .addTag("download")
                .apply { if (auto) addTag("auto_download") }
                .build()
            // A download you start yourself replaces a waiting automatic one (which may be
            // waiting for Wi-Fi), so it starts right away.
            val policy = if (replace || (!auto && existing?.downloadState == DL_QUEUED)) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
            WorkManager.getInstance(appContext).enqueueUniqueWork("download_${song.id}", policy, request)
        }
    }

    /** Turns a song fully saved while playing into a download, without the internet. */
    private suspend fun copyFromCache(context: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (!OfflineIndex.isFullyCached(id)) return@runCatching false
            val cache = AppGraph.playerCache
            val length = ContentMetadata.getContentLength(cache.getContentMetadata(id))
            val ext = StreamMeta.extension(cache, id) ?: return@runCatching false
            val dir = dir(context)
            val part = File(dir, "$id.cache.part")
            val out = File(dir, "$id.$ext")
            val source = CacheDataSource(cache, null) // cache only: never touches the network
            try {
                source.open(DataSpec.Builder().setUri("cache://song/$id").setKey(id).setPosition(0).setLength(length).build())
                FileOutputStream(part).use { fos ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = source.read(buffer, 0, buffer.size)
                        if (n == C.RESULT_END_OF_INPUT) break
                        fos.write(buffer, 0, n)
                    }
                }
            } finally {
                source.close()
            }
            if (part.length() != length || !part.renameTo(out)) {
                part.delete()
                return@runCatching false
            }
            AppGraph.db.songDao().setDownloaded(id, out.absolutePath, System.currentTimeMillis())
            true
        }.getOrDefault(false)
    }

    fun downloadAll(context: Context, songs: List<Song>) = songs.forEach { download(context, it) }

    fun remove(context: Context, id: String) {
        val appContext = context.applicationContext
        WorkManager.getInstance(appContext).cancelUniqueWork("download_$id")
        AppGraph.scope.launch {
            val dao = AppGraph.db.songDao()
            dao.get(id)?.localPath?.let { File(it).delete() }
            File(dir(appContext), "$id.part").delete()
            File(dir(appContext), "$id.cache.part").delete()
            dao.clearDownload(id)
        }
    }

    class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            val id = inputData.getString(KEY_ID) ?: return@withContext Result.failure()
            val dao = AppGraph.db.songDao()
            try {
                dao.setDownloadState(id, DL_RUNNING, 0)
                val audio = AppGraph.youtube.resolveAudio(id, forceFresh = runAttemptCount > 0)
                val dir = dir(applicationContext)
                val part = File(dir, "$id.part")
                val out = File(dir, "$id.${audio.suffix}")

                var total = audio.contentLength
                var pos = if (part.exists()) part.length() else 0L
                var lastProgress = -1

                FileOutputStream(part, true).use { fos ->
                    // Chunked range requests: YouTube throttles single long-lived downloads.
                    while (total < 0 || pos < total) {
                        if (isStopped) return@withContext Result.failure()
                        val end = if (total > 0) minOf(pos + CHUNK, total) - 1 else pos + CHUNK - 1
                        val req = Request.Builder().url(audio.url).header("Range", "bytes=$pos-$end").build()
                        AppGraph.okHttp.newCall(req).execute().use { resp ->
                            when {
                                resp.code == 416 -> total = pos
                                !resp.isSuccessful -> {
                                    if (resp.code == 403) AppGraph.youtube.invalidate(id)
                                    throw IOException("HTTP ${resp.code}")
                                }
                                else -> {
                                    if (resp.code == 200 && pos > 0) {
                                        // Server ignored Range: restart cleanly.
                                        fos.channel.truncate(0)
                                        pos = 0
                                    }
                                    if (total < 0) {
                                        total = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: -1L
                                    }
                                    val written = resp.body?.byteStream()?.copyTo(fos) ?: 0L
                                    pos += written
                                    if (written == 0L || resp.code == 200) total = pos
                                }
                            }
                            Unit
                        }
                        if (total > 0) {
                            val progress = (pos * 100 / total).toInt()
                            if (progress != lastProgress) {
                                lastProgress = progress
                                dao.setDownloadState(id, DL_RUNNING, progress)
                            }
                        }
                    }
                }

                if (!part.renameTo(out)) throw IOException("Couldn't finalize file")
                dao.setDownloaded(id, out.absolutePath, System.currentTimeMillis())
                Result.success()
            } catch (e: Exception) {
                if (runAttemptCount < 3) {
                    dao.setDownloadState(id, DL_QUEUED, 0)
                    Result.retry()
                } else {
                    dao.setDownloadState(id, DL_FAILED, 0)
                    Result.failure()
                }
            }
        }

        private companion object {
            const val CHUNK = 2L * 1024 * 1024
        }
    }
}
