package com.lumio.gallery.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.exp
import kotlin.math.sqrt
import java.io.DataInputStream

internal data class IndexedFace(val bounds: RectF, val embedding: FloatArray)

internal class SmartModels(private val context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment().apply { runCatching { setTelemetry(false) } }
    private val classifier = lazy { session("objects.onnx") }
    private val detector = lazy { session("detect.onnx") }
    private val labels by lazy {
        context.assets.open("models/objects.txt").bufferedReader().useLines { lines ->
            lines.map { it.substringAfter(' ') }.toList()
        }
    }
    private val vehicleWeights by lazy {
        DataInputStream(context.assets.open("models/vehicle-color.bin").buffered()).use { stream ->
            buildMap {
                while (true) {
                    val id = stream.read()
                    if (id < 0) break
                    put(id * 256 + stream.readUnsignedByte(), ShortArray(1280) { stream.readShort() })
                }
            }
        }
    }

    private fun session(name: String): OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        val model = context.assets.open("models/$name").use { it.readBytes() }
        environment.createSession(model, options)
    }

    private suspend fun <T> run(
        session: OrtSession,
        image: Bitmap,
        bgr: Boolean = false,
        normalize: Boolean = false,
        read: (OrtSession.Result) -> T
    ): T {
        val area = image.width * image.height
        val pixels = IntArray(area)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val input = FloatArray(area * 3)
        val means = floatArrayOf(0.485f, 0.456f, 0.406f)
        val deviations = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (channel in 0..2) {
            val shift = 8 * (if (bgr) channel else 2 - channel)
            val offset = channel * area
            for (i in pixels.indices) {
                val value = (pixels[i] shr shift and 255).toFloat()
                input[offset + i] = if (normalize) (value / 255f - means[channel]) / deviations[channel] else value
            }
        }
        val shape = longArrayOf(1, 3, image.height.toLong(), image.width.toLong())
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
            val options = OrtSession.RunOptions()
            var closed = false
            try {
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation {
                        synchronized(options) {
                            if (!closed) runCatching { options.setTerminate(true) }
                            Unit
                        }
                    }
                    if (continuation.isActive) {
                        try {
                            val result = session.run(mapOf(session.inputNames.single() to tensor), options).use(read)
                            continuation.resume(result)
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            } finally {
                synchronized(options) {
                    closed = true
                    options.close()
                }
            }
        }
    }

    suspend fun classify(source: Bitmap): String {
        val center = minOf(source.width, source.height)
        val left = (source.width - center) / 2
        val top = (source.height - center) / 2
        val crop = Bitmap.createBitmap(224, 224, Bitmap.Config.ARGB_8888)
        try {
            Canvas(crop).drawBitmap(source, Rect(left, top, left + center, top + center), Rect(0, 0, 224, 224), filtered)
            return run(classifier.value, crop, normalize = true) { result ->
                val scores = floats(result[0] as OnnxTensor)
                val peak = scores.maxOrNull() ?: return@run ""
                val probabilities = scores.map { exp((it - peak).toDouble()) }
                val total = probabilities.sum()
                val classes = scores.indices.sortedByDescending { scores[it] }.take(4).filter { probabilities[it] / total >= 0.12 }
                val vehicle = classes.firstOrNull()?.takeIf { it in vehicleWeights }
                val accepted = if (vehicle == null) classes.filterNot { it in vehicleWeights }
                    else classes.filter { it == vehicle || it !in vehicleWeights }
                val words = accepted.flatMap { id -> objectTerms(id, labels[id]) }.toMutableList()
                if (vehicle != null) {
                    val activation = floats(result[1] as OnnxTensor)
                    localizedColor(crop, activation, vehicleWeights.getValue(vehicle))?.let(words::add)
                }
                words.distinct().joinToString(" ")
            }
        } finally {
            crop.recycle()
        }
    }

    suspend fun containsPerson(source: Bitmap): Boolean {
        val size = 640
        val scale = size.toFloat() / maxOf(source.width, source.height)
        val width = (source.width * scale).coerceAtLeast(1f)
        val height = (source.height * scale).coerceAtLeast(1f)
        val input = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(input).drawBitmap(source, null, RectF(0f, 0f, width, height), filtered)
            run(detector.value, input, bgr = true) { result -> detections(result, size, width, height) }
        } finally {
            input.recycle()
        }
    }

    override fun close() {
        if (classifier.isInitialized()) classifier.value.close()
        if (detector.isInitialized()) detector.value.close()
    }
}

private val filtered = Paint(Paint.FILTER_BITMAP_FLAG)

private fun floats(tensor: OnnxTensor): FloatArray = tensor.floatBuffer.let { buffer ->
    FloatArray(buffer.remaining()).also { buffer.get(it) }
}

private fun localizedColor(image: Bitmap, activation: FloatArray, weights: ShortArray): String? {
    val heat = FloatArray(49)
    for (channel in weights.indices) {
        val weight = weights[channel].toFloat()
        for (cell in heat.indices) heat[cell] += activation[channel * heat.size + cell] * weight
    }
    val low = heat.minOrNull() ?: return null
    val high = heat.maxOrNull() ?: return null
    if (high - low < 0.01f) return null
    val counts = mutableMapOf<String, Float>()
    val hsv = FloatArray(3)
    for (cell in heat.indices) {
        val relevance = (heat[cell] - low) / (high - low)
        if (relevance < 0.67f) continue
        val left = (cell % 7) * 32
        val top = (cell / 7) * 32
        for (y in top + 3 until top + 30 step 4) for (x in left + 3 until left + 30 step 4) {
            Color.colorToHSV(image.getPixel(x, y), hsv)
            val (hue, saturation, brightness) = hsv
            val color = when {
                brightness < 0.20f -> "black"
                saturation < 0.20f -> if (brightness > 0.73f) "white" else "gray"
                hue < 17 || hue >= 345 -> "red"
                hue < 44 -> if (brightness < 0.45f) "brown" else "orange"
                hue < 73 -> "yellow"
                hue < 164 -> "green"
                hue < 255 -> "blue"
                hue < 290 -> "purple"
                else -> "pink"
            }
            counts[color] = (counts[color] ?: 0f) + relevance
        }
    }
    val best = counts.maxByOrNull { it.value } ?: return null
    return best.key.takeIf { best.value >= counts.values.sum() * 0.33f }
}

private fun detections(result: OrtSession.Result, size: Int, width: Float, height: Float): Boolean {
    fun output(name: String) = floats(result.get(name).get() as OnnxTensor)
    for (stride in listOf(8, 16, 32)) {
        val columns = size / stride
        val classification = output("cls_$stride")
        val objects = output("obj_$stride")
        val boxes = output("bbox_$stride")
        for (i in classification.indices) {
            val confidence = sqrt(classification[i].coerceIn(0f, 1f) * objects[i].coerceIn(0f, 1f))
            if (confidence < 0.85f) continue
            val cx = (i % columns + boxes[4 * i]) * stride
            val cy = (i / columns + boxes[4 * i + 1]) * stride
            if (cx !in 0f..width || cy !in 0f..height) continue
            val halfWidth = exp(boxes[4 * i + 2]) * stride / 2
            val halfHeight = exp(boxes[4 * i + 3]) * stride / 2
            if (halfWidth >= 8f && halfHeight >= 8f) return true
        }
    }
    return false
}
