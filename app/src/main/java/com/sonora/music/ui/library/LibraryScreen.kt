@file:OptIn(ExperimentalFoundationApi::class)

package com.sonora.music.ui.library

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.ui.platform.LocalContext
import com.sonora.music.data.backup.LibraryBackup
import com.sonora.music.data.update.AppUpdater
import com.sonora.music.ui.components.toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.music.AppGraph
import com.sonora.music.data.db.PlaylistWithCount
import com.sonora.music.data.model.songsLabel
import com.sonora.music.ui.components.Artwork
import com.sonora.music.ui.components.SkeletonRow
import com.sonora.music.data.youtube.YtCollection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sonora.music.ui.components.EmptyState
import com.sonora.music.ui.components.NameDialog
import com.sonora.music.ui.components.pressScale
import com.sonora.music.ui.components.rememberEntranceTracker
import com.sonora.music.ui.components.riseIn
import com.sonora.music.ui.theme.ThemeStore
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.rounded.Palette
import kotlinx.coroutines.launch

val LikedGradient = listOf(Color(0xFF5B3FFF), Color(0xFF9D8CFF))
val DownloadsGradient = listOf(Color(0xFF5D7A00), Color(0xFFC6F432))
val HistoryGradient = listOf(Color(0xFFB4410E), Color(0xFFFF9A5A))
val YouTubeGradient = listOf(Color(0xFF9B0F0F), Color(0xFFFF4E45))
val DislikedGradient = listOf(Color(0xFF3A3A44), Color(0xFF7A7A88))

@Composable
private fun ConnectYouTubeCard(onSignIn: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3A0D0D), Color(0xFF1C1C21))))
            .padding(18.dp)
    ) {
        Text("Connect YouTube Music", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(
            "Get your personal mixes, Quick picks, liked music and playlists right here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        Button(onClick = onSignIn) { Text("Sign in with Google") }
    }
}

@Composable
private fun AccountRow(name: String?, photo: String?, onSignOut: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(photo, Modifier.size(40.dp), 20.dp, 120)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name ?: "YouTube Music", style = MaterialTheme.typography.titleSmall)
            Text("Connected", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        TextButton(onClick = onSignOut) { Text("Sign out") }
    }
}

