package com.lumio.gallery.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

internal fun Modifier.peekOriginal(onPeek: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        var cancelled = false
        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            do {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull()
                cancelled = change == null || !change.pressed || change.isConsumed ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            } while (!cancelled)
        }
        if (!cancelled) {
            onPeek(true)
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                onPeek(false)
            }
        }
    }
}

internal fun limitZoomOffset(offset: Offset, scale: Float, size: IntSize): Offset {
    if (scale <= 1f) return Offset.Zero
    val x = size.width * (scale - 1f) / 2f
    val y = size.height * (scale - 1f) / 2f
    return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
}

internal data class PhotoViewport(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    fun transform(size: IntSize, anchor: Offset, pan: Offset, zoom: Float): PhotoViewport {
        val next = (scale * zoom).coerceIn(1f, 6f)
        val center = Offset(size.width / 2f, size.height / 2f)
        return PhotoViewport(next,
            limitZoomOffset(offset + pan + (center + offset - anchor) * (next / scale - 1f), next, size))
    }

    fun imagePoint(position: Offset, size: IntSize): Pair<Float, Float> {
        val center = Offset(size.width / 2f, size.height / 2f)
        val point = (position - center - offset) / scale + center
        return (point.x / size.width).coerceIn(0f, 1f) to (point.y / size.height).coerceIn(0f, 1f)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.paintOrZoom(
    tool: String, canPaint: Boolean, current: () -> PhotoViewport,
    onViewport: (PhotoViewport) -> Unit, onDraft: (List<Pair<Float, Float>>) -> Unit,
    onStroke: (List<Pair<Float, Float>>) -> Unit
): Modifier = pointerInput(tool, canPaint) {
    awaitEachGesture {
        val first = awaitFirstDown()
        if (size.width <= 0 || size.height <= 0) return@awaitEachGesture
        if (canPaint) first.consume()
        val points = mutableListOf<Pair<Float, Float>>()
        fun add(point: Offset) {
            val mapped = current().imagePoint(point, size)
            val previous = points.lastOrNull()
            if (previous == null || abs(mapped.first - previous.first) + abs(mapped.second - previous.second) > .0001f) {
                points.add(mapped)
            }
        }
        if (canPaint) {
            add(first.position)
            onDraft(points.toList())
        }
        var multiTouch = false
        try {
            do {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) break
                val pressed = event.changes.count { it.pressed }
                if (pressed >= 2) {
                    if (!multiTouch) {
                        multiTouch = true
                        points.clear()
                        onDraft(emptyList())
                    }
                    if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                        onViewport(current().transform(size, event.calculateCentroid(useCurrent = false),
                            event.calculatePan(), event.calculateZoom()))
                    }
                } else if (canPaint && !multiTouch) {
                    val change = event.changes.firstOrNull { it.id == first.id } ?: break
                    change.historical.forEach { add(it.position) }
                    add(change.position)
                    if (pressed == 0) onStroke(points.toList()) else onDraft(points.toList())
                }
                if (canPaint || multiTouch) event.changes.forEach { it.consume() }
            } while (pressed != 0)
        } finally {
            onDraft(emptyList())
        }
    }
}
