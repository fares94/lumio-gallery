package com.lumio.gallery.ui.screens

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.effect.Crop
import com.lumio.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_CROP = .08f

internal data class VideoCrop(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    fun effect() = Crop(left * 2 - 1, right * 2 - 1, 1 - bottom * 2, 1 - top * 2)

    fun withRatio(ratio: Float): VideoCrop {
        val w = minOf(width, height * ratio)
        val h = w / ratio
        val x = (left + right - w) / 2
        val y = (top + bottom - h) / 2
        return VideoCrop(x, y, x + w, y + h)
    }

    fun move(dx: Float, dy: Float): VideoCrop {
        val x = dx.coerceIn(-left, 1 - right)
        val y = dy.coerceIn(-top, 1 - bottom)
        return VideoCrop(left + x, top + y, right + x, bottom + y)
    }

    fun resize(fromLeft: Boolean, fromTop: Boolean, dx: Float, dy: Float, ratio: Float?): VideoCrop {
        val maxWidth = if (fromLeft) right else 1 - left
        val maxHeight = if (fromTop) bottom else 1 - top
        val w = width + if (fromLeft) -dx else dx
        val h = height + if (fromTop) -dy else dy
        val newHeight = if (ratio == null) h.coerceIn(minOf(MIN_CROP, maxHeight), maxHeight) else {
            val target = if (abs(dx) >= abs(dy) * ratio) w / ratio else h
            val limit = minOf(maxHeight, maxWidth / ratio)
            target.coerceIn(minOf(limit, MIN_CROP, MIN_CROP / ratio), limit)
        }
        val newWidth = if (ratio == null) w.coerceIn(minOf(MIN_CROP, maxWidth), maxWidth) else newHeight * ratio
        return VideoCrop(
            if (fromLeft) right - newWidth else left,
            if (fromTop) bottom - newHeight else top,
            if (fromLeft) right else left + newWidth,
            if (fromTop) bottom else top + newHeight
        )
    }
}

internal enum class CropPreset(val label: String, val ratio: Float?) {
    Freeform("Freeform", null), Square("1:1", 1f), Standard("4:3", 4f / 3f),
    Portrait("3:4", 3f / 4f), Wide("16:9", 16f / 9f), Tall("9:16", 9f / 16f)
}

@Composable
internal fun VideoCropDialog(item: MediaItem, positionMs: Long, initial: VideoCrop, preset: CropPreset, close: () -> Unit,
                             apply: (VideoCrop, CropPreset) -> Unit) {
    val context = LocalContext.current
    var crop by remember { mutableStateOf(initial) }
    var selected by remember { mutableStateOf(preset) }
    val frame by produceState<Bitmap?>(null, item.uri, positionMs) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                MediaMetadataRetriever().use { retriever ->
                    retriever.setDataSource(context, item.uri)
                    retriever.getScaledFrameAtTime(positionMs * 1000,
                        MediaMetadataRetriever.OPTION_CLOSEST, 960, 960)
                }
            }.getOrNull()
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Crop video") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val source = frame
                if (source == null) Text("Video frame unavailable yet")
                else {
                    val aspect = source.width.toFloat() / source.height
                    val image = remember(source) { source.asImageBitmap() }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CropPreset.entries) { option ->
                            FilterChip(selected == option, {
                                selected = option
                                option.ratio?.let { crop = VideoCrop().withRatio(it / aspect) }
                            }, { Text(option.label) })
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val width = minOf(maxWidth, 200.dp * aspect)
                        val accent = MaterialTheme.colorScheme.primary
                        Image(image, null, Modifier.size(width, width / aspect), contentScale = ContentScale.FillBounds)
                        Canvas(Modifier.size(width, width / aspect)
                            .semantics { contentDescription = "Crop frame" }
                            .pointerInput(selected, aspect) {
                                var handle = -1
                                detectDragGestures(
                                    onDragStart = { point ->
                                        val x = point.x / size.width
                                        val y = point.y / size.height
                                        val edge = 25.dp.toPx()
                                        val corners = listOf(crop.left to crop.top, crop.right to crop.top, crop.left to crop.bottom, crop.right to crop.bottom)
                                        val closest = corners.indices.minBy { i ->
                                            (point - Offset(corners[i].first * size.width, corners[i].second * size.height)).getDistance()
                                        }
                                        val corner = corners[closest]
                                        handle = when {
                                            (point - Offset(corner.first * size.width, corner.second * size.height)).getDistance() <= edge -> closest
                                            x in crop.left..crop.right && y in crop.top..crop.bottom -> 4
                                            else -> -1
                                        }
                                    },
                                    onDrag = { change, delta ->
                                        if (handle < 0) return@detectDragGestures
                                        change.consume()
                                        val dx = delta.x / size.width
                                        val dy = delta.y / size.height
                                        crop = if (handle == 4) crop.move(dx, dy)
                                            else crop.resize(handle % 2 == 0, handle < 2, dx, dy, selected.ratio?.div(aspect))
                                    }
                                )
                            }) {
                            val l = crop.left * size.width
                            val t = crop.top * size.height
                            val r = crop.right * size.width
                            val b = crop.bottom * size.height
                            val shade = Color.Black.copy(alpha = .56f)
                            drawRect(shade, size = Size(size.width, t))
                            drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
                            drawRect(shade, Offset(0f, t), Size(l, b - t))
                            drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
                            drawRect(accent, Offset(l, t), Size(r - l, b - t), style = Stroke(2.dp.toPx()))
                            for (x in listOf(l, r)) for (y in listOf(t, b)) {
                                drawCircle(Color.White, 6.dp.toPx(), Offset(x, y))
                                drawCircle(accent, 4.dp.toPx(), Offset(x, y))
                            }
                        }
                    }
                    Text("Cropped preview", style = MaterialTheme.typography.labelMedium)
                    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val ratio = aspect * crop.width / crop.height
                        val width = minOf(maxWidth, 100.dp * ratio)
                        Canvas(Modifier.size(width, width / ratio)) {
                            val l = (crop.left * image.width).roundToInt().coerceIn(0, image.width - 1)
                            val t = (crop.top * image.height).roundToInt().coerceIn(0, image.height - 1)
                            val r = (crop.right * image.width).roundToInt().coerceIn(l + 1, image.width)
                            val b = (crop.bottom * image.height).roundToInt().coerceIn(t + 1, image.height)
                            drawImage(image, IntOffset(l, t), IntSize(r - l, b - t),
                                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { apply(crop, selected) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}
