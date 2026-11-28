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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun Modifier.dragSelectGrid(
    state: LazyGridState,
    scope: CoroutineScope,
    ids: List<Long>,
    selected: () -> Set<Long>,
    select: (Set<Long>) -> Unit
) = pointerInput(state, ids) {
    val positions = ids.withIndex().associate { it.value to it.index }
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        fun positionAt(point: Offset): Int? {
            val hit = state.layoutInfo.visibleItemsInfo.firstOrNull {
                it.key is Long && point.x >= it.offset.x && point.x < it.offset.x + it.size.width &&
                    point.y >= it.offset.y && point.y < it.offset.y + it.size.height
            }
            return (hit?.key as? Long)?.let(positions::get)
        }
        var point = longPress.position
        val anchor = positionAt(point) ?: return@awaitEachGesture
        val baseline = selected().toSet()
        var endpoint = anchor
        select(dragRange(ids, baseline, anchor, endpoint))
        val edge = minOf(72.dp.toPx(), size.height / 4f).coerceAtLeast(1f)
        val maxSpeed = 700.dp.toPx()
        fun pick(position: Offset) {
            val next = positionAt(position) ?: return
            if (next != endpoint) {
                endpoint = next
                select(dragRange(ids, baseline, anchor, endpoint))
            }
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
                point = change.position
                pick(point)
            }
        } finally {
            autoScroll.cancel()
        }
    }
}


internal fun dragRange(ids: List<Long>, baseline: Set<Long>, anchor: Int, endpoint: Int): Set<Long> =
    baseline + ids.subList(minOf(anchor, endpoint), maxOf(anchor, endpoint) + 1)
