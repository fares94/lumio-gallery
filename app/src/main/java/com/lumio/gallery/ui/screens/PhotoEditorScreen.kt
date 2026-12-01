package com.lumio.gallery.ui.screens

import android.app.Activity
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lumio.gallery.R
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.HeaderSpec
import com.lumio.gallery.ui.theme.LumioDimensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoEditorScreen(item: MediaItem, onBack: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val prefs = remember(ctx) { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(PhotoEdit()) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    val redo = remember { mutableStateListOf<PhotoEdit>() }
    fun recordHistory(before: PhotoEdit) {
        if (before == edit) return
        undo.add(before)
        if (undo.size > 40) undo.removeAt(0)
        redo.clear()
    }
    fun change(next: PhotoEdit) {
        val before = edit
        edit = next
        recordHistory(before)
    }
    var tab by remember { mutableStateOf("Crop") }
    var blurSession by remember { mutableStateOf(PhotoBlur()) }
    var brushMode by remember { mutableStateOf(false) }
    var brushStrength by remember { mutableIntStateOf(65) }
    var brushSize by remember { mutableFloatStateOf(.12f) }
    var showBrushSize by remember { mutableStateOf(false) }
    var sliderStart by remember { mutableStateOf<PhotoEdit?>(null) }
    var straightening by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun finishSlider() {
        sliderStart?.let(::recordHistory)
        sliderStart = null
    }
    fun selectTool(tool: String) {
        if (tool == tab) return
        finishSlider()
        straightening = false
        focus.clearFocus()
        if (tool == "Blur") blurSession = edit.blur
        tab = tool
    }
    fun sliderEdit(next: PhotoEdit) {
        if (sliderStart == null) sliderStart = edit
        edit = next
    }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var discardAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var savedState by remember { mutableStateOf(PhotoEdit()) }
    fun confirmDiscard(action: () -> Unit) {
        if (busy || discardAction != null) return
        finishSlider()
        if (edit != savedState) discardAction = action else action()
    }
    fun requestBack() { confirmDiscard(onBack) }
    BackHandler { requestBack() }
    var saveDialog by remember { mutableStateOf(false) }
    var format by remember { mutableStateOf(imageFormats.first()) }
    var quality by remember { mutableFloatStateOf(95f) }
    var name by remember { mutableStateOf(item.name.substringBeforeLast('.') + "_edited") }
    var textColour by remember { mutableStateOf<String?>(null) }
    var inkColor by remember { mutableStateOf(Color(prefs.photoBrushColor)) }
    var inkWidth by remember { mutableFloatStateOf(prefs.photoBrushSize) }
    var opacity by remember { mutableFloatStateOf(1f) }
    var erasing by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var viewport by remember(edit.rotation, edit.mirror, edit.left, edit.top, edit.right, edit.bottom) {
        mutableStateOf(PhotoViewport())
    }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    val acceptsZoom = (tab == "Draw" || tab == "Blur" || tab == "Shapes") && !busy
    val canPeek = !busy && tab != "Draw" && (tab != "Blur" || !brushMode || brushStrength == 0)
    var showingOriginal by remember { mutableStateOf(false) }
    var selectedTextId by remember { mutableStateOf<Long?>(null) }
    var selectedShapeId by remember { mutableStateOf<Long?>(null) }
    var shapeColorTarget by remember { mutableStateOf<Long?>(null) }
    var nextOverlayId by remember { mutableLongStateOf(0) }
    val selectedShape = edit.shapeOverlays.firstOrNull { it.id == selectedShapeId } ?: edit.shapeOverlays.lastOrNull()
    val selectedText = edit.textOverlays.firstOrNull { it.id == selectedTextId } ?: edit.textOverlays.lastOrNull()
    val textPlacement = selectedText?.placement ?: PhotoTextPlacement()
    fun updateText(undoable: Boolean = true, update: (PhotoTextOverlay) -> PhotoTextOverlay) {
        val current = edit.textOverlays.firstOrNull { it.id == selectedTextId }
            ?: edit.textOverlays.lastOrNull() ?: PhotoTextOverlay(nextOverlayId++)
        val next = update(current)
        val result = edit.putOverlay(next)
        selectedTextId = next.id
        if (undoable) change(result) else sliderEdit(result)
    }
    fun blurStroke(points: List<Pair<Float, Float>>): PhotoBlurStroke = PhotoBlurStroke(
        points.map { (x, y) -> (edit.left + x * (edit.right - edit.left)) to (edit.top + y * (edit.bottom - edit.top)) },
        brushStrength, brushSize
    )
    val inputStroke by rememberUpdatedState<(List<Pair<Float, Float>>) -> Unit> { points ->
        if (points.isNotEmpty()) {
            if (tab == "Draw") {
                change(edit.copy(strokes = edit.strokes + InkStroke(points, inkColor.copy(alpha = opacity).toArgb(), inkWidth, erasing)))
            } else if (tab == "Blur" && brushMode && brushStrength > 0) {
                change(edit.copy(blur = edit.blur.copy(strokes = edit.blur.strokes + blurStroke(points))))
            }
        }
    }
    LaunchedEffect(item.uri) { try { source = withContext(Dispatchers.IO) { readBitmap(ctx,item.uri,900) } } catch (_: Exception) { message = "Unable to open image" } }
    val imageEdit = edit.copy(textOverlays = emptyList(), shapeOverlays = emptyList(), strokes = emptyList(), blur = PhotoBlur())
    val showingCrop = tab == "Crop"
    val displayEdit = if (showingCrop) imageEdit.copy(left = 0f, top = 0f, right = 1f, bottom = 1f, scale = 100) else imageEdit
    val preview by produceState<Bitmap?>(null, source, displayEdit) {
        value = source?.let { bitmap -> withContext(Dispatchers.Default) { renderPhotoBase(bitmap, displayEdit) } }
    }
    val inkLayer by produceState<Bitmap?>(null, preview?.width, preview?.height, edit.strokes, showingCrop) {
        val bitmap = preview
        value = if (showingCrop || bitmap == null || edit.strokes.isEmpty()) null else {
            val strokes = edit.strokes
            withContext(Dispatchers.Default) { renderPhotoInk(bitmap.width, bitmap.height, strokes) }
        }
    }
    fun save(copy: Boolean, chosen: ImageFormat, chosenQuality: Int, chosenName: String) {
        if (busy) return
        finishSlider()
        busy = true; message = "Saving…"
        val state = edit
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val original = readBitmap(ctx, item.uri, maxSide = Int.MAX_VALUE)
                    try {
                        val rendered = renderPhoto(original, state)
                        try {
                            if (copy) savePhotoCopy(ctx,rendered,chosen,chosenQuality,chosenName)
                            else {
                                val tmp = File.createTempFile("lumio_edit_", ".tmp", ctx.cacheDir)
                                val backup = File.createTempFile("lumio_original_", ".tmp", ctx.cacheDir)
                                try {
                                    ctx.contentResolver.openInputStream(item.uri)?.use { input -> backup.outputStream().use { input.copyTo(it) } } ?: error("Cannot read original")
                                    tmp.outputStream().use { if (!rendered.compress(chosen.compress,chosenQuality,it)) error("Encode failed") }
                                    try { ctx.contentResolver.openOutputStream(item.uri,"rwt")?.use { out -> tmp.inputStream().use { it.copyTo(out) } } ?: error("Cannot write original") }
                                    catch (e: Exception) { ctx.contentResolver.openOutputStream(item.uri,"rwt")?.use { out -> backup.inputStream().use { it.copyTo(out) } }; throw e }
                                } finally { tmp.delete(); backup.delete() }
                            }
                        } finally { rendered.recycle() }
                    } finally { original.recycle() }
                }
                message = if (copy) "Copy saved in Pictures/Lumio" else "Saved"; savedState=state; onSaved()
            } catch (_: OutOfMemoryError) {
                message = "Not enough memory to save this image at full resolution."
            } catch (e: Exception) { message = "Save failed: ${e.message.orEmpty()}" } finally { busy = false }
        }
    }
    val shareTitle = stringResource(R.string.photo_share)
    fun share() {
        if (busy) return
        finishSlider()
        val state = edit
        busy = true
        scope.launch {
            try {
                val format = imageFormats[1] // PNG also preserves transparent pixels.
                val uri = withContext(Dispatchers.IO) {
                    val original = readBitmap(ctx, item.uri, maxSide = Int.MAX_VALUE)
                    try {
                        val output = renderPhoto(original, state)
                        try {
                            ShareTools.image(ctx, output, format, 100, "Lumio_Edit_")
                        } finally {
                            if (output !== original) output.recycle()
                        }
                    } finally {
                        original.recycle()
                    }
                }
                ShareTools.send(ctx, uri, format.mime, shareTitle)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = ctx.getString(R.string.photo_share_failed)
            } catch (_: OutOfMemoryError) {
                message = ctx.getString(R.string.photo_share_failed)
            } finally {
                busy = false
            }
        }
    }
    val overwrite = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) imageFormats.firstOrNull { it.mime == item.mime }?.let { save(false,it,95,item.name) }
        else message = "Original unchanged"
    }
    EditorLayout { settingsHeight ->
        ScreenHeader(stringResource(R.string.photo_edit_title), onBack = { requestBack() }) {
            IconButton(enabled = !busy && source != null, onClick = ::share) {
                Icon(painterResource(R.drawable.symbol_share), shareTitle)
            }
            TextButton(enabled = !busy && source != null, onClick = {
                if (imageFormats.none { it.mime == item.mime }) { message = "This format cannot be overwritten. Use Save as."; saveDialog = true }
                else try { overwrite.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(ctx.contentResolver,listOf(item.uri)).intentSender).build()) } catch (e: Exception) { message = "Cannot request write access" }
            }) { Text(stringResource(R.string.photo_save)) }
            Box { IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert,"More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.photo_revert)) }, enabled = !busy && edit != PhotoEdit(), onClick = {
                        menu = false
                        confirmDiscard { change(PhotoEdit()) }
                    })
                    DropdownMenuItem(text = { Text("Resize") }, onClick = { menu = false; selectTool("Resize") })
                    DropdownMenuItem(text = { Text(stringResource(R.string.label_save_copy)) }, onClick = { menu = false; save(true,imageFormats.firstOrNull { it.mime == item.mime } ?: imageFormats.first(),95,name) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.label_save_as)) }, onClick = { menu = false; saveDialog = true })
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.label_wallpaper)) }, enabled = source != null && !busy, onClick = {
                            menu = false
                            val state = edit
                            busy = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        val original = readBitmap(ctx, item.uri)
                                        try {
                                            val output = renderPhoto(original, state)
                                            try { android.app.WallpaperManager.getInstance(ctx).setBitmap(output) }
                                            finally { output.recycle() }
                                        } finally {
                                            original.recycle()
                                        }
                                    }
                                    message = "Wallpaper set"
                                } catch (_: Exception) {
                                    message = "Could not set wallpaper"
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    )
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val b = preview
            val textRail = minOf(58.dp, maxWidth * 0.16f)
            if (b != null) {
                val original = source ?: b
                val ratio = if (edit.rotation % 180 == 0) original.width.toFloat() / original.height
                    else original.height.toFloat() / original.width
                val fullWidth = minOf((maxWidth - textRail).coerceAtLeast(0.dp), maxHeight * ratio)
                val fullHeight = fullWidth / ratio
                val w = fullWidth * if (showingCrop) 1f else (edit.right - edit.left)
                val h = fullHeight * if (showingCrop) 1f else (edit.bottom - edit.top)
                val cropX = if (showingCrop) 0.dp else fullWidth * ((edit.left + edit.right) / 2 - .5f)
                val cropY = if (showingCrop) 0.dp else fullHeight * ((edit.top + edit.bottom) / 2 - .5f)
                Box(Modifier.fillMaxSize().absolutePadding(left = textRail), contentAlignment = Alignment.Center) {
                    val gesture = if (acceptsZoom) Modifier.paintOrZoom(tab,
                        canPaint = tab == "Draw" || (tab == "Blur" && brushMode && brushStrength > 0),
                        smartInk = tab == "Draw" && !erasing,
                        onShape = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                        current = { viewport }, onViewport = { viewport = it },
                        onDraft = { active = it }, onStroke = { inputStroke(it) }
                    ) else Modifier
                    Box(Modifier.absoluteOffset(x = cropX, y = cropY).size(w, h).semantics { contentDescription = "Photo preview" }.clipToBounds()
                        .onSizeChanged {
                            previewSize = it
                            viewport = viewport.copy(offset = limitZoomOffset(viewport.offset, viewport.scale, it))
                        }
                        .then(if (canPeek) Modifier.peekOriginal { showingOriginal = it } else Modifier)
                        .then(gesture)) {
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            scaleX = viewport.scale
                            scaleY = viewport.scale
                            translationX = viewport.offset.x
                            translationY = viewport.offset.y
                        }) {
                            if (!showingCrop && (edit.blur.hasEdits || tab == "Blur")) {
                                val live = active.takeIf { tab == "Blur" && it.isNotEmpty() }
                                PhotoBlurPreview(
                                    b, edit, tab == "Blur" && brushMode && !busy, brushStrength, brushSize,
                                    tab == "Blur" && brushMode && showBrushSize, live?.let(::blurStroke),
                                    live?.lastOrNull()?.let { (x, y) -> Offset(x, y) }
                                )
                            } else {
                                Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            }
                            inkLayer?.takeUnless { showingCrop }?.let {
                                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                            }
                            if (tab == "Draw" && active.isNotEmpty()) Canvas(Modifier.fillMaxSize()) {
                                val color = if (erasing) Color.Gray else inkColor.copy(alpha = opacity)
                                val width = inkWidth * minOf(size.width, size.height)
                                if (active.size == 1) {
                                    val (x, y) = active.first()
                                    drawCircle(color, width / 2, Offset(x * size.width, y * size.height))
                                }
                                active.zipWithNext().forEach { (a, b) ->
                                    drawLine(color, Offset(a.first * size.width, a.second * size.height),
                                        Offset(b.first * size.width, b.second * size.height), width,
                                        cap = androidx.compose.ui.graphics.StrokeCap.Round)
                                }
                            }
                            if (tab == "Crop") CropOverlay(edit, straightening) { change(it) }
                            if (!showingCrop && (edit.shapeOverlays.isNotEmpty() || edit.textOverlays.any { it.text.isNotBlank() })) {
                                EditablePhotoOverlays(
                                    edit, b.width, b.height,
                                    editable = when {
                                        busy -> null
                                        tab == "Text" -> OverlayTool.TEXT
                                        tab == "Shapes" -> OverlayTool.SHAPES
                                        else -> null
                                    },
                                    selectedShape = selectedShape?.id.takeIf { tab == "Shapes" },
                                    onSelect = { layer ->
                                        finishSlider()
                                        when (layer) {
                                            is PhotoTextOverlay -> selectedTextId = layer.id
                                            is PhotoShapeOverlay -> selectedShapeId = layer.id
                                        }
                                    },
                                    onChange = { layer -> edit = edit.putOverlay(layer) },
                                    onGestureFinished = ::recordHistory
                                )
                            }
                        }
                    }
                }
                if (tab == "Text") {
                    val portraitWidth = if (edit.rotation % 180 == 0) item.width else item.height
                    val portraitHeight = if (edit.rotation % 180 == 0) item.height else item.width
                    val reference = minOf(
                        portraitWidth * (edit.right - edit.left),
                        portraitHeight * (edit.bottom - edit.top)
                    ).takeIf { it > 0 }?.times(edit.scale / 100f) ?: minOf(b.width, b.height).toFloat()
                    PhotoFontSizeSlider(
                        value = textPlacement.size, outputPixels = (reference * textPlacement.size).roundToInt().coerceAtLeast(1),
                        sliderHeight = minOf(184.dp, (maxHeight - 26.dp).coerceAtLeast(24.dp)),
                        enabled = !busy, modifier = Modifier.align(AbsoluteAlignment.CenterLeft).width(textRail),
                        onValue = { size -> updateText(undoable = false) { it.copy(placement = it.placement.copy(size = size)) } },
                        onFinished = ::finishSlider
                    )
                }
                if (canPeek && showingOriginal) source?.let { original ->
                    Image(
                        original.asImageBitmap(), stringResource(R.string.photo_original_preview),
                        Modifier.matchParentSize().background(Color.Black), contentScale = ContentScale.Fit
                    )
                }
            } else if (message.isEmpty()) CircularProgressIndicator()
        }
        if (message.isNotEmpty()) Text(message,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(horizontal=16.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
            TextButton(enabled=undo.isNotEmpty(),onClick={ finishSlider(); redo.add(edit); edit=undo.removeAt(undo.lastIndex) }) { Text(stringResource(R.string.label_undo)) }
            TextButton(enabled=redo.isNotEmpty(),onClick={ finishSlider(); if (redo.isNotEmpty()) { undo.add(edit); edit=redo.removeAt(redo.lastIndex) } }) { Text(stringResource(R.string.label_redo)) }
        }
        val tools = listOf(
            Triple("Crop", R.string.photo_crop, R.drawable.symbol_crop),
            Triple("Resize", R.string.photo_resize, R.drawable.symbol_resize),
            Triple("Filters", R.string.photo_filters, R.drawable.symbol_filters),
            Triple("Adjust", R.string.photo_adjust, R.drawable.symbol_adjust),
            Triple("Draw", R.string.photo_draw, R.drawable.symbol_draw),
            Triple("Blur", R.string.photo_blur_tool, R.drawable.symbol_blur),
            Triple("Text", R.string.photo_text_tool, R.drawable.symbol_text),
            Triple("Shapes", R.string.photo_shapes, R.drawable.symbol_shapes)
        )
        val toolsLabel = stringResource(R.string.photo_tools)
        LazyRow(
            modifier = Modifier.semantics { contentDescription = toolsLabel },
            contentPadding = PaddingValues(horizontal = LumioDimensions.Medium),
            horizontalArrangement = Arrangement.spacedBy(LumioDimensions.Small)
        ) {
            items(tools, key = { it.first }) { (tool, label, icon) ->
                EditorToolButton(
                    label = stringResource(label), icon = icon, selected = tab == tool,
                    onClick = { selectTool(tool) }
                )
            }
        }
        val toolScroll = key(tab) { rememberScrollState() }
        Column(Modifier.fillMaxWidth().height(settingsHeight).testTag("editor-tool-settings")
            .verticalScroll(toolScroll).padding(horizontal = LumioDimensions.ScreenPadding)) {
            when(tab) {
                "Crop" -> {
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick={change(edit.rotateClockwise())}){Text(stringResource(R.string.label_rotate))}
                        TextButton(onClick={change(edit.flipHorizontally())}){Text(stringResource(R.string.label_flip))}
                        TextButton(onClick={change(edit.copy(left=0f,top=0f,right=1f,bottom=1f))}){Text(stringResource(R.string.label_reset_crop))}
                    }
                    Row { listOf("1:1" to 1f,"4:3" to 4f/3f,"16:9" to 16f/9f).forEach { (label,r) -> TextButton(onClick={source?.let { b -> val aspect=if (edit.rotation % 180 == 0) b.width.toFloat()/b.height else b.height.toFloat()/b.width; val w=(r/aspect).coerceAtMost(1f); val h=(aspect/r).coerceAtMost(1f); change(edit.copy(left=(1-w)/2,top=(1-h)/2,right=(1+w)/2,bottom=(1+h)/2)) }}){Text(label)} } }
                    val straightenLabel = stringResource(R.string.photo_straighten)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.photo_straighten_angle, edit.straighten.roundToInt()), Modifier.weight(1f))
                        TextButton(enabled = !busy && edit.straighten != 0f, onClick = {
                            finishSlider()
                            straightening = false
                            change(edit.copy(straighten = 0f))
                        }) { Text(stringResource(R.string.photo_straighten_reset)) }
                    }
                    Slider(
                        value = edit.straighten,
                        onValueChange = { angle ->
                            straightening = true
                            sliderEdit(edit.copy(straighten = angle.roundToInt().toFloat()))
                        },
                        onValueChangeFinished = { straightening = false; finishSlider() },
                        enabled = !busy && source != null,
                        valueRange = -45f..45f,
                        modifier = Modifier.semantics { contentDescription = straightenLabel }
                    )
                }
                "Resize" -> { Text("${edit.scale}%  ·  ${preview?.width ?: 0} × ${preview?.height ?: 0} preview"); Slider(edit.scale.toFloat(),{change(edit.copy(scale=it.toInt()))},valueRange=20f..100f,steps=3) }
                "Filters" -> Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { TextButton(onClick={change(edit.copy(saturation=1f,contrast=1f,brightness=0f))}){Text(stringResource(R.string.label_original))}; TextButton(onClick={change(edit.copy(saturation=0f))}){Text("B&W")}; TextButton(onClick={change(edit.copy(saturation=1.5f,contrast=1.1f))}){Text(stringResource(R.string.label_vivid))} }
                "Adjust" -> {
                    val reset = edit.resetAdjustments()
                    TextButton(enabled = !busy && reset != edit, onClick = {
                        finishSlider()
                        change(reset)
                    }) { Text(stringResource(R.string.photo_reset_adjustments)) }
                    Text("Brightness")
                    Slider(edit.brightness, { sliderEdit(edit.copy(brightness = it)) }, valueRange = -100f..100f, onValueChangeFinished = ::finishSlider)
                    Text("Contrast")
                    Slider(edit.contrast, { sliderEdit(edit.copy(contrast = it)) }, valueRange = .4f..1.8f, onValueChangeFinished = ::finishSlider)
                    Text("Saturation")
                    Slider(edit.saturation, { sliderEdit(edit.copy(saturation = it)) }, valueRange = 0f..2f, onValueChangeFinished = ::finishSlider)
                }
                "Draw" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(Color.White, Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Black).forEach { color ->
                            Box(Modifier.size(28.dp).background(color, CircleShape).testTag("brush-color-${color.toArgb()}").clickable {
                                inkColor = color
                                prefs.photoBrushColor = color.toArgb()
                                erasing = false
                            })
                        }
                    }
                    Row {
                        TextButton(onClick = { erasing = false; opacity = 1f }) { Text("Pen") }
                        TextButton(onClick = { erasing = false; opacity = .35f }) { Text("Marker") }
                        TextButton(onClick = { erasing = true }) { Text("Eraser") }
                    }
                    val widthLabel = stringResource(R.string.photo_brush_width)
                    Text(widthLabel)
                    Slider(inkWidth, { inkWidth = it }, valueRange = .005f..0.12f,
                        onValueChangeFinished = { prefs.photoBrushSize = inkWidth },
                        modifier = Modifier.semantics { contentDescription = widthLabel })
                    Text("Opacity")
                    Slider(opacity, { opacity = it }, valueRange = .1f..1f)
                }
                "Blur" -> {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf("Whole image", "Brush").forEachIndexed { index, label ->
                            SegmentedButton(
                                selected = brushMode == (index == 1),
                                onClick = { finishSlider(); brushMode = index == 1; showBrushSize = false },
                                shape = SegmentedButtonDefaults.itemShape(index, 2),
                                label = { Text(label) }
                            )
                        }
                    }
                    val strength = if (brushMode) brushStrength else edit.blur.whole
                    Text("Strength $strength")
                    Slider(strength.toFloat(), { value ->
                        if (brushMode) brushStrength = value.roundToInt()
                        else sliderEdit(edit.copy(blur = edit.blur.copy(whole = value.roundToInt())))
                    }, enabled = !busy, valueRange = 0f..100f, onValueChangeFinished = ::finishSlider,
                        modifier = Modifier.semantics { contentDescription = "Blur strength" })
                    if (brushMode) {
                        Text("Brush size ${(brushSize * 100).roundToInt()}%")
                        Slider(brushSize, { brushSize = it; showBrushSize = true }, valueRange = 0.01f..0.4f,
                            enabled = !busy, onValueChangeFinished = { showBrushSize = false },
                            modifier = Modifier.semantics { contentDescription = "Blur brush size" })
                    }
                    Row {
                        TextButton(enabled = !busy && edit.blur.strokes.isNotEmpty(), onClick = {
                            change(edit.copy(blur = edit.blur.copy(strokes = edit.blur.strokes.dropLast(1))))
                        }) { Text(stringResource(R.string.label_undo_stroke)) }
                        TextButton(enabled = !busy && edit.blur != blurSession, onClick = {
                            confirmDiscard { change(edit.copy(blur = blurSession)) }
                        }) { Text(stringResource(R.string.label_clear)) }
                        TextButton(enabled = !busy, onClick = { selectTool("") }) { Text(stringResource(R.string.label_done)) }
                    }
                }
                "Shapes" -> PhotoShapeControls(
                    shapes = edit.shapeOverlays,
                    selected = selectedShape,
                    enabled = !busy,
                    onAdd = { shape ->
                        finishSlider()
                        val id = nextOverlayId++
                        val dx = edit.right - edit.left
                        val dy = edit.bottom - edit.top
                        val center = if (previewSize.width == 0 || previewSize.height == 0) .5f to .5f else
                            viewport.imagePoint(Offset(previewSize.width / 2f, previewSize.height / 2f), previewSize)
                        val offset = (edit.shapeOverlays.size % 5) * .045f / viewport.scale
                        val placement = PhotoOverlayTransform(
                            edit.left + dx * (center.first + offset).coerceIn(0f, 1f),
                            edit.top + dy * (center.second - offset).coerceIn(0f, 1f),
                            .28f * minOf(dx, dy)
                        )
                        change(edit.putOverlay(PhotoShapeOverlay(id, shape, placement)))
                        selectedShapeId = id
                    },
                    onSelect = { id -> finishSlider(); selectedShapeId = id },
                    onDelete = {
                        finishSlider()
                        change(edit.copy(shapeOverlays = edit.shapeOverlays.filterNot { it.id == selectedShape?.id }))
                        selectedShapeId = null
                    },
                    onColor = { fill ->
                        finishSlider()
                        selectedShape?.let { change(edit.putOverlay(it.copy(fill = fill))) }
                    },
                    onCustomColor = { shapeColorTarget = selectedShape?.id },
                    onOpacity = { opacity ->
                        selectedShape?.let { sliderEdit(edit.putOverlay(it.copy(opacity = opacity))) }
                    },
                    onOpacityFinished = ::finishSlider
                )
                "Text" -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(selectedText?.text.orEmpty(), { text -> updateText { it.copy(text = text) } },
                            label = { Text("Text") }, modifier = Modifier.weight(1f))
                        IconButton(onClick = {
                            val id = nextOverlayId++
                            val offset = (edit.textOverlays.size % 5) * .07f
                            val overlay = PhotoTextOverlay(id, placement = PhotoTextPlacement(x = .5f + offset / 2, y = .8f - offset))
                            change(edit.putOverlay(overlay))
                            selectedTextId = id
                        }, enabled = !busy) { Icon(Icons.Outlined.Add, "Add text overlay") }
                        IconButton(onClick = {
                            change(edit.copy(textOverlays = edit.textOverlays.filterNot { it.id == selectedText?.id }))
                            selectedTextId = null
                        }, enabled = !busy && selectedText != null) { Icon(Icons.Outlined.Delete, "Delete text overlay") }
                    }
                    if (edit.textOverlays.size > 1) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            edit.textOverlays.forEachIndexed { index, overlay ->
                                FilterChip(overlay.id == selectedText?.id, { selectedTextId = overlay.id },
                                    label = { Text("Text ${index + 1}") })
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PhotoTextFont.entries.forEach { font ->
                            FilterChip(textPlacement.font == font,
                                { updateText { it.copy(placement = it.placement.copy(font = font)) } },
                                label = { Text(font.label) })
                        }
                    }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        PhotoTextAlignment.entries.forEachIndexed { index, alignment ->
                            SegmentedButton(
                                selected = textPlacement.alignment == alignment,
                                onClick = { updateText { it.copy(placement = it.placement.copy(alignment = alignment)) } },
                                shape = SegmentedButtonDefaults.itemShape(index, PhotoTextAlignment.entries.size),
                                label = { Text(alignment.label) }
                            )
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { textColour = "Text color" }) { Text("Text color") }
                        TextButton(onClick = { textColour = "Text background" }) { Text("Text background") }
                        TextButton(onClick = { selectTool("") }) { Text(stringResource(R.string.label_done)) }
                    }
                }
            }
        }
    }

    edit.shapeOverlays.firstOrNull { it.id == shapeColorTarget }?.let { shape ->
        MediaColorDialog(
            initial = shape.fill, onClose = { shapeColorTarget = null },
            title = stringResource(R.string.photo_shape_custom_color)
        ) { fill ->
            finishSlider()
            change(edit.putOverlay(shape.copy(fill = fill)))
            shapeColorTarget = null
        }
    }
    textColour?.let { target ->
        val foreground = target == "Text color"
        val current = textPlacement
        MediaColorDialog(
            initial = if (foreground) current.foreground else current.background,
            onClose = { textColour = null }, title = target, allowTransparent = true
        ) { color ->
            updateText { overlay ->
                overlay.copy(placement = if (foreground) current.copy(foreground = color) else current.copy(background = color))
            }
            textColour = null
        }
    }
    discardAction?.let { action ->
        DiscardChangesDialog(onCancel = { discardAction = null }, onDiscard = { discardAction = null; action() })
    }
    if (saveDialog) AlertDialog(onDismissRequest={saveDialog=false},title={Text(stringResource(R.string.label_save_as))},text={Column(Modifier.verticalScroll(rememberScrollState())) { OutlinedTextField(name,{name=it},label={Text("File name")}); imageFormats.forEach { f -> Row(Modifier.fillMaxWidth().clickable{format=f},verticalAlignment=Alignment.CenterVertically){RadioButton(format==f,{format=f});Text(f.name)} }; if(format.mime!="image/png"){Text("Quality ${quality.toInt()}%");Slider(quality,{quality=it},valueRange=20f..100f)}; Text("Original will remain unchanged") }},confirmButton={TextButton(enabled=!busy,onClick={saveDialog=false;save(true,format,quality.toInt(),name)}){Text("Save")}},dismissButton={TextButton(onClick={saveDialog=false}){Text(stringResource(R.string.label_cancel))}})
}

