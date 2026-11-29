package com.lumio.gallery.ui.screens

import android.os.SystemClock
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
import androidx.compose.ui.unit.dp
import com.lumio.gallery.data.StrokePoint
import com.lumio.gallery.data.recognizeStroke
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
    tool: String, canPaint: Boolean, smartInk: Boolean, onShape: () -> Unit,
    current: () -> PhotoViewport,
    onViewport: (PhotoViewport) -> Unit, onDraft: (List<Pair<Float, Float>>) -> Unit,
    onStroke: (List<Pair<Float, Float>>) -> Unit
): Modifier = pointerInput(tool, canPaint, smartInk) {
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
        var holdAnchor = first.position
        val tolerance = 5.dp.toPx()
        var holdSampleCount = points.size
        var recognitionAt = if (smartInk) SystemClock.uptimeMillis() + 500L else null
        var correction: List<Pair<Float, Float>>? = null
        try {
            while (true) {
                val deadline = recognitionAt
                val event = if (deadline == null) awaitPointerEvent() else {
                    withTimeoutOrNull((deadline - SystemClock.uptimeMillis()).coerceAtLeast(1L)) {
                        awaitPointerEvent()
                    }
                }
                if (event == null) {
                    recognitionAt = null
                    // Keep all points for freehand ink, but omit the stationary tail from the fit.
                    val fitPoints = if (holdSampleCount < points.size) points.take(holdSampleCount) + points.last() else points
                    val fit = recognizeStroke(fitPoints.map { (x, y) ->
                        StrokePoint(x.toDouble() * size.width, y.toDouble() * size.height)
                    }, (24.dp.toPx() / current().scale).toDouble())
                    if (fit != null) {
                        correction = fit.points.map { (it.x / size.width).toFloat() to (it.y / size.height).toFloat() }
                        onDraft(checkNotNull(correction))
                        onShape()
                    }
                    continue
                }
                if (event.changes.any { it.isConsumed }) break
                val pressed = event.changes.count { it.pressed }
                if (pressed >= 2) {
                    if (!multiTouch) {
                        multiTouch = true
                        recognitionAt = null
                        correction = null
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
                    if (smartInk && (change.position - holdAnchor).getDistance() > tolerance) {
                        holdAnchor = change.position
                        holdSampleCount = points.size
                        recognitionAt = SystemClock.uptimeMillis() + 500L
                        correction = null
                    }
                    val stroke = correction ?: points.toList()
                    if (pressed == 0) onStroke(stroke) else onDraft(stroke)
                }
                if (canPaint || multiTouch) event.changes.forEach { it.consume() }
                if (pressed == 0) break
            }
        } finally {
            onDraft(emptyList())
        }
    }
}
