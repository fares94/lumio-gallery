package com.lumio.gallery.ui.screens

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
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.scopeItems

@Composable
private fun MenuRow(icon: ImageVector, title: String, count: Int?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        leadingContent = { Icon(icon, contentDescription = null) },
        trailingContent = { if (count != null) Text("$count", color = MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
fun MenuScreen(onScope: (String) -> Unit, onShots: () -> Unit, onTrash: () -> Unit, onPrivate: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(title = "Menu")
        var settings by remember { mutableStateOf(false) }
        Spacer(Modifier.weight(1f))
        val rows = listOf(
            Triple(Icons.Outlined.FavoriteBorder, stringResource(R.string.menu_favourites), { onScope("fav") }),
            Triple(Icons.Outlined.Lock, stringResource(R.string.menu_private_album), onPrivate),
            Triple(Icons.Outlined.Schedule, stringResource(R.string.menu_recent), { onScope("recent") }),
            Triple(Icons.Outlined.Delete, stringResource(R.string.menu_recycle_bin), onTrash),
            Triple(Icons.Outlined.Settings, stringResource(R.string.menu_settings), { settings = true }),
            Triple(Icons.Outlined.Category, stringResource(R.string.menu_shot_types), onShots),
            Triple(Icons.Outlined.Videocam, stringResource(R.string.menu_videos), { onScope("videos") })
        ).sortedWith(compareBy(java.text.Collator.getInstance(LocalConfiguration.current.locales[0])) { it.second })
        rows.chunked(4).forEach { row -> Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.SpaceEvenly){row.forEach{(icon,label,action)->Column(Modifier.weight(1f).clickable(onClick=action).padding(4.dp),horizontalAlignment=Alignment.CenterHorizontally){Surface(shape=CircleShape,color=MaterialTheme.colorScheme.surfaceContainerHigh,modifier=Modifier.size(52.dp)){Box(contentAlignment=Alignment.Center){Icon(icon,label)}};Text(label,style=MaterialTheme.typography.labelSmall,modifier=Modifier.padding(top=6.dp))}}} }
        Spacer(Modifier.height(92.dp))
        val context = LocalContext.current
        if(settings)AlertDialog(onDismissRequest={settings=false},title={Text("Appearance")},text={Column{
        listOf("dark" to "Dark", "system" to "Follow system", "light" to "Light").sortedWith(compareBy(java.text.Collator.getInstance(LocalConfiguration.current.locales[0])) { it.second }).forEach { (key,label) ->
            ListItem(headlineContent = { Text(label) }, leadingContent = { androidx.compose.material3.RadioButton(selected = com.lumio.gallery.ui.theme.Appearance.mode == key, onClick = { com.lumio.gallery.ui.theme.Appearance.set(context,key) }) }, modifier = Modifier.clickable { com.lumio.gallery.ui.theme.Appearance.set(context,key) })
        }
        }},confirmButton={TextButton(onClick={settings=false}){Text("Done")}})
    }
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
    val trash by vm.trash.collectAsState()
    val expired by vm.expiredTrash.collectAsState()
    val days by vm.trashDays.collectAsState()
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirmDelete by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.refresh()
        selected = emptySet()
    }
    val target: List<MediaItem> = if (selected.isEmpty()) trash else trash.filter { it.id in selected }
    val suffix = if (selected.isEmpty()) "all" else "${selected.size}"
    fun toggle(m: MediaItem) { selected = if (m.id in selected) selected - m.id else selected + m.id }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenHeader(title = "Recycle bin", subtitle = "${trash.size} items · 15 days", onBack = onBack)
            if(expired.isNotEmpty())TextButton(onClick={confirmDelete=expired}){Text("Review expired items")}
            if (trash.isEmpty()) {
                EmptyState("Recycle bin is empty")
            } else {
                MediaGrid(
                    items = trash, favs = emptySet(), prefsKey = "trash", vm = vm,
                    selecting = true, selected = selected,
                    onClick = { toggle(it) }, onLongClick = { toggle(it) },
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
                    FilledTonalButton(onClick = {
                        launcher.launch(IntentSenderRequest.Builder(vm.restoreIntent(target)).build())
                    }) {
                        Icon(Icons.Outlined.RestoreFromTrash, null)
                        Text("  Restore $suffix")
                    }
                    Button(onClick = {
                        confirmDelete = target
                    }) {
                        Icon(Icons.Outlined.DeleteForever, null)
                        Text("  Delete $suffix")
                    }
                }
            }
        }
    }
    if (confirmDelete.isNotEmpty()) AlertDialog(
        onDismissRequest = { confirmDelete = emptyList() },
        title = { Text("Permanently delete ${confirmDelete.size} items?") },
        text = { Text("These items will be removed from this device.") },
        confirmButton = {
            TextButton(onClick = {
                val request = vm.deleteForeverIntent(confirmDelete)
                confirmDelete = emptyList()
                launcher.launch(IntentSenderRequest.Builder(request).build())
            }) { Text("Delete forever") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = emptyList() }) { Text("Cancel") } }
    )

}
