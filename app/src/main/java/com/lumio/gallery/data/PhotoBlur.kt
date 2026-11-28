package com.lumio.gallery.data

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class PhotoBlur(val whole: Int = 0, val strokes: List<PhotoBlurStroke> = emptyList()) {
    val hasEdits: Boolean get() = whole > 0 || strokes.isNotEmpty()
}

data class PhotoBlurStroke(val points: List<Pair<Float, Float>>, val strength: Int, val diameter: Float)

internal class PhotoBlurGeometry(private val edit: PhotoEdit, val width: Int, val height: Int) {
    private val cropWidth = edit.right - edit.left
    private val cropHeight = edit.bottom - edit.top
    private val fullShortSide = min(width / cropWidth, height / cropHeight)

    fun radius(strength: Int): Int = if (strength <= 0) 0 else
        (fullShortSide * .035f * (strength.coerceAtMost(100) / 100f).pow(1.3f)).roundToInt().coerceIn(1, maxOf(width, height))

    fun diameter(fraction: Float): Float = fullShortSide * fraction

    fun brush(stroke: PhotoBlurStroke): BlurPath? {
        val points = stroke.points
        if (points.isEmpty()) return null
        val diameter = diameter(stroke.diameter)
        val path = Path()
        points.forEachIndexed { i, (x, y) ->
            val px = (x - edit.left) / cropWidth * width
            val py = (y - edit.top) / cropHeight * height
            if (i == 0) {
                path.moveTo(px, py)
                if (points.size == 1) path.lineTo(px + .01f, py)
            } else path.lineTo(px, py)
        }
        val bounds = RectF().also {
            path.computeBounds(it, true)
            it.inset(-diameter / 2 - 1f, -diameter / 2 - 1f)
        }
        return BlurPath(stroke.strength, diameter, path, bounds)
    }
}

internal class BlurPath(val strength: Int, private val diameter: Float, private val path: Path, val bounds: RectF) {
    fun draw(canvas: Canvas, shader: BitmapShader) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
            blendMode = android.graphics.BlendMode.SRC
            style = Paint.Style.STROKE
            strokeWidth = diameter
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, paint)
    }
}

internal fun blurShader(bitmap: Bitmap, destination: RectF): BitmapShader =
    BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply {
            setScale(destination.width() / bitmap.width, destination.height() / bitmap.height)
            postTranslate(destination.left, destination.top)
        })
    }

internal fun blurredPhotoPreview(source: Bitmap, radius: Int, checkActive: () -> Unit): Bitmap {
    val pixels = BlurPixels()
    pixels.read(source, checkActive)
    val blurred = pixels.blur(source.width, source.height, radius, checkActive)
    return Bitmap.createBitmap(blurred, source.width, source.height, Bitmap.Config.ARGB_8888)
}