internal enum class OverlayTool { TEXT, SHAPES }

@Composable
internal fun EditablePhotoOverlays(
    edit: PhotoEdit, width: Int, height: Int, editable: OverlayTool?,
    selectedShape: Long? = null, onSelect: (PhotoOverlay) -> Unit, onChange: (PhotoOverlay) -> Unit,
    onGestureFinished: (PhotoEdit) -> Unit
) {
    val layouts = remember(edit.textOverlays, edit.shapeOverlays, edit.left, edit.top, edit.right, edit.bottom, width, height) {
        edit.overlayLayouts(width.toFloat(), height.toFloat())
    }
    val currentEdit by rememberUpdatedState(edit)
    val currentLayouts by rememberUpdatedState(layouts)
    val selectLayer by rememberUpdatedState(onSelect)
    val changeLayer by rememberUpdatedState(onChange)
    val finishGesture by rememberUpdatedState(onGestureFinished)
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val gestures = if (editable != null) Modifier.pointerInput(width, height, editable) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val touched = currentLayouts.lastOrNull { (layer, layout) ->
                val eligible = when (editable) {
                    OverlayTool.TEXT -> layer is PhotoTextOverlay
                    OverlayTool.SHAPES -> layer is PhotoShapeOverlay
                }
                eligible && layout.hit(down.position.x * width / size.width, down.position.y * height / size.height)
            }?.first ?: return@awaitEachGesture
            down.consume()
            val initial = currentEdit
            selectLayer(touched)
            val cropWidth = if (touched is PhotoShapeOverlay) initial.right - initial.left else 1f
            val cropHeight = if (touched is PhotoShapeOverlay) initial.bottom - initial.top else 1f
            val minSize = MinimumPhotoTextSize * minOf(cropWidth, cropHeight)
            val maxSize = if (touched is PhotoShapeOverlay) 2f else MaximumPhotoTextSize
            var transform = touched.transform
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.changes.none { it.pressed } || event.changes.any { it.isConsumed }) break
                    val pan = event.calculatePan()
                    val updated = transform.copy(
                        x = (transform.x + pan.x / size.width * cropWidth).coerceIn(0f, 1f),
                        y = (transform.y + pan.y / size.height * cropHeight).coerceIn(0f, 1f),
                        size = (transform.size * event.calculateZoom()).coerceIn(minSize, maxSize),
                        angle = (transform.angle + event.calculateRotation()).mod(360f)
                    )
                    if (updated != transform) {
                        transform = updated
                        changeLayer(touched.withTransform(transform))
                    }
                    event.changes.forEach { it.consume() }
                }
            } finally {
                if (transform != touched.transform) finishGesture(initial)
            }
        }
    } else Modifier
    Canvas(Modifier.fillMaxSize().clipToBounds().then(gestures)) {
        drawIntoCanvas { wrapped ->
            val canvas = wrapped.nativeCanvas
            canvas.save()
            canvas.scale(size.width / width, size.height / height)
            layouts.forEach { (_, layout) -> layout.draw(canvas) }
            if (selectedShape != null) {
                val layout = layouts.firstOrNull { (layer, _) -> layer.id == selectedShape && layer is PhotoShapeOverlay }?.second
                (layout as? PhotoShapeLayout)?.drawSelection(canvas, accent)
            }
            canvas.restore()
        }
    }
}

