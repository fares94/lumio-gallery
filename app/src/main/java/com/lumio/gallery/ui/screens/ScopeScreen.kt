package com.lumio.gallery.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import com.lumio.gallery.R
import com.lumio.gallery.data.CreateTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.rememberExpandableHeader
import com.lumio.gallery.ui.HeaderSpec
import com.lumio.gallery.ui.TabHeader
import com.lumio.gallery.ui.AlphabeticalMenu
import com.lumio.gallery.ui.SelectionBar
import com.lumio.gallery.ui.SelectionTopBar
import com.lumio.gallery.ui.scopeItems
import com.lumio.gallery.ui.scopeTitle
import com.lumio.gallery.ui.shareItems

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun ScopeScreen(
    vm: GalleryViewModel,
    scope: String,
    isTab: Boolean,
    setNavHidden: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearch: () -> Unit = {},
    onSelectionChange: (Boolean) -> Unit = {},
    onCollage: (List<Uri>) -> Unit,
    onSlideshow: (List<MediaItem>, Long?) -> Unit,
    onBackup: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val collator = java.text.Collator.getInstance(androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val albums by vm.localAlbums.collectAsState()
    val records by vm.searchRecords.collectAsState()
    val album = albums.firstOrNull { it.id == scope }
    var localQuery by rememberSaveable(scope) { mutableStateOf("") }
    var searching by rememberSaveable(scope) { mutableStateOf(false) }
    var order by rememberSaveable(scope) { mutableStateOf("Newest") }
    var sortDialog by remember { mutableStateOf(false) }
    val albumItems = remember(items, favs, scope, albums, records) { vm.albumItems(scope, items, favs, records, albums) }
    val list = remember(albumItems, records, favs, localQuery, order) { val l=albumItems.filter { localQuery.isBlank() || com.lumio.gallery.data.matchesSearch(it,records[it.id],localQuery,it.id in favs) }; when(order){"Oldest"->l.sortedBy{it.dateMs};"Name A–Z"->l.sortedBy{it.name.lowercase()};"Name Z–A"->l.sortedByDescending{it.name.lowercase()};"Smallest"->l.sortedBy{it.size};"Largest"->l.sortedByDescending{it.size};else->if(scope=="recent")l else l.sortedByDescending{it.dateMs}} }
    var adding by remember { mutableStateOf(false) }
    var addIds by remember { mutableStateOf(setOf<Long>()) }
    var creating by remember { mutableStateOf(false) }
    var pdfPhotos by remember { mutableStateOf<List<MediaItem>?>(null) }
    var more by remember { mutableStateOf(false) }
    var exportKind by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirmPrivate by remember { mutableStateOf(false) }
    var unlockPrivate by remember { mutableStateOf(false) }
    var targetAlbum by remember { mutableStateOf(false) }
    var transferMode by remember { mutableStateOf("") };var transferItems by remember { mutableStateOf<List<MediaItem>>(emptyList()) };var transferPath by remember { mutableStateOf("") }
    val coroutine = rememberCoroutineScope()
    val movePermission=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){r->if(r.resultCode==android.app.Activity.RESULT_OK){val selection=transferItems;val path=transferPath;coroutine.launch{busy=true;try{val count=withContext(Dispatchers.IO){selection.count{m->runCatching{ctx.contentResolver.update(m.uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,path)},null,null)>0}.getOrDefault(false)}};message="Moved "+count+" of "+selection.size+" files";vm.refresh()}catch(e:Exception){message=e.message.orEmpty()}finally{busy=false}}};transferItems=emptyList()}
    var awaitingRemoval by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    val vaultDelete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) vm.forgetIndex(awaitingRemoval)
        awaitingRemoval = emptyList()
        message = if (r.resultCode == android.app.Activity.RESULT_OK) "Moved to encrypted private album" else "Encrypted copy saved; original was not removed"
        vm.refresh()
    }

    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    fun exitSelection() { selecting = false; selected = emptySet() }
    fun toggle(m: MediaItem) { selected = if (m.id in selected) selected - m.id else selected + m.id }

    LaunchedEffect(selecting) { setNavHidden(selecting); onSelectionChange(selecting) }
    DisposableEffect(Unit) { onDispose { setNavHidden(false); onSelectionChange(false) } }
    BackHandler(selecting) { exitSelection() }

    var pendingTrash by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            if (pendingTrash.isNotEmpty()) vm.recordTrash(pendingTrash)
            exitSelection()
        }
        pendingTrash = emptyList()
        vm.refresh()
    }
    fun trashSelection(items: List<MediaItem>) {
        if (items.isEmpty() || pendingTrash.isNotEmpty()) return
        pendingTrash = items
        runCatching {
            launcher.launch(IntentSenderRequest.Builder(vm.trashIntent(items)).build())
        }.onFailure {
            pendingTrash = emptyList()
            message = "Could not move items to the Recycle bin"
        }
    }
    val chosen = list.filter { it.id in selected }

    val covers by vm.albumCovers.collectAsState()
    val coverPhotos = remember(albumItems, isTab) { if (isTab) emptyList() else albumItems.filterNot { it.isVideo } }
    val (albumOptions, coverDialog) = albumMenuOptions(
        vm, scope, coverPhotos, pinEligible = !isTab && (album != null || scope.startsWith("bucket_") || scope == "all" || scope == "fav")
    )
    val allSelected = list.isNotEmpty() && selected.size == list.size
    fun toggleAll() {
        selected = if (allSelected) emptySet() else list.map { it.id }.toSet()
    }
    val grid = rememberLazyGridState()
    val (headerExpanded, headerScroll) = rememberExpandableHeader(grid, isTab && !selecting)
    val reachModifier = if (isTab) Modifier.nestedScroll(headerScroll) else Modifier
    val scrollAlbumHeader = !isTab && !searching && list.isNotEmpty()
    val slideshowLabel = if ((isTab && scope == "all" || scope.startsWith("bucket_") ||
        album?.kind == "album" || album?.kind == "auto") && list.any { !it.isVideo }) {
        stringResource(R.string.label_start_slideshow)
    } else null
    val albumHeader: @Composable () -> Unit = {
        TabHeader(
            title = album?.name ?: if (isTab) stringResource(R.string.ui_pictures) else scopeTitle(scope, items),
            subtitle = when (scope) {
                "duplicates" -> "Camera and Screenshots only"
                else -> "${list.size} items"
            },
            onBack = if (isTab) null else onBack,
            onSearch = { if (isTab) onSearch() else { searching = !searching; if (!searching) localQuery = "" } },
            expanded = headerExpanded,
            onAdd = if (album?.kind == "album") {{ adding = true; addIds = emptySet() }} else null,
            menu = { dismiss ->
                val options = buildList<Pair<String, () -> Unit>> {
                    if (!isTab) {
                        addAll(albumOptions)
                        if (album?.kind == "album") add("Add items" to { adding = true; addIds = emptySet() })
                        add("Album settings" to { sortDialog = true })
                        add("Create" to { selecting = true; selected = list.map { it.id }.toSet(); creating = true })
                    }
                    if (slideshowLabel != null) add(slideshowLabel to { onSlideshow(list.filterNot { it.isVideo }, null) })
                    add("Select" to { selecting = true })
                    add("Sort" to { sortDialog = true })
                }
                if (onBackup != null) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.backup_to_usb)) },
                        leadingIcon = { Icon(Icons.Rounded.Usb, contentDescription = null) },
                        onClick = { dismiss(); onBackup() }
                    )
                }
                AlphabeticalMenu(options, dismiss)
            }
        )
        if (scope == "screenshots") {
            FilterChip(
                selected = true,
                onClick = {},
                modifier = Modifier.padding(start = HeaderSpec.StartPadding, bottom = 6.dp),
                leadingIcon = { Icon(Icons.Outlined.Screenshot, contentDescription = null, modifier = Modifier.size(18.dp)) },
                label = { Text(androidx.compose.ui.res.stringResource(com.lumio.gallery.R.string.screenshots_all)) }
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().then(reachModifier)) {
            if (!scrollAlbumHeader) albumHeader()
            if (searching) OutlinedTextField(localQuery, { localQuery = it }, modifier = Modifier.fillMaxWidth().padding(12.dp),
                placeholder = { Text("Search this album") }, singleLine = true)
            if (message.isNotEmpty()) Text(message, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall)
            if (list.isEmpty()) {
                EmptyState(if (scope == "duplicates") "No indexed exact duplicates in Camera or Screenshots." else "Nothing here yet")
            } else {
                MediaGrid(
                    items = list,
                    favs = favs,
                    prefsKey = if (isTab) "pictures" else "album",
                    vm = vm,
                    selecting = selecting,
                    selected = selected,
                    onClick = { if (selecting) toggle(it) else {vm.setDisplayedItems(scope, list);onOpen(it)} },
                    onLongClick = { selecting = true; toggle(it) },
                    onScrollDirection = { if(isTab && !selecting) setNavHidden(it) },
                    cover = if (!isTab && !searching) covers.coverFor(scope, albumItems) ?: list.firstOrNull() else null,
                    groupByDate=(order=="Newest"&&scope!="recent")||order=="Oldest",
                    onDragSelect = { selecting = true; selected = it },
                    header = if (scrollAlbumHeader) albumHeader else null,
                    state = grid,
                    viewerAnchors = true
                )
            }
        }
        if (selecting) {
            Surface(Modifier.align(Alignment.TopCenter).statusBarsPadding().fillMaxWidth()) {
                SelectionTopBar(selected.size, allSelected, ::toggleAll, ::exitSelection)
            }
            SelectionBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                enabled = selected.isNotEmpty(),
                onShare = { shareItems(ctx, chosen) },
                onFavorite = { vm.toggleFav(selected); exitSelection() },
                onDelete = { trashSelection(chosen) }, onCreate = { creating = true }, onMore = { more = true }
            )
        }
    }
    coverDialog()
    if(sortDialog) AlertDialog(onDismissRequest={sortDialog=false},title={Text("Sort album")},text={Column{listOf("Largest", "Name A–Z", "Name Z–A", "Newest", "Oldest", "Smallest").forEach { v->ListItem(headlineContent={Text(v)},leadingContent={RadioButton(order==v,{order=v;sortDialog=false})},modifier=Modifier.clickable{order=v;sortDialog=false}) }}},confirmButton={TextButton(onClick={sortDialog=false}){Text(stringResource(R.string.label_done))}})
    if (creating) ModalBottomSheet(onDismissRequest = { creating = false }) {
        Text(stringResource(R.string.label_create), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
        val actions = if (canCreateCollage(chosen)) listOf("Collage", "GIF", "Movie", "PDF")
            else listOf("GIF", "Movie", "PDF")
        actions.forEach { kind -> ListItem(headlineContent = { Text(if(kind=="PDF") "Save as PDF" else kind) }, modifier = Modifier.clickable {
            creating = false
            if (kind == "Collage") onCollage(chosen.filterNot { it.isVideo }.map { it.uri })
            else exportKind = kind
        }) }
    }
    if (exportKind == "GIF") GifDialog(
        chosen.filterNot { it.isVideo }, { exportKind = "" }, {
            exportKind = ""
            message = "GIF saved to Lumio folder"
            vm.refresh()
            exitSelection()
        }
    )
    if (exportKind.isNotEmpty() && exportKind != "GIF") AlertDialog(onDismissRequest = { if(!busy)exportKind="" }, title = { Text(exportKind) }, text = {
        Text("${chosen.count { !it.isVideo }} selected photos. Videos are not included.")
    }, confirmButton = { TextButton(enabled = !busy && chosen.any { !it.isVideo }, onClick = {
        val selection=chosen;val kind=exportKind;busy=true;exportKind="";message="Creating $kind…"
        coroutine.launch { try { withContext(Dispatchers.IO) { CreateTools.create(ctx,selection,kind) }; message="$kind saved to Lumio folder";vm.refresh();exitSelection() } catch(e:Exception){message="Creation failed: ${e.message.orEmpty()}"} finally { busy=false } }
    }) { Text(stringResource(R.string.label_create)) } }, dismissButton = { TextButton(onClick={exportKind=""}) { Text(stringResource(R.string.label_cancel)) } })
    pdfPhotos?.let { CreatePhotoPdf(it) { pdfPhotos = null } }
    if (more) ModalBottomSheet(onDismissRequest = { more = false }) {
        if (chosen.size > 1 && chosen.none { it.isVideo }) {
            if (chosen.isNotEmpty()) ListItem(headlineContent = { Text(stringResource(R.string.private_sharing)) },
            modifier = Modifier.clickable { more = false; shareItems(ctx, chosen) })
        ListItem(headlineContent = { Text(stringResource(R.string.create_pdf)) },
                modifier = Modifier.clickable { more = false; pdfPhotos = chosen.toList() })
        }
        ListItem(headlineContent={Text(stringResource(R.string.label_add_to_album))},modifier=Modifier.clickable{more=false;targetAlbum=true})
        ListItem(headlineContent={Text("Add to favourites")},modifier=Modifier.clickable{more=false;vm.toggleFav(selected);exitSelection()})
        ListItem(headlineContent={Text("Copy to folder")},modifier=Modifier.clickable{more=false;transferMode="Copy"})
        ListItem(headlineContent={Text("Move to folder")},modifier=Modifier.clickable{more=false;transferMode="Move"})
        ListItem(headlineContent={Text(stringResource(R.string.label_move_private))},modifier=Modifier.clickable{more=false;confirmPrivate=true})
    }
    if(transferMode.isNotEmpty())AlertDialog(onDismissRequest={transferMode=""},title={Text(transferMode+" to folder")},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())){items.filter{it.relativePath.isNotBlank()}.distinctBy{it.relativePath}.sortedWith(compareBy(collator) { it.bucketName }).forEach{a->ListItem(headlineContent={Text(a.bucketName)},supportingContent={Text(a.relativePath)},modifier=Modifier.clickable{val mode=transferMode;val selection=chosen;transferMode="";if(mode=="Move"){transferItems=selection;transferPath=a.relativePath;runCatching{movePermission.launch(IntentSenderRequest.Builder(android.provider.MediaStore.createWriteRequest(ctx.contentResolver,selection.map{it.uri}).intentSender).build())}.onFailure{message="Move permission unavailable"}}else coroutine.launch{busy=true;try{val count=withContext(Dispatchers.IO){selection.count{m->runCatching{com.lumio.gallery.data.writeMedia(ctx,m.name,m.mime,a.relativePath){out->ctx.contentResolver.openInputStream(m.uri)?.use{it.copyTo(out)}?:error("Cannot read file")}}.isSuccess}};message="Copied "+count+" of "+selection.size+" files";vm.refresh()}finally{busy=false}};exitSelection()})}}},confirmButton={TextButton(onClick={transferMode=""}){Text(stringResource(R.string.label_cancel))}})
    if(targetAlbum) AlertDialog(onDismissRequest={targetAlbum=false},title={Text(stringResource(R.string.label_add_to_album))},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())) { albums.filter{it.kind=="album"}.sortedWith(compareBy(collator) { it.name }).forEach{a->ListItem(headlineContent={Text(a.name)},modifier=Modifier.clickable{vm.addToAlbum(a.id,chosen.map{it.uri.toString()}.toSet());targetAlbum=false;exitSelection()})};if(albums.none{it.kind=="album"})Text("Create an Album first") }},confirmButton={TextButton(onClick={targetAlbum=false}){Text(stringResource(R.string.label_close))}})
    if (confirmPrivate) AlertDialog(
        onDismissRequest = { confirmPrivate = false }, title = { Text("Move to private album?") },
        text = { Text("Lumio encrypts verified copies before Android asks to remove the originals.") },
        confirmButton = { TextButton(onClick = { confirmPrivate = false; unlockPrivate = true }) { Text(stringResource(R.string.label_private_continue)) } },
        dismissButton = { TextButton(onClick = { confirmPrivate = false }) { Text(stringResource(R.string.label_cancel)) } }
    )
    if (unlockPrivate) VaultUnlockDialog({ unlockPrivate = false }) { vault ->
        unlockPrivate = false
        val selection = chosen
        coroutine.launch {
            busy = true
            try {
                val saved = withContext(Dispatchers.IO) {
                    com.lumio.gallery.widget.WidgetPhotos.blockPrivateOriginals(ctx, selection)
                    vault.use { session -> selection.filter { runCatching { session.add(it) }.isSuccess } }
                }
                if (saved.isEmpty()) {
                    message = "No media encrypted"
                } else {
                    awaitingRemoval = saved
                    vaultDelete.launch(IntentSenderRequest.Builder(vm.deleteForeverIntent(saved)).build())
                }
                exitSelection()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { message = "Could not move files to the private album" }
            finally { busy = false; vault.close() }
        }
    }
    if(busy) AlertDialog(onDismissRequest={},title={Text("Working locally")},text={LinearProgressIndicator(Modifier.fillMaxWidth())},confirmButton={})
    if (adding) AlertDialog(onDismissRequest = { adding = false }, title = { Text(stringResource(R.string.label_add_items)) }, text = {
        Box(Modifier.fillMaxSize().padding(2.dp)) {
            MediaGrid(items, favs, "album_picker", vm, true, addIds, onClick = { addIds = if (it.id in addIds) addIds - it.id else addIds + it.id }, onLongClick = { addIds = if (it.id in addIds) addIds - it.id else addIds + it.id }, bottomPadding = 8.dp, onDragSelect = { addIds = it })
        }
    }, confirmButton = { TextButton(enabled = addIds.isNotEmpty(), onClick = { vm.addToAlbum(scope, items.filter { it.id in addIds }.map { it.uri.toString() }.toSet()); adding = false }) { Text("Add ${addIds.size}") } }, dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.label_cancel)) } })
}
