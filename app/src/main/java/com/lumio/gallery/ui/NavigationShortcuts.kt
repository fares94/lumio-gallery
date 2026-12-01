package com.lumio.gallery.ui

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import com.lumio.gallery.R

internal data class Shortcut(val label: Int, val symbol: Int? = null, val icon: ImageVector? = null)

internal val shortcuts = linkedMapOf(
    "pictures" to Shortcut(R.string.ui_pictures, R.drawable.symbol_pictures),
    "albums" to Shortcut(R.string.ui_albums, R.drawable.symbol_albums),
    "collections" to Shortcut(R.string.ui_collections, R.drawable.symbol_collections),
    "videos" to Shortcut(R.string.menu_videos, icon = Icons.Outlined.Videocam),
    "fav" to Shortcut(R.string.menu_favourites, icon = Icons.Outlined.FavoriteBorder),
    "recent" to Shortcut(R.string.menu_recent, icon = Icons.Outlined.Schedule),
    "shots" to Shortcut(R.string.menu_shot_types, icon = Icons.Outlined.Category),
    "private" to Shortcut(R.string.menu_private_album, icon = Icons.Outlined.Lock),
    "trash" to Shortcut(R.string.menu_recycle_bin, icon = Icons.Outlined.Delete),
    "settings" to Shortcut(R.string.menu_settings, icon = Icons.Outlined.Settings),
    "studio" to Shortcut(R.string.menu_studio, icon = Icons.Outlined.PhotoLibrary)
)

internal data class NavigationShortcuts(val tabs: List<String>, val menu: List<String>) {
    fun move(source: String, target: String): NavigationShortcuts {
        val from = menu.indexOf(source)
        val to = menu.indexOf(target)
        if (from < 0 || to < 0 || from == to) return this
        return copy(menu = menu.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun swap(source: String, slot: Int): NavigationShortcuts {
        val previous = tabs.getOrNull(slot) ?: return this
        if (source !in menu) return this
        return NavigationShortcuts(tabs.mapIndexed { i, tab -> if (i == slot) source else tab },
            menu.map { if (it == source) previous else it })
    }

    fun save(context: Context) {
        preferences(context).edit().putString("destinations", (tabs + menu).joinToString(",")).apply()
    }

    companion object {
        private const val TAB_COUNT = 3
        val defaults = NavigationShortcuts(shortcuts.keys.take(TAB_COUNT), shortcuts.keys.drop(TAB_COUNT))

        private fun preferences(context: Context) =
            context.getSharedPreferences("lumio_navigation", Context.MODE_PRIVATE)

        fun load(context: Context): NavigationShortcuts {
            val order = preferences(context).getString("destinations", null)?.split(',').orEmpty()
            if (order.size != shortcuts.size || order.toSet() != shortcuts.keys) return defaults
            return NavigationShortcuts(order.take(TAB_COUNT), order.drop(TAB_COUNT))
        }
    }
}

@Composable
internal fun ShortcutIcon(shortcut: Shortcut, description: String?, tint: Color) {
    val symbol = shortcut.symbol
    if (symbol != null) Icon(painterResource(symbol), description, tint = tint)
    else Icon(checkNotNull(shortcut.icon), description, tint = tint)
}
