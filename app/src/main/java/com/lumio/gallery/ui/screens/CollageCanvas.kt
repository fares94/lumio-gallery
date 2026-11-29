package com.lumio.gallery.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import androidx.core.content.FileProvider
import com.lumio.gallery.R
import com.lumio.gallery.data.ImageFormat
import com.lumio.gallery.data.readBitmap
import com.lumio.gallery.data.savePhotoCopy
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class CollageLayout(val labelRes: Int, val columns: Int, val photoCount: Int? = null) {
    SPLIT(R.string.collage_layout_split, 2),
    STACK_2(R.string.collage_layout_stack_2, 1, 2),
    COLS_3(R.string.collage_layout_cols_3, 3, 3),
    ROWS_3(R.string.collage_layout_rows_3, 1, 3),
    LARGE_LEFT(R.string.collage_layout_large_left, 2, 3),
    LARGE_TOP(R.string.collage_layout_large_top, 2, 3),
    GRID_2X2(R.string.collage_layout_grid_2x2, 2, 4),
    FREEFORM(R.string.collage_layout_freeform, 1),
    ROWS(R.string.collage_layout_rows, 1),
    GRID_2(R.string.collage_layout_grid_2, 2),
    GRID_3(R.string.collage_layout_grid_3, 3),
    GRID_4(R.string.collage_layout_grid_4, 4);

    fun fits(count: Int) = photoCount == null || photoCount == count
}

internal enum class CollageBackground { SOLID, IMAGE, BLUR, NONE }

internal data class CollagePhoto(
    val id: Int,
    val uri: Uri,
    val x: Float = .5f,
    val y: Float = .5f,
    val size: Float = 1f,
    val angle: Float = 0f,
    val zoom: Float = 1f,
    val panX: Float = 0f,
    val panY: Float = 0f,
    val sourceOrder: Int = id
)

internal data class CollageDraft(
    val photos: List<CollagePhoto>,
    val layout: CollageLayout = CollageLayout.GRID_2,
    val split: Float = .5f,
    val rowCuts: Map<Int, Float> = emptyMap(),
    val columnCuts: Map<Int, Float> = emptyMap(),
    val ratio: Float = 1f,
    val background: CollageBackground = CollageBackground.SOLID,
    val backgroundUri: Uri? = null,
    val backgroundColor: Int = Color.WHITE,
    val blur: Float = .4f,
    val borderColor: Int = Color.TRANSPARENT,
    val radius: Float = 0f,
    val spacing: Float = .015f,
    val margin: Float = .015f
) {
    val backgroundSource: Uri?
        get() = when (background) {
            CollageBackground.IMAGE -> backgroundUri
            CollageBackground.BLUR -> backgroundUri ?: photos.firstOrNull()?.uri
            else -> null
        }

    fun withPhotos(photos: List<CollagePhoto>) = copy(
        photos = photos, layout = layout.takeIf { it.fits(photos.size) } ?: CollageLayout.SPLIT,
        rowCuts = emptyMap(), columnCuts = emptyMap()
    )

    fun reorder(sources: List<CollagePhoto>) = copy(photos = photos.zip(sources) { slot, source ->
        slot.copy(uri = source.uri, zoom = source.zoom, panX = source.panX, panY = source.panY, sourceOrder = source.sourceOrder)
    })

    fun shufflePhotos(): CollageDraft {
        if (photos.size < 2) return this
        val shuffled = photos.shuffled()
        val order = if (shuffled == photos) photos.drop(1) + photos.first() else shuffled
        return preserveBackground(reorder(order))
    }

    fun resetLayout() = preserveBackground(
        copy(photos = photos.sortedBy { it.id }, split = .5f, rowCuts = emptyMap(), columnCuts = emptyMap())
            .reorder(photos.sortedBy { it.sourceOrder })
    )

    private fun preserveBackground(updated: CollageDraft): CollageDraft =
        if (background == CollageBackground.BLUR && updated.backgroundSource != backgroundSource)
            updated.copy(backgroundUri = backgroundSource)
        else updated
}

