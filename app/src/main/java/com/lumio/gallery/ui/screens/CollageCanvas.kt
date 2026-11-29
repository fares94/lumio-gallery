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
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal enum class CollageLayout(val labelRes: Int, val columns: Int) {
    SPLIT(R.string.collage_layout_split, 2),
    FREEFORM(R.string.collage_layout_freeform, 1),
    ROWS(R.string.collage_layout_rows, 1),
    GRID_2(R.string.collage_layout_grid_2, 2),
    GRID_3(R.string.collage_layout_grid_3, 3),
    GRID_4(R.string.collage_layout_grid_4, 4)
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
    val panY: Float = 0f
)

internal data class CollageDraft(
    val photos: List<CollagePhoto>,
    val layout: CollageLayout = CollageLayout.GRID_2,
    val split: Float = .5f,
    val rowCuts: Map<Int, Float> = emptyMap(),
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
}

internal fun collagePhoto(id: Int, uri: Uri) = CollagePhoto(
    id, uri, x = .30f + (id % 3) * .20f, y = .28f + ((id / 3) % 3) * .22f
)

internal class CollageGeometry(val draft: CollageDraft, val width: Float, val height: Float) {
    val unit = minOf(width, height)
    val margin = draft.margin * unit
    val columns = minOf(draft.layout.columns, draft.photos.size.coerceAtLeast(1))
    val rows = ceil(draft.photos.size.toFloat() / columns).toInt().coerceAtLeast(1)
    val contentWidth = width - 2 * margin
    val contentHeight = height - 2 * margin

    fun dividerX() = margin + contentWidth * draft.split
    fun verticalHandleY() = (dividerY(0) + dividerY(1)) / 2
    fun dividerY(row: Int) = margin + contentHeight * (draft.rowCuts[row] ?: row.toFloat() / rows)

    fun tile(index: Int): RectF {
        val photo = draft.photos[index]
        if (draft.layout == CollageLayout.FREEFORM) {
            val half = unit * .22f * photo.size
            return RectF(photo.x * width - half, photo.y * height - half, photo.x * width + half, photo.y * height + half)
        }
        val row = index / columns
        val col = index % columns
        val perRow = minOf(columns, draft.photos.size - row * columns)
        val split = draft.layout == CollageLayout.SPLIT
        val left = if (split && col == 1) dividerX() else margin + contentWidth * col / perRow
        val right = if (split && col == 0 && perRow == 2) dividerX() else margin + contentWidth * (col + 1) / perRow
        val top = if (split) dividerY(row) else margin + contentHeight * row / rows
        val bottom = if (split) dividerY(row + 1) else margin + contentHeight * (row + 1) / rows
        val rect = RectF(left, top, right, bottom)
        val gap = minOf(draft.spacing * unit / 2, rect.width() / 3, rect.height() / 3)
        rect.inset(gap, gap)
        return rect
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
            canvas.drawRoundRect(tile, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()
    }
    if (selected != null && draft.layout == CollageLayout.SPLIT) {
        paint.color = accent
        val handle = geometry.unit / 72
        if (geometry.columns == 2) canvas.drawCircle(geometry.dividerX(), geometry.verticalHandleY(), handle, paint)
        for (row in 1 until geometry.rows) {
            canvas.drawCircle(geometry.width / 2, geometry.dividerY(row), handle, paint)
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
