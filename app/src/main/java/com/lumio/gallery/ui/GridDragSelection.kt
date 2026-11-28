package com.lumio.gallery.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.lumio.gallery.data.MediaItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.ceil

internal fun Modifier.dragSelectGrid(
    state: LazyGridState,
    scope: CoroutineScope,
    media: Map<Long, MediaItem>,
    select: (MediaItem) -> Unit
) = pointerInput(state, media) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        fun itemAt(point: Offset): MediaItem? {
            val hit = state.layoutInfo.visibleItemsInfo.firstOrNull {
                it.key is Long && point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                    point.y >= it.offset.y && point.y < it.offset.y + it.size.height
            }
            return (hit?.key as? Long)?.let(media::get)
        }
        var point = longPress.position
        val first = itemAt(point) ?: return@awaitEachGesture
        val visited = mutableSetOf(first.id)
        select(first)
        val edge = minOf(72.dp.toPx(), size.height / 4f).coerceAtLeast(1f)
        val maxSpeed = 700.dp.toPx()
        fun pick(position: Offset) {
            itemAt(position)?.let { if (visited.add(it.id)) select(it) }
        }
        val autoScroll = scope.launch {
            var previous = 0L
            while (isActive) {
                val now = withFrameNanos { it }
                if (previous != 0L) {
                    val intensity = when {
                        point.y < edge -> ((point.y - edge) / edge).coerceAtLeast(-1f)
                        point.y > size.height - edge -> ((point.y - size.height + edge) / edge).coerceAtMost(1f)
                        else -> 0f
                    }
                    val distance = intensity * maxSpeed * ((now - previous) / 1e9f).coerceAtMost(.05f)
                    if (distance != 0f && state.scrollBy(distance) != 0f) {
                        pick(Offset(point.x, point.y.coerceIn(0f, (size.height - 1).coerceAtLeast(0).toFloat())))
                    }
                }
                previous = now
            }
        }
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == longPress.id } ?: break
                change.consume()
                if (!change.pressed) break
                val destination = change.position
                val delta = destination - point
                val steps = ceil(delta.getDistance() / 8.dp.toPx()).toInt().coerceIn(1, 160)
                for (i in 1..steps) pick(point + delta * (i.toFloat() / steps))
                point = destination
            }
        } finally {
            autoScroll.cancel()
        }
    }
}