internal fun collagePhoto(id: Int, uri: Uri) = CollagePhoto(
    id, uri, x = .30f + (id % 3) * .20f, y = .28f + ((id / 3) % 3) * .22f
)

internal data class CollageDivider(
    val vertical: Boolean,
    val index: Int,
    val sections: Int,
    val start: Float = 0f,
    val end: Float = 1f,
    val grip: Float = (start + end) / 2f
) {
    val equalPosition get() = index.toFloat() / sections
}

internal fun snapCollageDivider(raw: Float, equal: Float, threshold: Float, snapped: Boolean): Float {
    val radius = if (snapped) threshold * 1.5f else threshold
    return if (abs(raw - equal) <= radius) equal else raw
}

internal class CollageGeometry(val draft: CollageDraft, val width: Float, val height: Float) {
    val isThreePhotoSplit = draft.layout == CollageLayout.SPLIT && draft.photos.size == 3
    val unit = minOf(width, height)
    val margin = draft.margin * unit
    val columns = minOf(draft.layout.columns, draft.photos.size.coerceAtLeast(1))
    val rows = ceil(draft.photos.size.toFloat() / columns).toInt().coerceAtLeast(1)
    val contentWidth = width - 2 * margin
    val contentHeight = height - 2 * margin

    fun dividerX() = margin + contentWidth * draft.split
    private fun dividerY(row: Int) = margin + contentHeight * cut(false, row, rows)

    private fun cut(vertical: Boolean, index: Int, sections: Int): Float {
        if (index == 0 || index == sections) return index.toFloat() / sections
        if (vertical && draft.layout == CollageLayout.SPLIT) return draft.split
        val cuts = if (vertical) draft.columnCuts else draft.rowCuts
        return cuts[index] ?: index.toFloat() / sections
    }

    fun fraction(divider: CollageDivider) = cut(divider.vertical, divider.index, divider.sections)
    fun span(vertical: Boolean) = if (vertical) contentWidth else contentHeight
    fun along(divider: CollageDivider, crossFraction: Float) = margin + span(!divider.vertical) * crossFraction
    fun position(divider: CollageDivider) = margin + span(divider.vertical) * fraction(divider)

    fun dividers(): List<CollageDivider> = when (draft.layout) {
        CollageLayout.SPLIT -> buildList {
            if (columns == 2) add(CollageDivider(true, 1, 2, end = cut(false, 1, rows)))
            for (row in 1 until rows) add(CollageDivider(false, row, rows))
        }
        CollageLayout.STACK_2 -> listOf(CollageDivider(false, 1, 2))
        CollageLayout.COLS_3 -> (1..2).map { CollageDivider(true, it, 3) }
        CollageLayout.ROWS_3 -> (1..2).map { CollageDivider(false, it, 3) }
        CollageLayout.LARGE_LEFT -> listOf(
            CollageDivider(true, 1, 2),
            CollageDivider(false, 1, 2, start = cut(true, 1, 2))
        )
        CollageLayout.LARGE_TOP -> listOf(
            CollageDivider(false, 1, 2),
            CollageDivider(true, 1, 2, start = cut(false, 1, 2))
        )
        CollageLayout.GRID_2X2 -> listOf(
            CollageDivider(true, 1, 2, grip = cut(false, 1, 2) / 2),
            CollageDivider(false, 1, 2, grip = cut(true, 1, 2) / 2)
        )
        else -> emptyList()
    }

    fun dividerAt(x: Float, y: Float, tolerance: Float): CollageDivider? =
        dividers().mapNotNull { divider ->
            val axis = if (divider.vertical) x else y
            val cross = if (divider.vertical) y else x
            val distance = abs(axis - position(divider))
            val gripDistance = abs(cross - along(divider, divider.grip))
            val start = along(divider, divider.start)
            val end = along(divider, divider.end)
            val withinSegment = cross >= start && (cross < end || divider.end == 1f && cross == end)
            val hitsFullSegment = draft.layout != CollageLayout.SPLIT || (isThreePhotoSplit && divider.vertical)
            val inRange = withinSegment && (hitsFullSegment || gripDistance <= tolerance)
            if (inRange && distance <= tolerance) divider to (distance + gripDistance * .01f) else null
        }.minByOrNull { it.second }?.first

