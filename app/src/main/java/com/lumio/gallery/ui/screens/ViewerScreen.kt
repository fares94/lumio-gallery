package com.lumio.gallery.ui.screens

import android.app.Activity
import android.provider.MediaStore
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
import kotlinx.coroutines.delay
import androidx.compose.material3.*
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Repeat
import androidx.media3.common.Player
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import android.media.MediaMetadataRetriever
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.lumio.gallery.R
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.ui.GalleryViewModel
import com.lumio.gallery.data.renameMedia
import com.lumio.gallery.data.storagePath
import com.lumio.gallery.data.videoTracks
import com.lumio.gallery.data.writeMediaDate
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
    val source = scope.removePrefix("displayed:")
    val displayed = remember(scope) { vm.displayedItems(source) }
    val sourceIds = if (scope == "search") searchResults.takeIf { it.isNotEmpty() } else displayed
    val list = remember(items, scope, sourceIds, favs, albums, records) {
        val byId = items.associateBy { it.id }
        val candidates = sourceIds?.mapNotNull(byId::get)
            ?: vm.albumItems(if (source == "search") "all" else source, items, favs, records, albums)
        if (source == "videos") candidates.filter { it.isVideo } else candidates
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
    var chromeVisible by remember { mutableStateOf(true) }
    LaunchedEffect(pagerState.currentPage) { zoomed = false }
    val window = (ctx as? Activity)?.window
    val bars = remember(window) { window?.let { WindowCompat.getInsetsController(it, it.decorView) } }
    val immersive = !chromeVisible && !showInfo && list.getOrNull(pagerState.currentPage)?.isVideo == false
    DisposableEffect(bars, immersive) {
        val originalBehavior = bars?.systemBarsBehavior
        val types = WindowInsetsCompat.Type.systemBars()
        if (immersive) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(types)
        }
        onDispose {
            if (immersive) {
                bars?.show(types)
                if (originalBehavior != null) bars?.systemBarsBehavior = originalBehavior
            }
        }
    }

    val current = list.getOrNull(pagerState.currentPage)
    val coroutine = rememberCoroutineScope()
    var keepScreenOn by remember { mutableStateOf(true) }
    var videoMenu by remember { mutableStateOf(false) }
    var gifDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<MediaItem?>(null) }
    var newName by remember { mutableStateOf("") }
    var pendingRename by remember { mutableStateOf<Pair<MediaItem, String>?>(null) }
    var renameError by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    fun finishRename(item: MediaItem, name: String) {
        coroutine.launch {
            try {
                withContext(Dispatchers.IO) { renameMedia(ctx.contentResolver, item, name) }
                renameTarget = null
                vm.refresh()
            } catch (e: Exception) {
                renameError = e.message ?: "Could not rename the file"
            } finally {
                renaming = false
            }
        }
    }
    val renameWrite = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val request = pendingRename
        pendingRename = null
        if (it.resultCode == Activity.RESULT_OK && request != null) {
            finishRename(request.first, request.second)
        } else {
            renaming = false
        }
    }
    var editingTags by remember { mutableStateOf(false) }
    var tagText by remember { mutableStateOf("") }
    var editDate by remember { mutableStateOf(false) }
    var dateText by remember { mutableStateOf("") }
    var pendingDate by remember { mutableStateOf<Pair<MediaItem, Long>?>(null) }
    val dateWrite = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingDate
        pendingDate = null
        if (result.resultCode == Activity.RESULT_OK && pending != null) {
            val (item, date) = pending
            coroutine.launch {
                val updated = withContext(Dispatchers.IO) { writeMediaDate(ctx.contentResolver, item, date) }
                vm.setLocalDate(item, date)
                if (!updated) Toast.makeText(ctx, "Date saved in Lumio", Toast.LENGTH_SHORT).show()
            }
        }
    }
    BackHandler(showInfo) { showInfo=false }
    var pendingTrash by remember { mutableStateOf<MediaItem?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) pendingTrash?.let { vm.recordTrash(listOf(it)) }
        pendingTrash = null
        vm.refresh()
    }

    Column(Modifier.fillMaxSize().background(if (showInfo) MaterialTheme.colorScheme.background else Color.Black)) {
    Box(Modifier.weight(1f).background(Color.Black).pointerInput(zoomed, showInfo) {
        if (!zoomed && !showInfo) {
            var dragY = 0f
            detectVerticalDragGestures(
                onDragStart = { dragY = 0f },
                onVerticalDrag = { _, delta -> dragY += delta },
                onDragEnd = { if (dragY < -64.dp.toPx()) showInfo = true }
            )
        }
    }) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = !zoomed && !showInfo,
            key = { list[it].id },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val item = list[page]
            if (item.isVideo) {
                VideoPage(item, active = pagerState.settledPage == page, controlsVisible = !showInfo, keepScreenOn = keepScreenOn)
            } else {
                ZoomImage(
                    item,
                    onTap = { if (showInfo) showInfo = false else chromeVisible = !chromeVisible },
                    onZoomed = { z -> if (pagerState.currentPage == page) zoomed = z }
                )
            }
        }

        if (!showInfo && (chromeVisible || current?.isVideo == true)) {
        IconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp)
                .background(Color(0x66000000), CircleShape)
        ) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", tint = Color.White)
        }

        if (current != null) {
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
                IconButton(onClick={videoMenu=true}){Icon(Icons.Outlined.MoreVert,"Media options",tint=Color.White)}
                DropdownMenu(videoMenu, { videoMenu = false }) {
                    val gifLabel = stringResource(R.string.menu_create_gif)
                    val detailsLabel = stringResource(R.string.menu_details)
                    val keepLabel = stringResource(R.string.menu_keep_screen_on)
                    val openLabel = stringResource(R.string.menu_open_video)
                    val renameLabel = stringResource(R.string.menu_rename)
                    val wallpaperLabel = stringResource(R.string.menu_wallpaper)
                    val options = buildList<Pair<String, () -> Unit>> {
                        add(gifLabel to { gifDialog = true })
                        add(detailsLabel to { showInfo = true })
                        if (current.isVideo) {
                            add(keepLabel to { keepScreenOn = !keepScreenOn })
                            add(openLabel to {
                                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(current.uri, current.mime)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                runCatching { ctx.startActivity(intent) }.onFailure {
                                    Toast.makeText(ctx, "No video player available", Toast.LENGTH_SHORT).show()
                                }
                            })
                        } else {
                            add(wallpaperLabel to {
                                coroutine.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            val bitmap = com.lumio.gallery.data.readBitmap(ctx, current.uri)
                                            try { android.app.WallpaperManager.getInstance(ctx).setBitmap(bitmap) }
                                            finally { bitmap.recycle() }
                                        }
                                        Toast.makeText(ctx, "Wallpaper set", Toast.LENGTH_SHORT).show()
                                    } catch (_: Exception) {
                                        Toast.makeText(ctx, "Could not set wallpaper", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            })
                        }
                        add(renameLabel to {
                            renameTarget = current
                            newName = current.name.substringBeforeLast('.')
                            renameError = null
                        })
                    }
                    val collator = java.text.Collator.getInstance(LocalConfiguration.current.locales[0])
                    for ((label, action) in options.sortedWith(compareBy(collator) { it.first })) {
                        DropdownMenuItem(
                            text = { Text(label) },
                            onClick = { videoMenu = false; action() },
                            trailingIcon = if (label == keepLabel) {{ Switch(keepScreenOn, null) }} else null
                        )
                    }
                }
            }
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
                    IconButton(onClick = { onEdit(current) }) { Icon(Icons.Outlined.Edit, "Edit", tint = Color.White) }
                    IconButton(onClick = { showInfo = true }) {
                        Icon(Icons.Outlined.Info, contentDescription = "Details", tint = Color.White)
                    }
                    IconButton(onClick = {
                        pendingTrash = current
                        launcher.launch(IntentSenderRequest.Builder(vm.trashIntent(listOf(current))).build())
                    }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = Color.White)
                    }
                }
            }
        }
    }

    }
    if (showInfo && current != null) {
        val m=current
        val details by androidx.compose.runtime.produceState(emptyList<String>(),m.uri) { value=withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openInputStream(android.provider.MediaStore.setRequireOriginal(m.uri))?.use { stream -> val ex=androidx.exifinterface.media.ExifInterface(stream); listOfNotNull(ex.getAttribute("Model"),ex.getAttribute("LensModel"),ex.getAttribute("FocalLength")?.let{"Focal length: $it"},ex.getAttribute("PhotographicSensitivity")?.let{"ISO $it"},ex.getAttribute("FNumber")?.let{"F/$it"},ex.getAttribute("ExposureTime")?.let{"Exposure: $it s"},ex.latLong?.let{"GPS: ${it[0]}, ${it[1]}"}) }.orEmpty() }.getOrDefault(emptyList()) } }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            IconButton(onClick={showInfo=false}) { Icon(Icons.AutoMirrored.Outlined.ArrowBack,"Back") }
            Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(Instant.ofEpochMilli(m.dateMs).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.LONG)))
                Text(m.name);Text(m.bucketName);Text("${m.width} × ${m.height} · ${"%.2f".format(m.size/1024f/1024f)} MB · ${m.mime}")
                val path by androidx.compose.runtime.produceState(m.relativePath, m.uri) {
                    value = withContext(Dispatchers.IO) { storagePath(ctx.contentResolver, m) }
                }
                Text(path.ifBlank { m.bucketName })
                if (m.isVideo) {
                    Text("Duration: " + com.lumio.gallery.ui.formatDuration(m.durationMs))
                    val tracks by androidx.compose.runtime.produceState(emptyList<String>(), m.uri) {
                        value = withContext(Dispatchers.IO) { videoTracks(ctx, m) }
                    }
                    tracks.forEach { Text(it) }
                }
                TextButton(onClick = {
                    dateText = Instant.ofEpochMilli(m.dateMs).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16)
                    editDate = true
                }) { Text("Edit date and time") }
                TextButton(onClick = { tagText = vm.tags(m); editingTags = true }) {
                    Text(if (vm.tags(m).isBlank()) "Add tags" else "Tags: " + vm.tags(m))
                }
                details.forEach{Text(it)}
            }
        }
        if(editingTags)AlertDialog(onDismissRequest={editingTags=false},title={Text("Tags")},text={OutlinedTextField(tagText,{tagText=it},label={Text("Tags")})},confirmButton={TextButton(onClick={vm.setTags(m,tagText);editingTags=false}){Text("Done")}},dismissButton={TextButton(onClick={editingTags=false}){Text("Cancel")}})
        if (editDate) AlertDialog(
            onDismissRequest = { editDate = false }, title = { Text("Date and time") },
            text = { OutlinedTextField(dateText, { dateText = it }, label = { Text("YYYY-MM-DDTHH:mm") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { java.time.LocalDateTime.parse(dateText).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
                        .onSuccess { date ->
                            editDate = false
                            pendingDate = m to date
                            try {
                                val request = MediaStore.createWriteRequest(ctx.contentResolver, listOf(m.uri))
                                dateWrite.launch(IntentSenderRequest.Builder(request.intentSender).build())
                            } catch (_: Exception) {
                                pendingDate = null
                                vm.setLocalDate(m, date)
                                Toast.makeText(ctx, "Date saved in Lumio", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .onFailure { Toast.makeText(ctx, "Invalid date", Toast.LENGTH_SHORT).show() }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editDate = false }) { Text("Cancel") } }
        )
    }
    }

    if (gifDialog && current != null) GifDialog(listOf(current), { gifDialog = false }, { vm.refresh(); gifDialog = false })
    renameTarget?.let { item ->
        AlertDialog(
            onDismissRequest = { if (!renaming) renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it; renameError = null },
                    label = { Text("File name") },
                    supportingText = { renameError?.let { Text(it) } },
                    isError = renameError != null,
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = !renaming && newName.isNotBlank(), onClick = {
                    renaming = true
                    val name = newName
                    try {
                        val request = MediaStore.createWriteRequest(ctx.contentResolver, listOf(item.uri))
                        pendingRename = item to name
                        renameWrite.launch(IntentSenderRequest.Builder(request.intentSender).build())
                    } catch (e: Exception) {
                        pendingRename = null
                        renaming = false
                        renameError = e.message ?: "Android could not grant write access"
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(enabled = !renaming, onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ZoomImage(item: MediaItem, onTap: () -> Unit, onZoomed: (Boolean) -> Unit) {
    val tap by rememberUpdatedState(onTap)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val coroutine=rememberCoroutineScope()

    Box(
        Modifier.fillMaxSize()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { tap() }, onDoubleTap = { point ->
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
private fun VideoPage(item: MediaItem, active: Boolean, controlsVisible: Boolean, keepScreenOn: Boolean) {
    val ctx = LocalContext.current
    val scope=rememberCoroutineScope()
    val prefs = remember(ctx) { com.lumio.gallery.data.Prefs(ctx) }
    val exo = remember(item.uri) {
        ExoPlayer.Builder(ctx).build().apply {
            volume = if (prefs.startVideosMuted) 0f else 1f
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    var playing by remember(item.uri){mutableStateOf(false)}
    var muted by remember(item.uri){mutableStateOf(prefs.startVideosMuted)}
    var loop by remember(item.uri){mutableStateOf(true)}
    var position by remember(item.uri){mutableStateOf(0L)}
    var duration by remember(item.uri){mutableStateOf(item.durationMs.coerceAtLeast(1L))}
    DisposableEffect(exo){onDispose{exo.release()}}
    LaunchedEffect(item.uri){exo.setMediaItem(ExoMediaItem.fromUri(item.uri));exo.prepare()}
    LaunchedEffect(exo, active) {
        exo.pause()
        exo.seekTo(0)
        position = 0L
        playing = false
        if (active) {
            muted = prefs.startVideosMuted
            exo.volume = if (muted) 0f else 1f
            if (prefs.autoPlayVideos) exo.play()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        exo.pause()
    }
    DisposableEffect(active,exo){val callback:()->Unit={exo.volume=1f;muted=false};if(active)VideoPlaybackKeys.unmute=callback;onDispose{if(VideoPlaybackKeys.unmute===callback)VideoPlaybackKeys.unmute=null}}
    LaunchedEffect(exo,active){while(active){playing=exo.isPlaying;position=exo.currentPosition;duration=exo.duration.takeIf{it>0}?:item.durationMs.coerceAtLeast(1);delay(200)}}
    Column(Modifier.fillMaxSize().padding(bottom = if (controlsVisible) 96.dp else 0.dp)){
        AndroidView(factory={c->PlayerView(c).apply{player=exo;useController=false;isClickable=false}},update={it.player=exo;it.keepScreenOn=active && keepScreenOn},modifier=Modifier.weight(1f).fillMaxWidth())
        if (controlsVisible) {
        Slider(value=position.toFloat().coerceIn(0f,duration.toFloat()),onValueChange={exo.seekTo(it.toLong());position=it.toLong()},valueRange=0f..duration.toFloat(),modifier=Modifier.padding(horizontal=16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly){
            IconButton(onClick={if(exo.playWhenReady && exo.playbackState != Player.STATE_ENDED) exo.pause() else { if (exo.playbackState == Player.STATE_ENDED) exo.seekTo(0); exo.play() }}){Icon(if(playing)Icons.Outlined.Pause else Icons.Outlined.PlayArrow,"Play/Pause",tint=Color.White)}
            Text(com.lumio.gallery.ui.formatDuration(position)+" / "+com.lumio.gallery.ui.formatDuration(duration),color=Color.White)
            IconButton(onClick={muted=!muted;exo.volume=if(muted)0f else 1f}){Icon(if(muted)Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,"Mute",tint=Color.White)}
            IconButton(onClick={loop=!loop;exo.repeatMode=if(loop)Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF}){Icon(Icons.Outlined.Repeat,"Loop",tint=if(loop)Color.White else Color.Gray)}
            IconButton(onClick={val at=exo.currentPosition;scope.launch{try{withContext(Dispatchers.IO){val r=MediaMetadataRetriever();try{r.setDataSource(ctx,item.uri);val b=r.getFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST)?:error("No frame");try{com.lumio.gallery.data.savePhotoCopy(ctx,b,com.lumio.gallery.data.imageFormats.first(),95,"Video_"+System.currentTimeMillis())}finally{b.recycle()}}finally{r.release()}};Toast.makeText(ctx,"Screenshot saved",Toast.LENGTH_SHORT).show()}catch(_:Exception){Toast.makeText(ctx,"Could not capture frame",Toast.LENGTH_SHORT).show()}}}){Icon(Icons.Outlined.CameraAlt,"Screenshot",tint=Color.White)}
        }
        }
    }
}
object VideoPlaybackKeys { var unmute:(()->Unit)?=null }
