package com.lumio.gallery.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.PersonFace
import com.lumio.gallery.data.containsSearchTerms
import com.lumio.gallery.data.readBitmap
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.data.INDEX_SCOPE_NOTICE
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun PeopleScreen(
    vm: GalleryViewModel,
    personId: Long?,
    onBack: () -> Unit,
    onPerson: (Long) -> Unit,
    onOpen: (MediaItem) -> Unit
) {
    val people by vm.people.collectAsState()
    val person = people.firstOrNull { it.id == personId }
    var choosingFace by remember { mutableStateOf<List<PersonFace>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var merging by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf<PersonFace?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(if (personId == null) "People" else person?.name?.ifBlank { "Unnamed person" } ?: "Person", INDEX_SCOPE_NOTICE, onBack)
        if (personId == null) {
            OutlinedTextField(
                query, { query = it }, singleLine = true, label = { Text("Search names") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
            val matches = people.filter { containsSearchTerms(it.name, query) }
            if (matches.isEmpty()) {
                EmptyState(if (query.isBlank()) "People appear after on-device indexing while charging" else "No matching people")
            } else {
                LazyColumn {
                    items(matches, key = { it.id }) { group ->
                        ListItem(
                            headlineContent = { Text(group.name.ifBlank { "Unnamed person" }) },
                            supportingContent = { Text("${group.faces.distinctBy { it.item.uri }.size} photos") },
                            leadingContent = { FaceThumbnail(group.faces.first()) },
                            modifier = Modifier.clickable { onPerson(group.id) }
                        )
                    }
                }
            }
        } else if (person != null) {
            val photos = remember(person) { person.faces.groupBy { it.item.uri }.values.toList() }
            val media = remember(photos) { photos.map { it.first().item } }
            Row(Modifier.padding(horizontal = 12.dp)) {
                TextButton(onClick = { name = person.name; naming = true }) { Text("Set name") }
                TextButton(enabled = people.size > 1, onClick = { merging = true }) { Text("Merge with person") }
            }
            LazyColumn {
                items(photos, key = { it.first().item.uri.toString() }) { faces ->
                    val face = faces.first()
                    ListItem(
                        headlineContent = { Text(face.item.name) },
                        leadingContent = { FaceThumbnail(face) },
                        trailingContent = { TextButton(onClick = {
                            if (faces.size == 1) correcting = face else choosingFace = faces
                        }) { Text("Correct") } },
                        modifier = Modifier.clickable {
                            vm.setDisplayedItems("person_$personId", media)
                            onOpen(face.item)
                        }
                    )
                }
            }
        } else {
            EmptyState("No photos in this group")
        }
    }

    if (naming && person != null) AlertDialog(
        onDismissRequest = { naming = false }, title = { Text("Person name") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { vm.namePerson(person.id, name); naming = false }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } }
    )
    if (choosingFace.isNotEmpty()) AlertDialog(
        onDismissRequest = { choosingFace = emptyList() },
        title = { Text("Choose face to correct") },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(choosingFace, key = { it.id }) { face ->
                    ListItem(
                        headlineContent = { Text("Face ${choosingFace.indexOf(face) + 1}") },
                        leadingContent = { FaceThumbnail(face) },
                        modifier = Modifier.clickable { choosingFace = emptyList(); correcting = face }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosingFace = emptyList() }) { Text("Cancel") } }
    )
    if ((merging || correcting != null) && person != null) {
        val face = correcting
        val close: () -> Unit = { merging = false; correcting = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (merging) "Merge with person" else "Move face to person") },
            text = {
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    if (face != null) item {
                        ListItem(headlineContent = { Text("New person") }, modifier = Modifier.clickable {
                            vm.reassignPerson(person.id, null, face.id)
                            close()
                        })
                    }
                    items(people.filter { it.id != person.id }, key = { it.id }) { other ->
                        ListItem(
                            headlineContent = { Text(other.name.ifBlank { "Unnamed person" }) },
                            leadingContent = { FaceThumbnail(other.faces.first()) },
                            modifier = Modifier.clickable {
                                vm.reassignPerson(person.id, other.id, face?.id)
                                close()
                                if (face == null) onBack()
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("Cancel") } }
        )
    }
}

@Composable
private fun FaceThumbnail(face: PersonFace) {
    val ctx = LocalContext.current
    val thumbnail by produceState<Bitmap?>(null, face) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val source = readBitmap(ctx, face.item.uri, 640)
                try {
                    val bounds = face.bounds
                    val left = (bounds.left * source.width).toInt().coerceIn(0, source.width - 1)
                    val top = (bounds.top * source.height).toInt().coerceIn(0, source.height - 1)
                    val width = (bounds.width() * source.width).toInt().coerceIn(1, source.width - left)
                    val height = (bounds.height() * source.height).toInt().coerceIn(1, source.height - top)
                    val output = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    android.graphics.Canvas(output).drawBitmap(
                        source, android.graphics.Rect(left, top, left + width, top + height),
                        android.graphics.Rect(0, 0, 96, 96), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                    )
                    output
                } finally {
                    source.recycle()
                }
            }.getOrNull()
        }
    }
    Surface(Modifier.size(48.dp).clip(CircleShape), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        thumbnail?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop) }
    }
}
