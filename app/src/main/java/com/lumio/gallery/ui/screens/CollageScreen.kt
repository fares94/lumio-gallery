package com.lumio.gallery.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

private enum class CollagePanel(val labelRes: Int) {
    LAYOUT(R.string.collage_tool_layout), BACKGROUND(R.string.collage_tool_background),
    BORDER(R.string.collage_tool_border), RATIO(R.string.collage_tool_ratio)
}

private enum class CollageRatio(val label: String, val width: Int, val height: Int) {
    SQUARE("1:1", 1, 1), CLASSIC("3:4", 3, 4), WIDE("9:16", 9, 16),
    PRINT("2:3", 2, 3), TALL("3:5", 3, 5), SOCIAL("4:5", 4, 5),
    WALLPAPER("Wallpaper", 0, 0);

    fun label(landscape: Boolean) = if (landscape && width > 0) "$height:$width" else label
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun CollageScreen(initial: List<Uri>, onClose: () -> Unit, onSaved: () -> Unit) {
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
    BackHandler { requestBack() }

    val imageRequest = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val add = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MaxCollagePhotos)) { picked ->
        val added = picked.filter { uri -> draft.photos.none { it.uri == uri } }
            .distinct().take(MaxCollagePhotos - draft.photos.size).map { collagePhoto(nextId++, it) }
        if (added.isNotEmpty()) {
            draft = draft.withPhotos(draft.photos + added)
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
    val haptics = LocalHapticFeedback.current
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
            draft = draft.reorder(draft.photos.map { photo ->
                when (photo.id) {
                    prior -> second
                    id -> first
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
    Surface(Modifier.fillMaxSize().pointerInput(Unit) {
        // The full-screen editor owns touches in empty areas when launched over a gallery screen.
        awaitPointerEventScope { while (true) awaitPointerEvent() }
    }) {
        val safeInsets = WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(safeInsets)) {
            val panelHeight = minOf(190.dp, maxHeight * .36f)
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
                                    .testTag("collage_preview")
                                    .pointerInput(busy, haptics) {
                                        if (busy) return@pointerInput
                                        var lastDividerTap: Triple<CollageLayout, CollageDivider, Long>? = null
                                        awaitEachGesture {
                                            val down = awaitFirstDown()
                                            val geometry = CollageGeometry(currentDraft, size.width.toFloat(), size.height.toFloat())
                                            if (size.width == 0 || size.height == 0) return@awaitEachGesture
                                            val x = down.position.x
                                            val y = down.position.y
                                            val gripTolerance = if (geometry.draft.layout == CollageLayout.SPLIT) 18.dp else 12.dp
                                            var divider = if (swapping) null else geometry.dividerAt(x, y, gripTolerance.toPx())
                                            val lockedDivider = geometry.isThreePhotoSplit && divider != null
                                            if (lockedDivider) down.consume()
                                            val photoIndex = if (lockedDivider) null else geometry.hit(x, y)
                                            val id = photoIndex?.let { geometry.draft.photos[it].id }
                                            var movement = Offset.Zero
                                            var moved = false
                                            var multiplePointers = false
                                            var snapped = false
                                            do {
                                                val event = awaitPointerEvent()
                                                if (event.changes.count { it.pressed } > 1) {
                                                    multiplePointers = true
                                                    if (!lockedDivider && divider != null) {
                                                        if (moved) return@awaitEachGesture
                                                        divider = null
                                                    }
                                                }
                                                val pan = if (lockedDivider) event.changes.firstOrNull { it.id == down.id && it.pressed }
                                                    ?.let { it.position - it.previousPosition } ?: Offset.Zero else event.calculatePan()
                                                val zoom = event.calculateZoom()
                                                val rotation = event.calculateRotation()
                                                movement += pan
                                                val transforming = event.changes.count { it.pressed && it.previousPressed } > 1
                                                val candidate = divider
                                                if (!lockedDivider && !moved && candidate != null && movement.getDistance() > viewConfiguration.touchSlop &&
                                                    (abs(movement.x) > abs(movement.y)) != candidate.vertical
                                                ) divider = null
                                                if (!moved && (movement.getDistance() > viewConfiguration.touchSlop || transforming)) {
                                                    moved = true
                                                    lastDividerTap = null
                                                    if (id != null && divider == null && !swapping) {
                                                        selected = id
                                                        if (currentDraft.layout == CollageLayout.FREEFORM && !crop) {
                                                            val photo = draft.photos.first { it.id == id }
                                                            draft = draft.copy(photos = draft.photos.filterNot { it.id == id } + photo)
                                                        }
                                                    }
                                                }
                                                if (moved && !swapping) {
                                                    val current = draft
                                                    val activeDivider = divider
                                                    when {
                                                        activeDivider != null -> {
                                                            val vertical = activeDivider.vertical
                                                            val span = geometry.span(vertical)
                                                            val delta = if (vertical) movement.x else movement.y
                                                            val raw = geometry.fraction(activeDivider) + delta / span
                                                            val threshold = 8.dp.toPx() / span
                                                            val value = snapCollageDivider(raw, activeDivider.equalPosition, threshold, snapped)
                                                            val currentGeometry = CollageGeometry(current, geometry.width, geometry.height)
                                                            draft = currentGeometry.moveDivider(activeDivider, value)
                                                            val isSnapped = value == activeDivider.equalPosition &&
                                                                CollageGeometry(draft, geometry.width, geometry.height).fraction(activeDivider) == value
                                                            if (isSnapped && !snapped) {
                                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            }
                                                            snapped = isSnapped
                                                        }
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
                                                if (lockedDivider && !moved) event.changes.forEach { it.consume() }
                                            } while (event.changes.any { it.pressed })
                                            val tappedDivider = divider
                                            if (!moved && tappedDivider != null && !multiplePointers) {
                                                val layout = geometry.draft.layout
                                                val previous = lastDividerTap
                                                val interval = down.uptimeMillis - (previous?.third ?: 0L)
                                                if (previous != null && previous.first == layout && previous.second == tappedDivider &&
                                                    interval in viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis
                                                ) {
                                                    draft = geometry.moveDivider(tappedDivider, tappedDivider.equalPosition)
                                                    lastDividerTap = null
                                                } else {
                                                    lastDividerTap = Triple(layout, tappedDivider, down.uptimeMillis)
                                                }
                                            } else if (!moved) {
                                                lastDividerTap = null
                                                if (id != null) doSelect(id)
                                            }
                                        }
                                    }
                            ) {
                                if (size.width <= 0f || size.height <= 0f) return@Canvas
                                drawIntoCanvas { canvas ->
                                    drawCollage(canvas.nativeCanvas, CollageGeometry(draft, size.width, size.height), background,
                                        selected, accent, showDividerHandles = true) { photo, _, draw ->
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
                                draft = draft.withPhotos(draft.photos.filterNot { it.id == selected })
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
                                CollagePanel.LAYOUT -> {
                                    CollageChoices {
                                        CollageLayout.entries.filter { it.fits(draft.photos.size) }.forEach { template ->
                                            CollageLayoutCard(template, draft, enabled = !busy) {
                                                draft = draft.copy(layout = template, rowCuts = emptyMap(), columnCuts = emptyMap())
                                                crop = false
                                            }
                                        }
                                    }
                                    CollageChoices {
                                        TextButton(onClick = {
                                            draft = draft.shufflePhotos()
                                            swapping = false
                                        }, enabled = !busy && draft.photos.size > 1) {
                                            Icon(Icons.Outlined.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.collage_shuffle))
                                        }
                                        TextButton(onClick = {
                                            draft = draft.resetLayout()
                                            swapping = false
                                        }, enabled = !busy && draft.photos.isNotEmpty()) {
                                            Text(stringResource(R.string.collage_reset_layout))
                                        }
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
                                    Text(stringResource(option.labelRes), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    colorTarget?.let { target ->
        val initialColor = if (target == CollagePanel.BACKGROUND) draft.backgroundColor else draft.borderColor
        MediaColorDialog(initialColor, { colorTarget = null }) { color ->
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
    if (confirmExit) DiscardChangesDialog(onCancel = { confirmExit = false }, onDiscard = onClose)
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun CollageLayoutCard(template: CollageLayout, draft: CollageDraft, enabled: Boolean, onClick: () -> Unit) {
    val selected = draft.layout == template
    val colors = MaterialTheme.colorScheme
    val rows = draft.rowCuts.takeIf { selected }.orEmpty()
    val columns = draft.columnCuts.takeIf { selected }.orEmpty()
    val split = if (template == CollageLayout.SPLIT) draft.split else .5f
    val diagram = remember(template, draft.photos, split, rows, columns) {
        CollageDraft(
            photos = draft.photos.ifEmpty { List(8) { collagePhoto(it, Uri.EMPTY) } },
            layout = template,
            split = split,
            rowCuts = rows,
            columnCuts = columns,
            spacing = 0f,
            margin = 0f
        )
    }
    Surface(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.width(108.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surface,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant)
    ) {
        Column(
            Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Canvas(Modifier.size(40.dp)) {
                val stroke = Stroke(1.dp.toPx())
                val diagramSize = size.width - stroke.width
                val inset = stroke.width / 2
                val geometry = CollageGeometry(diagram, diagramSize, diagramSize)
                val ink = colors.onSurfaceVariant
                clipRect {
                    diagram.photos.forEachIndexed { index, photo ->
                        val tile = geometry.tile(index)
                        val angle = if (template == CollageLayout.FREEFORM) photo.angle else 0f
                        rotate(angle, Offset(inset + tile.centerX(), inset + tile.centerY())) {
                            drawRect(ink, Offset(inset + tile.left, inset + tile.top), Size(tile.width(), tile.height()), style = stroke)
                        }
                    }
                }
                if (template == CollageLayout.FREEFORM) {
                    drawRect(ink, Offset(inset, inset), Size(diagramSize, diagramSize), style = stroke)
                }
                geometry.dividers().forEach { divider ->
                    val axis = inset + geometry.position(divider)
                    val cross = inset + geometry.along(divider, divider.grip)
                    val handle = if (divider.vertical) Offset(axis, cross) else Offset(cross, axis)
                    drawCircle(ink, 1.5.dp.toPx(), handle)
                }
            }
            Text(
                stringResource(template.labelRes),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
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
internal fun MediaColorDialog(
    initial: Int, onClose: () -> Unit, title: String = "Custom colour", allowTransparent: Boolean = false,
    onColor: (Int) -> Unit
) {
    var red by remember { mutableFloatStateOf(android.graphics.Color.red(initial).toFloat()) }
    var green by remember { mutableFloatStateOf(android.graphics.Color.green(initial).toFloat()) }
    var blue by remember { mutableFloatStateOf(android.graphics.Color.blue(initial).toFloat()) }
    var transparent by remember { mutableStateOf(allowTransparent && android.graphics.Color.alpha(initial) == 0) }
    val color = if (transparent) android.graphics.Color.TRANSPARENT
        else android.graphics.Color.rgb(red.roundToInt(), green.roundToInt(), blue.roundToInt())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(42.dp).background(Color(color), RoundedCornerShape(8.dp)))
                CollageChoices {
                    listOf(Color.White, Color.Black, Color.Red, Color.Yellow, Color.Green, Color.Blue).forEach { preset ->
                        FilterChip(color == preset.toArgb(), {
                            transparent = false
                            red = preset.red * 255
                            green = preset.green * 255
                            blue = preset.blue * 255
                        }, label = { Box(Modifier.size(16.dp).background(preset, RoundedCornerShape(3.dp))) })
                    }
                }
                if (allowTransparent) FilterChip(transparent, { transparent = !transparent }, label = { Text("Transparent") })
                CollageSlider("Red", red, 255f, true) { transparent = false; red = it }
                CollageSlider("Green", green, 255f, true) { transparent = false; green = it }
                CollageSlider("Blue", blue, 255f, true) { transparent = false; blue = it }
            }
        },
        confirmButton = { TextButton(onClick = { onColor(color) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }
    )
}
