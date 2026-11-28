package com.lumio.gallery.data

import android.graphics.Bitmap

/**
 * Flags conservative candidates from geometry and contrast. No character recognition or
 * issuer identification is performed. Layout labels are explicitly candidate categories.
 */
internal fun visualDocument(source: Bitmap, portrait: Boolean): String? {
    val scale = 150f / maxOf(source.width, source.height)
    val width = (source.width * scale).toInt().coerceAtLeast(1)
    val height = (source.height * scale).toInt().coerceAtLeast(1)
    if (minOf(width, height) < 35) return null
    val image = Bitmap.createScaledBitmap(source, width, height, true)
    try {
        val pixels = IntArray(width * height)
        image.getPixels(pixels, 0, width, 0, 0, width, height)
        return visualLayout(pixels, width, height, portrait)
    } finally {
        if (image !== source) image.recycle()
    }
}

internal fun visualLayout(pixels: IntArray, width: Int, height: Int, portrait: Boolean): String? {
    fun red(color: Int) = color ushr 16 and 255
    fun green(color: Int) = color ushr 8 and 255
    fun blue(color: Int) = color and 255
    fun luminance(color: Int) = (red(color) * 3 + green(color) * 6 + blue(color)) / 10
    fun pale(color: Int): Boolean {
        val r = red(color)
        val g = green(color)
        val b = blue(color)
        return minOf(r, g, b) > 145 && maxOf(r, g, b) - minOf(r, g, b) < 48
    }
    val bright = BooleanArray(pixels.size) { pale(pixels[it]) }
    val rows = IntArray(height)
    val columns = IntArray(width)
    for (y in 0 until height) for (x in 0 until width) if (bright[y * width + x]) {
        rows[y]++
        columns[x]++
    }
    val top = rows.indexOfFirst { it >= width * 0.38 }
    val bottom = rows.indexOfLast { it >= width * 0.38 }
    val left = columns.indexOfFirst { it >= height * 0.38 }
    val right = columns.indexOfLast { it >= height * 0.38 }
    val w = right - left + 1
    val h = bottom - top + 1
    if (top < 0 || left < 0 || w < width * 0.60 || h < height * 0.60) return null
    if (rows.sum() < w * h * 0.48) return null
    val bands = mutableListOf<Pair<Int, Int>>()
    var bandStart = -1
    var span = 0
    for (y in top + h / 12 until bottom - 1) {
        var first = -1
        var last = -1
        var ink = 0
        for (x in left + w / 12..right - w / 12) {
            if (luminance(pixels[y * width + x]) >= 115) continue
            if (first < 0) first = x
            last = x
            ink++
        }
        val spread = if (ink >= w * 0.09 && ink <= w * 0.60) last - first else 0
        if (spread >= w * 0.42) {
            if (bandStart < 0) bandStart = y
            span = maxOf(span, spread)
        } else if (bandStart >= 0) {
            if (y - bandStart <= h * 0.12) bands.add(bandStart to span)
            bandStart = -1
            span = 0
        }
    }
    if (bands.size < 3) return null
    val ratio = w.toFloat() / h
    val lower = bands.filter { it.first >= top + h * 0.70 && it.second >= w * 0.60 }
    return when {
        portrait && ratio in 1.25f..1.75f && lower.size == 2 &&
            lower[1].first - lower[0].first <= h * 0.15 -> "document passport-like"
        portrait && ratio in 1.35f..1.90f && lower.size == 3 -> "document identity card candidate"
        else -> "document"
    }
}