    fun moveDivider(divider: CollageDivider, requested: Float): CollageDraft {
        val (vertical, index, sections) = divider
        val legacy = draft.layout == CollageLayout.SPLIT
        val minCell = if (legacy && !vertical) minOf(.035f, .35f / rows) else .15f
        var minimum = cut(vertical, index - 1, sections) + minCell
        var maximum = cut(vertical, index + 1, sections) - minCell
        if (sections > 2) {
            // Keep each equal-position target reachable without moving a neighboring divider.
            minimum = maxOf(minimum, (index - 1f) / sections + minCell)
            maximum = minOf(maximum, (index + 1f) / sections - minCell)
        }
        val value = requested.coerceIn(minimum, maximum)
        if (value == fraction(divider)) return draft
        if (legacy && vertical) return draft.copy(split = value)
        val cuts = if (vertical) draft.columnCuts else draft.rowCuts
        val updated = if (value == divider.equalPosition) cuts - index else cuts + (index to value)
        return if (vertical) draft.copy(columnCuts = updated) else draft.copy(rowCuts = updated)
    }

    fun tile(index: Int): RectF {
        val photo = draft.photos[index]
        if (draft.layout == CollageLayout.FREEFORM) {
            val half = unit * .22f * photo.size
            return RectF(photo.x * width - half, photo.y * height - half, photo.x * width + half, photo.y * height + half)
        }
        val rect = if (draft.layout.photoCount != null) adjustableTile(index) else existingTile(index)
        val gap = minOf(draft.spacing * unit / 2, rect.width() / 3, rect.height() / 3)
        rect.inset(gap, gap)
        return rect
    }

    private fun existingTile(index: Int): RectF {
        val row = index / columns
        val col = index % columns
        val perRow = minOf(columns, draft.photos.size - row * columns)
        val split = draft.layout == CollageLayout.SPLIT
        val top = if (split) dividerY(row) else margin + contentHeight * row / rows
        val bottom = if (split) dividerY(row + 1) else margin + contentHeight * (row + 1) / rows
        if (perRow == 1) return RectF(margin, top, margin + contentWidth, bottom)
        val left = if (split && col == 1) dividerX() else margin + contentWidth * col / perRow
        val right = if (split && col == 0) dividerX() else margin + contentWidth * (col + 1) / perRow
        return RectF(left, top, right, bottom)
    }

    private fun adjustableTile(index: Int): RectF {
        fun x(col: Int) = margin + contentWidth * cut(true, col, columns)
        fun y(row: Int) = margin + contentHeight * cut(false, row, rows)
        if (draft.layout == CollageLayout.LARGE_LEFT) {
            return if (index == 0) RectF(x(0), y(0), x(1), y(2))
                else RectF(x(1), y(index - 1), x(2), y(index))
        }
        if (draft.layout == CollageLayout.LARGE_TOP) {
            return if (index == 0) RectF(x(0), y(0), x(2), y(1))
                else RectF(x(index - 1), y(1), x(index), y(2))
        }
        val row = index / columns
        val col = index % columns
        return RectF(x(col), y(row), x(col + 1), y(row + 1))
    }

    fun hit(x: Float, y: Float): Int? = draft.photos.indices.reversed().firstOrNull { index ->
        val rect = tile(index)
        val angle = if (draft.layout == CollageLayout.FREEFORM) Math.toRadians(-draft.photos[index].angle.toDouble()) else 0.0
        val dx = x - rect.centerX()
        val dy = y - rect.centerY()
        rect.contains(
            rect.centerX() + (dx * cos(angle) - dy * sin(angle)).toFloat(),
            rect.centerY() + (dx * sin(angle) + dy * cos(angle)).toFloat()
        )
    }
}