@Composable
internal fun PhotoFontSizeSlider(
    value: Float, outputPixels: Int, sliderHeight: Dp, enabled: Boolean, modifier: Modifier,
    onValue: (Float) -> Unit, onFinished: () -> Unit
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$outputPixels px", color = Color.White, style = MaterialTheme.typography.labelSmall)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Slider(
                value = value,
                onValueChange = onValue,
                enabled = enabled,
                onValueChangeFinished = onFinished,
                valueRange = MinimumPhotoTextSize..MaximumPhotoTextSize,
                modifier = Modifier.size(48.dp, sliderHeight)
                    .semantics { contentDescription = "Font size"; stateDescription = "$outputPixels pixels" }
                    .layout { measurable, constraints ->
                        val width = constraints.maxWidth
                        val height = constraints.maxHeight
                        val slider = measurable.measure(Constraints.fixed(height, width))
                        layout(width, height) {
                            slider.place((width - slider.width) / 2, (height - slider.height) / 2)
                        }
                    }
                    .rotate(-90f)
            )
        }
    }
}

@Composable
private fun CropOverlay(edit: PhotoEdit, straightening: Boolean, onChange: (PhotoEdit) -> Unit) {
    val latest by rememberUpdatedState(edit)
    val callback by rememberUpdatedState(onChange)
    var draft by remember { mutableStateOf<PhotoEdit?>(null) }
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        var handleX=0;var handleY=0
        detectDragGestures(onDragStart={ p -> val e=latest;draft=e;val x=p.x/size.width;val y=p.y/size.height;handleX=when{ kotlin.math.abs(x-e.left)<.12f -> -1;kotlin.math.abs(x-e.right)<.12f -> 1;else->0};handleY=when{kotlin.math.abs(y-e.top)<.12f -> -1;kotlin.math.abs(y-e.bottom)<.12f -> 1;else->0} },onDrag={ c,d -> c.consume();val e=draft?:latest;val dx=d.x/size.width;val dy=d.y/size.height;draft=if(handleX==0&&handleY==0){val x=dx.coerceIn(-e.left,1-e.right);val y=dy.coerceIn(-e.top,1-e.bottom);e.copy(left=e.left+x,right=e.right+x,top=e.top+y,bottom=e.bottom+y)}else e.copy(left=if(handleX==-1)(e.left+dx).coerceIn(0f,e.right-.05f)else e.left,right=if(handleX==1)(e.right+dx).coerceIn(e.left+.05f,1f)else e.right,top=if(handleY==-1)(e.top+dy).coerceIn(0f,e.bottom-.05f)else e.top,bottom=if(handleY==1)(e.bottom+dy).coerceIn(e.top+.05f,1f)else e.bottom) },onDragEnd={draft?.let(callback);draft=null},onDragCancel={draft=null})
    }) {
        val e=draft?:edit;val l=e.left*size.width;val r=e.right*size.width;val t=e.top*size.height;val b=e.bottom*size.height;val shade=Color.Black.copy(alpha=.65f)
        drawRect(shade,Offset.Zero,androidx.compose.ui.geometry.Size(size.width,t));drawRect(shade,Offset(0f,b),androidx.compose.ui.geometry.Size(size.width,size.height-b));drawRect(shade,Offset(0f,t),androidx.compose.ui.geometry.Size(l,b-t));drawRect(shade,Offset(r,t),androidx.compose.ui.geometry.Size(size.width-r,b-t));drawRect(Color.White,Offset(l,t),androidx.compose.ui.geometry.Size(r-l,b-t),style=androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
        val divisions = if (straightening) 6 else 3
        val grid = Color.White.copy(alpha = if (straightening) .35f else .5f)
        for (i in 1 until divisions) {
            val x = l + (r - l) * i / divisions
            val y = t + (b - t) * i / divisions
            drawLine(grid, Offset(x, t), Offset(x, b))
            drawLine(grid, Offset(l, y), Offset(r, y))
        }
        for(x in listOf(l,r))for(y in listOf(t,b))drawCircle(Color.White,5.dp.toPx(),Offset(x,y))
    }
}


