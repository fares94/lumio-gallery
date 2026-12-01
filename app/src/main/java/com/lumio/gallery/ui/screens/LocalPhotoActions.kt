package com.lumio.gallery.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lumio.gallery.R
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId

@Composable
internal fun DuplicateScreen(vm: GalleryViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scan by remember { mutableStateOf<Job?>(null) }
    var groups by remember { mutableStateOf<List<List<MediaItem>>?>(null) }
    var selected by remember { mutableStateOf(setOf<Uri>()) }
    var pending by remember { mutableStateOf(listOf<MediaItem>()) }
    var failed by remember { mutableStateOf(false) }
    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            vm.recordTrash(pending)
            groups = groups?.map { group -> group - pending.toSet() }?.filter { it.size > 1 }
            selected = emptySet()
        }
        pending = emptyList()
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(stringResource(R.string.find_duplicates), onBack = onBack)
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scan != null) TextButton(onClick = { scan?.cancel() }) { Text(stringResource(R.string.label_cancel)) }
            else Button(onClick = {
                groups = null
                selected = emptySet()
                failed = false
                scan = scope.launch {
                    try {
                        groups = withContext(Dispatchers.IO) {
                            val hidden = AlbumStore(context).hidden()
                            val items = MediaRepository(context).load(false).filter { "bucket_${it.bucketId}" !in hidden }
                            findDuplicateGroups(items) { context.contentResolver.openInputStream(it.uri) }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { failed = true } finally { scan = null }
                }
            }, enabled = pending.isEmpty()) { Text(stringResource(R.string.scan_duplicates)) }
            if (selected.isNotEmpty()) TextButton(enabled = pending.isEmpty(), onClick = {
                val items = groups.orEmpty().flatten().filter { it.uri in selected }
                runCatching {
                    pending = items
                    trash.launch(IntentSenderRequest.Builder(vm.trashIntent(items)).build())
                }.onFailure { pending = emptyList(); failed = true }
            }) { Text(stringResource(R.string.ui_delete)) }
        }
        if (scan != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text(stringResource(R.string.export_failed), Modifier.padding(16.dp))
        if (groups?.isEmpty() == true) Text(stringResource(R.string.no_duplicates), Modifier.padding(16.dp))
        LazyColumn {
            groups.orEmpty().forEachIndexed { index, group ->
                item { Text(stringResource(R.string.duplicate_group, index + 1), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) }
                items(group, key = { it.uri.toString() }) { item ->
                    ListItem(
                        headlineContent = { Text(item.name) },
                        leadingContent = { AsyncImage(item.uri, null, Modifier.size(56.dp)) },
                        trailingContent = { Checkbox(item.uri in selected, onCheckedChange = null) },
                        modifier = Modifier.toggleable(item.uri in selected) {
                            selected = if (it) selected + item.uri else selected - item.uri
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun OnThisDay(vm: GalleryViewModel, onBack: () -> Unit, onOpen: (MediaItem) -> Unit) {
    val context = LocalContext.current
    val matches by produceState<List<MediaItem>?>(null) {
        value = withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            runCatching {
                val hidden = AlbumStore(context).hidden()
                MediaRepository(context).load(false, photosOnly = true).filter { item ->
                    if ("bucket_${item.bucketId}" in hidden) return@filter false
                    isOnThisDay(item.dateMs, today, zone)
                }.sortedByDescending { it.dateMs }
            }.getOrDefault(emptyList())
        }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader(stringResource(R.string.on_this_day), onBack = onBack)
        when {
            matches == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            matches.orEmpty().isEmpty() -> Text(stringResource(R.string.no_memories), Modifier.padding(16.dp))
            else -> com.lumio.gallery.ui.MediaGrid(
                matches.orEmpty(), emptySet(), "memories", vm, false, emptySet(),
                onClick = { vm.setDisplayedItems("memories", matches.orEmpty()); onOpen(it) }, onLongClick = {}, yearHeadings = true
            )
        }
    }
}

@Composable
internal fun CreatePhotoPdf(photos: List<MediaItem>, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var order by remember(photos) { mutableStateOf(photos) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val state = rememberLazyListState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) {
            val pages = order
            busy = true
            error = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        writePhotoPdf(context, uri, pages.size) { index, maxSide -> readBitmap(context, pages[index].uri, maxSide) }
                    }
                    onClose()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { error = true } catch (_: OutOfMemoryError) { error = true }
                finally { busy = false }
            }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) onClose() },
        title = { Text(stringResource(R.string.create_pdf)) },
        text = {
            Column {
                if (order.size > 200) Text(stringResource(R.string.pdf_limit))
                if (error) Text(stringResource(R.string.export_failed))
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                var source by remember { mutableStateOf<String?>(null) }
                var destination by remember { mutableStateOf<String?>(null) }
                LazyColumn(Modifier.heightIn(max = 360.dp).pointerInput(state, busy) {
                    if (busy) return@pointerInput
                    var position = 0f
                    var scrolling: Job? = null
                    val edge = 36.dp.toPx()
                    fun updateTarget() {
                        destination = state.layoutInfo.visibleItemsInfo.minByOrNull {
                            kotlin.math.abs(it.offset + it.size / 2f - position)
                        }?.key as? String
                    }
                    fun finish() {
                        scrolling?.cancel()
                        source = null
                        destination = null
                    }
                    detectDragGesturesAfterLongPress(
                        onDragStart = { point ->
                            position = point.y
                            source = state.layoutInfo.visibleItemsInfo.firstOrNull {
                                position >= it.offset && position < it.offset + it.size
                            }?.key as? String
                            updateTarget()
                            scrolling = scope.launch {
                                while (isActive && source != null) {
                                    val height = state.layoutInfo.viewportEndOffset.toFloat()
                                    val scroll = when {
                                        position < edge -> -edge / 4f
                                        position > height - edge -> edge / 4f
                                        else -> 0f
                                    }
                                    if (scroll != 0f) { state.scrollBy(scroll); updateTarget() }
                                    delay(32)
                                }
                            }
                        },
                        onDragEnd = {
                            val from = order.indexOfFirst { it.uri.toString() == source }
                            val to = order.indexOfFirst { it.uri.toString() == destination }
                            if (from >= 0 && to >= 0 && from != to) {
                                order = order.toMutableList().apply { add(to, removeAt(from)) }
                            }
                            finish()
                        },
                        onDragCancel = ::finish
                    ) { change, motion ->
                        if (source != null) {
                            change.consume()
                            position += motion.y
                            updateTarget()
                        }
                    }
                }, state = state) {
                    items(order, key = { it.uri.toString() }) { photo ->
                        ListItem(
                            headlineContent = { Text(photo.name, maxLines = 1) },
                            leadingContent = { AsyncImage(photo.uri, null, Modifier.size(44.dp)) },
                            colors = ListItemDefaults.colors(containerColor =
                                if (photo.uri.toString() == destination) MaterialTheme.colorScheme.secondaryContainer
                                else MaterialTheme.colorScheme.surface)
                        )
                    }
                }
            }
        },
        confirmButton = { Button(enabled = !busy && order.size in 1..200, onClick = { picker.launch("Lumio_Photos.pdf") }) { Text(stringResource(R.string.save_pdf)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text(stringResource(R.string.label_cancel)) } }
    )
}
