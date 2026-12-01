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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import com.lumio.gallery.ui.MediaGrid
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.TabHeader
import com.lumio.gallery.ui.AlphabeticalMenu
import com.lumio.gallery.ui.pinchColumns
import com.lumio.gallery.ui.rememberExpandableHeader
import com.lumio.gallery.ui.scopeItems

private data class AlbumEntry(
    val scope: String, val name: String, val count: Int, val cover: MediaItem?, val size: Long = 0,
    val customCover: MediaItem? = null
)

internal fun Map<String, String>.coverFor(scope: String, items: List<MediaItem>): MediaItem? =
    this[scope]?.let { uri -> items.firstOrNull { !it.isVideo && it.uri.toString() == uri } }

private fun isDefaultAlbum(name: String) =
    name.equals("Camera", true) || name.startsWith("Screenshot", true) || name.equals("Download", true)

private fun buildAlbums(
    items: List<MediaItem>, favs: Set<Long>, covers: Map<String, String>
): Pair<List<AlbumEntry>, List<AlbumEntry>> {
    val buckets = items.groupBy { it.bucketId }.map { (id, l) ->
        AlbumEntry("bucket_$id", l.first().bucketName, l.size, l.maxByOrNull { it.dateMs }, l.sumOf { it.size }, covers.coverFor("bucket_$id", l))
    }
    val ess = mutableListOf<AlbumEntry>()
    if (items.isNotEmpty()) ess += AlbumEntry("all", "Recent", items.size, items.maxByOrNull { it.addedSeconds }, items.sumOf { it.size }, covers.coverFor("all", items))
    ess += buckets.filter { it.name.equals("Camera", true) }
    ess += buckets.filter { it.name.startsWith("Screenshot", true) }
    val favList = items.filter { it.id in favs }
    if (favList.isNotEmpty()) ess += AlbumEntry("fav", "Favourites", favList.size, favList.maxByOrNull { it.dateMs }, favList.sumOf { it.size }, covers.coverFor("fav", favList))
    ess += buckets.filter { it.name.equals("Download", true) }
    val used = ess.map { it.scope }.toSet()
    val others = buckets.filter { it.scope !in used }.sortedByDescending { it.cover?.dateMs ?: 0L }
    return ess to others
}