@Composable
fun LibraryScreen(
    bottomPadding: Dp,
    onOpenCollection: (String) -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onSignIn: () -> Unit,
    onOpenRemote: (YtCollection) -> Unit,
    onOpenAppearance: () -> Unit = {},
) {
    val songs = AppGraph.db.songDao()
    val entrance = rememberEntranceTracker()
    val look by ThemeStore.settings.collectAsStateWithLifecycle()
    val account by AppGraph.account.state.collectAsStateWithLifecycle()
    val ytPlaylists by produceState<List<YtCollection>?>(null, account?.cookie) {
        value = if (account == null) null
        else runCatching { withContext(Dispatchers.IO) { AppGraph.ytMusic.libraryPlaylists() } }.getOrElse { emptyList() }
    }
    val playlists by remember { AppGraph.db.playlistDao().observeAll() }.collectAsStateWithLifecycle(emptyList())
    val likedCount by remember { songs.likedCount() }.collectAsStateWithLifecycle(0)
    val downloadCount by remember { songs.downloadCount() }.collectAsStateWithLifecycle(0)
    val dislikedCount by remember { songs.dislikedCount() }.collectAsStateWithLifecycle(0)
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PlaylistWithCount?>(null) }
    var deleting by remember { mutableStateOf<PlaylistWithCount?>(null) }
    val context = LocalContext.current
    // Outlives this screen, so a restore isn't cut off if you switch tabs.
    val scope = remember { AppGraph.scope }
    val appContext = context.applicationContext
    val update by AppUpdater.state.collectAsStateWithLifecycle()
    var restoreAsk by remember { mutableStateOf<Uri?>(null) }
    var offlineSettings by remember { mutableStateOf(false) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch(Dispatchers.Main) {
            runCatching { LibraryBackup.export(appContext, uri) }
                .onSuccess { appContext.toast("Backed up ${songsLabel(it.songs)} and ${it.playlists} playlists") }
                .onFailure { appContext.toast("Backup failed: ${it.message}") }
        }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreAsk = uri
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottomPadding + 16.dp)) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Your Library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onOpenAppearance) { Icon(Icons.Rounded.Palette, "Appearance") }
                IconButton(onClick = { creating = true }) { Icon(Icons.Rounded.Add, "New playlist") }
            }
        }
        item(key = "account") {
            val acc = account
            if (acc == null) {
                ConnectYouTubeCard(onSignIn)
            } else {
                AccountRow(acc.name, acc.photo, onSignOut = {
                    AppGraph.account.signOut()
                    AppGraph.youtube.clearHomeCache()
                })
            }
        }
        item(key = "liked") {
            LibraryTile(modifier = Modifier.riseIn(entrance, "liked", 0), title = "Liked Songs", subtitle = songsLabel(likedCount), icon = Icons.Rounded.Favorite, gradient = LikedGradient) { onOpenCollection("liked") }
        }
        item(key = "downloads") {
            LibraryTile("Downloads", "${songsLabel(downloadCount)} • available offline", Icons.Rounded.DownloadForOffline, DownloadsGradient, Modifier.riseIn(entrance, "downloads", 1)) {
                onOpenCollection("downloads")
            }
        }
        item(key = "history") {
            LibraryTile("Recently played", "Your listening history", Icons.Rounded.History, HistoryGradient, Modifier.riseIn(entrance, "history", 2)) { onOpenCollection("history") }
        }
        item(key = "disliked") {
            LibraryTile("Disliked songs", "$dislikedCount hidden • tap to undo", Icons.Rounded.ThumbDown, DislikedGradient, Modifier.riseIn(entrance, "disliked", 3)) {
                onOpenCollection("disliked")
            }
        }
        if (account != null) {
            item(key = "yt_header") {
                Text(
                    "From YouTube Music",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp),
                )
            }
            item(key = "yt_liked") {
                LibraryTile("Liked music", "Your YouTube likes", Icons.Rounded.ThumbUp, YouTubeGradient) {
                    onOpenRemote(AppGraph.ytMusic.likedMusic())
                }
            }
            val remote = ytPlaylists
            if (remote == null) {
                items(3) { SkeletonRow() }
            } else {
                items(remote, key = { "yt_" + it.id }) { c ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenRemote(c) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Artwork(c.thumbnail, Modifier.size(60.dp), 8.dp, 200)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(c.subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item(key = "playlists_header") {
            Text(
                "Playlists",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp),
            )
        }
        if (playlists.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "Make your first playlist",
                    message = "Long-press any song and choose \"Add to playlist\".",
                ) {
                    Button(onClick = { creating = true }) { Text("Create playlist") }
                }
            }
        } else {
            items(playlists, key = { it.playlist.id }) { p ->
                PlaylistRow(
                    p,
                    onClick = { onOpenPlaylist(p.playlist.id) },
                    onRename = { renaming = p },
                    onDelete = { deleting = p },
                )
            }
        }
        item(key = "data_header") {
            Text(
                "Your data & app",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp),
            )
        }
        item(key = "appearance") {
            SettingRow(Icons.Rounded.Palette, "Appearance", "${look.palette.label} theme · ${look.surface.label} · motion ${look.motion.label.lowercase()}") {
                onOpenAppearance()
            }
        }
        item(key = "backup") {
            SettingRow(Icons.Rounded.Backup, "Back up library", "Save likes, playlists and history to a file") {
                val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                backupLauncher.launch("sonora-backup-$day.json")
            }
        }
        item(key = "restore") {
            SettingRow(Icons.Rounded.Restore, "Restore from backup", "Add a backup file's likes and playlists back") {
                restoreLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*"))
            }
        }
        item(key = "update") {
            val subtitle = when (val u = update) {
                AppUpdater.State.Checking -> "Checking for updates…"
                is AppUpdater.State.Available -> "Sonora ${u.release.versionName} is available · tap to update"
                is AppUpdater.State.Downloading -> "Downloading update… ${(u.progress * 100).toInt()}%"
                is AppUpdater.State.Ready -> "Update downloaded · tap to install"
                is AppUpdater.State.KeyMismatch -> "Update needs a one-time reinstall · tap for steps"
                is AppUpdater.State.Failed -> u.message
                AppUpdater.State.UpToDate -> "You have the newest version"
                AppUpdater.State.Idle -> "Tap to check for updates"
            }
            SettingRow(Icons.Rounded.SystemUpdate, "Sonora ${AppUpdater.currentVersionName}", subtitle) {
                when (val u = update) {
                    is AppUpdater.State.Available -> AppUpdater.download(context, u.release)
                    is AppUpdater.State.Ready -> AppUpdater.install(context, u.file)
                    is AppUpdater.State.Downloading, AppUpdater.State.Checking -> AppUpdater.showDialog()
                    is AppUpdater.State.KeyMismatch -> AppUpdater.showDialog()
                    else -> {
                        AppUpdater.showDialog()
                        AppUpdater.checkNow(context)
                    }
                }
            }
        }
        item(key = "offline_storage") {
            SettingRow(Icons.Rounded.OfflinePin, "Offline & storage", com.sonora.music.ui.offline.offlineSettingsSubtitle()) {
                offlineSettings = true
            }
        }
    }

    if (offlineSettings) {
        com.sonora.music.ui.offline.OfflineSettingsDialog(
            onDismiss = { offlineSettings = false },
            onOpenSaved = {
                offlineSettings = false
                onOpenCollection("offline")
            },
        )
    }

    restoreAsk?.let { uri ->
        AlertDialog(
            onDismissRequest = { restoreAsk = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Restore this backup?") },
            text = { Text("Its likes, playlists and history are added to what you have now. Nothing here is deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    restoreAsk = null
                    scope.launch(Dispatchers.Main) {
                        runCatching { LibraryBackup.restore(appContext, uri) }
                            .onSuccess { appContext.toast("Restored ${it.liked} liked songs and ${it.playlists} playlists") }
                            .onFailure { appContext.toast("Restore failed: ${it.message}") }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreAsk = null }) { Text("Cancel") } },
        )
    }
    if (creating) {
        NameDialog(
            title = "New playlist",
            confirmLabel = "Create",
            onConfirm = { name -> AppGraph.scope.launch { AppGraph.library.createPlaylist(name) } },
            onDismiss = { creating = false },
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Delete \"${p.playlist.name}\"?") },
            text = { Text("The playlist goes away. Its songs stay in your library, likes and downloads.") },
            confirmButton = {
                TextButton(onClick = {
                    AppGraph.scope.launch { AppGraph.library.deletePlaylist(p.playlist.id) }
                    deleting = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    renaming?.let { p ->
        NameDialog(
            title = "Rename playlist",
            initial = p.playlist.name,
            onConfirm = { name -> AppGraph.scope.launch { AppGraph.library.renamePlaylist(p.playlist.id, name) } },
            onDismiss = { renaming = null },
        )
    }
}

@Composable
private fun SettingRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LibraryTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    gradient: List<Color>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.pressScale(interaction, 0.9f).size(60.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(gradient)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(28.dp)) }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PlaylistRow(p: PlaylistWithCount, onClick: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = { menu = true })
            .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(p.cover, Modifier.size(60.dp), 8.dp, 200)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(p.playlist.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val kept = p.playlist.id in com.sonora.music.data.offline.OfflinePrefs.settings.collectAsStateWithLifecycle().value.keptPlaylists
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (kept) com.sonora.music.ui.offline.SavedMark()
                Text("Playlist • ${songsLabel(p.songCount)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Rounded.MoreVert, "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                    onClick = { menu = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text("Delete") },
                    leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                    onClick = { menu = false; onDelete() },
                )
            }
        }
    }
}
