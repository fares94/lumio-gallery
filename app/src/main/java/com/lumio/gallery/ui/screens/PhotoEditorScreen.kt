package com.lumio.gallery.ui.screens

import android.app.Activity
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.lumio.gallery.data.*
import com.lumio.gallery.ui.ScreenHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PhotoEditorScreen(item: MediaItem, onBack: () -> Unit, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var edit by remember { mutableStateOf(PhotoEdit()) }
    val undo = remember { mutableStateListOf<PhotoEdit>() }
    val redo = remember { mutableStateListOf<PhotoEdit>() }
    fun change(next: PhotoEdit) { if (next != edit) { undo.add(edit); if (undo.size > 40) undo.removeAt(0); redo.clear(); edit = next } }
    var tab by remember { mutableStateOf("Crop") }
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var saveDialog by remember { mutableStateOf(false) }
    var format by remember { mutableStateOf(imageFormats.first()) }
    var quality by remember { mutableFloatStateOf(95f) }
    var name by remember { mutableStateOf(item.name.substringBeforeLast('.') + "_edited") }
    var inkColor by remember { mutableStateOf(Color.Red) }
    var inkWidth by remember { mutableFloatStateOf(.018f) }
    var opacity by remember { mutableFloatStateOf(1f) }
    var erasing by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<List<Pair<Float,Float>>>(emptyList()) }
    LaunchedEffect(item.uri) { try { source = withContext(Dispatchers.IO) { readBitmap(ctx,item.uri,900) } } catch (_: Exception) { message = "Unable to open image" } }
    val preview by produceState<Bitmap?>(null, source, edit) { val b = source; value = if (b == null) null else withContext(Dispatchers.Default) { renderPhoto(b,edit) } }
    fun save(copy: Boolean, chosen: ImageFormat, chosenQuality: Int, chosenName: String) {
        if (busy) return
        busy = true; message = "Saving…"
        val state = edit
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val original = readBitmap(ctx,item.uri)
                    val rendered = renderPhoto(original,state)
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
                    } finally { rendered.recycle(); original.recycle() }
                }
                message = if (copy) "Copy saved in Pictures/Lumio" else "Saved"; onSaved()
            } catch (e: Exception) { message = "Save failed: ${e.message.orEmpty()}" } finally { busy = false }
        }
    }
    val overwrite = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) imageFormats.firstOrNull { it.mime == item.mime }?.let { save(false,it,95,item.name) }
        else message = "Original unchanged"
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        ScreenHeader("Edit photo", onBack = onBack) {
            TextButton(enabled = !busy, onClick = { change(PhotoEdit()) }) { Text("Revert") }
            TextButton(enabled = !busy && source != null, onClick = {
                if (imageFormats.none { it.mime == item.mime }) { message = "This format cannot be overwritten. Use Save as."; saveDialog = true }
                else try { overwrite.launch(IntentSenderRequest.Builder(MediaStore.createWriteRequest(ctx.contentResolver,listOf(item.uri)).intentSender).build()) } catch (e: Exception) { message = "Cannot request write access" }
            }) { Text("Save") }
            Box { IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert,"More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Save a copy") }, onClick = { menu = false; save(true,imageFormats.firstOrNull { it.mime == item.mime } ?: imageFormats.first(),95,name) })
                    DropdownMenuItem(text = { Text("Save as") }, onClick = { menu = false; saveDialog = true })
                    DropdownMenuItem(text = { Text("Resize") }, onClick = { menu = false; tab = "Resize" })
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            val b = preview
            if (b != null) {
                val ratio = b.width.toFloat()/b.height
                val w = minOf(maxWidth,maxHeight*ratio)
                val h = w/ratio
                Box(Modifier.size(w,h)) {
                    Image(b.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale = ContentScale.FillBounds)
                    if (tab == "Draw") Canvas(Modifier.fillMaxSize().pointerInput(inkColor,inkWidth,opacity,erasing) {
                        detectDragGestures(onDragStart = { active = listOf((it.x/size.width).coerceIn(0f,1f) to (it.y/size.height).coerceIn(0f,1f)) }, onDrag = { p,_ -> p.consume(); active = active + ((p.position.x/size.width).coerceIn(0f,1f) to (p.position.y/size.height).coerceIn(0f,1f)) }, onDragEnd = { if (active.size > 1) change(edit.copy(strokes=edit.strokes+InkStroke(active,inkColor.copy(alpha=opacity).toArgb(),inkWidth,erasing))); active=emptyList() }, onDragCancel = { active=emptyList() })
                    }) { active.zipWithNext().forEach { (a,b) -> drawLine(if (erasing) Color.Gray else inkColor.copy(alpha=opacity),Offset(a.first*size.width,a.second*size.height),Offset(b.first*size.width,b.second*size.height),inkWidth*minOf(size.width,size.height),cap=androidx.compose.ui.graphics.StrokeCap.Round) } }
                    if (tab == "Crop") Canvas(Modifier.fillMaxSize()) { for (i in 1..2) { val x=size.width*i/3; val y=size.height*i/3; drawLine(Color.White.copy(alpha=.45f),Offset(x,0f),Offset(x,size.height)); drawLine(Color.White.copy(alpha=.45f),Offset(0f,y),Offset(size.width,y)) } }
                }
            } else if (message.isEmpty()) CircularProgressIndicator()
        }
        if (message.isNotEmpty()) Text(message,style=MaterialTheme.typography.bodySmall,modifier=Modifier.padding(horizontal=16.dp))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center) {
            TextButton(enabled=undo.isNotEmpty(),onClick={ redo.add(edit); edit=undo.removeAt(undo.lastIndex) }) { Text("Undo") }
            TextButton(enabled=redo.isNotEmpty(),onClick={ undo.add(edit); edit=redo.removeAt(redo.lastIndex) }) { Text("Redo") }
        }
        LazyRow(contentPadding=PaddingValues(horizontal=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) { items(listOf("Crop","Resize","Filters","Adjust","Draw","Text","Stickers")) { t -> FilterChip(selected=tab==t,onClick={tab=t},label={Text(t)}) } }
        Column(Modifier.fillMaxWidth().heightIn(max=215.dp).verticalScroll(rememberScrollState()).padding(horizontal=16.dp)) {
            when(tab) {
                "Crop" -> {
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick={change(edit.copy(rotation=(edit.rotation+90)%360))}){Text("Rotate")}
                        TextButton(onClick={change(edit.copy(mirror=!edit.mirror))}){Text("Flip")}
                        TextButton(onClick={change(edit.copy(left=0f,top=0f,right=1f,bottom=1f))}){Text("Reset crop")}
                    }
                    Text("Left / Right"); Slider(edit.left,{change(edit.copy(left=it.coerceAtMost(edit.right-.05f)))},valueRange=0f..0.95f); Slider(edit.right,{change(edit.copy(right=it.coerceAtLeast(edit.left+.05f)))},valueRange=.05f..1f)
                    Text("Top / Bottom"); Slider(edit.top,{change(edit.copy(top=it.coerceAtMost(edit.bottom-.05f)))},valueRange=0f..0.95f); Slider(edit.bottom,{change(edit.copy(bottom=it.coerceAtLeast(edit.top+.05f)))},valueRange=.05f..1f)
                }
                "Resize" -> { Text("${edit.scale}%  ·  ${preview?.width ?: 0} × ${preview?.height ?: 0} preview"); Slider(edit.scale.toFloat(),{change(edit.copy(scale=it.toInt()))},valueRange=20f..100f,steps=3) }
                "Filters" -> Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { TextButton(onClick={change(edit.copy(saturation=1f,contrast=1f,brightness=0f))}){Text("Original")}; TextButton(onClick={change(edit.copy(saturation=0f))}){Text("B&W")}; TextButton(onClick={change(edit.copy(saturation=1.5f,contrast=1.1f))}){Text("Vivid")} }
                "Adjust" -> { Text("Brightness"); Slider(edit.brightness,{change(edit.copy(brightness=it))},valueRange=-100f..100f); Text("Contrast"); Slider(edit.contrast,{change(edit.copy(contrast=it))},valueRange=.4f..1.8f); Text("Saturation"); Slider(edit.saturation,{change(edit.copy(saturation=it))},valueRange=0f..2f) }
                "Draw" -> { Row(horizontalArrangement=Arrangement.spacedBy(10.dp)) { listOf(Color.White,Color.Red,Color.Yellow,Color.Green,Color.Cyan,Color.Blue,Color.Magenta,Color.Black).forEach { c -> Box(Modifier.size(28.dp).background(c,CircleShape).clickable{inkColor=c;erasing=false}) } }; Row { TextButton(onClick={erasing=false;opacity=1f}){Text("Pen")}; TextButton(onClick={erasing=false;opacity=.35f}){Text("Marker")}; TextButton(onClick={erasing=true}){Text("Eraser")} }; Text("Width"); Slider(inkWidth,{inkWidth=it},valueRange=.005f..0.12f); Text("Opacity"); Slider(opacity,{opacity=it},valueRange=.1f..1f) }
                "Text" -> OutlinedTextField(edit.text,{change(edit.copy(text=it))},label={Text("Add text")},modifier=Modifier.fillMaxWidth())
                "Stickers" -> Row { listOf("♥","★","✓","☺").forEach { s -> TextButton(onClick={change(edit.copy(text=edit.text+s))}){Text(s)} } }
            }
        }
    }
    if (saveDialog) AlertDialog(onDismissRequest={saveDialog=false},title={Text("Save as")},text={Column(Modifier.verticalScroll(rememberScrollState())) { OutlinedTextField(name,{name=it},label={Text("File name")}); imageFormats.forEach { f -> Row(Modifier.fillMaxWidth().clickable{format=f},verticalAlignment=Alignment.CenterVertically){RadioButton(format==f,{format=f});Text(f.name)} }; if(format.mime!="image/png"){Text("Quality ${quality.toInt()}%");Slider(quality,{quality=it},valueRange=20f..100f)}; Text("Original will remain unchanged") }},confirmButton={TextButton(enabled=!busy,onClick={saveDialog=false;save(true,format,quality.toInt(),name)}){Text("Save")}},dismissButton={TextButton(onClick={saveDialog=false}){Text("Cancel")}})
}
