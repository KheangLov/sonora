package com.sonora.music.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.sonora.music.AppGraph
import com.sonora.music.quick.AppShortcuts
import com.sonora.music.quick.QuickAction
import com.sonora.music.ui.theme.SonoraTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val openPlayer = mutableStateOf(false)
    private val quickAction = mutableStateOf<QuickAction?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        AppGraph.player.connect()
        // A rotation recreates the activity with the same intent: don't run its shortcut twice.
        if (savedInstanceState == null) handle(intent)
        // Long-press menu on the launcher icon. Off the main thread: it talks to the launcher.
        AppGraph.scope.launch { runCatching { AppShortcuts.install(applicationContext) } }

        setContent {
            SonoraTheme {
                SonoraRoot(
                    openPlayerRequest = openPlayer.value,
                    onPlayerRequestHandled = { openPlayer.value = false },
                    quickAction = quickAction.value,
                    onQuickActionHandled = { quickAction.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) openPlayer.value = true
        // Long-press on the Quick Settings tile.
        if (intent.action == TileService.ACTION_QS_TILE_PREFERENCES) openPlayer.value = true
        QuickAction.from(intent)?.let { quickAction.value = it }
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
    }
}
