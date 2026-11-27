package com.lumio.gallery.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.SelectionBar
import com.lumio.gallery.ui.SelectionTopBar
import com.lumio.gallery.ui.scopeItems
import com.lumio.gallery.ui.scopeTitle
import com.lumio.gallery.ui.shareItems

@Composable
fun ScopeScreen(
    vm: GalleryViewModel,
    scope: String,
    isTab: Boolean,
    setNavHidden: (Boolean) -> Unit,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSearch: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val list = remember(items, favs, scope) { scopeItems(scope, items, favs) }

    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    fun exitSelection() { selecting = false; selected = emptySet() }
    fun toggle(m: MediaItem) { selected = if (m.id in selected) selected - m.id else selected + m.id }

    LaunchedEffect(selecting) { setNavHidden(selecting) }
    DisposableEffect(Unit) { onDispose { setNavHidden(false) } }
    BackHandler(selecting) { exitSelection() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.refresh()
        exitSelection()
    }
    val chosen = list.filter { it.id in selected }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            if (selecting) {
                SelectionTopBar(
                    count = selected.size,
                    allSelected = list.isNotEmpty() && selected.size == list.size,
                    onToggleAll = {
                        selected = if (selected.size == list.size) emptySet() else list.map { it.id }.toSet()
                    },
                    onCancel = { exitSelection() }
                )
            } else {
                ScreenHeader(
                    title = scopeTitle(scope, items),
                    subtitle = "${list.size} items",
                    onBack = if (isTab) null else onBack
                ) { IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "Search") } }
            }
            if (list.isEmpty()) {
                EmptyState()
            } else {
                MediaGrid(
                    items = list,
                    favs = favs,
                    prefsKey = if (isTab) "pictures" else "album",
                    vm = vm,
                    selecting = selecting,
                    selected = selected,
                    onClick = { if (selecting) toggle(it) else onOpen(it) },
                    onLongClick = { selecting = true; toggle(it) }
                )
            }
        }
        if (selecting) {
            SelectionBar(
                modifier = Modifier.align(Alignment.BottomCenter),
                enabled = selected.isNotEmpty(),
                onShare = { shareItems(ctx, chosen) },
                onFavorite = { vm.toggleFav(selected); exitSelection() },
                onDelete = {
                    launcher.launch(IntentSenderRequest.Builder(vm.trashIntent(chosen)).build())
                }
            )
        }
    }
}