@Composable
fun AlbumCard(name: String, count: Int, cover: MediaItem?, aspect: Float, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Box(
        Modifier.aspectRatio(aspect).clip(MaterialTheme.shapes.medium)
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
@OptIn(ExperimentalMaterial3Api::class)
fun AlbumsScreen(vm: GalleryViewModel, onSearch: () -> Unit, onSelectionChange: (Boolean) -> Unit, onOpen: (String) -> Unit) {
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    var cols by remember { mutableIntStateOf(vm.columns("albums", 3)) }
    val local by vm.localAlbums.collectAsState()
    val hidden by vm.hiddenAlbums.collectAsState()
    val chosenEssentials by vm.essentialAlbums.collectAsState()
    val records by vm.searchRecords.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf("") }
    var sortBy by rememberSaveable { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var rule by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var selecting by remember { mutableStateOf(false) }
    val covers by vm.albumCovers.collectAsState()
    val (defaults, ordinary) = remember(items, favs, covers) { buildAlbums(items, favs, covers) }
    val virtual = remember(local, items, records, favs, covers) { local.map { album ->
        val list = vm.albumItems(album.id, items, favs, records, local)
        AlbumEntry(album.id, album.name, if (album.kind == "group") album.members.size else list.size, list.maxByOrNull { it.dateMs }, list.sumOf { it.size }, covers.coverFor(album.id, list))
    } }
    val all = remember(defaults, ordinary, virtual, sortBy) {
        val entries = defaults + ordinary + virtual
        when (sortBy) {
            "Date" -> entries.sortedByDescending { it.cover?.dateMs ?: 0L }
            "Name" -> entries.sortedWith(compareBy(java.text.Collator.getInstance()) { it.name })
            "Size" -> entries.sortedByDescending { it.size }
            else -> entries
        }
    }
    val essentialIds = chosenEssentials ?: defaults.map { it.scope }.toSet()
    val essentials = all.filter { it.scope in essentialIds && it.scope !in hidden }
    val others = all.filter { it.scope !in essentialIds && it.scope !in hidden }
    fun toggle(id: String) { selected = if (id in selected) selected - id else selected + id }
    fun clickAlbum(id: String) { if (selecting) toggle(id) else onOpen(id) }
    androidx.compose.runtime.LaunchedEffect(selecting) { onSelectionChange(selecting) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onSelectionChange(false) } }
    BackHandler(selecting) { selecting = false; selected = emptySet() }
    val aspect = if (cols == 1) 1.8f else 0.8f
    val grid = rememberLazyGridState()
    val (headerExpanded, headerScroll) = rememberExpandableHeader(grid, !selecting)

    Column(Modifier.fillMaxSize().statusBarsPadding().nestedScroll(headerScroll)) {
        val albumCount = "${essentials.size + others.size} albums"
        TabHeader(
            if (selecting) "${selected.size} selected" else stringResource(R.string.ui_albums),
            albumCount,
            onSearch = onSearch.takeUnless { selecting },
            onAdd = if (selecting) null else { { create = true } },
            expanded = headerExpanded,
            menu = if (selecting) null else { dismiss ->
                AlphabeticalMenu(listOf(
                    "Delete duplicates" to { onOpen("duplicates") },
                    "Hide albums" to { selected = hidden; dialog = "hide" },
                    "Pin albums" to { selected = essentialIds; dialog = "essential" },
                    "Select" to { selecting = true; selected = emptySet(); expanded = true },
                    "Sort" to { dialog = "sort" }
                ), dismiss)
            },
            trailing = {
                if (selecting) {
                    TextButton(onClick = { selecting = false; selected = emptySet() }) { Text(stringResource(R.string.label_cancel)) }
                    TextButton(enabled = selected.isNotEmpty(), onClick = {
                        name = ""; dialog = "group"; selecting = false
                    }) { Text("Group") }
                }
            }
        )
        if (all.isEmpty()) {
            EmptyState("No photos found")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                state = grid,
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
                        Text("Pinned albums", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 6.dp))
                    }
                    items(essentials, key = { "e_" + it.scope }) { a ->
                        AlbumCard(if (a.scope in selected && selecting) "✓ ${a.name}" else a.name, a.count, a.customCover ?: a.cover, aspect) { clickAlbum(a.scope) }
                    }
                }
                if (others.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Other albums (${others.size})", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, "Show or hide other albums")
                        }
                    }
                    if (expanded || selecting) items(others, key = { "o_" + it.scope }) { a ->
                        AlbumCard(if (a.scope in selected && selecting) "✓ ${a.name}" else a.name, a.count, a.customCover ?: a.cover, aspect) { clickAlbum(a.scope) }
                    }
                }
            }
        }
    }
    if (create) ModalBottomSheet(onDismissRequest = { create = false }) {
        Text("Choose what to create", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
        listOf(Triple("album", "Album", "Add pictures and videos manually"), Triple("auto", "Auto album", "Collect pictures matching an on-device search"), Triple("group", "Group", "Organize related albums together")).forEach { (kind, label, description) ->
            ListItem(headlineContent = { Text(label) }, supportingContent = { Text(description) }, leadingContent = { Icon(when (kind) { "auto" -> Icons.Outlined.AutoAwesome; "group" -> Icons.Outlined.Folder; else -> Icons.Outlined.PhotoAlbum }, null) }, modifier = Modifier.clickable { create = false; name = ""; rule = ""; selected = emptySet(); dialog = kind })
        }
    }
    if (dialog == "sort") {
        AlertDialog(
            onDismissRequest = { dialog = "" }, title = { Text(stringResource(R.string.label_sort_albums)) },
            text = {
                Column {
                    listOf("Date", "Name", "Size").forEach { option ->
                        ListItem(
                            headlineContent = { Text(option) },
                            leadingContent = { RadioButton(sortBy == option, { sortBy = option; dialog = "" }) },
                            modifier = Modifier.clickable { sortBy = option; dialog = "" }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { dialog = "" }) { Text(stringResource(R.string.label_cancel)) } }
        )
    } else if (dialog.isNotEmpty()) {
        val mode = dialog
        val title = when (mode) { "essential" -> "Pin albums"; "hide" -> "Hide albums"; "auto" -> "Create auto album"; "group" -> "Create group"; else -> "Create album" }
        AlertDialog(onDismissRequest = { dialog = "" }, title = { Text(title) }, text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (mode !in listOf("essential", "hide")) OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                if (mode == "auto") OutlinedTextField(rule, { rule = it }, label = { Text("Search rule, e.g. person or beach") }, singleLine = true)
                if (mode in listOf("essential", "hide", "group")) all.filter { mode != "group" || local.firstOrNull { a -> a.id == it.scope }?.kind != "group" }.forEach { a ->
                    Row(Modifier.fillMaxWidth().clickable { toggle(a.scope) }, verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = a.scope in selected, onCheckedChange = { toggle(a.scope) }); Text(a.name) }
                }
            }
        }, confirmButton = { TextButton(enabled = mode in listOf("essential", "hide") || (name.isNotBlank() && (mode != "auto" || rule.isNotBlank()) && (mode != "group" || selected.isNotEmpty())), onClick = {
            when (mode) { "essential" -> vm.setEssentialAlbums(selected); "hide" -> vm.setHiddenAlbums(selected); else -> { vm.createAlbum(name, mode, rule, if (mode == "group") selected else emptySet()); expanded = true } }
            dialog = ""; selected = emptySet()
        }) { Text(stringResource(R.string.label_done)) } }, dismissButton = { TextButton(onClick = { dialog = ""; selected = emptySet() }) { Text(stringResource(R.string.label_cancel)) } })
    }
}