private fun drawCrop(canvas: Canvas, bitmap: Bitmap, rect: RectF, paint: Paint, photo: CollagePhoto? = null) {
    val scale = maxOf(rect.width() / bitmap.width, rect.height() / bitmap.height) * (photo?.zoom ?: 1f)
    val extraX = (bitmap.width * scale - rect.width()).coerceAtLeast(0f)
    val extraY = (bitmap.height * scale - rect.height()).coerceAtLeast(0f)
    val left = rect.left - extraX / 2 + ((photo?.panX ?: 0f) * rect.width()).coerceIn(-extraX / 2, extraX / 2)
    val top = rect.top - extraY / 2 + ((photo?.panY ?: 0f) * rect.height()).coerceIn(-extraY / 2, extraY / 2)
    canvas.drawBitmap(bitmap, null, RectF(left, top, left + bitmap.width * scale, top + bitmap.height * scale), paint)
}

internal fun drawCollage(
    canvas: Canvas,
    geometry: CollageGeometry,
    background: Bitmap?,
    selected: Int? = null,
    accent: Int = Color.WHITE,
    showDividerHandles: Boolean = false,
    loadPhoto: (CollagePhoto, RectF, (Bitmap) -> Unit) -> Unit
) {
    val draft = geometry.draft
    val bounds = RectF(0f, 0f, geometry.width, geometry.height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.save()
    canvas.clipRect(bounds)
    if (draft.background == CollageBackground.SOLID) canvas.drawColor(draft.backgroundColor)
    background?.let { drawCrop(canvas, it, bounds, paint) }
    val content = RectF(bounds).apply { inset(geometry.margin, geometry.margin) }
    if (draft.borderColor != Color.TRANSPARENT && geometry.margin > 0f) {
        paint.color = draft.borderColor
        val frame = Path().apply {
            fillType = Path.FillType.EVEN_ODD
            addRect(bounds, Path.Direction.CW)
            addRect(content, Path.Direction.CW)
        }
        canvas.drawPath(frame, paint)
    }
    draft.photos.forEachIndexed { index, photo ->
        val tile = geometry.tile(index)
        canvas.save()
        canvas.clipRect(content)
        if (draft.layout == CollageLayout.FREEFORM) canvas.rotate(photo.angle, tile.centerX(), tile.centerY())
        val radius = minOf(draft.radius * geometry.unit, tile.width() / 2, tile.height() / 2)
        if (draft.borderColor != Color.TRANSPARENT) {
            val border = (draft.spacing * geometry.unit / 2).coerceAtLeast(geometry.unit / 500)
            paint.color = draft.borderColor
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = border * 2
            canvas.drawRoundRect(tile, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(tile, radius, radius, Path.Direction.CW) })
        loadPhoto(photo, tile) { bitmap -> drawCrop(canvas, bitmap, tile, paint, photo) }
        canvas.restore()
        if (selected == photo.id) {
            paint.color = accent
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = geometry.unit / 120
            if (geometry.isThreePhotoSplit) {
                canvas.save()
                canvas.clipRect(tile)
                canvas.drawRoundRect(tile, radius, radius, paint)
                canvas.restore()
            } else canvas.drawRoundRect(tile, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()
    }
    if (showDividerHandles) {
        val handle = if (geometry.isThreePhotoSplit) geometry.unit / 54 else geometry.unit / 72
        val dividers = geometry.dividers()
        // At the minimum top-row height the boundary grip must not cover the vertical grip.
        for (divider in if (geometry.isThreePhotoSplit) dividers.asReversed() else dividers) {
            val axis = geometry.position(divider)
            val cross = geometry.along(divider, divider.grip)
            val start = geometry.along(divider, divider.start)
            val end = geometry.along(divider, divider.end)
            canvas.save()
            if (divider.vertical) canvas.clipRect(0f, start, geometry.width, end)
            else canvas.clipRect(start, 0f, end, geometry.height)
            val x = if (divider.vertical) axis else cross
            val y = if (divider.vertical) cross else axis
            if (geometry.isThreePhotoSplit) {
                if (divider.vertical) {
                    paint.color = Color.BLACK
                    paint.strokeWidth = handle * .55f
                    canvas.drawLine(axis, start, axis, end, paint)
                    paint.color = Color.WHITE
                    paint.strokeWidth = handle * .24f
                    canvas.drawLine(axis, start, axis, end, paint)
                }
                paint.color = Color.BLACK
                canvas.drawCircle(x, y, handle * 1.35f, paint)
                paint.color = Color.WHITE
                canvas.drawCircle(x, y, handle * 1.17f, paint)
            }
            paint.color = accent
            canvas.drawCircle(x, y, handle, paint)
            canvas.restore()
        }
    }
    canvas.restore()
}

internal fun loadCollageBackground(context: Context, draft: CollageDraft, cap: Int): Bitmap? {
    val uri = draft.backgroundSource ?: return null
    if (draft.background != CollageBackground.BLUR || draft.blur == 0f) return readBitmap(context, uri, cap)
    val source = readBitmap(context, uri, minOf(cap, 512))
    try {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        val work = IntArray(pixels.size)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val radius = (draft.blur * minOf(width, height) / 12).roundToInt().coerceAtLeast(1)
        repeat(3) {
            blurLines(pixels, work, height, width, width, 1, radius)
            blurLines(work, pixels, width, height, 1, width, radius)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    } finally {
        source.recycle()
    }
}

private fun blurLines(src: IntArray, out: IntArray, lines: Int, length: Int, lineStep: Int, step: Int, radius: Int) {
    val count = radius * 2 + 1
    for (line in 0 until lines) {
        val start = line * lineStep
        var red = 0
        var green = 0
        var blue = 0
        for (offset in -radius..radius) {
            val color = src[start + offset.coerceIn(0, length - 1) * step]
            red += Color.red(color)
            green += Color.green(color)
            blue += Color.blue(color)
        }
        for (i in 0 until length) {
            out[start + i * step] = Color.rgb(red / count, green / count, blue / count)
            val add = src[start + (i + radius + 1).coerceAtMost(length - 1) * step]
            val remove = src[start + (i - radius).coerceAtLeast(0) * step]
            red += Color.red(add) - Color.red(remove)
            green += Color.green(add) - Color.green(remove)
            blue += Color.blue(add) - Color.blue(remove)
        }
    }
}

internal suspend fun exportCollage(context: Context, draft: CollageDraft, format: ImageFormat, share: Boolean): Uri {
    require(draft.photos.isNotEmpty())
    val width = (4096 * minOf(1f, draft.ratio)).roundToInt()
    val height = (4096 * minOf(1f, 1f / draft.ratio)).roundToInt()
    val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val cancellation = coroutineContext
    try {
        val background = loadCollageBackground(context, draft, 4096)
        try {
            val canvas = Canvas(output)
            if (format.mime == "image/jpeg") canvas.drawColor(Color.WHITE)
            drawCollage(canvas, CollageGeometry(draft, width.toFloat(), height.toFloat()), background) { photo, tile, draw ->
                cancellation.ensureActive()
                val cap = (2 * maxOf(tile.width(), tile.height()) * photo.zoom).roundToInt().coerceIn(256, 4096)
                val bitmap = readBitmap(context, photo.uri, cap)
                try { draw(bitmap) } finally { bitmap.recycle() }
            }
        } finally {
            background?.recycle()
        }
        cancellation.ensureActive()
        val quality = if (format.mime == "image/jpeg") 97 else 100
        if (!share) return savePhotoCopy(context, output, format, quality, "Lumio_Collage_${System.currentTimeMillis()}")
        val directory = File(context.cacheDir, "sanitized-share").apply { mkdirs() }
        val file = File.createTempFile("Lumio_Collage_", ".${format.extension}", directory)
        try {
            file.outputStream().use { check(output.compress(format.compress, quality, it)) { "Encoding failed" } }
            return FileProvider.getUriForFile(context, context.packageName + ".share", file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    } finally {
        output.recycle()
    }
}


internal fun canCreateCollage(items: List<com.lumio.gallery.data.MediaItem>): Boolean =
    items.size >= 2 && items.all { item ->
        !item.isVideo && (item.mime.lowercase() in collageImageTypes ||
            (item.mime.equals("image/avif", ignoreCase = true) && android.os.Build.VERSION.SDK_INT >= 31))
    }

private val collageImageTypes = setOf(
    "image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp", "image/x-ms-bmp",
    "image/heic", "image/heif", "image/x-icon", "image/vnd.microsoft.icon"
)
