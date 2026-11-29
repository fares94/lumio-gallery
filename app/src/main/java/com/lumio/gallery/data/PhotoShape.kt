package com.lumio.gallery.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Region
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class PhotoOverlayTransform(val x: Float, val y: Float, val size: Float, val angle: Float = 0f)

sealed interface PhotoOverlay {
    val id: Long
    val transform: PhotoOverlayTransform
    fun withTransform(value: PhotoOverlayTransform): PhotoOverlay
}

enum class PhotoShape { STAR, CLOUD, SQUARE, ROUNDED_RECTANGLE, SPEECH_BUBBLE, CIRCLE }

data class PhotoShapeOverlay(
    override val id: Long,
    val shape: PhotoShape,
    override val transform: PhotoOverlayTransform = PhotoOverlayTransform(.5f, .5f, .28f),
    val fill: Int = Color.WHITE,
    val opacity: Float = 1f,
    val mirrored: Boolean = false
) : PhotoOverlay {
    override fun withTransform(value: PhotoOverlayTransform) = copy(transform = value)
}

internal interface PhotoOverlayLayout {
    fun hit(x: Float, y: Float): Boolean
    fun draw(canvas: Canvas)
}

private fun shapePath(shape: PhotoShape) = Path().apply {
    when (shape) {
        PhotoShape.STAR -> {
            repeat(10) { point ->
                val angle = (point / 5.0 - .5) * PI
                val radius = if (point % 2 == 0) .5 else .22
                val x = (cos(angle) * radius).toFloat()
                val y = (sin(angle) * radius).toFloat()
                if (point == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        PhotoShape.CLOUD -> {
            moveTo(-.29f, .28f)
            cubicTo(-.56f, .28f, -.57f, -.09f, -.32f, -.14f)
            cubicTo(-.27f, -.39f, .064f, -.48f, .19f, -.22f)
            cubicTo(.40f, -.27f, .49f, -.13f, .46f, -.03f)
            cubicTo(.59f, .10f, .46f, .28f, .27f, .28f)
            close()
        }
        PhotoShape.SQUARE -> addRect(-.5f, -.5f, .5f, .5f, Path.Direction.CW)
        PhotoShape.ROUNDED_RECTANGLE -> addRoundRect(-.5f, -.32f, .5f, .32f, .13f, .13f, Path.Direction.CW)
        PhotoShape.SPEECH_BUBBLE -> {
            moveTo(-.32f, -.38f)
            lineTo(.33f, -.38f)
            quadTo(.5f, -.38f, .5f, -.22f)
            lineTo(.5f, .12f)
            quadTo(.5f, .28f, .33f, .28f)
            lineTo(-.06f, .28f)
            lineTo(-.31f, .47f)
            lineTo(-.26f, .28f)
            lineTo(-.33f, .28f)
            quadTo(-.5f, .28f, -.5f, .12f)
            lineTo(-.5f, -.22f)
            quadTo(-.5f, -.38f, -.32f, -.38f)
            close()
        }
        PhotoShape.CIRCLE -> addCircle(0f, 0f, .5f, Path.Direction.CW)
    }
}

private const val HitResolution = 1024
private val paths = PhotoShape.entries.associateWith(::shapePath)
private val hitRegions by lazy {
    paths.mapValues { (_, path) ->
        val precise = Path(path).apply { transform(Matrix().apply { setScale(HitResolution.toFloat(), HitResolution.toFloat()) }) }
        Region().apply { setPath(precise, Region(-HitResolution, -HitResolution, HitResolution, HitResolution)) }
    }
}

internal class PhotoShapeLayout(
    private val shape: PhotoShapeOverlay, width: Float, height: Float, edit: PhotoEdit = PhotoEdit()
) : PhotoOverlayLayout {
    private val cropWidth = edit.right - edit.left
    private val cropHeight = edit.bottom - edit.top
    private val x = (shape.transform.x - edit.left) / cropWidth * width
    private val y = (shape.transform.y - edit.top) / cropHeight * height
    private val extent = (shape.transform.size * minOf(width / cropWidth, height / cropHeight)).coerceAtLeast(1f)
    private val mirror = if (shape.mirrored) -1f else 1f
    private val angle = shape.transform.angle
    private val path = paths.getValue(shape.shape)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = shape.fill
        alpha = (Color.alpha(shape.fill) * shape.opacity.coerceIn(0f, 1f)).roundToInt()
    }

    override fun hit(x: Float, y: Float): Boolean {
        val radians = Math.toRadians(angle.toDouble())
        val dx = x - this.x
        val dy = y - this.y
        val localX = (dx * cos(radians) + dy * sin(radians)) / extent * mirror
        val localY = (-dx * sin(radians) + dy * cos(radians)) / extent
        return hitRegions.getValue(shape.shape).contains((localX * HitResolution).roundToInt(), (localY * HitResolution).roundToInt())
    }

    override fun draw(canvas: Canvas) = drawPath(canvas, paint)

    fun drawSelection(canvas: Canvas, accent: Int) = drawPath(canvas, Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = (1.7f / extent).coerceAtMost(.12f)
    })

    private fun drawPath(canvas: Canvas, paint: Paint) {
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(angle)
        canvas.scale(extent * mirror, extent)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}
