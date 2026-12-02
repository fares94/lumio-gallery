package com.lumio.gallery.ui

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import com.lumio.gallery.R

internal data class Shortcut(
    val label: Int, val symbol: Int? = null, val icon: ImageVector? = null, val tabLabel: Int = label
)

internal const val BACKUP_ROUTE = "backup"

internal val shortcuts = linkedMapOf(
    "pictures" to Shortcut(R.string.ui_pictures, R.drawable.symbol_pictures),
    "albums" to Shortcut(R.string.ui_albums, R.drawable.symbol_albums),
    "collections" to Shortcut(R.string.ui_collections, R.drawable.symbol_collections),
    "videos" to Shortcut(R.string.menu_videos, icon = Icons.Outlined.Videocam),
    "fav" to Shortcut(R.string.menu_favourites, icon = Icons.Outlined.FavoriteBorder),
    BACKUP_ROUTE to Shortcut(R.string.backup_to_usb, icon = Icons.Rounded.Usb, tabLabel = R.string.backup_settings),
    "recent" to Shortcut(R.string.menu_recent, icon = Icons.Outlined.Schedule),
    "shots" to Shortcut(R.string.menu_shot_types, icon = Icons.Outlined.Category),
    "private" to Shortcut(R.string.menu_private_album, icon = Icons.Outlined.Lock),
    "trash" to Shortcut(R.string.menu_recycle_bin, icon = Icons.Outlined.Delete),
    "settings" to Shortcut(R.string.menu_settings, icon = Icons.Outlined.Settings),
    "studio" to Shortcut(R.string.menu_studio, icon = Icons.Outlined.PhotoLibrary),
    "find-duplicates" to Shortcut(R.string.find_duplicates, icon = Icons.Outlined.ContentCopy),
    "memories" to Shortcut(R.string.on_this_day, icon = Icons.Outlined.Event)
)

internal data class NavigationShortcuts(val tabs: List<String>, val menu: List<String>) {
    fun drop(source: String, target: String): NavigationShortcuts {
        val order = (tabs + menu).toMutableList()
        val from = order.indexOf(source)
        val to = order.indexOf(target)
        if (from < 0 || to < 0 || from == to) return this
        if ((from < tabs.size) == (to < tabs.size)) order.add(to, order.removeAt(from))
        else {
            order[from] = target
            order[to] = source
        }
        return NavigationShortcuts(order.take(tabs.size), order.drop(tabs.size))
    }

    fun withTabCount(count: Int): NavigationShortcuts {
        require(count in 2..4)
        val order = tabs + menu
        return NavigationShortcuts(order.take(count), order.drop(count))
    }

    fun save(context: Context) {
        preferences(context).edit().putString("destinations", (tabs + menu).joinToString(","))
            .putInt("tab_count", tabs.size).apply()
    }

    companion object {
        private const val TAB_COUNT = 3
        val defaults = NavigationShortcuts(shortcuts.keys.take(TAB_COUNT), shortcuts.keys.drop(TAB_COUNT))

        private fun preferences(context: Context) =
            context.getSharedPreferences("lumio_navigation", Context.MODE_PRIVATE)

        fun load(context: Context): NavigationShortcuts {
            val preferences = preferences(context)
            val count = preferences.getInt("tab_count", TAB_COUNT).coerceIn(2, 4)
            val order = preferences.getString("destinations", null)?.split(',').orEmpty()
            if (order.size < count || order.distinct().size != order.size || order.any { it !in shortcuts }) return defaults
            val complete = order + shortcuts.keys.filterNot { it in order }
            return NavigationShortcuts(complete.take(count), complete.drop(count))
        }
    }
}

@Composable
internal fun ShortcutIcon(shortcut: Shortcut, description: String?, tint: Color) {
    val symbol = shortcut.symbol
    if (symbol != null) Icon(painterResource(symbol), description, tint = tint)
    else Icon(checkNotNull(shortcut.icon), description, tint = tint)
}


internal class ShortcutDrag {
    val bounds = mutableMapOf<String, Rect>()
    var target by mutableStateOf<String?>(null)
    var editing by mutableStateOf(false)
}

@Composable
internal fun Modifier.shortcutDrag(
    route: String, drag: ShortcutDrag?, targets: List<String>,
    onDragAbove: (() -> Unit)?, onDrop: (String, String) -> Unit
): Modifier {
    if (drag == null) return this
    val reveal by rememberUpdatedState(onDragAbove)
    val drop by rememberUpdatedState(onDrop)
    val actions = targets.filterNot { it == route }.map { target ->
        val label = androidx.compose.ui.res.stringResource(R.string.nav_drop_at,
            androidx.compose.ui.res.stringResource(shortcuts.getValue(target).label))
        CustomAccessibilityAction(label) { drop(route, target); true }
    }
    DisposableEffect(route, drag) {
        onDispose { drag.bounds.remove(route) }
    }
    return this.onGloballyPositioned { drag.bounds[route] = it.boundsInRoot() }
        .semantics { customActions = actions }
        .pointerInput(route, drag) {
            var point = Offset.Zero
            detectDragGesturesAfterLongPress(
                onDragStart = { offset ->
                    point = (drag.bounds[route]?.topLeft ?: Offset.Zero) + offset
                    drag.editing = true
                    drag.target = route
                },
                onDragEnd = {
                    drag.target?.let { drop(route, it) }
                    drag.target = null
                },
                onDragCancel = { drag.target = null }
            ) { change, delta ->
                change.consume()
                point += delta
                if (drag.bounds[route]?.let { point.y < it.top - 8.dp.toPx() } == true) reveal?.invoke()
                drag.target = drag.bounds.entries.firstOrNull { it.value.contains(point) }?.key
            }
        }
}