@Composable
fun CollectionsScreen(vm: GalleryViewModel, onSearch: () -> Unit, onPeople: () -> Unit, onOpen: (String) -> Unit) {
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val people by vm.peoplePhotos.collectAsState()
    val records by vm.searchRecords.collectAsState()
    val covers by vm.albumCovers.collectAsState()
    val entries = remember(items, favs, people, records, covers) {
        val documents = vm.albumItems("documents", items, favs, records, emptyList())
        listOf("screenshots" to "Screenshots", "videos" to "Videos", "fav" to "Favourites", "gif" to "GIFs", "pano" to "Panoramas")
            .map { (s, n) ->
                val l = scopeItems(s, items, favs)
                AlbumEntry(s, n, l.size, l.firstOrNull(), customCover = covers.coverFor(s, l))
            }.filter { it.count > 0 } + listOf(
                AlbumEntry("documents", "Documents", documents.size, documents.firstOrNull(), customCover = covers.coverFor("documents", documents)),
                AlbumEntry("people", "People", people.size, people.firstOrNull())
            )
    }
    val grid = rememberLazyGridState()
    val (headerExpanded, headerScroll) = rememberExpandableHeader(grid, true)
    Column(Modifier.fillMaxSize().statusBarsPadding().nestedScroll(headerScroll)) {
        TabHeader(stringResource(R.string.ui_collections), "${entries.size} collections", onSearch, expanded = headerExpanded)
        if (entries.isEmpty()) {
            EmptyState("No collections yet")
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries, key = { it.scope }) { a ->
                    AlbumCard(a.name, a.count, a.customCover ?: a.cover, 1.1f) { if (a.scope == "people") onPeople() else onOpen(a.scope) }
                }
            }
        }
    }
}

@Composable
fun GroupScreen(vm: GalleryViewModel, id: String, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val records by vm.searchRecords.collectAsState()
    val albums by vm.localAlbums.collectAsState()
    val group = albums.firstOrNull { it.id == id }
    val covers by vm.albumCovers.collectAsState()
    val photos = remember(group, items, favs, records, albums) {
        if (group == null) emptyList()
        else vm.albumItems(id, items, favs, records, albums).filterNot { it.isVideo }
    }
    val (albumOptions, coverDialog) = albumMenuOptions(vm, id, photos, pinEligible = group != null)
    val collator = java.text.Collator.getInstance(androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
    fun memberName(member: String) = albums.firstOrNull { it.id == member }?.name ?: com.lumio.gallery.ui.scopeTitle(member, items)
    val members = group?.members?.sortedWith(compareBy(collator) { memberName(it) }).orEmpty()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TabHeader(group?.name ?: "Group", "", onBack = onBack, menu = { dismiss ->
            AlphabeticalMenu(albumOptions, dismiss)
        })
        LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(members) { member ->
                val list = vm.albumItems(member, items, favs, records, albums)
                AlbumCard(memberName(member), list.size, covers.coverFor(member, list) ?: list.firstOrNull(), .8f) { onOpen(member) }
            }
        }
    }
    coverDialog()
}

@Composable
internal fun albumMenuOptions(
    vm: GalleryViewModel, scope: String, photos: List<MediaItem>, pinEligible: Boolean
): Pair<List<Pair<String, () -> Unit>>, @Composable () -> Unit> {
    val covers by vm.albumCovers.collectAsState()
    val pinned by vm.essentialAlbums.collectAsState()
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val pinnedIds = pinned ?: remember(items, favs, pinEligible) {
        if (!pinEligible) return@remember emptySet()
        buildSet {
            if (items.isNotEmpty()) add("all")
            if (items.any { it.id in favs }) add("fav")
            items.forEach { if (isDefaultAlbum(it.bucketName)) add("bucket_${it.bucketId}") }
        }
    }
    var picking by rememberSaveable(scope) { mutableStateOf(false) }
    val options = buildList<Pair<String, () -> Unit>> {
        if (photos.isNotEmpty()) add(stringResource(R.string.change_album_cover) to { picking = true })
        if (scope in covers) add(stringResource(R.string.restore_album_cover) to { vm.setAlbumCover(scope, null) })
        if (pinEligible) {
            val isPinned = scope in pinnedIds
            add(stringResource(if (isPinned) R.string.unpin_album else R.string.pin_album) to {
                vm.setEssentialAlbums(if (isPinned) pinnedIds - scope else pinnedIds + scope)
            })
        }
    }
    val dialog: @Composable () -> Unit = {
        if (picking) {
            AlertDialog(
                onDismissRequest = { picking = false },
                title = { Text(stringResource(R.string.change_album_cover)) },
                text = {
                    Box(Modifier.fillMaxWidth().height(300.dp)) {
                        val chosen = covers.coverFor(scope, photos)
                        val choose: (MediaItem) -> Unit = {
                            vm.setAlbumCover(scope, it)
                            picking = false
                        }
                        MediaGrid(
                            photos, emptySet(), "album_cover_picker", vm, true, setOfNotNull(chosen?.id),
                            choose, choose, bottomPadding = 0.dp, groupByDate = false
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.label_cancel)) } }
            )
        }
    }
    return options to dialog
}
