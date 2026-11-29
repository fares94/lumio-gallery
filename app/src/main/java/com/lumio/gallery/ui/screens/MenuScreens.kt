package com.lumio.gallery.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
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
fun MenuPopup(expanded: Boolean, onDismiss: () -> Unit, onDestination: (String) -> Unit) {
    val entries = listOf(
        Triple(Icons.Outlined.Videocam, stringResource(R.string.menu_videos), "videos"),
        Triple(Icons.Outlined.FavoriteBorder, stringResource(R.string.menu_favourites), "fav"),
        Triple(Icons.Outlined.Schedule, stringResource(R.string.menu_recent), "recent"),
        Triple(Icons.Outlined.Category, stringResource(R.string.menu_shot_types), "shots"),
        Triple(Icons.Outlined.Lock, stringResource(R.string.menu_private_album), "private"),
        Triple(Icons.Outlined.Delete, stringResource(R.string.menu_recycle_bin), "trash"),
        Triple(Icons.Outlined.Settings, stringResource(R.string.menu_settings), "settings"),
        Triple(Icons.Outlined.PhotoLibrary, stringResource(R.string.menu_studio), "studio")
    )
    val width = (LocalConfiguration.current.screenWidthDp - 32).coerceIn(1, 360).dp
    if (!expanded) return
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(gap) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize
            ): IntOffset = IntOffset(
                (anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2)
                    .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0)
            )
        }
    }
    Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(
            modifier = Modifier.width(width),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 8.dp
        ) {
            Column(Modifier.padding(vertical = 6.dp)) {
                entries.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                        row.forEach { (icon, label, destination) ->
                            Column(
                                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable {
                                    onDismiss()
                                    onDestination(destination)
                                }.padding(horizontal = 2.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Surface(
                                    modifier = Modifier.size(48.dp),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Box(contentAlignment = Alignment.Center) { Icon(icon, null) }
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { Prefs(context) }
    var autoPlay by remember { mutableStateOf(prefs.autoPlayVideos) }
    var startMuted by remember { mutableStateOf(prefs.startVideosMuted) }
    var showThemeColors by remember { mutableStateOf(false) }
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
                            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                        )
                    } else {
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).then(Modifier))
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
    var confirmDelete by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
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
            ScreenHeader(title = "Recycle bin", subtitle = "${trash.size} items · 15 days", onBack = onBack)
            if(expired.isNotEmpty())TextButton(enabled = !requestInProgress, onClick={confirmDelete=expired}){Text("Review expired items")}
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
                shape = RoundedCornerShape(32.dp),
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
                        confirmDelete = target
                    }) {
                        Icon(Icons.Outlined.DeleteForever, null)
                        Text("  Delete $suffix")
                    }
                }
            }
        }
    }
    if (confirmDelete.isNotEmpty()) DeleteMediaSheet(
        items = confirmDelete,
        permanent = true,
        onCancel = { confirmDelete = emptyList() },
        onDelete = {
            val batch = confirmDelete
            confirmDelete = emptyList()
            launchRequest { vm.deleteForeverIntent(batch) }
        }
    )
}
