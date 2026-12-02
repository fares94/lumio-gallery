package com.lumio.gallery.ui.screens

import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.key
import com.lumio.gallery.ui.shortcuts
import com.lumio.gallery.ui.shortcutDrag
import com.lumio.gallery.ui.ShortcutIcon
import com.lumio.gallery.ui.NavigationShortcuts
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Gif
import androidx.compose.material.icons.outlined.Panorama
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.Prefs
import com.lumio.gallery.ui.theme.Appearance
import com.lumio.gallery.ui.theme.ThemeColor
import com.lumio.gallery.ui.theme.colorSchemeFor
import com.lumio.gallery.ui.theme.useDarkColors
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.scopeItems

@Composable
internal fun MenuPopup(
    expanded: Boolean, onDismiss: () -> Unit, navigation: NavigationShortcuts,
    onChange: (NavigationShortcuts) -> Unit, drag: com.lumio.gallery.ui.ShortcutDrag = remember { com.lumio.gallery.ui.ShortcutDrag() },
    onDestination: (String) -> Unit
) {
    if (!expanded) return
    var confirmReset by remember { mutableStateOf(false) }
    val width = (LocalConfiguration.current.screenWidthDp - 32).coerceIn(1, 360).dp
    Surface(Modifier.width(width), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp) {
        Column(Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * .62f).dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                if (drag.editing) {
                    Text(stringResource(R.string.nav_customize_hint), Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.nav_tab_count), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium)
                        for (count in 2..4) {
                            androidx.compose.material3.FilterChip(
                                selected = navigation.tabs.size == count,
                                onClick = { onChange(navigation.withTabCount(count)) },
                                label = { Text(stringResource(R.string.nav_tab_number, count)) },
                                modifier = Modifier.testTag("navigation-tab-count-$count")
                            )
                        }
                    }
                }
                navigation.menu.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                        row.forEach { destination ->
                            key(destination) {
                                val shortcut = shortcuts.getValue(destination)
                                Column(
                                    Modifier.weight(1f)
                                        .shortcutDrag(destination, drag, navigation.tabs + navigation.menu, null,
                                            { from, to -> onChange(navigation.drop(from, to)) })
                                        .clip(MaterialTheme.shapes.small)
                                        .background(if (drag.target == destination) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                        .clickable { if (!drag.editing) { onDismiss(); onDestination(destination) } }
                                        .padding(horizontal = 2.dp, vertical = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Surface(Modifier.size(48.dp), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                        Box(contentAlignment = Alignment.Center) {
                                            ShortcutIcon(shortcut, null, MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    Text(stringResource(shortcut.label), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                if (drag.editing) {
                    TextButton(onClick = { confirmReset = true }) { Text(stringResource(R.string.nav_reset)) }
                }
                TextButton(onClick = { drag.editing = !drag.editing }) {
                    Text(stringResource(if (drag.editing) R.string.label_done else R.string.nav_edit_layout))
                }
            }
        }
    }
    if (confirmReset && drag.editing) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.nav_reset_title)) },
            text = { Text(stringResource(R.string.nav_reset_message)) },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.label_cancel)) }
            },
            confirmButton = {
                TextButton(onClick = {
                    onChange(NavigationShortcuts.defaults)
                    confirmReset = false
                }) { Text(stringResource(R.string.nav_reset_confirm)) }
            }
        )
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    var autoPlay by remember { mutableStateOf(prefs.autoPlayVideos) }
    var startMuted by remember { mutableStateOf(prefs.startVideosMuted) }
    var showThemeColors by remember { mutableStateOf(false) }
    var widgetInterval by remember { mutableStateOf(com.lumio.gallery.widget.WidgetPhotos.interval(context)) }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(title = stringResource(R.string.menu_settings), onBack = onBack)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            Column(Modifier.selectableGroup()) {
                listOf("light" to R.string.settings_light, "dark" to R.string.settings_dark, "system" to R.string.settings_follow_system).forEach { (key, label) ->
                    val selected = Appearance.mode == key
                    ListItem(
                        headlineContent = { Text(stringResource(label)) },
                        leadingContent = { RadioButton(selected, onClick = null) },
                        modifier = Modifier.selectable(selected, role = Role.RadioButton) { Appearance.set(context, key) }
                    )
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.theme_color_title)) },
                supportingContent = { Text(stringResource(Appearance.color.label)) },
                trailingContent = { ThemeSwatch(MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable { showThemeColors = true }
            )
            Text("Video playback", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            ListItem(
                headlineContent = { Text("Auto-play videos") },
                trailingContent = { Switch(autoPlay, onCheckedChange = null) },
                modifier = Modifier.toggleable(autoPlay, role = Role.Switch) {
                    autoPlay = it
                    prefs.autoPlayVideos = it
                }
            )
            ListItem(
                headlineContent = { Text("Start videos muted") },
                trailingContent = { Switch(startMuted, onCheckedChange = null) },
                modifier = Modifier.toggleable(startMuted, role = Role.Switch) {
                    startMuted = it
                    prefs.startVideosMuted = it
                }
            )
            Text(stringResource(R.string.widget_settings), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(16.dp))
            Text(stringResource(R.string.widget_interval_limit), style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp))
            Text(stringResource(R.string.widget_minutes, widgetInterval), modifier = Modifier.padding(horizontal = 16.dp))
            androidx.compose.material3.Slider(
                value = widgetInterval.toFloat(),
                onValueChange = { widgetInterval = ((it + 2.5f).toInt() / 5) * 5 },
                onValueChangeFinished = { com.lumio.gallery.widget.WidgetPhotos.setInterval(context, widgetInterval) },
                valueRange = 15f..60f, steps = 8,
                modifier = Modifier.padding(horizontal = 16.dp).testTag("widget-interval")
            )
        }
    }
    if (showThemeColors) ThemeColorDialog(
        onDismiss = { showThemeColors = false },
        onSelect = {
            Appearance.setColor(context, it)
            showThemeColors = false
        }
    )
}

