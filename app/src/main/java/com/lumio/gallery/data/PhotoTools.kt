package com.lumio.gallery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextDirectionHeuristics
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AlignmentSpan
import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import java.io.OutputStream
import kotlin.math.roundToInt

data class InkStroke(val points: List<Pair<Float, Float>>, val color: Int, val width: Float, val erase: Boolean = false)
data class PhotoEdit(val rotation: Int = 0, val mirror: Boolean = false, val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f, val scale: Int = 100, val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f, val strokes: List<InkStroke> = emptyList(), val textOverlays: List<PhotoTextOverlay> = emptyList(), val blur: PhotoBlur = PhotoBlur(), val straighten: Float = 0f, val shapeOverlays: List<PhotoShapeOverlay> = emptyList())

internal fun PhotoEdit.resetAdjustments() = copy(brightness = 0f, contrast = 1f, saturation = 1f)

data class PhotoTextOverlay(
    override val id: Long, val text: String = "", val placement: PhotoTextPlacement = PhotoTextPlacement()
) : PhotoOverlay {
    override val transform get() = PhotoOverlayTransform(placement.x, placement.y, placement.size, placement.angle)
    override fun withTransform(value: PhotoOverlayTransform) = copy(
        placement = placement.copy(x = value.x, y = value.y, size = value.size, angle = value.angle)
    )
}

private fun <T : PhotoOverlay> List<T>.upsert(overlay: T): List<T> =
    if (any { it.id == overlay.id }) map { if (it.id == overlay.id) overlay else it } else this + overlay

internal fun PhotoEdit.putOverlay(overlay: PhotoOverlay): PhotoEdit = when (overlay) {
    is PhotoTextOverlay -> copy(textOverlays = textOverlays.upsert(overlay))
    is PhotoShapeOverlay -> copy(shapeOverlays = shapeOverlays.upsert(overlay))
}

internal fun PhotoEdit.overlayLayouts(width: Float, height: Float): List<Pair<PhotoOverlay, PhotoOverlayLayout>> {
    // Both tools allocate IDs from the same sequence. Replacements and transforms keep their original ID.
    val text = textOverlays.filter { it.text.isNotBlank() }
    val ordered = if (shapeOverlays.isEmpty()) text else (text + shapeOverlays).sortedBy { it.id }
    return ordered.map { overlay ->
        overlay to when (overlay) {
            is PhotoTextOverlay -> PhotoTextLayout(overlay.text, overlay.placement, width, height)
            is PhotoShapeOverlay -> PhotoShapeLayout(overlay, width, height, this)
        }
    }
}

data class PhotoTextPlacement(
    val x: Float = .5f,
    val y: Float = .8f,
    val size: Float = .07f,
    val foreground: Int = Color.WHITE,
    val background: Int = Color.TRANSPARENT,
    val angle: Float = 0f,
    val font: PhotoTextFont = PhotoTextFont.REGULAR,
    val alignment: PhotoTextAlignment = PhotoTextAlignment.CENTER
)

enum class PhotoTextFont(val label: String) {
    REGULAR("Regular"), BOLD("Bold"), SERIF("Serif"), ROUNDED("Rounded")
}

enum class PhotoTextAlignment(val label: String) { LEFT("Left"), CENTER("Center"), RIGHT("Right") }

internal const val MinimumPhotoTextSize = .015f
internal const val MaximumPhotoTextSize = .5f

internal class PhotoTextLayout(text: String, private val placement: PhotoTextPlacement, width: Float, height: Float) : PhotoOverlayLayout {
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = placement.foreground
        textSize = (minOf(width, height) * placement.size).coerceAtLeast(1f)
        typeface = when (placement.font) {
            PhotoTextFont.REGULAR -> Typeface.create("sans-serif", Typeface.NORMAL)
            PhotoTextFont.BOLD -> Typeface.create("sans-serif", Typeface.BOLD)
            PhotoTextFont.SERIF -> Typeface.SERIF
            PhotoTextFont.ROUNDED -> Typeface.create("casual", Typeface.NORMAL)
        }
    }
    private val padding = (textPaint.textSize * .2f).coerceAtLeast(1f).coerceAtMost(width / 4)
    private val lineWidth = ceil(Layout.getDesiredWidth(text, textPaint)).toInt()
        .coerceIn(1, (width - padding * 2).toInt().coerceAtLeast(1))
    private val alignedText = SpannableString(text).apply {
        if (placement.alignment != PhotoTextAlignment.CENTER) {
            var start = 0
            while (start < text.length) {
                val newline = text.indexOf('\n', start)
                val end = if (newline < 0) text.length else newline + 1
                val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, start, end - start)
                val left = placement.alignment == PhotoTextAlignment.LEFT
                val alignment = if (left != rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
                setSpan(AlignmentSpan.Standard(alignment), start, end, Spanned.SPAN_PARAGRAPH)
                start = end
            }
        }
    }
    private val textLayout = StaticLayout.Builder.obtain(alignedText, 0, alignedText.length, textPaint, lineWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR).setIncludePad(true).build()
    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = placement.background }
    val bounds: RectF

    init {
        val boxWidth = lineWidth + padding * 2
        val boxHeight = textLayout.height + padding * 2
        val left = (placement.x * width - boxWidth / 2).coerceIn(0f, (width - boxWidth).coerceAtLeast(0f))
        val top = (placement.y * height - boxHeight / 2).coerceIn(0f, (height - boxHeight).coerceAtLeast(0f))
        bounds = RectF(left, top, left + boxWidth, top + boxHeight)
    }

    override fun hit(x: Float, y: Float): Boolean {
        val point = floatArrayOf(x, y)
        Matrix().apply { setRotate(-placement.angle, bounds.centerX(), bounds.centerY()) }.mapPoints(point)
        return bounds.contains(point[0], point[1])
    }

    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.rotate(placement.angle, bounds.centerX(), bounds.centerY())
        canvas.drawRoundRect(bounds, padding, padding, background)
        canvas.translate(bounds.left + padding, bounds.top + padding)
        textLayout.draw(canvas)
        canvas.restore()
    }
}

