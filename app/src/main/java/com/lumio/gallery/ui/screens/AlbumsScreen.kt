package com.lumio.gallery.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.pinchColumns
import com.lumio.gallery.ui.scopeItems

private data class AlbumEntry(val scope: String, val name: String, val count: Int, val cover: MediaItem?)

private fun buildAlbums(items: List<MediaItem>, favs: Set<Long>): Pair<List<AlbumEntry>, List<AlbumEntry>> {
    val buckets = items.groupBy { it.bucketId }.map { (id, l) ->
        AlbumEntry("bucket_$id", l.first().bucketName, l.size, l.first())
    }
    val ess = mutableListOf<AlbumEntry>()
    if (items.isNotEmpty()) ess += AlbumEntry("all", "Recent", items.size, items.first())
    ess += buckets.filter { it.name.equals("Camera", true) }
    ess += buckets.filter { it.name.startsWith("Screenshot", true) }
    val favList = items.filter { it.id in favs }
    if (favList.isNotEmpty()) ess += AlbumEntry("fav", "Favourites", favList.size, favList.first())
    ess += buckets.filter { it.name.equals("Download", true) }
    val used = ess.map { it.scope }.toSet()
    val others = buckets.filter { it.scope !in used }.sortedByDescending { it.cover?.dateMs ?: 0L }
    return ess to others
}

@Composable
fun AlbumCard(name: String, count: Int, cover: MediaItem?, aspect: Float, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Box(
        Modifier.aspectRatio(aspect).clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(onClick = onClick)
    ) {
        if (cover != null) {
            AsyncImage(
                model = remember(cover.uri) { ImageRequest.Builder(ctx).data(cover.uri).size(480).build() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0xCC000000)))
            )
        )
        Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
            Text(
                name, color = Color.White, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("$count", color = Color(0xB3FFFFFF), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun AlbumsScreen(vm: GalleryViewModel, onSearch: () -> Unit, onOpen: (String) -> Unit) {
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    var cols by remember { mutableIntStateOf(vm.columns("albums", 3)) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    val (essentialsAll, othersAll) = remember(items, favs) { buildAlbums(items, favs) }
    val essentials = essentialsAll.filter { it.name.contains(query, ignoreCase = true) }
    val others = othersAll.filter { it.name.contains(query, ignoreCase = true) }
    val aspect = if (cols == 1) 1.8f else 0.8f

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(title = "Albums", subtitle = "${essentialsAll.size + othersAll.size} albums") {
            IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "Smart search") }
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                Icon(if (searching) Icons.Outlined.Close else Icons.Outlined.FilterList, contentDescription = "Filter albums")
            }
        }
        if (searching) {
            TextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Search albums") },
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (items.isEmpty()) {
            EmptyState("No photos found")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                modifier = Modifier.fillMaxSize().pinchColumns(cols, 1, 4) {
                    cols = it
                    vm.setColumns("albums", it)
                },
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (essentials.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Essential albums", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 6.dp))
                    }
                    items(essentials, key = { "e_" + it.scope }) { a ->
                        AlbumCard(a.name, a.count, a.cover, aspect) { onOpen(a.scope) }
                    }
                }
                if (others.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("Other albums", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
                    }
                    items(others, key = { "o_" + it.scope }) { a ->
                        AlbumCard(a.name, a.count, a.cover, aspect) { onOpen(a.scope) }
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionsScreen(vm: GalleryViewModel, onSearch: () -> Unit, onOpen: (String) -> Unit) {
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val entries = remember(items, favs) {
        listOf("screenshots" to "Screenshots", "videos" to "Videos", "fav" to "Favourites", "gif" to "GIFs", "pano" to "Panoramas")
            .map { (s, n) ->
                val l = scopeItems(s, items, favs)
                AlbumEntry(s, n, l.size, l.firstOrNull())
            }.filter { it.count > 0 }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        ScreenHeader(title = "Collections") { IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "Smart search") } }
        if (entries.isEmpty()) {
            EmptyState("No collections yet")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries, key = { it.scope }) { a ->
                    AlbumCard(a.name, a.count, a.cover, 1.1f) { onOpen(a.scope) }
                }
            }
        }
    }
}
