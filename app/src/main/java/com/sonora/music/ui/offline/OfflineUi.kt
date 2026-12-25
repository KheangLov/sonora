package com.sonora.music.ui.offline

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.music.AppGraph
import com.sonora.music.data.db.DL_DONE
import com.sonora.music.data.db.DL_FAILED
import com.sonora.music.data.db.DL_QUEUED
import com.sonora.music.data.db.DL_RUNNING
import com.sonora.music.data.db.toSong
import com.sonora.music.data.model.songsLabel
import com.sonora.music.data.offline.AutoSave
import com.sonora.music.data.offline.Connectivity
import com.sonora.music.data.offline.OfflineIndex
import com.sonora.music.data.offline.OfflinePrefs
import com.sonora.music.data.offline.OfflineSettings
import com.sonora.music.data.offline.limitLabel
import com.sonora.music.ui.components.EmptyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ song rows

/** Offline facts for one song row. */
@Immutable
data class SongOffline(val downloaded: Boolean, val cached: Boolean, val unavailable: Boolean)

/**
 * One app-wide copy of the offline status as Compose state, fed by a single collector. Rows read
 * it through derivedStateOf, so a list doesn't start a collector per row while scrolling, and
 * a row only recomposes when its own song's offline state changes (not every time any song in
 * the library finishes saving).
 */
private object OfflineStatusMirror {
    private var started = false
    private val state = mutableStateOf(OfflineIndex.Status())

    fun get(): State<OfflineIndex.Status> {
        if (!started) {
            started = true
            state.value = OfflineIndex.status.value
            AppGraph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                OfflineIndex.status.collect { state.value = it }
            }
        }
        return state
    }
}

/** Downloaded / saved-while-playing state of a song, and whether it can't play right now (offline). */
@Composable
fun songOffline(id: String, downloaded: Boolean): SongOffline {
    val status = remember { OfflineStatusMirror.get() }
    val result by remember(id, downloaded) {
        derivedStateOf {
            val s = status.value
            val d = downloaded || id in s.downloaded
            val c = id in s.cached
            SongOffline(downloaded = d, cached = c, unavailable = !s.online && !d && !c)
        }
    }
    return result
}

/**
 * Fades rows that can't play while offline. A plain function so callers need no import.
 * ModulateAlpha fades each drawing directly instead of rendering the row to an offscreen
 * buffer first, which keeps scrolling a dimmed list smooth.
 */
fun offlineDim(modifier: Modifier, unavailable: Boolean): Modifier =
    if (unavailable) {
        modifier.graphicsLayer {
            alpha = 0.38f
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
    } else {
        modifier
    }

/** Small mark for a song saved while playing (plays offline, may be removed to free space). */
@Composable
fun SavedMark() {
    Icon(
        Icons.Rounded.OfflinePin,
        contentDescription = "Saved for offline",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp),
    )
    Spacer(Modifier.width(4.dp))
}

private fun playSaved(shuffle: Boolean) {
    AppGraph.scope.launch {
        val songs = OfflineIndex.savedSongs().map { it.toSong() }
        if (songs.isNotEmpty()) AppGraph.player.play(songs, shuffle = shuffle)
    }
}

// ------------------------------------------------------------------ home