fun readBitmap(context: Context, uri: Uri, maxSide: Int = 4096): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    val ratio = (maxSide.toFloat() / maxOf(info.size.width, info.size.height)).coerceAtMost(1f)
    decoder.setTargetSize((info.size.width * ratio).roundToInt().coerceAtLeast(1), (info.size.height * ratio).roundToInt().coerceAtLeast(1))
}

private class PhotoBitmapTransform(source: Bitmap, edit: PhotoEdit) {
    private val matrix = Matrix().apply {
        setRotate(edit.rotation.toFloat())
        if (edit.mirror) postScale(-1f, 1f)
    }
    private val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat()).also { matrix.mapRect(it) }
    private val fullWidth = bounds.width().roundToInt()
    private val fullHeight = bounds.height().roundToInt()
    private val x = (fullWidth * edit.left).toInt().coerceIn(0, fullWidth - 1)
    private val y = (fullHeight * edit.top).toInt().coerceIn(0, fullHeight - 1)
    private val cropWidth = (fullWidth * (edit.right - edit.left)).roundToInt().coerceIn(1, fullWidth - x)
    private val cropHeight = (fullHeight * (edit.bottom - edit.top)).roundToInt().coerceIn(1, fullHeight - y)
    val width = (cropWidth * edit.scale / 100).coerceAtLeast(1)
    val height = (cropHeight * edit.scale / 100).coerceAtLeast(1)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(edit.saturation)
            val c = edit.contrast
            val b = edit.brightness
            postConcat(ColorMatrix(floatArrayOf(c,0f,0f,0f,b, 0f,c,0f,0f,b, 0f,0f,c,0f,b, 0f,0f,0f,1f,0f)))
        })
    }

    init {
        matrix.postTranslate(-bounds.left, -bounds.top)
        if (edit.straighten != 0f) {
            val angle = Math.toRadians(edit.straighten.toDouble())
            val cosine = cos(angle)
            val sine = abs(sin(angle))
            // Inverse-rotate the output corners to find the zoom that keeps them inside the source.
            val aspect = fullWidth.toDouble() / fullHeight
            val zoom = (cosine + sine * maxOf(aspect, 1.0 / aspect)).toFloat()
            val centerX = fullWidth / 2f
            val centerY = fullHeight / 2f
            matrix.postRotate(edit.straighten, centerX, centerY)
            matrix.postScale(zoom, zoom, centerX, centerY)
        }
        matrix.postTranslate(-x.toFloat(), -y.toFloat())
        matrix.postScale(width.toFloat() / cropWidth, height.toFloat() / cropHeight)
    }

    fun draw(canvas: Canvas, source: Bitmap) = canvas.drawBitmap(source, matrix, paint)
}

internal fun renderPhotoBase(source: Bitmap, edit: PhotoEdit): Bitmap {
    val transform = PhotoBitmapTransform(source, edit)
    return Bitmap.createBitmap(transform.width, transform.height, Bitmap.Config.ARGB_8888).also {
        transform.draw(Canvas(it), source)
    }
}

fun renderPhoto(source: Bitmap, e: PhotoEdit, includeInk: Boolean = true): Bitmap {
    val transform = PhotoBitmapTransform(source, e)
    val out = Bitmap.createBitmap(transform.width, transform.height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(out)
        transform.draw(canvas, source)
        if (e.blur.hasEdits) applyPhotoBlur(out, e) { transform.draw(it, source) }
        if (includeInk && e.strokes.isNotEmpty()) {
            val ink = renderPhotoInk(out.width, out.height, e.strokes)
            try { canvas.drawBitmap(ink, 0f, 0f, null) } finally { ink.recycle() }
        }
        if (includeInk) e.overlayLayouts(out.width.toFloat(), out.height.toFloat()).forEach { (_, layout) ->
            layout.draw(canvas)
        }
        return out
    } catch (failure: Throwable) {
        out.recycle()
        throw failure
    }
}