internal fun applyPhotoBlur(output: Bitmap, edit: PhotoEdit, drawSource: (Canvas) -> Unit) {
    val geometry = PhotoBlurGeometry(edit, output.width, output.height)
    val whole = edit.blur.whole
    val brushes = edit.blur.strokes.mapNotNull(geometry::brush)
        .filter { it.strength > whole }.sortedBy { it.strength }
    if (whole == 0 && brushes.isEmpty()) return
    val canvas = Canvas(output)
    val pixels = BlurPixels()
    val tileSize = 512
    val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    for (y in 0 until output.height step tileSize) {
        for (x in 0 until output.width step tileSize) {
            val tile = Rect(x, y, min(x + tileSize, output.width), min(y + tileSize, output.height))
            val destination = RectF(tile)
            val visible = brushes.filter { RectF.intersects(it.bounds, destination) }
            if (whole == 0 && visible.isEmpty()) continue
            val levels = (listOfNotNull(whole.takeIf { it > 0 }) + visible.map { it.strength })
                .groupBy(geometry::radius)
            val padding = levels.keys.max()
            val sourceArea = Rect(
                (tile.left - padding).coerceAtLeast(0), (tile.top - padding).coerceAtLeast(0),
                (tile.right + padding).coerceAtMost(output.width), (tile.bottom + padding).coerceAtMost(output.height)
            )
            val input = Bitmap.createBitmap(sourceArea.width(), sourceArea.height(), Bitmap.Config.ARGB_8888)
            try {
                drawSource(Canvas(input).apply { translate(-sourceArea.left.toFloat(), -sourceArea.top.toFloat()) })
                pixels.read(input)
            } finally { input.recycle() }
            val patch = Bitmap.createBitmap(tile.width(), tile.height(), Bitmap.Config.ARGB_8888)
            try {
                val offset = (tile.top - sourceArea.top) * sourceArea.width() + tile.left - sourceArea.left
                canvas.save()
                canvas.clipRect(tile)
                for ((radius, strengths) in levels) {
                    val filtered = pixels.blur(sourceArea.width(), sourceArea.height(), radius)
                    patch.setPixels(filtered, offset, sourceArea.width(), 0, 0, tile.width(), tile.height())
                    if (whole > 0 && whole in strengths) {
                        // Replace the pixels, including transparent pixels, in this part of the image.
                        paint.blendMode = android.graphics.BlendMode.SRC
                        canvas.drawBitmap(patch, tile.left.toFloat(), tile.top.toFloat(), paint)
                        paint.blendMode = null
                    } else {
                        val shader = blurShader(patch, destination)
                        visible.filter { it.strength in strengths }.forEach { it.draw(canvas, shader) }
                    }
                }
                canvas.restore()
            } finally { patch.recycle() }
        }
    }
}

private class BlurPixels {
    private var original = IntArray(0)
    private var horizontal = IntArray(0)
    private var filtered = IntArray(0)
    private var opaque = true

    fun read(bitmap: Bitmap, checkActive: () -> Unit = {}) {
        val width = bitmap.width
        val height = bitmap.height
        val count = width * height
        if (original.size < count) {
            original = IntArray(count)
            horizontal = IntArray(count)
            filtered = IntArray(count)
        }
        bitmap.getPixels(original, 0, width, 0, 0, width, height)
        opaque = true
        for (y in 0 until height) {
            if (y % 32 == 0) checkActive()
            for (i in y * width until (y + 1) * width) {
                val pixel = original[i]
                val a = Color.alpha(pixel)
                if (a != 255) {
                    opaque = false
                    original[i] = Color.argb(a, Color.red(pixel) * a / 255, Color.green(pixel) * a / 255, Color.blue(pixel) * a / 255)
                }
            }
        }
    }

    fun blur(width: Int, height: Int, radius: Int, checkActive: () -> Unit = {}): IntArray {
        blurLines(original, horizontal, height, width, width, 1, radius, checkActive)
        blurLines(horizontal, filtered, width, height, 1, width, radius, checkActive)
        if (!opaque) for (i in 0 until width * height) {
            val pixel = filtered[i]
            val a = Color.alpha(pixel)
            if (a in 1..254) filtered[i] = Color.argb(a,
                (Color.red(pixel) * 255 / a).coerceAtMost(255),
                (Color.green(pixel) * 255 / a).coerceAtMost(255),
                (Color.blue(pixel) * 255 / a).coerceAtMost(255))
        }
        return filtered
    }

    private fun blurLines(
        source: IntArray, target: IntArray, lines: Int, length: Int, lineStep: Int, step: Int,
        radius: Int, checkActive: () -> Unit
    ) {
        val divisor = radius * 2 + 1
        for (line in 0 until lines) {
            if (line % 32 == 0) checkActive()
            val offset = line * lineStep
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val pixel = source[offset + i.coerceIn(0, length - 1) * step]
                a += Color.alpha(pixel); r += Color.red(pixel); g += Color.green(pixel); b += Color.blue(pixel)
            }
            for (i in 0 until length) {
                target[offset + i * step] = Color.argb(a / divisor, r / divisor, g / divisor, b / divisor)
                val add = source[offset + (i + radius + 1).coerceAtMost(length - 1) * step]
                val remove = source[offset + (i - radius).coerceAtLeast(0) * step]
                a += Color.alpha(add) - Color.alpha(remove)
                r += Color.red(add) - Color.red(remove)
                g += Color.green(add) - Color.green(remove)
                b += Color.blue(add) - Color.blue(remove)
            }
        }
    }
}
