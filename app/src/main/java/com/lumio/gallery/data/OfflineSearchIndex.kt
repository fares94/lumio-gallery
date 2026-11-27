package com.lumio.gallery.data

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import java.security.MessageDigest
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SearchRecord(val text: String = "", val hash: Long? = null, val exactHash: String = "")

object IndexUpdates { val revision = MutableStateFlow(0L) }
private class IndexDb(context: Context) : SQLiteOpenHelper(context,"lumio_search.db",null,1) {
    override fun onCreate(db:SQLiteDatabase) { db.execSQL("CREATE TABLE records (k TEXT PRIMARY KEY, uri TEXT NOT NULL, words TEXT NOT NULL, hash INTEGER, exact TEXT NOT NULL)");db.execSQL("CREATE INDEX uri_idx ON records(uri)") }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int) {}
}

class OfflineSearchIndex(private val context: Context) {
    private val prefs = context.getSharedPreferences("offline_search_v1", Context.MODE_PRIVATE)
    private val db = IndexDb(context.applicationContext)
    private val labeler by lazy { ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS) }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private fun key(item: MediaItem) = "v2:${item.uri}:${item.dateMs}:${item.size}:${item.modifiedSeconds}"
    fun snapshot(items: List<MediaItem>): Map<Long, SearchRecord> {
        val byKey = items.associateBy { key(it) };val result=HashMap<Long,SearchRecord>()
        db.readableDatabase.query("records",arrayOf("k","words","hash","exact"),null,null,null,null,null).use { c -> while(c.moveToNext()) byKey[c.getString(0)]?.let { result[it.id]=SearchRecord(c.getString(1),if(c.isNull(2))null else c.getLong(2),c.getString(3)) } }
        items.forEach { item -> if(item.id !in result) legacy(item)?.let { result[item.id]=it } }
        return result
    }

    private fun legacy(item:MediaItem):SearchRecord? = try { prefs.getString("${item.uri}:${item.dateMs}:${item.size}",null)?.let { raw -> JSONObject(raw).let { SearchRecord(it.optString("text"),if(it.has("hash"))it.getLong("hash") else null) } } }catch(_:Exception){null}

    fun cached(item: MediaItem): SearchRecord? = try {
        db.readableDatabase.query("records",arrayOf("words","hash","exact"),"k=?",arrayOf(key(item)),null,null,null).use { c -> if(c.moveToFirst()) SearchRecord(c.getString(0),if(c.isNull(1))null else c.getLong(1),c.getString(2)) else null }
    } catch (_: Exception) { null }

    suspend fun index(item: MediaItem): SearchRecord {
        cached(item)?.let { return it }
        suspend fun checkCharging() { currentCoroutineContext().ensureActive(); if(!isCharging(context)) throw CancellationException("Charging stopped") }
        checkCharging()
        val words = mutableListOf<String>()
        var hash: Long? = null
        var exact = ""
        if (!item.isVideo) {
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(item.uri)?.use { stream ->
                    val bytes = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!isCharging(context)) throw CancellationException("Charging stopped")
                        val read = stream.read(bytes); if (read < 0) break
                        digest.update(bytes, 0, read)
                    }
                    exact = digest.digest().joinToString("") { "%02x".format(it) }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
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
            checkCharging()
            val bitmap = try { context.contentResolver.loadThumbnail(item.uri, Size(1024, 1024), null) } catch (_: Exception) { null }
            if (bitmap != null) {
                try {
                    hash = visualHash(bitmap)
                    val image = InputImage.fromBitmap(bitmap, 0)
                    try { words.addAll(labeler.process(image).await().map { it.text }) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    checkCharging()
                    try { words.add(recognizer.process(image).await().text) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { }
                } finally { /* tasks may still use bitmap after cancellation; let GC release it */ }
            }
        }
        checkCharging()
        val record = SearchRecord(words.joinToString(" "), hash, exact)
        db.writableDatabase.insertWithOnConflict("records",null,ContentValues().apply { put("k",key(item));put("uri",item.uri.toString());put("words",record.text);hash?.let{put("hash",it)};put("exact",exact) },SQLiteDatabase.CONFLICT_REPLACE)
        IndexUpdates.revision.value = IndexUpdates.revision.value + 1
        return record
    }

    fun referenceHash(uri: Uri): Long = visualHash(ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSize(9, 8)
    })

    fun forget(items:List<MediaItem>) {
        val edit=prefs.edit();items.forEach { item -> db.writableDatabase.delete("records","uri=?",arrayOf(item.uri.toString()));prefs.all.keys.filter{it.startsWith("${item.uri}:")}.forEach{edit.remove(it)} };edit.apply();IndexUpdates.revision.value=IndexUpdates.revision.value+1
    }
    fun close() { db.close() }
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