@Composable
private fun ThemeColorDialog(onDismiss: () -> Unit, onSelect: (ThemeColor) -> Unit) {
    val dark = useDarkColors(Appearance.mode, isSystemInDarkTheme())
    val direction = LocalLayoutDirection.current
    val title = stringResource(R.string.theme_color_title)
    val labels = ThemeColor.entries.map { stringResource(it.label) }
    val fallback = stringResource(R.string.theme_color_dynamic_fallback)
    val close = stringResource(R.string.theme_color_close)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Column(Modifier.fillMaxWidth().heightIn(max = 370.dp).verticalScroll(rememberScrollState()).selectableGroup()) {
                    ThemeColor.entries.forEachIndexed { index, theme ->
                        val selected = theme == Appearance.color
                        val palette = colorSchemeFor(theme, dark)
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected, role = Role.RadioButton) { onSelect(theme) },
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected, onClick = null)
                            ThemeSwatch(palette.primary, Modifier.testTag("theme-swatch-${theme.name}"))
                            Column {
                                Text(labels[index])
                                if (theme == ThemeColor.DYNAMIC && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                    Text(fallback, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(close) } }
    )
}

@Composable
private fun ThemeSwatch(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.size(22.dp).background(color, CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
    )
}

@Composable
fun ShotTypesScreen(vm: GalleryViewModel, onScope: (String) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val rows = listOf(
        Triple("similar_time", "Similar by name and time", Icons.Outlined.Category),
        Triple("videos", "Video", Icons.Outlined.Videocam),
        Triple("gif", "GIF", Icons.Outlined.Gif),
        Triple("pano", "Panorama", Icons.Outlined.Panorama),
        Triple("screenshots", "Screenshots", Icons.Outlined.PhoneAndroid)
    )
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(title = "Shot types", onBack = onBack)
        rows.forEach { (scope, label, _) ->
            val l = remember(items, favs) { if(scope=="similar_time")vm.albumItems(scope,items,favs,emptyMap(),emptyList())else scopeItems(scope, items, favs) }
            ListItem(
                headlineContent = { Text(label) },
                supportingContent = { Text("${l.size}") },
                leadingContent = {
                    val cover = l.firstOrNull()
                    if (cover != null) {
                        AsyncImage(
                            model = remember(cover.uri) { ImageRequest.Builder(ctx).data(cover.uri).size(160).build() },
                            contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small)
                        )
                    } else {
                        Box(Modifier.size(56.dp).clip(MaterialTheme.shapes.small).then(Modifier))
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clickable(enabled = l.isNotEmpty()) { onScope(scope) }
            )
        }
    }
}

@Composable
fun TrashScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val trash by vm.trash.collectAsState()
    val expired by vm.expiredTrash.collectAsState()
    val days by vm.trashDays.collectAsState()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var requestInProgress by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        requestInProgress = false
        vm.refresh()
        if (it.resultCode == android.app.Activity.RESULT_OK) selected = emptySet()
    }
    fun launchRequest(sender: () -> android.content.IntentSender) {
        if (requestInProgress) return
        requestInProgress = true
        runCatching { launcher.launch(IntentSenderRequest.Builder(sender()).build()) }.onFailure {
            requestInProgress = false
            android.widget.Toast.makeText(context, "Could not open the Android media request", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    val target: List<MediaItem> = if (selected.isEmpty()) trash else trash.filter { it.id in selected }
    val suffix = if (selected.isEmpty()) "all" else "${selected.size}"
    fun toggle(m: MediaItem) { selected = if (m.id in selected) selected - m.id else selected + m.id }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(title = stringResource(R.string.label_recycle_bin), subtitle = "${trash.size} items · 15 days", onBack = onBack)
            if(expired.isNotEmpty())TextButton(enabled = !requestInProgress, onClick={launchRequest { vm.deleteForeverIntent(expired) }}){Text(stringResource(R.string.label_delete_expired))}
            if (trash.isEmpty()) {
                EmptyState("Recycle bin is empty")
            } else {
                MediaGrid(
                    items = trash, favs = emptySet(), prefsKey = "trash", vm = vm,
                    selecting = true, selected = selected,
                    onClick = { toggle(it) }, onLongClick = { toggle(it) },
                    onDragSelect = { selected = it },
                    badge = { item -> days[item.id]?.let { if (it == 1) "1 day left" else "$it days left" } }
                )
            }
        }
        if (trash.isNotEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 8.dp
            ) {
                Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(enabled = !requestInProgress, onClick = {
                        launchRequest { vm.restoreIntent(target) }
                    }) {
                        Icon(Icons.Outlined.RestoreFromTrash, null)
                        Text("  Restore $suffix")
                    }
                    Button(enabled = !requestInProgress, onClick = {
                        launchRequest { vm.deleteForeverIntent(target) }
                    }) {
                        Icon(Icons.Outlined.DeleteForever, null)
                        Text("  Delete $suffix")
                    }
                }
            }
        }
    }

}
