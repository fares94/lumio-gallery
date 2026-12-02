package com.lumio.gallery.ui.screens

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.lumio.gallery.R
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

internal fun timelinePosition(startMs: Long, dragPx: Float, tilePx: Float, intervalMs: Double, durationMs: Long): Long =
    (startMs - dragPx.toDouble() / tilePx * intervalMs).roundToLong().coerceIn(0, durationMs)

@Composable
internal fun VideoThumbnailTimeline(
    uri: Uri, duration: Long, position: () -> Long, frames: SnapshotStateMap<Int, ImageBitmap?>,
    onScrubStart: () -> Unit, onSeek: (Long) -> Unit, onScrubEnd: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val tileWidth = with(LocalDensity.current) { 58.dp.roundToPx().coerceAtLeast(1) }
    val tileHeight = with(LocalDensity.current) { 42.dp.roundToPx().coerceAtLeast(1) }
    val samples = (duration / 1500).coerceIn(8, 60).toInt()
    val interval = duration.toDouble() / samples
    val current = rememberUpdatedState(position)
    val preview = remember(uri, duration) { mutableStateOf<Long?>(null) }
    val time = { preview.value ?: current.value() }
    val start = rememberUpdatedState(onScrubStart)
    val seek = rememberUpdatedState(onSeek)
    val end = rememberUpdatedState(onScrubEnd)
    val label = stringResource(R.string.video_timeline)
    val visibleWidth = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val center = { floor(time().coerceIn(0, duration) / interval).toInt().coerceIn(0, samples - 1) }

    LaunchedEffect(uri, duration, tileWidth, tileHeight) {
        if (duration <= 1) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val reader = lazy {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    retriever
                } catch (_: RuntimeException) {
                    runCatching { retriever.release() }
                    null
                }
            }
            try {
                snapshotFlow { center() to visibleWidth.intValue }.conflate().collect { (middle, width) ->
                    if (width <= 0) return@collect
                    val radius = (width / tileWidth / 2 + 2).coerceAtMost(12)
                    val window = maxOf(0, middle - radius)..minOf(samples - 1, middle + radius)
                    withContext(Dispatchers.Main.immediate) {
                        frames.keys.toList().filterNot { it in window }.forEach { frames.remove(it) }
                    }
                    for (index in window.sortedBy { kotlin.math.abs(it - middle) }) {
                        ensureActive()
                        if (withContext(Dispatchers.Main.immediate) { frames.containsKey(index) }) continue
                        val image = try {
                            reader.value?.getScaledFrameAtTime(
                                ((index + 0.5) * interval * 1000).roundToLong(),
                                MediaMetadataRetriever.OPTION_CLOSEST,
                                tileWidth.coerceAtMost(180), tileHeight.coerceAtMost(130)
                            )?.asImageBitmap()
                        } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null }
                        withContext(Dispatchers.Main.immediate) { frames[index] = image }
                        if (kotlin.math.abs(center() - middle) > radius) break
                    }
                }
            } finally {
                if (reader.isInitialized()) runCatching { reader.value?.release() }
            }
        }
    }
    Canvas(Modifier.fillMaxWidth().height(42.dp).clipToBounds().testTag("video-thumbnail-timeline")
        .onSizeChanged { visibleWidth.intValue = it.width }
        .semantics {
            contentDescription = label
            progressBarRangeInfo = ProgressBarRangeInfo(time().toFloat().coerceIn(0f, duration.toFloat()), 0f..duration.toFloat())
            setProgress { value -> seek.value(value.toLong().coerceIn(0, duration)); true }
        }
        .pointerInput(uri, duration, tileWidth) {
            var initial = 0L
            var movement = 0f
            var lastSeek = 0L
            var dragged = false
            fun finish() {
                if (dragged) {
                    seek.value(timelinePosition(initial, movement, tileWidth.toFloat(), interval, duration))
                    preview.value = null
                    dragged = false
                    end.value(true)
                }
            }
            try {
                detectHorizontalDragGestures(
                    onDragStart = {
                        initial = current.value()
                        movement = 0f
                        lastSeek = 0
                        dragged = true
                        start.value()
                    },
                    onDragEnd = ::finish,
                    onDragCancel = ::finish
                ) { change, delta ->
                    change.consume()
                    movement += delta
                    val target = timelinePosition(initial, movement, tileWidth.toFloat(), interval, duration)
                    preview.value = target
                    val now = SystemClock.uptimeMillis()
                    if (now - lastSeek >= 40) {
                        seek.value(target)
                        lastSeek = now
                    }
                }
            } finally {
                preview.value = null
                if (dragged) end.value(false)
            }
        }
    ) {
        val playhead = size.width / 2
        val startX = playhead - (time().coerceIn(0, duration) / interval * tileWidth).toFloat()
        val first = floor(-startX / tileWidth).toInt().coerceIn(0, samples - 1)
        val last = floor((size.width - startX) / tileWidth).toInt().coerceIn(0, samples - 1)
        drawRect(Color(0xFF202020))
        for (index in first..last) {
            val x = startX + tileWidth * index
            val image = frames[index]
            val width = (tileWidth - 1.dp.toPx().roundToInt()).coerceAtLeast(1)
            if (image == null) {
                drawRect(Color(0xFF373737), Offset(x, 0f), Size(width.toFloat(), size.height))
            } else {
                val sourceWidth = minOf(image.width, (image.height.toDouble() * width / tileHeight).roundToInt()).coerceAtLeast(1)
                val sourceHeight = minOf(image.height, (image.width.toDouble() * tileHeight / width).roundToInt()).coerceAtLeast(1)
                drawImage(image,
                    srcOffset = IntOffset((image.width - sourceWidth) / 2, (image.height - sourceHeight) / 2),
                    srcSize = IntSize(sourceWidth, sourceHeight),
                    dstOffset = IntOffset(x.roundToInt(), 0), dstSize = IntSize(width, tileHeight))
            }
        }
        drawLine(Color.White, Offset(playhead, 0f), Offset(playhead, size.height), strokeWidth = 2.dp.toPx())
    }
}