internal fun renderPhotoInk(width: Int, height: Int, strokes: List<InkStroke>): Bitmap {
    val layer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val ink = Canvas(layer)
    for (stroke in strokes) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = stroke.color
            strokeWidth = stroke.width * minOf(width, height)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            if (stroke.erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        val path = Path()
        stroke.points.forEachIndexed { i, (x, y) ->
            if (i == 0) {
                path.moveTo(x * width, y * height)
                if (stroke.points.size == 1) path.lineTo(x * width + .01f, y * height)
            } else path.lineTo(x * width, y * height)
        }
        ink.drawPath(path, paint)
    }
    return layer
}

internal fun PhotoEdit.rotateClockwise(): PhotoEdit = transformGeometry(
    rotation = (rotation + if (mirror) 270 else 90) % 360,
    mirror = mirror,
    rotateText = true
) { x, y -> 1f - y to x }

internal fun PhotoEdit.flipHorizontally(): PhotoEdit =
    transformGeometry(rotation, !mirror, false) { x, y -> 1f - x to y }.copy(straighten = if (straighten == 0f) 0f else -straighten)

private fun PhotoEdit.transformGeometry(
    rotation: Int, mirror: Boolean, rotateText: Boolean,
    point: (Float, Float) -> Pair<Float, Float>
): PhotoEdit {
    val a = point(left, top)
    val b = point(right, bottom)
    return copy(
        rotation = rotation,
        mirror = mirror,
        left = minOf(a.first, b.first),
        top = minOf(a.second, b.second),
        right = maxOf(a.first, b.first),
        bottom = maxOf(a.second, b.second),
        strokes = strokes.map { stroke -> stroke.copy(points = stroke.points.map { (px, py) -> point(px, py) }) },
        blur = blur.copy(strokes = blur.strokes.map { stroke ->
            stroke.copy(points = stroke.points.map { (px, py) -> point(px, py) })
        }),
        textOverlays = textOverlays.map { overlay ->
            val placement = overlay.placement
            val (x, y) = point(placement.x, placement.y)
            overlay.copy(placement = placement.copy(x = x, y = y,
                angle = (if (rotateText) placement.angle + 90f else -placement.angle).mod(360f)))
        },
        shapeOverlays = shapeOverlays.map { shape ->
            val (x, y) = point(shape.transform.x, shape.transform.y)
            shape.copy(
                transform = shape.transform.copy(x = x, y = y,
                    angle = (if (rotateText) shape.transform.angle + 90f else -shape.transform.angle).mod(360f)),
                mirrored = if (rotateText) shape.mirrored else !shape.mirrored
            )
        }
    )
}

data class ImageFormat(val name: String, val extension: String, val mime: String, val compress: Bitmap.CompressFormat)
val imageFormats = listOf(ImageFormat("JPG / JPEG", "jpg", "image/jpeg", Bitmap.CompressFormat.JPEG), ImageFormat("PNG", "png", "image/png", Bitmap.CompressFormat.PNG), ImageFormat("WebP", "webp", "image/webp", Bitmap.CompressFormat.WEBP_LOSSY))

fun writeMedia(context: Context, name: String, mime: String, folder: String, writer: (OutputStream) -> Unit): Uri {
    val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
    val collection = when {
        mime.startsWith("image/") -> MediaStore.Images.Media.getContentUri(volume)
        mime.startsWith("video/") -> MediaStore.Video.Media.getContentUri(volume)
        else -> MediaStore.Downloads.getContentUri(volume)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(collection, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME,name); put(MediaStore.MediaColumns.MIME_TYPE,mime); put(MediaStore.MediaColumns.RELATIVE_PATH,folder); put(MediaStore.MediaColumns.IS_PENDING,1) }) ?: error("Could not create file")
    try {
        resolver.openOutputStream(uri)?.use(writer) ?: error("Could not open file")
        val published = resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        check(published == 1) { "Could not finish saving the file" }
        return uri
    } catch (e: Exception) { resolver.delete(uri,null,null); throw e }
}

fun savePhotoCopy(context: Context, bitmap: Bitmap, format: ImageFormat, quality: Int, baseName: String): Uri {
    val name = baseName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "_").ifBlank { "Lumio_${System.currentTimeMillis()}" }
    return writeMedia(context,"$name.${format.extension}",format.mime,"Pictures/Lumio") { if (!bitmap.compress(format.compress,quality,it)) error("Encoding failed") }
}
