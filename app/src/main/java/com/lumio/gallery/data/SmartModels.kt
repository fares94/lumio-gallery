package com.lumio.gallery.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlinx.coroutines.suspendCancellableCoroutine
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sqrt
import java.io.DataInputStream

internal data class IndexedFace(val bounds: RectF, val embedding: FloatArray)

internal class SmartModels(private val context: Context) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment().apply { runCatching { setTelemetry(false) } }
    private val classifier = lazy { session("objects.onnx") }
    private val detector = lazy { session("detect.onnx") }
    private val embedder = lazy { session("faces.onnx") }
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

    suspend fun classify(source: Bitmap, portrait: Boolean): String {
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
                visualDocument(source, portrait)?.let(words::add)
                words.distinct().joinToString(" ")
            }
        } finally {
            crop.recycle()
        }
    }

    suspend fun faces(source: Bitmap): List<IndexedFace> {
        val size = 640
        val scale = size.toFloat() / maxOf(source.width, source.height)
        val width = (source.width * scale).coerceAtLeast(1f)
        val height = (source.height * scale).coerceAtLeast(1f)
        val input = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val detections = try {
            Canvas(input).drawBitmap(source, null, RectF(0f, 0f, width, height), filtered)
            run(detector.value, input, bgr = true) { result -> detections(result, size, width, height) }
        } finally {
            input.recycle()
        }
        return detections.mapNotNull { face ->
            val matrix = faceAlignment(face.landmarks.map { it / scale }.toFloatArray()) ?: return@mapNotNull null
            val aligned = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
            try {
                Canvas(aligned).drawBitmap(source, matrix, filtered)
                val vector = run(embedder.value, aligned) { floats(it[0] as OnnxTensor) }
                val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
                if (norm > 0f && norm.isFinite()) {
                    val box = face.box
                    IndexedFace(
                        RectF(box.left / width, box.top / height, box.right / width, box.bottom / height),
                        FloatArray(vector.size) { vector[it] / norm }
                    )
                } else null
            } finally {
                aligned.recycle()
            }
        }
    }

    override fun close() {
        if (classifier.isInitialized()) classifier.value.close()
        if (detector.isInitialized()) detector.value.close()
        if (embedder.isInitialized()) embedder.value.close()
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

private data class FaceDetection(val box: RectF, val score: Float, val landmarks: FloatArray)

private fun detections(result: OrtSession.Result, size: Int, width: Float, height: Float): List<FaceDetection> {
    fun output(name: String) = floats(result.get(name).get() as OnnxTensor)
    val candidates = mutableListOf<FaceDetection>()
    for (stride in listOf(8, 16, 32)) {
        val cols = size / stride
        val classification = output("cls_$stride")
        val objects = output("obj_$stride")
        val boxes = output("bbox_$stride")
        val points = output("kps_$stride")
        for (i in classification.indices) {
            val confidence = sqrt(classification[i].coerceIn(0f, 1f) * objects[i].coerceIn(0f, 1f))
            if (confidence < 0.85f) continue
            val x = i % cols
            val y = i / cols
            val cx = (x + boxes[4 * i]) * stride
            val cy = (y + boxes[4 * i + 1]) * stride
            if (cx !in 0f..width || cy !in 0f..height) continue
            val halfWidth = exp(boxes[4 * i + 2]) * stride / 2
            val halfHeight = exp(boxes[4 * i + 3]) * stride / 2
            if (halfWidth < 8f || halfHeight < 8f) continue
            val box = RectF(
                (cx - halfWidth).coerceAtLeast(0f), (cy - halfHeight).coerceAtLeast(0f),
                (cx + halfWidth).coerceAtMost(width), (cy + halfHeight).coerceAtMost(height)
            )
            val landmarks = FloatArray(10) { j -> (points[i * 10 + j] + if (j % 2 == 0) x else y) * stride }
            candidates.add(FaceDetection(box, confidence, landmarks))
        }
    }
    val kept = mutableListOf<FaceDetection>()
    for (face in candidates.sortedByDescending { it.score }) {
        if (kept.none {
            val intersection = RectF()
            intersection.setIntersect(face.box, it.box) &&
                intersection.width() * intersection.height() / (face.box.width() * face.box.height() +
                    it.box.width() * it.box.height() - intersection.width() * intersection.height()) > 0.3f
        }) kept.add(face)
        if (kept.size == 24) break
    }
    return kept
}

private fun faceAlignment(points: FloatArray): Matrix? {
    val target = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)
    val xCenter = (0..4).sumOf { points[it * 2].toDouble() }.toFloat() / 5
    val yCenter = (0..4).sumOf { points[it * 2 + 1].toDouble() }.toFloat() / 5
    val tx = (0..4).sumOf { target[it * 2].toDouble() }.toFloat() / 5
    val ty = (0..4).sumOf { target[it * 2 + 1].toDouble() }.toFloat() / 5
    var energy = 0f
    var dot = 0f
    var cross = 0f
    for (i in 0..4) {
        val x = points[2 * i] - xCenter
        val y = points[2 * i + 1] - yCenter
        val u = target[2 * i] - tx
        val v = target[2 * i + 1] - ty
        energy += x * x + y * y
        dot += x * u + y * v
        cross += x * v - y * u
    }
    if (energy < 1f) return null
    val a = dot / energy
    val b = cross / energy
    if (!hypot(a, b).isFinite()) return null
    return Matrix().apply { setValues(floatArrayOf(a, -b, tx - a * xCenter + b * yCenter, b, a, ty - b * xCenter - a * yCenter, 0f, 0f, 1f)) }
}
