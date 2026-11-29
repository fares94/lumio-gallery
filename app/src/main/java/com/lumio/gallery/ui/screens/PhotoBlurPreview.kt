package com.lumio.gallery.ui.screens

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.lumio.gallery.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun PhotoBlurPreview(
    bitmap: Bitmap, edit: PhotoEdit, brushEnabled: Boolean, strength: Int, brushSize: Float,
    showBrushSize: Boolean, active: PhotoBlurStroke?, cursor: Offset?
) {
    val prepared by produceState<Pair<Bitmap, Bitmap>?>(null, bitmap) {
        value = bitmap to withContext(Dispatchers.Default) {
            val scale = minOf(1f, 384f / maxOf(bitmap.width, bitmap.height))
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
        }
    }
    val input = prepared?.takeIf { it.first === bitmap }?.second
    val geometry = remember(bitmap, edit.left, edit.top, edit.right, edit.bottom) {
        PhotoBlurGeometry(edit, bitmap.width, bitmap.height)
    }
    val previewGeometry = input?.let { PhotoBlurGeometry(edit, it.width, it.height) }
    val cache = remember(input) { mutableStateMapOf<Int, Bitmap>() }
    var previousWhole by remember(input) { mutableStateOf<Bitmap?>(null) }
    val radii = remember(previewGeometry?.width, previewGeometry?.height, edit.blur, brushEnabled, strength) {
        val levels = buildSet {
            add(edit.blur.whole)
            edit.blur.strokes.forEach { add(it.strength) }
            if (brushEnabled) add(strength)
        }
        levels.filter { it > 0 }.mapNotNull { previewGeometry?.radius(it) }.distinct()
    }
    val wholeRadius = previewGeometry?.radius(edit.blur.whole) ?: 0
    LaunchedEffect(input, radii, wholeRadius) {
        val sample = input ?: return@LaunchedEffect
        for (radius in radii.sortedBy { if (it == wholeRadius) 0 else 1 }) {
            if (cache[radius] == null) {
                cache[radius] = withContext(Dispatchers.Default) {
                    blurredPhotoPreview(sample, radius) { ensureActive() }
                }
            }
            if (radius == wholeRadius) previousWhole = cache[radius]
        }
        if (cache.size > radii.size + 8) cache.keys.filterNot { it in radii }.forEach { cache.remove(it) }
    }
    val brushes = remember(geometry, edit.blur) {
        edit.blur.strokes.mapNotNull(geometry::brush).filter { it.strength > edit.blur.whole }
    }
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val destination = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        drawIntoCanvas { canvasWrapper ->
            val canvas = canvasWrapper.nativeCanvas
            canvas.save()
            canvas.scale(size.width / bitmap.width, size.height / bitmap.height)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            // Keep source replacement inside the photo when a brush crosses transparent pixels.
            canvas.saveLayer(destination, null)
            val whole = if (wholeRadius > 0) cache[wholeRadius] ?: previousWhole else null
            canvas.drawBitmap(whole ?: bitmap, null, destination, paint)
            val inProgress = active?.let(geometry::brush)
            (brushes + listOfNotNull(inProgress?.takeIf { it.strength > edit.blur.whole }))
                .sortedBy { it.strength }.forEach { stroke ->
                    val radius = previewGeometry?.radius(stroke.strength)
                    val blurred = radius?.let(cache::get)
                    if (blurred != null) stroke.draw(canvas, blurShader(blurred, destination))
                }
            canvas.restore()
            canvas.restore()
        }
        if (showBrushSize || cursor != null) {
            val point = cursor ?: Offset(.5f, .5f)
            val center = Offset(point.x * size.width, point.y * size.height)
            val radius = geometry.diameter(brushSize) * size.width / bitmap.width / 2
            drawCircle(Color.Black, radius, center, style = Stroke(3.dp.toPx()))
            drawCircle(Color.White, radius, center, style = Stroke(1.dp.toPx()))
        }
    }
}
