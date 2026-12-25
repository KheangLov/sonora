package com.sonora.music.quick

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.sonora.music.R
import com.sonora.music.ui.MainActivity

/**
 * Things you can jump straight into from outside the app: the launcher icon's long-press menu,
 * the Quick Settings tile and its long-press.
 */
enum class QuickAction(val action: String) {
    SEARCH("com.sonora.music.action.SEARCH"),
    SHUFFLE_LIKED("com.sonora.music.action.SHUFFLE_LIKED"),
    RESUME("com.sonora.music.action.RESUME"),
    DOWNLOADS("com.sonora.music.action.DOWNLOADS"),
    ;

    companion object {
        fun from(intent: Intent?): QuickAction? {
            val a = intent?.action ?: return null
            return entries.firstOrNull { it.action == a }
        }
    }
}

/** The launcher icon's long-press menu (app shortcuts). */
object AppShortcuts {
    /** Bump when the list below changes, so phones that already have the old list get the new one. */
    private const val VERSION = 1

    fun install(context: Context) {
        val prefs = context.getSharedPreferences("shortcuts", Context.MODE_PRIVATE)
        if (prefs.getInt("version", 0) == VERSION && ShortcutManagerCompat.getDynamicShortcuts(context).isNotEmpty()) return
        val list = listOf(
            shortcut(context, "resume", "Continue", "Continue listening", R.drawable.ic_sc_resume, QuickAction.RESUME),
            shortcut(context, "shuffle_liked", "Shuffle liked", "Shuffle your liked songs", R.drawable.ic_sc_shuffle, QuickAction.SHUFFLE_LIKED),
            shortcut(context, "search", "Search", "Search music", R.drawable.ic_sc_search, QuickAction.SEARCH),
            shortcut(context, "downloads", "Downloads", "Play downloads (offline)", R.drawable.ic_sc_downloads, QuickAction.DOWNLOADS),
        )
        val ok = runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, list) }.getOrDefault(false)
        if (ok) prefs.edit().putInt("version", VERSION).apply()
    }

    private fun shortcut(context: Context, id: String, short: String, long: String, icon: Int, action: QuickAction) =
        ShortcutInfoCompat.Builder(context, id)
            .setShortLabel(short)
            .setLongLabel(long)
            .setIcon(IconCompat.createWithResource(context, icon))
            .setIntent(
                Intent(context, MainActivity::class.java)
                    .setAction(action.action)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            .build()
}
