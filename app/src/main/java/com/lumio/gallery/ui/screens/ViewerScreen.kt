package com.lumio.gallery.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.animation.core.animate
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.ui.scopeItems
import com.lumio.gallery.ui.shareItems
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import androidx.media3.common.MediaItem as ExoMediaItem

@Composable
fun ViewerScreen(vm: GalleryViewModel, scope: String, startId: Long, onEdit: (MediaItem) -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val items by vm.items.collectAsState()
    val favs by vm.favs.collectAsState()
    val searchResults by vm.searchResults.collectAsState()
    val albums by vm.localAlbums.collectAsState()
    val records by vm.searchRecords.collectAsState()
    val list = remember(items, scope, favs, searchResults, albums, records) {
        if (scope == "search") { val byId = items.associateBy { it.id }; searchResults.mapNotNull { byId[it] } }
        else vm.albumItems(scope, items, favs, records, albums)
    }

    LaunchedEffect(list.isEmpty(), items.isEmpty()) {
        if (list.isEmpty() && items.isNotEmpty()) onBack()
    }
    if (list.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }

    val start = remember { list.indexOfFirst { it.id == startId }.coerceAtLeast(0) }
    val pagerState = rememberPagerState(initialPage = start, pageCount = { list.size })
    var zoomed by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    LaunchedEffect(pagerState.currentPage) { zoomed = false }

    val current = list.getOrNull(pagerState.currentPage)
    val coroutine = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var extracted by remember { mutableStateOf<String?>(null) }
    var recognizing by remember { mutableStateOf(false) }
    BackHandler(showInfo) { showInfo=false }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.refresh()
    }

    if (showInfo && current != null) {
        val m=current
        val details by androidx.compose.runtime.produceState(emptyList<String>(),m.uri) { value=withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(android.provider.MediaStore.setRequireOriginal(m.uri))?.use { stream -> val ex=androidx.exifinterface.media.ExifInterface(stream); listOfNotNull(ex.getAttribute("Model"),ex.getAttribute("LensModel"),ex.getAttribute("FocalLength")?.let{"Focal length: $it"},ex.getAttribute("PhotographicSensitivity")?.let{"ISO $it"},ex.getAttribute("FNumber")?.let{"F/$it"},ex.getAttribute("ExposureTime")?.let{"Exposure: $it s"},ex.latLong?.let{"GPS: ${it[0]}, ${it[1]}"}) }.orEmpty() }.getOrDefault(emptyList()) } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding()) {
            IconButton(onClick={showInfo=false}) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back") }
            AsyncImage(m.uri,null,Modifier.fillMaxWidth().height(320.dp),contentScale=ContentScale.Fit)
            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(Instant.ofEpochMilli(m.dateMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG)))
                Text(m.name);Text(m.bucketName);Text("${m.width} × ${m.height} · ${"%.2f".format(m.size/1024f/1024f)} MB · ${m.mime}")
                details.forEach{Text(it)}
            }
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !zoomed,
            key = { list[it].id },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = list[page]
            if (item.isVideo) {
                VideoPage(item, active = pagerState.currentPage == page)
            } else {
                ZoomImage(item) { z -> if (pagerState.currentPage == page) zoomed = z }
            }
        }

        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)
                .background(Color(0x66000000), CircleShape)
        ) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Color.White)
        }

        if (current != null) {
            if(!current.isVideo) IconButton(onClick={ if(!recognizing){recognizing=true;coroutine.launch { try { extracted=withContext(Dispatchers.IO){val b=com.lumio.gallery.data.readBitmap(ctx,current.uri,2048);val reader=com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);try{reader.process(com.google.mlkit.vision.common.InputImage.fromBitmap(b,0)).await().text.ifBlank{"No text detected"}}finally{reader.close();b.recycle()}} }catch(_:Exception){extracted="Text extraction failed"}finally{recognizing=false} } } },modifier=Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp).background(Color(0x66000000),CircleShape)) { Icon(Icons.Outlined.TextFields,"Extract text",tint=Color.White) }
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
                shape = RoundedCornerShape(32.dp),
                color = Color(0xCC1C1B1F)
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val isFav = current.id in favs
                    IconButton(onClick = { vm.toggleFav(listOf(current.id)) }) {
                        Icon(
                            if (isFav) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = "Favourite",
                            tint = if (isFav) Color(0xFFFF6B81) else Color.White
                        )
                    }
                    IconButton(onClick = { shareItems(ctx, listOf(current)) }) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share", tint = Color.White)
                    }
                    if (!current.isVideo) IconButton(onClick = { onEdit(current) }) { Icon(Icons.Outlined.Edit, "Edit", tint = Color.White) }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Outlined.Info, contentDescription = "Details", tint = Color.White)
                    }
                    IconButton(onClick = {
                        launcher.launch(IntentSenderRequest.Builder(vm.trashIntent(listOf(current))).build())
                    }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = Color.White)
                    }
                }
            }
        }
    }

    if(extracted!=null) AlertDialog(onDismissRequest={extracted=null},title={Text("Extracted text")},text={SelectionContainer{Text(extracted.orEmpty(),modifier=Modifier.verticalScroll(rememberScrollState()))}},confirmButton={TextButton(onClick={clipboard.setText(AnnotatedString(extracted.orEmpty()));extracted=null}){Text("Copy")}},dismissButton={TextButton(onClick={extracted=null}){Text("Close")}})
    if (false && showInfo && current != null) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            confirmButton = { TextButton(onClick = { showInfo = false }) { Text("Close") } },
            title = { Text("Details") },
            text = {
                val date = Instant.ofEpochMilli(current.dateMs).atZone(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Name: ${current.name}")
                    Text("Date: $date")
                    Text("Album: ${current.bucketName}")
                    if (current.width > 0) Text("Resolution: ${current.width} x ${current.height}")
                    Text("Size: ${"%.2f".format(current.size / 1024f / 1024f)} MB")
                    Text("Type: ${current.mime}")
                }
            }
        )
    }
}

@Composable
private fun ZoomImage(item: MediaItem, onZoomed: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val coroutine=rememberCoroutineScope()

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { point ->
                    val from=scale;val target=if(from>1f)1f else 2.5f;val old=offset;val goal=if(target==1f)Offset.Zero else Offset((size.width/2f-point.x)*(target-1),(size.height/2f-point.y)*(target-1))
                    coroutine.launch { onZoomed(true);animate(0f,1f,animationSpec=androidx.compose.animation.core.tween(260)){v,_->scale=from+(target-from)*v;offset=old+(goal-old)*v};onZoomed(target>1f) }
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2 || scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val newScale = (scale * zoom).coerceIn(1f, 6f)
                            val maxX = size.width * (newScale - 1f) / 2f
                            val maxY = size.height * (newScale - 1f) / 2f
                            offset = if (newScale <= 1f) Offset.Zero else Offset(
                                (offset.x + pan.x).coerceIn(-maxX, maxX),
                                (offset.y + pan.y).coerceIn(-maxY, maxY)
                            )
                            scale = newScale
                            onZoomed(scale > 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
        )
    }
}

@Composable
private fun VideoPage(item: MediaItem, active: Boolean) {
    val ctx = LocalContext.current
    val exo = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { exo.release() } }
    LaunchedEffect(item.uri) {
        exo.setMediaItem(ExoMediaItem.fromUri(item.uri))
        exo.prepare()
    }
    LaunchedEffect(active) {
        if (active) exo.play() else exo.pause()
    }
    AndroidView(
        factory = { c -> PlayerView(c).apply { player = exo; useController = true } },
        modifier = Modifier.fillMaxSize().padding(bottom = 96.dp)
    )
}
