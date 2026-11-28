package com.lumio.gallery.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BorderAll
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lumio.gallery.R
import com.lumio.gallery.data.imageFormats
import com.lumio.gallery.data.readBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MaxCollagePhotos = 24

private enum class CollagePanel(val label: String) {
    LAYOUT("Layout"), BACKGROUND("Background"), BORDER("Border"), RATIO("Aspect ratio")
}

private enum class CollageRatio(val label: String, val width: Int, val height: Int) {
    SQUARE("1:1", 1, 1), CLASSIC("3:4", 3, 4), WIDE("9:16", 9, 16),
    PRINT("2:3", 2, 3), TALL("3:5", 3, 5), SOCIAL("4:5", 4, 5),
    WALLPAPER("Wallpaper", 0, 0);

    fun label(landscape: Boolean) = if (landscape && width > 0) "$height:$width" else label
}

@Composable
internal fun CollageDialog(initial: List<Uri>, onClose: () -> Unit, onSaved: () -> Unit) {
    CollageScreen(initial, onClose, onSaved, asDialog = true)
}

@Composable
internal fun CollageScreen(initial: List<Uri>, onClose: () -> Unit, onSaved: () -> Unit, asDialog: Boolean = false) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val configuration = LocalConfiguration.current
    val wallpaperRatio = minOf(configuration.screenWidthDp, configuration.screenHeightDp).coerceAtLeast(1).toFloat() /
        maxOf(configuration.screenWidthDp, configuration.screenHeightDp).coerceAtLeast(1)
    var nextId by remember { mutableIntStateOf(initial.size) }
    var draft by remember { mutableStateOf(CollageDraft(initial.take(MaxCollagePhotos).mapIndexed(::collagePhoto))) }
    var selected by remember { mutableStateOf(draft.photos.firstOrNull()?.id) }
    var panel by remember { mutableStateOf<CollagePanel?>(null) }
    var ratio by remember { mutableStateOf(CollageRatio.SQUARE) }
    var landscape by remember { mutableStateOf(false) }
    var crop by remember { mutableStateOf(false) }
    var swapping by remember { mutableStateOf(false) }
    var colorTarget by remember { mutableStateOf<CollagePanel?>(null) }
    var export by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var savedDraft by remember { mutableStateOf(draft) }
    var confirmExit by remember { mutableStateOf(false) }
    fun requestBack() {
        if (!busy) {
            if (draft != savedDraft) confirmExit = true else onClose()
        }
    }
    BackHandler(enabled = !asDialog) { requestBack() }

    val imageRequest = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val add = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MaxCollagePhotos)) { picked ->
        val added = picked.filter { uri -> draft.photos.none { it.uri == uri } }
            .distinct().take(MaxCollagePhotos - draft.photos.size).map { collagePhoto(nextId++, it) }
        if (added.isNotEmpty()) {
            draft = draft.copy(photos = draft.photos + added, rowCuts = emptyMap())
            selected = added.last().id
        }
    }
    val replace = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) draft = draft.copy(photos = draft.photos.map {
            if (it.id == selected) it.copy(uri = uri, zoom = 1f, panX = 0f, panY = 0f) else it
        })
    }
    val backgroundImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) draft = draft.copy(background = CollageBackground.IMAGE, backgroundUri = uri)
    }
    val previewPhotos = remember { mutableStateMapOf<Uri, android.graphics.Bitmap?>() }
    val photoUris = draft.photos.map { it.uri }.toSet()
    LaunchedEffect(photoUris) {
        previewPhotos.keys.toList().filterNot { it in photoUris }.forEach { previewPhotos.remove(it) }
        photoUris.filterNot { previewPhotos.containsKey(it) }.forEach { uri ->
            previewPhotos[uri] = withContext(Dispatchers.IO) { runCatching { readBitmap(context, uri, 640) }.getOrNull() }
        }
    }
    val backgroundSource = draft.backgroundSource
    val backgroundMode = draft.background
    val blur = if (backgroundMode == CollageBackground.BLUR) draft.blur else 0f
    val background by produceState<android.graphics.Bitmap?>(null, backgroundSource, backgroundMode, blur) {
        val snapshot = draft
        value = null
        if (backgroundSource != null) {
            value = withContext(Dispatchers.IO) { runCatching { loadCollageBackground(context, snapshot, 1024) }.getOrNull() }
        }
    }
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val currentDraft by rememberUpdatedState(draft)
    fun updateRatio(value: CollageRatio, horizontal: Boolean) {
        ratio = value
        landscape = horizontal
        val portrait = if (value == CollageRatio.WALLPAPER) wallpaperRatio else value.width.toFloat() / value.height
        draft = draft.copy(ratio = if (horizontal) 1f / portrait else portrait)
    }
    fun selectPhoto(id: Int) {
        val prior = selected
        if (swapping && prior != null && prior != id) {
            val first = draft.photos.first { it.id == prior }
            val second = draft.photos.first { it.id == id }
            draft = draft.copy(photos = draft.photos.map { photo ->
                when (photo.id) {
                    prior -> photo.copy(uri = second.uri, zoom = second.zoom, panX = second.panX, panY = second.panY)
                    id -> photo.copy(uri = first.uri, zoom = first.zoom, panX = first.panX, panY = first.panY)
                    else -> photo
                }
            })
            swapping = false
        } else {
            selected = id
        }
    }
    val doSelect by rememberUpdatedState<(Int) -> Unit>(::selectPhoto)
    val canExport = !busy && draft.photos.isNotEmpty() && photoUris.all { previewPhotos[it] != null } &&
        (backgroundSource == null || background != null)
    val editor: @Composable () -> Unit = {
        Surface(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                val panelHeight = minOf(190.dp, maxHeight * .42f)
                Column(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = ::requestBack, enabled = !busy) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back")
                            }
                            Text(stringResource(R.string.menu_studio), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = { add.launch(imageRequest) }, enabled = !busy && draft.photos.size < MaxCollagePhotos) {
                                Icon(Icons.Outlined.AddPhotoAlternate, "Add photos")
                            }
                            IconButton(onClick = { export = true }, enabled = canExport) { Icon(Icons.Outlined.Share, "Share") }
                            IconButton(onClick = { export = false }, enabled = canExport) { Icon(Icons.Outlined.Save, "Save") }
                        }
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        BoxWithConstraints(
                            Modifier.weight(1f).fillMaxWidth().padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (draft.photos.isEmpty()) {
                                FilledTonalButton(onClick = { add.launch(imageRequest) }) { Text("Add photos") }
                            } else {
                                val previewWidth = minOf(maxWidth, maxHeight * draft.ratio)
                                val previewHeight = previewWidth / draft.ratio
                                Canvas(
                                    Modifier.size(previewWidth, previewHeight)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .pointerInput(busy) {
                                            if (busy) return@pointerInput
                                            awaitEachGesture {
                                                val down = awaitFirstDown()
                                                val geometry = CollageGeometry(currentDraft, size.width.toFloat(), size.height.toFloat())
                                                if (size.width == 0 || size.height == 0) return@awaitEachGesture
                                                val x = down.position.x
                                                val y = down.position.y
                                                val split = currentDraft.layout == CollageLayout.SPLIT
                                                val handle = 18.dp.toPx()
                                                val divider = split && geometry.columns == 2 &&
                                                    abs(x - geometry.dividerX()) <= handle && abs(y - geometry.verticalHandleY()) <= handle
                                                val row = if (split && !divider && abs(x - geometry.width / 2) <= handle)
                                                    (1 until geometry.rows).minByOrNull { abs(y - geometry.dividerY(it)) }
                                                        ?.takeIf { abs(y - geometry.dividerY(it)) <= handle } else null
                                                val photoIndex = geometry.hit(x, y)
                                                val id = photoIndex?.let { geometry.draft.photos[it].id }
                                                var movement = Offset.Zero
                                                var moved = false
                                                do {
                                                    val event = awaitPointerEvent()
                                                    val pan = event.calculatePan()
                                                    val zoom = event.calculateZoom()
                                                    val rotation = event.calculateRotation()
                                                    movement += pan
                                                    val transforming = event.changes.count { it.pressed && it.previousPressed } > 1
                                                    if (!moved && (movement.getDistance() > viewConfiguration.touchSlop || transforming)) {
                                                        moved = true
                                                        if (id != null && row == null && !divider && !swapping) {
                                                            selected = id
                                                            if (currentDraft.layout == CollageLayout.FREEFORM && !crop) {
                                                                val photo = draft.photos.first { it.id == id }
                                                                draft = draft.copy(photos = draft.photos.filterNot { it.id == id } + photo)
                                                            }
                                                        }
                                                    }
                                                    if (moved && !swapping) {
                                                        val current = draft
                                                        val currentGeometry = CollageGeometry(current, geometry.width, geometry.height)
                                                        when {
                                                            row != null -> {
                                                                val separation = minOf(.035f, .35f / currentGeometry.rows)
                                                                val minimum = (currentGeometry.dividerY(row - 1) - currentGeometry.margin) / currentGeometry.contentHeight + separation
                                                                val maximum = (currentGeometry.dividerY(row + 1) - currentGeometry.margin) / currentGeometry.contentHeight - separation
                                                                val value = (currentGeometry.dividerY(row) - currentGeometry.margin + pan.y) / currentGeometry.contentHeight
                                                                draft = current.copy(rowCuts = current.rowCuts + (row to value.coerceIn(minimum, maximum)))
                                                            }
                                                            divider -> draft = current.copy(split = (current.split + pan.x / currentGeometry.contentWidth).coerceIn(.15f, .85f))
                                                            id != null -> {
                                                                val tile = geometry.tile(checkNotNull(photoIndex))
                                                                val freeform = current.layout == CollageLayout.FREEFORM && !crop
                                                                draft = current.copy(photos = current.photos.map { photo ->
                                                                    if (photo.id != id) photo else if (freeform) photo.copy(
                                                                        x = (photo.x + pan.x / geometry.width).coerceIn(.08f, .92f),
                                                                        y = (photo.y + pan.y / geometry.height).coerceIn(.08f, .92f),
                                                                        size = (photo.size * zoom).coerceIn(.25f, 3f),
                                                                        angle = (photo.angle + rotation) % 360
                                                                    ) else photo.copy(
                                                                        zoom = (photo.zoom * zoom).coerceIn(1f, 6f),
                                                                        panX = (photo.panX + pan.x / tile.width()).coerceIn(-4f, 4f),
                                                                        panY = (photo.panY + pan.y / tile.height()).coerceIn(-4f, 4f)
                                                                    )
                                                                })
                                                            }
                                                        }
                                                        event.changes.forEach { it.consume() }
                                                    }
                                                } while (event.changes.any { it.pressed })
                                                if (!moved && id != null) doSelect(id)
                                            }
                                        }
                                ) {
                                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                                    drawIntoCanvas { canvas ->
                                        drawCollage(canvas.nativeCanvas, CollageGeometry(draft, size.width, size.height), background, selected, accent) { photo, _, draw ->
                                            previewPhotos[photo.uri]?.let(draw)
                                        }
                                    }
                                }
                            }
                        }
                        if (selected != null) {
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { replace.launch(imageRequest) }, enabled = !busy) { Text("Replace") }
                                TextButton(onClick = {
                                    draft = draft.copy(photos = draft.photos.filterNot { it.id == selected }, rowCuts = emptyMap())
                                    selected = draft.photos.firstOrNull()?.id
                                    swapping = false
                                }, enabled = !busy) { Text("Remove") }
                                TextButton(onClick = { swapping = !swapping }, enabled = !busy && draft.photos.size > 1) {
                                    Text(if (swapping) "Tap another photo to swap" else "Swap")
                                }
                                if (draft.layout == CollageLayout.FREEFORM) {
                                    FilterChip(crop, { crop = !crop }, label = { Text("Adjust crop") }, enabled = !busy)
                                }
                            }
                        }
                        if (photoUris.any { previewPhotos.containsKey(it) && previewPhotos[it] == null }) {
                            Text("A photo is unavailable. Replace or remove it.", Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error)
                        }
                        if (panel != null) {
                            Column(Modifier.fillMaxWidth().heightIn(max = panelHeight).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                                when (panel) {
                                    CollagePanel.LAYOUT -> CollageChoices {
                                        CollageLayout.entries.forEach { template ->
                                            FilterChip(draft.layout == template, {
                                                draft = draft.copy(layout = template, rowCuts = emptyMap())
                                                crop = false
                                            }, label = { Text(template.label) }, enabled = !busy)
                                        }
                                    }
                                    CollagePanel.BACKGROUND -> {
                                        CollageChoices {
                                            FilterChip(draft.background == CollageBackground.SOLID, { colorTarget = CollagePanel.BACKGROUND }, label = { Text("Solid colour") }, enabled = !busy)
                                            FilterChip(draft.background == CollageBackground.IMAGE, { backgroundImage.launch(imageRequest) }, label = { Text("Custom image") }, enabled = !busy)
                                            FilterChip(draft.background == CollageBackground.BLUR, {
                                                val source = draft.photos.firstOrNull { it.id == selected }?.uri
                                                draft = draft.copy(background = CollageBackground.BLUR, backgroundUri = source)
                                            }, label = { Text("Blur photo") }, enabled = !busy && draft.photos.isNotEmpty())
                                            FilterChip(draft.background == CollageBackground.NONE, {
                                                draft = draft.copy(background = CollageBackground.NONE, backgroundUri = null)
                                            }, label = { Text("No background") }, enabled = !busy)
                                        }
                                        if (draft.background == CollageBackground.BLUR) {
                                            CollageSlider("Blur strength", draft.blur, 1f, !busy) { draft = draft.copy(blur = it) }
                                        }
                                    }
                                    CollagePanel.BORDER -> {
                                        CollageChoices {
                                            TextButton(onClick = { colorTarget = CollagePanel.BORDER }, enabled = !busy) { Text("Border colour") }
                                            TextButton(onClick = { draft = draft.copy(borderColor = android.graphics.Color.TRANSPARENT) }, enabled = !busy) { Text("Clear colour") }
                                        }
                                        CollageSlider("Corner radius", draft.radius, .15f, !busy) { draft = draft.copy(radius = it) }
                                        CollageSlider("Spacing", draft.spacing, .12f, !busy) { draft = draft.copy(spacing = it) }
                                        CollageSlider("Outer margins", draft.margin, .16f, !busy) { draft = draft.copy(margin = it) }
                                    }
                                    CollagePanel.RATIO -> {
                                        CollageChoices {
                                            FilterChip(!landscape, { updateRatio(ratio, false) }, label = { Text("Portrait") }, enabled = !busy)
                                            FilterChip(landscape, { updateRatio(ratio, true) }, label = { Text("Landscape") }, enabled = !busy)
                                        }
                                        CollageChoices {
                                            CollageRatio.entries.forEach { option ->
                                                FilterChip(ratio == option, { updateRatio(option, landscape) }, label = { Text(option.label(landscape)) }, enabled = !busy)
                                            }
                                        }
                                    }
                                    null -> Unit
                                }
                            }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                            CollagePanel.entries.forEach { option ->
                                val active = panel == option
                                TextButton(
                                    onClick = { panel = if (active) null else option },
                                    enabled = !busy,
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 5.dp),
                                    colors = ButtonDefaults.textButtonColors(
                                        containerColor = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                                    )
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        when (option) {
                                            CollagePanel.LAYOUT -> Icon(Icons.Outlined.GridView, null)
                                            CollagePanel.BACKGROUND -> Icon(Icons.Outlined.Wallpaper, null)
                                            CollagePanel.BORDER -> Icon(Icons.Outlined.BorderAll, null)
                                            CollagePanel.RATIO -> {
                                                val ratioLabel = if (ratio == CollageRatio.WALLPAPER) {
                                                    val factor = (minOf(draft.ratio, 1 / draft.ratio) * 20).roundToInt().coerceAtLeast(1)
                                                    if (landscape) "20:$factor" else "$factor:20"
                                                } else ratio.label(landscape)
                                                Box(Modifier.height(24.dp), contentAlignment = Alignment.Center) {
                                                    Text(
                                                        ratioLabel,
                                                        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp)).padding(horizontal = 3.dp),
                                                        style = MaterialTheme.typography.labelSmall
                                                    )
                                                }
                                            }
                                        }
                                        Text(option.label, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (asDialog) {
        Dialog(
            onDismissRequest = ::requestBack,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)
        ) { editor() }
    } else {
        editor()
    }
    colorTarget?.let { target ->
        val initialColor = if (target == CollagePanel.BACKGROUND) draft.backgroundColor else draft.borderColor
        CollageColorDialog(initialColor, { colorTarget = null }) { color ->
            draft = if (target == CollagePanel.BACKGROUND) draft.copy(background = CollageBackground.SOLID, backgroundColor = color)
                else draft.copy(borderColor = color)
            colorTarget = null
        }
    }
    export?.let { share ->
        AlertDialog(
            onDismissRequest = { export = null },
            title = { Text(if (share) "Share collage" else "Save collage") },
            text = {
                Column {
                    imageFormats.take(2).asReversed().forEach { format ->
                        TextButton(onClick = {
                            export = null
                            val snapshot = draft
                            busy = true
                            coroutine.launch {
                                try {
                                    val uri = withContext(Dispatchers.IO) { exportCollage(context, snapshot, format, share) }
                                    if (share) {
                                        val send = Intent(Intent.ACTION_SEND).apply {
                                            type = format.mime
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            clipData = android.content.ClipData.newRawUri("Collage", uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(send, "Share collage"))
                                    } else {
                                        savedDraft = snapshot
                                        Toast.makeText(context, "Collage saved", Toast.LENGTH_SHORT).show()
                                        onSaved()
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Could not export collage", Toast.LENGTH_SHORT).show()
                                } finally {
                                    busy = false
                                }
                            }
                        }) { Text(format.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { export = null }) { Text("Cancel") } }
        )
    }
    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = onClose) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Cancel") } }
    )
}

@Composable
private fun CollageChoices(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
private fun CollageSlider(label: String, value: Float, max: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        Slider(value, onChange, Modifier.weight(2f), enabled = enabled, valueRange = 0f..max)
    }
}

@Composable
private fun CollageColorDialog(initial: Int, onClose: () -> Unit, onColor: (Int) -> Unit) {
    var red by remember { mutableFloatStateOf(android.graphics.Color.red(initial).toFloat()) }
    var green by remember { mutableFloatStateOf(android.graphics.Color.green(initial).toFloat()) }
    var blue by remember { mutableFloatStateOf(android.graphics.Color.blue(initial).toFloat()) }
    val color = android.graphics.Color.rgb(red.roundToInt(), green.roundToInt(), blue.roundToInt())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Custom colour") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(42.dp).background(Color(color), RoundedCornerShape(8.dp)))
                CollageChoices {
                    listOf(Color.White, Color.Black, Color.Red, Color.Yellow, Color.Green, Color.Blue).forEach { preset ->
                        FilterChip(color == preset.toArgb(), {
                            red = preset.red * 255
                            green = preset.green * 255
                            blue = preset.blue * 255
                        }, label = { Box(Modifier.size(16.dp).background(preset, RoundedCornerShape(3.dp))) })
                    }
                }
                CollageSlider("Red", red, 255f, true) { red = it }
                CollageSlider("Green", green, 255f, true) { green = it }
                CollageSlider("Blue", blue, 255f, true) { blue = it }
            }
        },
        confirmButton = { TextButton(onClick = { onColor(color) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}
