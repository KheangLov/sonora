package com.sonora.music.data.offline

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sonora.music.AppGraph
import com.sonora.music.data.db.DL_FAILED
import com.sonora.music.data.db.DL_NONE
import com.sonora.music.data.db.DL_QUEUED
import com.sonora.music.data.db.toSong
import com.sonora.music.data.download.Downloads
import java.util.concurrent.TimeUnit

/**
 * Automatic downloads: keeps liked songs, your most played songs and playlists you keep offline
 * downloaded, and removes automatic downloads you no longer need (a song you unliked, say).
 * Songs you downloaded yourself are never removed here.
 */
object AutoSave {
    private const val SYNC = "autosave_sync"
    private const val PERIODIC = "autosave_periodic"
    private const val KEY_REQUEUE = "requeue"
    /** Automatic downloads pause when the phone has less free space than this. */
    const val MIN_FREE_BYTES = 1_500L * 1024 * 1024

    fun schedule(context: Context) {
        val periodic = PeriodicWorkRequestBuilder<Worker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        request(delaySec = 15)
    }

    /** Runs a sync shortly (several quick changes, like liking a few songs, make one sync). */
    fun request(requeue: Boolean = false, delaySec: Long = 4) {
        val work = OneTimeWorkRequestBuilder<Worker>()
            .setInitialDelay(delaySec, TimeUnit.SECONDS)
            .setInputData(workDataOf(KEY_REQUEUE to requeue))
            .build()
        WorkManager.getInstance(AppGraph.app).enqueueUniqueWork(SYNC, ExistingWorkPolicy.REPLACE, work)
    }

    /** Every song that should be downloaded automatically right now. */
    suspend fun wantedIds(s: OfflineSettings = OfflinePrefs.current): Set<String> {
        val songs = AppGraph.db.songDao()
        val playlists = AppGraph.db.playlistDao()
        val wanted = LinkedHashSet<String>()
        if (s.autoLiked) wanted += songs.likedIds()
        if (s.keptPlaylists.isNotEmpty()) {
            val existing = playlists.allPlaylists().map { it.id }.toSet()
            val gone = s.keptPlaylists - existing
            if (gone.isNotEmpty()) OfflinePrefs.update(notify = false) { it.copy(keptPlaylists = it.keptPlaylists - gone) }
            (s.keptPlaylists intersect existing).forEach { wanted += playlists.songIds(it) }
        }
        if (s.autoMostPlayed) {
            val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(OfflineSettings.MOST_PLAYED_DAYS)
            wanted += songs.mostPlayedSince(since, OfflineSettings.MOST_PLAYED_MIN_PLAYS, OfflineSettings.MOST_PLAYED_COUNT).map { it.id }
        }
        return wanted
    }

    suspend fun sync(context: Context, requeue: Boolean) {
        val songs = AppGraph.db.songDao()
        val wanted = wantedIds()

        // Downloads that aren't wanted any more (only ones Sonora made on its own).
        songs.autoSavedDownloads().forEach { if (it.id !in wanted) Downloads.remove(context, it.id) }

        if (context.filesDir.usableSpace < MIN_FREE_BYTES) return
        wanted.chunked(500).forEach { chunk ->
            songs.getMany(chunk).forEach { e ->
                if (e.disliked) return@forEach
                when {
                    e.downloadState == DL_NONE || e.downloadState == DL_FAILED ->
                        Downloads.download(context, e.toSong(), auto = true)
                    // Wi-Fi / charging choice changed: re-queue waiting downloads with the new rules.
                    requeue && e.autoSaved && e.downloadState == DL_QUEUED ->
                        Downloads.download(context, e.toSong(), auto = true, replace = true)
                }
            }
        }
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            runCatching { sync(applicationContext, inputData.getBoolean(KEY_REQUEUE, false)) }
            return Result.success()
        }
    }
}
