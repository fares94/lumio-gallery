package com.lumio.gallery.ui.screens

import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as ExoItem
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.Effect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.transformer.*
import androidx.media3.transformer.Composition
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.ScreenHeader
import com.lumio.gallery.ui.formatDuration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal data class VideoEdit(
    val start: Long,
    val end: Long,
    val speed: Float = 1f,
    val rotation: Int = 0,
    val flip: Boolean = false,
    val mute: Boolean = false,
    val crop: VideoCrop = VideoCrop(),
    val preset: CropPreset = CropPreset.Freeform,
    val height: Int? = null,
    val bitrate: Int = 6000000
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoEditorScreen(item:MediaItem,onBack:()->Unit,onSaved:()->Unit) {
    val context=LocalContext.current; val scope=rememberCoroutineScope();val duration=item.durationMs.coerceAtLeast(1)
    val original=remember(item.id){VideoEdit(0,duration)}
    var edit by remember{mutableStateOf(original)};var savedState by remember { mutableStateOf(original) };val undo=remember{mutableStateListOf<VideoEdit>()};val redo=remember{mutableStateListOf<VideoEdit>()}
    var sliderEditing by remember { mutableStateOf(false) }
    fun change(next: VideoEdit, slider: Boolean = false) {
        if (next == edit) return
        if (!slider || !sliderEditing) {
            undo.add(edit)
            if (undo.size > 60) undo.removeAt(0)
            redo.clear()
        }
        sliderEditing = slider
        edit = next
    }
    val finishSlider = { sliderEditing = false }
    var cropPosition by remember { mutableStateOf<Long?>(null) }
    var busy by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")};var exit by remember{mutableStateOf(false)}
    fun back(){if(!busy){if(edit!=savedState)exit=true else onBack()}}
    androidx.activity.compose.BackHandler{back()}
    val player=remember{ExoPlayer.Builder(context).build().apply{volume=0f;playWhenReady=false}}
    var transformer by remember{mutableStateOf<Transformer?>(null)}
    DisposableEffect(Unit){onDispose{player.release();transformer?.cancel()}}
    LaunchedEffect(edit.start,edit.end,edit.speed,edit.mute){player.setMediaItem(clip(item,edit.start,edit.end));player.prepare();player.setPlaybackSpeed(edit.speed);player.volume=if(edit.mute)0f else 1f;player.pause()}
    LaunchedEffect(edit.crop, edit.rotation, edit.flip) {
        player.setVideoEffects(videoGeometry(edit))
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Edit video",onBack={back()}) {TextButton(enabled=!busy,onClick={change(original)}){Text("Revert")};TextButton(enabled=!busy,onClick={
            busy=true;message="Exporting…";player.pause();val state=edit;val temp=File(context.cacheDir,"video_"+System.currentTimeMillis()+".mp4")
            try {
                val edited = editedVideo(clip(item, state.start, state.end), state)
                val listener=object:Transformer.Listener {
                    override fun onCompleted(composition:Composition,exportResult:ExportResult){scope.launch{try{withContext(Dispatchers.IO){writeMedia(context,"Lumio_"+System.currentTimeMillis()+".mp4","video/mp4","Movies/Lumio"){out->temp.inputStream().use{it.copyTo(out)}}};message="Copy saved";savedState=state;onSaved()}catch(e:Exception){message="Save failed: "+e.message}finally{busy=false;temp.delete()}}}
                    override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){message="Export failed: "+exportException.message;busy=false;temp.delete()}
                }
                transformer=Transformer.Builder(context).setVideoMimeType("video/avc").setEncoderFactory(DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(state.bitrate).build()).build()).addListener(listener).build()
                transformer!!.start(edited,temp.absolutePath)
            }catch(e:Exception){busy=false;message="Export failed: "+e.message;temp.delete()}
        }){Text("Save copy")} }
        AndroidView(factory={PlayerView(it).apply{this.player=player;useController=true}},modifier=Modifier.weight(1f).fillMaxWidth())
        VideoTimeline(item)
        Column(Modifier.heightIn(max=280.dp).verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("Trim · "+formatDuration(edit.end-edit.start))
            RangeSlider(value=edit.start.toFloat()..edit.end.toFloat(),onValueChange={r->if(r.endInclusive-r.start>=1)change(edit.copy(start=r.start.toLong(),end=r.endInclusive.toLong()), slider = true)},valueRange=0f..duration.toFloat(),onValueChangeFinished=finishSlider)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){items(listOf(.25f,.5f,1f,2f)){v->FilterChip(edit.speed==v,{change(edit.copy(speed=v))},{Text(v.toString()+"x")})}}
            Row{TextButton(onClick={change(edit.copy(rotation=(edit.rotation+90)%360))}){Text("Rotate")};TextButton(onClick={change(edit.copy(flip=!edit.flip))}){Text("Flip")};TextButton(onClick={change(edit.copy(mute=!edit.mute))}){Text(if(edit.mute)"Audio removed" else "Remove audio")}}
            TextButton(enabled = !busy, onClick = {
                player.pause()
                cropPosition = edit.start + player.currentPosition
            }) { Text("Crop · ${edit.preset.label}") }
            LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                items(listOf(null, 480, 720, 1080, 2160)) { v ->
                    FilterChip(edit.height == v, { change(edit.copy(height = v)) }, { Text(v?.let { "${it}p" } ?: "Original") })
                }
            }
            Text("Quality: "+(edit.bitrate/1000000)+" Mbps");Slider(edit.bitrate.toFloat(),{change(edit.copy(bitrate=it.toInt()), slider = true)},valueRange=1000000f..20000000f,onValueChangeFinished=finishSlider)
            Row{TextButton(enabled=undo.isNotEmpty(),onClick={redo.add(edit);edit=undo.removeAt(undo.lastIndex)}){Text("Undo")};TextButton(enabled=redo.isNotEmpty(),onClick={undo.add(edit);edit=redo.removeAt(redo.lastIndex)}){Text("Redo")}}
            if(message.isNotEmpty())Text(message);if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    cropPosition?.let { position ->
        VideoCropDialog(item, position, edit.crop, edit.preset, { cropPosition = null }) { frame, preset ->
            change(edit.copy(crop = frame, preset = preset))
            cropPosition = null
        }
    }
    if(exit)AlertDialog(onDismissRequest={exit=false},title={Text("Discard changes?")},confirmButton={TextButton(onClick=onBack){Text("Discard")}},dismissButton={TextButton(onClick={exit=false}){Text("Cancel")}})
}
private fun clip(item:MediaItem,start:Long,end:Long)=ExoItem.Builder().setUri(item.uri).setClippingConfiguration(ExoItem.ClippingConfiguration.Builder().setStartPositionMs(start).setEndPositionMs(end).build()).build()
@Composable internal fun VideoTimeline(item:MediaItem) {
    val ctx=LocalContext.current
    val frames by produceState(emptyList<android.graphics.Bitmap>(),item.uri){value=withContext(Dispatchers.IO){val out=mutableListOf<android.graphics.Bitmap>();val r=MediaMetadataRetriever();try{r.setDataSource(ctx,item.uri);repeat(8){i->r.getScaledFrameAtTime(item.durationMs*1000*i/8,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,100,80)?.let(out::add)}}catch(_:Exception){}finally{r.release()};out}}
    LazyRow{items(frames){b->Image(b.asImageBitmap(),null,Modifier.size(64.dp))}}
}

internal fun editedVideo(item: ExoItem, edit: VideoEdit): EditedMediaItem {
    val effects = videoGeometry(edit).toMutableList()
    edit.height?.let { effects.add(Presentation.createForHeight(it)) }
    if (edit.speed != 1f) effects.add(SpeedChangeEffect(edit.speed))
    val audio = if (edit.speed != 1f) listOf(SonicAudioProcessor().apply { setSpeed(edit.speed) }) else emptyList()
    return EditedMediaItem.Builder(item).setRemoveAudio(edit.mute).setEffects(Effects(audio, effects)).build()
}

private fun videoGeometry(edit: VideoEdit): List<Effect> = buildList {
    if (edit.crop != VideoCrop()) add(edit.crop.effect())
    if (edit.rotation != 0 || edit.flip) {
        add(ScaleAndRotateTransformation.Builder().setRotationDegrees(edit.rotation.toFloat())
            .setScale(if (edit.flip) -1f else 1f, 1f).build())
    }
}
