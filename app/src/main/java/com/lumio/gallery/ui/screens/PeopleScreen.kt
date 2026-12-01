package com.lumio.gallery.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.ScreenHeader

@Composable
internal fun PeopleFilterScreen(
    vm: GalleryViewModel,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit
) {
    val indexed by vm.peoplePhotos.collectAsState()
    val items by vm.items.collectAsState()
    val available = remember(items) { items.mapTo(hashSetOf()) { it.uri } }
    val photos = remember(indexed, available) { indexed.filter { it.uri in available } }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(
            stringResource(R.string.people_filter),
            stringResource(R.string.label_index_scope),
            onBack
        )
        if (photos.isEmpty()) {
            EmptyState(stringResource(R.string.people_empty))
        } else {
            MediaGrid(photos, emptySet(), "people", vm, false, emptySet(),
                onClick = {
                    vm.setDisplayedItems("people", photos)
                    onOpen(it)
                },
                onLongClick = {},
                viewerAnchors = true
            )
        }
    }
}
