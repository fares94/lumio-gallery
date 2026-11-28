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
        if (scope == "search" || scope == "displayed") { val byId = items.associateBy { it.id }; searchResults.mapNotNull { byId[it] } }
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
    var videoMenu by remember { mutableStateOf(false) }
    var gifDialog by remember { mutableStateOf(false) }
    var editingTags by remember { mutableStateOf(false) };var tagText by remember { mutableStateOf("") };var editDate by remember { mutableStateOf(false) };var dateText by remember { mutableStateOf("") };var pendingDate by remember { mutableStateOf<Long?>(null) }
    val dateWrite=rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()){r->if(r.resultCode==android.app.Activity.RESULT_OK){val m=current;val date=pendingDate;if(m!=null&&date!=null)runCatching{ctx.contentResolver.update(m.uri,android.content.ContentValues().apply{put(android.provider.MediaStore.MediaColumns.DATE_TAKEN,date)},null,null)}.onSuccess{vm.refresh()}.onFailure{Toast.makeText(ctx,"Android did not permit the date edit",Toast.LENGTH_SHORT).show()}};pendingDate=null}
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
                Text(m.relativePath.ifBlank{m.bucketName})
                if(m.isVideo){Text("Duration: "+com.lumio.gallery.ui.formatDuration(m.durationMs));val codecs by androidx.compose.runtime.produceState(emptyList<String>(),m.uri){value=withContext(Dispatchers.IO){val x=android.media.MediaExtractor();try{x.setDataSource(ctx,m.uri,null);(0 until x.trackCount).mapNotNull{i->val f=x.getTrackFormat(i);val mime=f.getString("mime").orEmpty();if(mime.startsWith("video/")||mime.startsWith("audio/"))mime+(if(f.containsKey("frame-rate"))" · "+f.getInteger("frame-rate")+" fps" else "")else null}}catch(_:Exception){emptyList()}finally{x.release()}}};codecs.forEach{Text(it)}}
                TextButton(onClick={dateText=Instant.ofEpochMilli(m.dateMs).atZone(ZoneId.systemDefault()).toLocalDateTime().toString().take(16);editDate=true}){Text("Edit date and time")}
                TextButton(onClick={tagText=vm.tags(m);editingTags=true}){Text(if(vm.tags(m).isBlank())"Add tags" else "Tags: "+vm.tags(m))}
                details.forEach{Text(it)}
            }
        }
        if(editingTags)AlertDialog(onDismissRequest={editingTags=false},title={Text("Tags")},text={OutlinedTextField(tagText,{tagText=it},label={Text("Tags")})},confirmButton={TextButton(onClick={vm.setTags(m,tagText);editingTags=false}){Text("Done")}},dismissButton={TextButton(onClick={editingTags=false}){Text("Cancel")}})
        if(editDate)AlertDialog(onDismissRequest={editDate=false},title={Text("Date and time")},text={OutlinedTextField(dateText,{dateText=it},label={Text("YYYY-MM-DDTHH:mm")})},confirmButton={TextButton(onClick={runCatching{java.time.LocalDateTime.parse(dateText).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()}.onSuccess{pendingDate=it;editDate=false;dateWrite.launch(IntentSenderRequest.Builder(android.provider.MediaStore.createWriteRequest(ctx.contentResolver,listOf(m.uri)).intentSender).build())}.onFailure{Toast.makeText(ctx,"Invalid date",Toast.LENGTH_SHORT).show()}}){Text("Save")}},dismissButton={TextButton(onClick={editDate=false}){Text("Cancel")}})
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(zoomed){if(!zoomed){var dy=0f;detectVerticalDragGestures(onDragStart={dy=0f},onVerticalDrag={_,delta->dy+=delta},onDragEnd={if(dy < -80f)showInfo=true})}}) {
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
            Box(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp)) {
                IconButton(onClick={videoMenu=true}){Icon(Icons.Outlined.MoreVert,"Media options",tint=Color.White)}
                DropdownMenu(videoMenu,{videoMenu=false}) {
                    DropdownMenuItem(text={Text("Details")},onClick={videoMenu=false;showInfo=true})
                    if(current.isVideo){
                        DropdownMenuItem(text={Text("Open in Video player")},onClick={videoMenu=false;runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(current.uri,current.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{Toast.makeText(ctx,"No video player available",Toast.LENGTH_SHORT).show()}})
                        DropdownMenuItem(text={Text("Create GIF")},onClick={videoMenu=false;gifDialog=true})
                    }else DropdownMenuItem(text={Text("Set as wallpaper")},onClick={videoMenu=false;coroutine.launch{try{withContext(Dispatchers.IO){val b=com.lumio.gallery.data.readBitmap(ctx,current.uri);try{android.app.WallpaperManager.getInstance(ctx).setBitmap(b)}finally{b.recycle()}};Toast.makeText(ctx,"Wallpaper set",Toast.LENGTH_SHORT).show()}catch(_:Exception){Toast.makeText(ctx,"Could not set wallpaper",Toast.LENGTH_SHORT).show()}}})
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
                        launcher.launch(IntentSenderRequest.Builder(vm.trashIntent(listOf(current))).build())
                    }) {
                        Icon(Icons.Outlined.Delete, contentDescription = "Delete", tint = Color.White)
                    }
                }
            }
        }
    }

    if(gifDialog && current?.isVideo==true) VideoGifDialog(current,{gifDialog=false},{vm.refresh();gifDialog=false})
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
    val scope=rememberCoroutineScope()
    val exo=remember(item.uri){ExoPlayer.Builder(ctx).build().apply{playWhenReady=false;volume=0f;repeatMode=Player.REPEAT_MODE_ONE}}
    var playing by remember(item.uri){mutableStateOf(false)}
    var muted by remember(item.uri){mutableStateOf(true)}
    var loop by remember(item.uri){mutableStateOf(true)}
    var position by remember(item.uri){mutableStateOf(0L)}
    var duration by remember(item.uri){mutableStateOf(item.durationMs.coerceAtLeast(1L))}
    DisposableEffect(exo){onDispose{exo.release()}}
    LaunchedEffect(item.uri){exo.setMediaItem(ExoMediaItem.fromUri(item.uri));exo.prepare()}
    LaunchedEffect(active){exo.pause();exo.volume=0f;muted=true;playing=false;exo.seekTo(0)}
    DisposableEffect(active,exo){val callback:()->Unit={exo.volume=1f;muted=false};if(active)VideoPlaybackKeys.unmute=callback;onDispose{if(VideoPlaybackKeys.unmute===callback)VideoPlaybackKeys.unmute=null}}
    LaunchedEffect(exo,active){while(active){playing=exo.isPlaying;position=exo.currentPosition;duration=exo.duration.takeIf{it>0}?:item.durationMs.coerceAtLeast(1);delay(200)}}
    Column(Modifier.fillMaxSize().padding(bottom=96.dp)){
        AndroidView(factory={c->PlayerView(c).apply{player=exo;useController=false}},update={it.keepScreenOn=active},modifier=Modifier.weight(1f).fillMaxWidth())
        Slider(value=position.toFloat().coerceIn(0f,duration.toFloat()),onValueChange={exo.seekTo(it.toLong());position=it.toLong()},valueRange=0f..duration.toFloat(),modifier=Modifier.padding(horizontal=16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceEvenly){
            IconButton(onClick={if(exo.isPlaying)exo.pause()else exo.play()}){Icon(if(playing)Icons.Outlined.Pause else Icons.Outlined.PlayArrow,"Play/Pause",tint=Color.White)}
            Text(com.lumio.gallery.ui.formatDuration(position)+" / "+com.lumio.gallery.ui.formatDuration(duration),color=Color.White)
            IconButton(onClick={muted=!muted;exo.volume=if(muted)0f else 1f}){Icon(if(muted)Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,"Mute",tint=Color.White)}
            IconButton(onClick={loop=!loop;exo.repeatMode=if(loop)Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF}){Icon(Icons.Outlined.Repeat,"Loop",tint=if(loop)Color.White else Color.Gray)}
            IconButton(onClick={val at=exo.currentPosition;scope.launch{try{withContext(Dispatchers.IO){val r=MediaMetadataRetriever();try{r.setDataSource(ctx,item.uri);val b=r.getFrameAtTime(at*1000,MediaMetadataRetriever.OPTION_CLOSEST)?:error("No frame");try{com.lumio.gallery.data.savePhotoCopy(ctx,b,com.lumio.gallery.data.imageFormats.first(),95,"Video_"+System.currentTimeMillis())}finally{b.recycle()}}finally{r.release()}};Toast.makeText(ctx,"Screenshot saved",Toast.LENGTH_SHORT).show()}catch(_:Exception){Toast.makeText(ctx,"Could not capture frame",Toast.LENGTH_SHORT).show()}}}){Icon(Icons.Outlined.CameraAlt,"Screenshot",tint=Color.White)}
        }
    }
}
object VideoPlaybackKeys { var unmute:(()->Unit)?=null }
