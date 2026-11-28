package com.lumio.gallery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import java.io.OutputStream
import kotlin.math.roundToInt

data class InkStroke(val points: List<Pair<Float, Float>>, val color: Int, val width: Float, val erase: Boolean = false)
data class PhotoEdit(val rotation: Int = 0, val mirror: Boolean = false, val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f, val scale: Int = 100, val brightness: Float = 0f, val contrast: Float = 1f, val saturation: Float = 1f, val strokes: List<InkStroke> = emptyList(), val text: String = "", val textPlacement: PhotoTextPlacement = PhotoTextPlacement())

data class PhotoTextPlacement(
    val x: Float = .5f,
    val y: Float = .8f,
    val size: Float = .07f,
    val foreground: Int = Color.WHITE,
    val background: Int = Color.TRANSPARENT
)

internal class PhotoTextLayout(text: String, placement: PhotoTextPlacement, width: Float, height: Float) {
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = placement.foreground
        textSize = (minOf(width, height) * placement.size).coerceAtLeast(1f)
    }
    private val padding = (textPaint.textSize * .2f).coerceAtLeast(1f).coerceAtMost(width / 4)
    private val lineWidth = ceil(Layout.getDesiredWidth(text, textPaint)).toInt()
        .coerceIn(1, (width - padding * 2).toInt().coerceAtLeast(1))
    private val textLayout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, lineWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
    private val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = placement.background }
    val bounds: RectF

    init {
        val boxWidth = lineWidth + padding * 2
        val boxHeight = textLayout.height + padding * 2
        val left = (placement.x * width - boxWidth / 2).coerceIn(0f, (width - boxWidth).coerceAtLeast(0f))
        val top = (placement.y * height - boxHeight / 2).coerceIn(0f, (height - boxHeight).coerceAtLeast(0f))
        bounds = RectF(left, top, left + boxWidth, top + boxHeight)
    }

    fun draw(canvas: Canvas) {
        canvas.drawRoundRect(bounds, padding, padding, background)
        canvas.save()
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

fun renderPhoto(source: Bitmap, e: PhotoEdit, includeInk: Boolean = true): Bitmap {
    val x = (source.width * e.left).toInt().coerceIn(0, source.width - 1)
    val y = (source.height * e.top).toInt().coerceIn(0, source.height - 1)
    val w = (source.width * (e.right-e.left)).toInt().coerceIn(1, source.width-x)
    val h = (source.height * (e.bottom-e.top)).toInt().coerceIn(1, source.height-y)
    val matrix = Matrix().apply { postScale(if (e.mirror) -1f else 1f, 1f); postRotate(e.rotation.toFloat()) }
    val cropped = Bitmap.createBitmap(source, x, y, w, h, matrix, true)
    val out = Bitmap.createBitmap((cropped.width * e.scale / 100).coerceAtLeast(1), (cropped.height * e.scale / 100).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    val colors = ColorMatrix().apply { setSaturation(e.saturation); postConcat(ColorMatrix(floatArrayOf(e.contrast,0f,0f,0f,e.brightness, 0f,e.contrast,0f,0f,e.brightness, 0f,0f,e.contrast,0f,e.brightness, 0f,0f,0f,1f,0f))) }
    val canvas = Canvas(out)
    canvas.drawBitmap(cropped, null, Rect(0,0,out.width,out.height), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(colors) })
    if (cropped !== source) cropped.recycle()
    if (includeInk && e.strokes.isNotEmpty()) {
        val layer = Bitmap.createBitmap(out.width,out.height,Bitmap.Config.ARGB_8888)
        val ink = Canvas(layer)
        e.strokes.forEach { stroke ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke.color; strokeWidth = stroke.width * minOf(out.width,out.height); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; if (stroke.erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
            val path = Path(); stroke.points.firstOrNull()?.let { (a,b) -> path.moveTo(a*out.width,b*out.height) }; stroke.points.drop(1).forEach { (a,b) -> path.lineTo(a*out.width,b*out.height) }
            ink.drawPath(path,p)
        }
        canvas.drawBitmap(layer,0f,0f,null); layer.recycle()
    }
    if (includeInk && e.text.isNotBlank()) {
        PhotoTextLayout(e.text, e.textPlacement, out.width.toFloat(), out.height.toFloat()).draw(canvas)
    }
    return out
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