/** Home's "can't load" state: offline, it offers the songs saved on the phone instead. */
@Composable
fun OfflineAwareError(onRetry: () -> Unit, onOpenSaved: () -> Unit) {
    val status by OfflineIndex.status.collectAsStateWithLifecycle()
    val count = status.savedCount
    if (!status.online) {
        EmptyState(
            icon = Icons.Rounded.CloudOff,
            title = "You're offline",
            message = if (count > 0) "${songsLabel(count)} saved on your phone play without internet."
            else "Songs you play, like or download are saved here for offline listening.",
        ) {
            if (count > 0) {
                Button(onClick = { playSaved(shuffle = true) }) {
                    Icon(Icons.Rounded.Shuffle, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle saved")
                }
                OutlinedButton(onClick = onOpenSaved) { Text("See all") }
            } else {
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    } else {
        EmptyState(
            title = "Can't reach YouTube",
            message = "Check your connection. Songs saved on your phone still play.",
        ) {
            Button(onClick = onRetry) { Text("Retry") }
            OutlinedButton(onClick = onOpenSaved) { Text("Saved songs") }
        }
    }
}

/** A slim "you're offline" strip with a shortcut to saved songs. Shows nothing when online. */
@Composable
fun OfflineBanner(onOpenSaved: () -> Unit, modifier: Modifier = Modifier) {
    val status by OfflineIndex.status.collectAsStateWithLifecycle()
    AnimatedVisibility(
        visible = !status.online,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onOpenSaved)
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.CloudOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("You're offline", style = MaterialTheme.typography.titleSmall)
                Text(
                    "${songsLabel(status.savedCount)} saved on your phone",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (status.savedCount > 0) {
                TextButton(onClick = { playSaved(shuffle = true) }) { Text("Shuffle") }
            }
        }
    }
}

// ------------------------------------------------------------------ collections

/** "Keep offline" switch on Liked Songs and playlists, with how many are ready. */
@Composable
fun KeepOfflineRow(kind: String, playlistId: Long, songIds: List<String>, modifier: Modifier = Modifier) {
    if (kind != "liked" && kind != "playlist") return
    val settings by OfflinePrefs.settings.collectAsStateWithLifecycle()
    val status by OfflineIndex.status.collectAsStateWithLifecycle()
    val kept = if (kind == "liked") settings.autoLiked else playlistId in settings.keptPlaylists
    val ready = remember(songIds, status) { songIds.count { status.isSaved(it) } }
    val net by Connectivity.state.collectAsStateWithLifecycle()
    val subtitle = when {
        songIds.isEmpty() -> "New songs here download automatically"
        !kept -> "$ready of ${songIds.size} play offline · turn on to download all"
        ready >= songIds.size -> "All ${songIds.size} songs play offline"
        settings.wifiOnly && !net.unmetered -> "$ready of ${songIds.size} ready · the rest download on Wi-Fi"
        else -> "$ready of ${songIds.size} ready · downloading the rest"
    }
    Row(
        modifier.fillMaxWidth()
            .clickable { toggleKept(kind, playlistId, !kept) }
            .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Rounded.OfflinePin,
            null,
            tint = if (kept) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("Keep offline", style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = kept, onCheckedChange = { toggleKept(kind, playlistId, it) })
    }
}

private fun toggleKept(kind: String, playlistId: Long, keep: Boolean) {
    if (kind == "liked") OfflinePrefs.update { it.copy(autoLiked = keep) }
    else OfflinePrefs.setKept(playlistId, keep)
}

// ------------------------------------------------------------------ settings

/** Library → "Offline & storage". */
@Composable
fun offlineSettingsSubtitle(): String {
    val status by OfflineIndex.status.collectAsStateWithLifecycle()
    val s by OfflinePrefs.settings.collectAsStateWithLifecycle()
    val auto = buildList {
        if (s.autoLiked) add("liked")
        if (s.autoMostPlayed) add("most played")
        if (s.keptPlaylists.isNotEmpty()) add("${s.keptPlaylists.size} playlists")
    }
    return buildString {
        append("${songsLabel(status.savedCount)} play offline")
        if (auto.isNotEmpty()) append(" · auto-saves ${auto.joinToString(", ")}")
    }
}

@Composable
fun OfflineSettingsDialog(onDismiss: () -> Unit, onOpenSaved: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            OfflineSettingsContent(onDismiss, onOpenSaved)
        }
    }
}