@Composable
private fun EditorLayout(content: @Composable ColumnScope.(Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        val toolHeight = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() * 2 } +
            LumioDimensions.Icon + LumioDimensions.Small * 2 + 4.dp
        val available = maxHeight - HeaderSpec.Height - LumioDimensions.TouchTarget - toolHeight
        val settingsHeight = minOf(215.dp, maxHeight * 0.32f, (available - 32.dp).coerceAtLeast(48.dp))
        Column(Modifier.fillMaxSize()) { content(settingsHeight) }
    }
}

@Composable
private fun EditorToolButton(label: String, icon: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography.labelMedium
    val labelHeight = with(LocalDensity.current) { typography.lineHeight.toDp() * 2 }
    val width = maxOf(80.dp, labelHeight + 24.dp)
    Surface(
        modifier = Modifier.width(width).testTag("editor-tool-$icon")
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        shape = MaterialTheme.shapes.small,
        color = if (selected) colors.secondaryContainer else colors.surfaceContainer,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    ) {
        Column(
            Modifier.padding(horizontal = LumioDimensions.Small, vertical = LumioDimensions.Small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(painterResource(icon), null, Modifier.size(LumioDimensions.Icon))
            Box(Modifier.height(labelHeight), contentAlignment = Alignment.Center) {
                Text(label, style = typography, textAlign = TextAlign.Center,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
