package com.lumio.gallery.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lumio.gallery.R
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.PersonFace
import com.lumio.gallery.data.PeopleSuggestion
import com.lumio.gallery.data.containsSearchTerms
import com.lumio.gallery.data.readBitmap
import com.lumio.gallery.ui.EmptyState
import com.lumio.gallery.ui.MediaGrid
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PeopleFilterScreen(
    vm: GalleryViewModel,
    onBack: () -> Unit,
    onGroups: () -> Unit,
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
        TextButton(onClick = onGroups, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(stringResource(R.string.people_saved_groups))
        }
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

@Composable
fun PeopleScreen(
    vm: GalleryViewModel,
    personId: Long?,
    onBack: () -> Unit,
    onPerson: (Long) -> Unit,
    onOpen: (MediaItem) -> Unit
) {
    val people by vm.people.collectAsState()
    val suggestionCount by vm.suggestionCount.collectAsState()
    var showingSuggestions by remember { mutableStateOf(false) }
    if (showingSuggestions) {
        PeopleSuggestionsScreen(vm, suggestionCount) { showingSuggestions = false }
        return
    }
    val person = people.firstOrNull { it.id == personId }
    var choosingFace by remember { mutableStateOf<List<PersonFace>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var merging by remember { mutableStateOf(false) }
    var correcting by remember { mutableStateOf<PersonFace?>(null) }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(if (personId == null) "People" else person?.name?.ifBlank { "Unnamed person" } ?: "Person", stringResource(R.string.label_index_scope), onBack)
        if (personId == null) {
            TextButton(onClick = { showingSuggestions = true }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(R.string.label_suggestions))
                Spacer(Modifier.width(8.dp))
                Badge { Text(suggestionCount.toString()) }
            }
            OutlinedTextField(
                query, { query = it }, singleLine = true, label = { Text(stringResource(R.string.label_search_names)) },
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
                TextButton(onClick = { name = person.name; naming = true }) { Text(stringResource(R.string.label_set_name)) }
                TextButton(enabled = people.size > 1, onClick = { merging = true }) { Text(stringResource(R.string.label_merge_person)) }
            }
            LazyColumn {
                items(photos, key = { it.first().item.uri.toString() }) { faces ->
                    val face = faces.first()
                    ListItem(
                        headlineContent = { Text(face.item.name) },
                        leadingContent = { FaceThumbnail(face) },
                        trailingContent = { TextButton(onClick = {
                            if (faces.size == 1) correcting = face else choosingFace = faces
                        }) { Text(stringResource(R.string.label_correct)) } },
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
        onDismissRequest = { naming = false }, title = { Text(stringResource(R.string.label_person_name)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { vm.namePerson(person.id, name); naming = false }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.label_cancel)) } }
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
        confirmButton = { TextButton(onClick = { choosingFace = emptyList() }) { Text(stringResource(R.string.label_cancel)) } }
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
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.label_cancel)) } }
        )
    }
}

@Composable
private fun PeopleSuggestionsScreen(vm: GalleryViewModel, count: Int, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var after by remember { mutableLongStateOf(0L) }
    var revision by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableStateOf(emptySet<Long>()) }
    var page by remember { mutableStateOf<List<PeopleSuggestion>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(after, revision, count) {
        loading = true
        error = false
        try {
            page = vm.peopleSuggestions(after)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = true
        } finally {
            loading = false
        }
    }
    val visible = page.filterNot { it.id in skipped }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Suggestions", "$count pending", onBack)
        if (error) {
            TextButton(onClick = { revision++ }) { Text("Try again") }
        } else if (visible.isEmpty() && loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else if (visible.isEmpty() && page.isEmpty() && after == 0L) {
            EmptyState("No suggestions to review")
        } else {
            LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(visible, key = { it.id }) { suggestion ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (suggestion.name.isBlank()) "Same person as this group?" else "Is this ${suggestion.name}?",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Face", style = MaterialTheme.typography.labelMedium)
                                    FaceThumbnail(suggestion.face)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Examples", style = MaterialTheme.typography.labelMedium)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        suggestion.examples.forEach { FaceThumbnail(it) }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((label, yes) in listOf("Yes" to true, "No" to false)) {
                                    TextButton(enabled = !busy, onClick = {
                                        busy = true
                                        scope.launch {
                                            try {
                                                vm.answerSuggestion(suggestion.id, suggestion.person, yes)
                                                revision++
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                error = true
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }) { Text(label) }
                                }
                                TextButton(enabled = !busy, onClick = { skipped = skipped + suggestion.id }) { Text("Skip") }
                            }
                        }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 12.dp)) {
                if (page.isNotEmpty() && (page.size >= 10 || visible.isEmpty())) {
                    TextButton(enabled = !loading && !busy, onClick = { after = page.last().id }) { Text("Next batch") }
                }
                if (after > 0L || skipped.isNotEmpty()) {
                    TextButton(enabled = !loading && !busy, onClick = {
                        skipped = emptySet()
                        after = 0L
                        revision++
                    }) { Text("Review from start") }
                }
            }
        }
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