@Composable
private fun OfflineSettingsContent(onBack: () -> Unit, onOpenSaved: () -> Unit) {
    val s by OfflinePrefs.settings.collectAsStateWithLifecycle()
    val status by OfflineIndex.status.collectAsStateWithLifecycle()
    val net by Connectivity.state.collectAsStateWithLifecycle()
    val playlists by remember { AppGraph.db.playlistDao().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val autoStates by remember { AppGraph.db.songDao().observeAutoSavedStates() }.collectAsStateWithLifecycle(emptyList())
    val storage by produceState<OfflineIndex.Storage?>(null) {
        while (true) {
            value = runCatching { OfflineIndex.storage() }.getOrNull()
            delay(2_000)
        }
    }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                Text("Offline & storage", style = MaterialTheme.typography.titleLarge)
            }
        }
        item(key = "summary") {
            Column(
                Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { onOpenSaved() }
                    .padding(18.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (status.online) Icons.Rounded.OfflinePin else Icons.Rounded.CloudOff,
                        null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "${songsLabel(status.savedCount)} play offline",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenSaved, enabled = status.savedCount > 0) { Text("See all") }
                }
                Text(
                    "${status.downloaded.size} downloaded · ${(status.cached - status.downloaded).size} saved while playing" +
                        if (!status.online) " · you're offline now" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                storage?.let { st ->
                    Spacer(Modifier.height(14.dp))
                    val limit = s.effectiveCacheBytes
                    LinearProgressIndicator(
                        progress = { (st.cacheBytes.toFloat() / limit).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Saved while playing ${bytesLabel(st.cacheBytes)} of ${bytesLabel(limit)} · downloads ${bytesLabel(st.downloadsBytes)} · ${bytesLabel(st.freeBytes)} free",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item(key = "h_play") { SectionTitle("While you listen") }
        item(key = "save_playing") {
            SwitchRow(Icons.Rounded.GraphicEq, "Save songs as you play", "Replays work without internet. A song you hear for 30 s is saved in full, even if you skip.", s.saveWhilePlaying) { v ->
                OfflinePrefs.update { it.copy(saveWhilePlaying = v) }
            }
        }
        item(key = "pre_save") {
            SwitchRow(Icons.AutoMirrored.Rounded.QueueMusic, "Save what's up next", "On Wi-Fi, the next 2 songs in your queue are saved ahead, so a lost signal doesn't stop the music.", s.preSaveUpNext, enabled = s.saveWhilePlaying) { v ->
                OfflinePrefs.update { it.copy(preSaveUpNext = v) }
            }
        }

        item(key = "h_auto") { SectionTitle("Download automatically") }
        item(key = "auto_status") {
            val done = autoStates.count { it == DL_DONE }
            val waiting = autoStates.count { it == DL_QUEUED }
            val running = autoStates.count { it == DL_RUNNING }
            val failed = autoStates.count { it == DL_FAILED }
            val parts = buildList {
                add("$done downloaded")
                if (running > 0) add("$running downloading")
                if (waiting > 0) add(
                    when {
                        s.wifiOnly && !net.unmetered -> "$waiting waiting for Wi-Fi"
                        !net.online -> "$waiting waiting for internet"
                        s.chargingOnly -> "$waiting waiting to charge"
                        else -> "$waiting waiting"
                    }
                )
                if (failed > 0) add("$failed couldn't download")
            }
            val lowSpace = (storage?.freeBytes ?: Long.MAX_VALUE) < AutoSave.MIN_FREE_BYTES
            Text(
                if (lowSpace) "Paused: your phone is almost out of space." else parts.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = if (lowSpace) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
        }
        item(key = "auto_liked") {
            SwitchRow(Icons.Rounded.Favorite, "Liked songs", "Every song you like is downloaded. Unlike it and the automatic download goes away.", s.autoLiked) { v ->
                OfflinePrefs.update { it.copy(autoLiked = v) }
            }
        }
        item(key = "auto_most") {
            SwitchRow(Icons.Rounded.Repeat, "Your most played", "Your top ${OfflineSettings.MOST_PLAYED_COUNT} songs from the last ${OfflineSettings.MOST_PLAYED_DAYS} days, kept up to date.", s.autoMostPlayed) { v ->
                OfflinePrefs.update { it.copy(autoMostPlayed = v) }
            }
        }
        if (playlists.isEmpty()) {
            item(key = "no_playlists") {
                Text(
                    "Make a playlist to keep it offline too.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        } else {
            items(playlists, key = { "pl_" + it.playlist.id }) { p ->
                SwitchRow(Icons.Rounded.LibraryMusic, p.playlist.name, "Playlist · ${songsLabel(p.songCount)}", p.playlist.id in s.keptPlaylists) { v ->
                    OfflinePrefs.setKept(p.playlist.id, v)
                }
            }
        }

        item(key = "h_when") { SectionTitle("When to download") }
        item(key = "wifi") {
            SwitchRow(Icons.Rounded.Wifi, "Wi-Fi only", "Automatic downloads and saving ahead wait for Wi-Fi. Songs you download yourself start right away.", s.wifiOnly) { v ->
                OfflinePrefs.update { it.copy(wifiOnly = v) }
            }
        }
        item(key = "charging") {
            SwitchRow(Icons.Rounded.BatteryChargingFull, "Only while charging", "Automatic downloads wait until your phone is plugged in.", s.chargingOnly) { v ->
                OfflinePrefs.update { it.copy(chargingOnly = v) }
            }
        }

        item(key = "h_space") { SectionTitle("Space for songs saved while playing") }
        item(key = "limit") {
            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    OfflineSettings.LIMIT_OPTIONS_MB.forEach { mb ->
                        FilterChip(
                            selected = s.cacheLimitMb == mb,
                            onClick = { OfflinePrefs.update { it.copy(cacheLimitMb = mb) } },
                            label = { Text(limitLabel(mb), maxLines = 1) },
                            enabled = s.saveWhilePlaying,
                        )
                    }
                }
                Text(
                    "When it's full, Sonora first removes songs you also downloaded, then half-saved ones, then the ones you haven't played in longest. Liked songs go last. Downloads never count toward this.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
            }
        }
        item(key = "clear") {
            SettingAction(Icons.Rounded.DeleteSweep, "Clear songs saved while playing", "Frees ${storage?.let { bytesLabel(it.cacheBytes) } ?: "space"}. Downloads stay.") {
                confirmClear = true
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Clear songs saved while playing?") },
            text = { Text("They'll need internet again until you replay them. Your downloads, likes and playlists stay.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    scope.launch { OfflineIndex.clearCache() }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .alpha(if (enabled) 1f else 0.5f)
            .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun SettingAction(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun bytesLabel(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return when {
        mb >= 1024 -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024)
        mb >= 10 -> "${mb.toInt()} MB"
        else -> String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
