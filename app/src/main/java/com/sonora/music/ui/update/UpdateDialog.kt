package com.sonora.music.ui.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.music.data.update.AppUpdater
import com.sonora.music.data.update.AppUpdater.State

/** "Update available" and the download / install steps. Library > App shows the same status. */
@Composable
fun UpdateDialog() {
    val context = LocalContext.current
    val state by AppUpdater.state.collectAsStateWithLifecycle()
    val prompt by AppUpdater.prompt.collectAsStateWithLifecycle()
    // Closing the dialog hides it until the next step (or until Library asks for it again).
    var hidden by remember(state::class, prompt) { mutableStateOf(false) }
    if (hidden) return
    val close = { hidden = true }

    when (val s = state) {
        is State.Available -> {
            // At startup, "Later" means don't ask again for this version.
            if (prompt == 0 && AppUpdater.isSnoozed(context, s.release)) return
            AlertDialog(
                onDismissRequest = close,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = { Text("Update available") },
                text = {
                    Text(
                        "Sonora ${s.release.versionName} is ready (you have ${AppUpdater.currentVersionName}). " +
                            "It installs over this version and keeps your likes, playlists and downloads.",
                    )
                },
                confirmButton = { TextButton(onClick = { AppUpdater.download(context, s.release) }) { Text("Update") } },
                dismissButton = {
                    TextButton(onClick = { AppUpdater.snooze(context, s.release); close() }) { Text("Later") }
                },
            )
        }
        is State.Downloading -> AlertDialog(
            onDismissRequest = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Downloading update") },
            text = {
                Column {
                    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("${(s.progress * 100).toInt()}% of Sonora ${s.release.versionName}")
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Hide") } },
        )
        is State.Ready -> AlertDialog(
            onDismissRequest = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Ready to install") },
            text = {
                Text(
                    "Tap Install, then Update on Android's screen. The first time, Android asks you to " +
                        "allow Sonora to install apps: turn that on, come back and tap Install again.",
                )
            },
            confirmButton = { TextButton(onClick = { AppUpdater.install(context, s.file) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = close) { Text("Later") } },
        )
        is State.KeyMismatch -> AlertDialog(
            onDismissRequest = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("One reinstall needed") },
            text = {
                Text(
                    "This update is signed with a new key, so Android won't install it over the Sonora you have. " +
                        "Back up your library first (Library > Back up library), uninstall Sonora, install " +
                        "Sonora ${s.release.versionName}, then restore the backup. After that, updates install in place.",
                )
            },
            confirmButton = { TextButton(onClick = close) { Text("OK") } },
        )
        is State.Failed -> if (prompt > 0 || s.release != null) AlertDialog(
            onDismissRequest = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = { Text("Update") },
            text = { Text(s.message) },
            confirmButton = {
                val release = s.release
                if (release != null) {
                    TextButton(onClick = { AppUpdater.download(context, release) }) { Text("Try again") }
                } else {
                    TextButton(onClick = close) { Text("OK") }
                }
            },
            dismissButton = { if (s.release != null) TextButton(onClick = close) { Text("Close") } },
        )
        else -> Unit
    }
}
