package com.lumio.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SearchRecord(val text: String = "", val hash: Long? = null)

class OfflineSearchIndex(private val context: Context) {
    private val prefs = context.getSharedPreferences("offline_search_v1", Context.MODE_PRIVATE)
    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS) }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private fun key(item: MediaItem) = "${item.uri}:${item.dateMs}:${item.size}"

    fun cached(item: MediaItem): SearchRecord? = try {
        prefs.getString(key(item), null)?.let { raw ->
            val j = JSONObject(raw)
            SearchRecord(j.optString("text"), if (j.has("hash")) j.getLong("hash") else null)
        }
    } catch (_: Exception) { null }

    suspend fun index(item: MediaItem): SearchRecord {
        cached(item)?.let { return it }
        val words = mutableListOf<String>()
        var hash: Long? = null
        if (!item.isVideo) {
            try {
                val uri = try { MediaStore.setRequireOriginal(item.uri) } catch (_: Exception) { item.uri }
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val exif = ExifInterface(input)
                    exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)?.let(words::add)
                    exif.getAttribute(ExifInterface.TAG_USER_COMMENT)?.let(words::add)
                    exif.latLong?.let { (lat, lon) ->
                        words.add("location gps موقع ${"%.3f".format(Locale.US, lat)},${"%.3f".format(Locale.US, lon)}")
                        if (lat in 28.5..30.2 && lon in 46.5..49.0) words.add("Kuwait الكويت")
                        if (lat in 29.25..29.43 && lon in 47.85..48.15) words.add("Kuwait City مدينة الكويت")
                    }
                }
            } catch (_: Exception) { /* location unavailable */ }
            val bitmap = try { context.contentResolver.loadThumbnail(item.uri, Size(1024, 1024), null) } catch (_: Exception) { null }
            if (bitmap != null) {
                try {
                    hash = visualHash(bitmap)
                    val image = InputImage.fromBitmap(bitmap, 0)
                    try { words.addAll(labeler.process(image).await().map { it.text }) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    try { words.add(recognizer.process(image).await().text) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { }
                } finally { /* tasks may still use bitmap after cancellation; let GC release it */ }
            }
        }
        val record = SearchRecord(words.joinToString(" "), hash)
        val json = JSONObject().put("text", record.text).apply { hash?.let { put("hash", it) } }
        prefs.edit().putString(key(item), json.toString()).apply()
        return record
    }

    fun referenceHash(uri: Uri): Long = visualHash(ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(9, 8)
    })

    fun close() { /* clients live for the ViewModel lifetime */ }
}

fun visualHash(bitmap: Bitmap): Long {
    val small = Bitmap.createScaledBitmap(bitmap, 9, 8, true)
    fun grey(x: Int, y: Int): Int { val c = small.getPixel(x, y); return ((c shr 16 and 255) * 299 + (c shr 8 and 255) * 587 + (c and 255) * 114) }
    var bits = 0L
    for (y in 0..7) for (x in 0..7) { bits = bits shl 1; if (grey(x, y) > grey(x + 1, y)) bits = bits or 1L }
    if (small !== bitmap) small.recycle()
    return bits
}

private val aliases = mapOf("صور" to "photo", "صورة" to "photo", "فيديو" to "video", "سيارة" to "car", "سيارات" to "car", "بحر" to "sea", "البحر" to "sea", "شاطئ" to "beach", "طعام" to "food", "اكل" to "food", "أكل" to "food", "قط" to "cat", "كلب" to "dog", "سماء" to "sky", "غروب" to "sunset", "شجرة" to "tree", "لقطة" to "screenshot", "اليوم" to "today", "أمس" to "yesterday", "امس" to "yesterday", "مفضلة" to "favorite")

fun matchesSearch(item: MediaItem, record: SearchRecord?, query: String, favorite: Boolean): Boolean {
    val date = Instant.ofEpochMilli(item.dateMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    val text = buildString {
        append("${item.name} ${item.mime} ${item.bucketName} ${item.width}x${item.height} ${if (item.isVideo) "video" else "photo image picture"} ")
        if (item.mime == "image/jpeg") append("jpg jpeg ")
        if (favorite) append("favorite favourites ")
        if (date == today) append("today ")
        if (date == today.minusDays(1)) append("yesterday ")
        for (locale in listOf(Locale.ENGLISH, Locale("ar"))) for (pattern in listOf("EEEE", "MMMM", "MMM", "yyyy-MM-dd", "d/M/yyyy", "d MMMM yyyy")) append(date.format(DateTimeFormatter.ofPattern(pattern, locale)) + " ")
        append(record?.text.orEmpty())
    }.lowercase(Locale.ROOT)
    return query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotBlank() && it !in listOf("في", "يوم", "on", "in", "of") }.all { token ->
        text.contains(token) || aliases[token]?.let(text::contains) == true
    }
}
