package com.lumio.gallery.ui.screens

import android.os.CancellationSignal
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.lumio.gallery.data.CreateTools
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.writeMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GifDialog(items: List<MediaItem>, onClose: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val coroutine = rememberCoroutineScope()
    val video = items.singleOrNull()?.takeIf { it.isVideo }
    val max = (video?.durationMs ?: (items.size - 1).toLong()).coerceAtLeast(1)
    val initial = if (video != null) minOf(max, 5000) else (items.size - 1).coerceAtLeast(0).toLong()
    var range by remember(items) { mutableStateOf(0f..initial.toFloat()) }
    var speed by remember { mutableStateOf(1f) }
    var reverse by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<File?>(null) }
    val signal = remember { CancellationSignal() }
    val start = range.start.roundToLong()
    val end = range.endInclusive.roundToLong()
    val valid = if (video != null) end > start else items.size in 1..40
    val duration = if (video != null) (end - start) / speed else (end - start + 1) * 500 / speed

    fun clearPreview() {
        preview?.delete()
        preview = null
    }

    DisposableEffect(signal) {
        onDispose { signal.cancel(); clearPreview() }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Create GIF") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val model = preview ?: items.firstOrNull()?.uri
                AsyncImage(model, "GIF preview", Modifier.fillMaxWidth().height(170.dp), contentScale = ContentScale.Fit)
                if (video != null) VideoTimeline(video)
                Text(if (video != null) "Clip: %.2f s".format((end - start) / 1000f) else "Frames ${start + 1}–${end + 1}")
                Text("GIF duration: %.2f s".format(duration / 1000f))
                if (video != null || items.size > 1) RangeSlider(
                    range, { clearPreview(); range = it }, enabled = !busy,
                    valueRange = 0f..max.toFloat(), steps = if (video == null) (items.size - 2).coerceAtLeast(0) else 0
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(listOf(0.25f, 0.5f, 1f, 2f)) { rate ->
                        FilterChip(speed == rate, { clearPreview(); speed = rate }, { Text("${rate}x") }, enabled = !busy)
                    }
                }
                Row {
                    FilterChip(!reverse, { clearPreview(); reverse = false }, { Text("Forward") }, enabled = !busy)
                    Spacer(Modifier.width(8.dp))
                    FilterChip(reverse, { clearPreview(); reverse = true }, { Text("Reverse") }, enabled = !busy)
                }
                TextButton(enabled = valid && !busy && preview == null, onClick = {
                    error = ""
                    busy = true
                    coroutine.launch {
                        var temporary: File? = null
                        try {
                            withContext(Dispatchers.IO) {
                                val target = File.createTempFile("lumio_gif_", ".gif", context.cacheDir)
                                temporary = target
                                target.outputStream().buffered().use { out ->
                                    if (video != null) CreateTools.videoGif(context, video, start, end, speed, reverse, out, signal)
                                    else {
                                        val chosen = items.subList(start.toInt(), end.toInt() + 1)
                                        CreateTools.photoGif(context, if (reverse) chosen.asReversed() else chosen, out, (500f / speed).toInt(), signal)
                                    }
                                }
                            }
                            preview = temporary
                            temporary = null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e.message ?: "Could not create preview"
                        } finally {
                            temporary?.delete()
                            busy = false
                        }
                    }
                }) { Text("Preview") }
                if (items.isEmpty() || items.size > 40) Text("Select 1–40 photos")
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = preview != null && !busy, onClick = {
                val rendered = preview ?: return@TextButton
                busy = true
                coroutine.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            writeMedia(context, "Lumio_${System.currentTimeMillis()}.gif", "image/gif", "Pictures/Lumio") { output ->
                                rendered.inputStream().use { it.copyTo(output) }
                            }
                        }
                        onSaved()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e.message ?: "Could not save GIF"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Save GIF") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } }
    )
}
