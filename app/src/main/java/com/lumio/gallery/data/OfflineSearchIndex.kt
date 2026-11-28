package com.lumio.gallery.data

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.RectF
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.security.MessageDigest
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SearchRecord(val text: String = "", val hash: Long? = null, val exactHash: String = "")

object IndexUpdates {
    val revision = MutableStateFlow(0L)
    fun changed() = revision.update { it + 1 }
}

private class IndexDb(context: Context) : SQLiteOpenHelper(context, "lumio_search.db", null, 2) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE records (k TEXT PRIMARY KEY, uri TEXT NOT NULL, words TEXT NOT NULL, hash INTEGER, exact TEXT NOT NULL, smart INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX uri_idx ON records(uri)")
        createPeopleTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE records ADD COLUMN smart INTEGER NOT NULL DEFAULT 0")
            createPeopleTables(db)
        }
    }
}

class OfflineSearchIndex(private val context: Context) {
    private val prefs = context.getSharedPreferences("offline_search_v1", Context.MODE_PRIVATE)
    private val db = IndexDb(context.applicationContext)
    private fun key(item: MediaItem) = "v3:${item.uri}:${item.dateMs}:${item.size}:${item.modifiedSeconds}"

    fun snapshot(items: List<MediaItem>): Map<Long, SearchRecord> {
        val byKey = items.associateBy(::key)
        val result = HashMap<Long, SearchRecord>()
        db.readableDatabase.query("records", arrayOf("k", "words", "hash", "exact"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) byKey[c.getString(0)]?.let {
                result[it.id] = SearchRecord(c.getString(1), if (c.isNull(2)) null else c.getLong(2), c.getString(3))
            }
        }
        for (item in items) if (item.id !in result) legacy(item)?.let { result[item.id] = it }
        return result
    }

    internal fun pending(items: List<MediaItem>): List<MediaItem> {
        val finished = HashSet<String>()
        db.readableDatabase.rawQuery("SELECT k FROM records WHERE smart=1", null).use {
            while (it.moveToNext()) finished.add(it.getString(0))
        }
        return items.filter { key(it) !in finished }
    }

    private fun legacy(item: MediaItem): SearchRecord? = runCatching {
        prefs.getString("${item.uri}:${item.dateMs}:${item.size}", null)?.let { raw ->
            JSONObject(raw).let { SearchRecord(it.optString("text"), if (it.has("hash")) it.getLong("hash") else null) }
        }
    }.getOrNull()

    private fun cached(item: MediaItem): SearchRecord? = db.readableDatabase.query(
        "records", arrayOf("words", "hash", "exact"), "k=?", arrayOf(key(item)), null, null, null
    ).use { c ->
        if (c.moveToFirst()) SearchRecord(c.getString(0), if (c.isNull(1)) null else c.getLong(1), c.getString(2)) else null
    }

    internal suspend fun index(item: MediaItem, models: SmartModels) {
        val old = cached(item) ?: legacy(item)
        suspend fun checkCharging() { currentCoroutineContext().ensureActive(); if(!isCharging(context)) throw CancellationException("Charging stopped") }
        checkCharging()
        val words = mutableListOf(old?.text.orEmpty())
        var hash = old?.hash
        var exact = old?.exactHash.orEmpty()
        var faces = emptyList<IndexedFace>()
        if (!item.isVideo) {
            if (exact.isEmpty()) try {
                val digest = MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(item.uri)?.use { stream ->
                    val bytes = ByteArray(65536)
                    var chunks = 0
                    while (true) {
                        if (chunks++ % 16 == 0) checkCharging()
                        val read = stream.read(bytes); if (read < 0) break
                        digest.update(bytes, 0, read)
                    }
                    exact = digest.digest().joinToString("") { "%02x".format(it) }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            if (old == null) try {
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
            val currentKey = key(item)
            val previous = if (exact.isEmpty()) null else db.readableDatabase.rawQuery(
                "SELECT k FROM records WHERE uri=? AND exact=? AND smart=1 AND k!=? LIMIT 1",
                arrayOf(item.uri.toString(), exact, currentKey)
            ).use { if (it.moveToFirst()) it.getString(0) else null }
            if (previous != null) {
                checkCharging()
                if (stillAvailable(item)) {
                    db.writableDatabase.update("records", ContentValues().apply { put("k", currentKey) }, "k=?", arrayOf(previous))
                    IndexUpdates.changed()
                }
                return
            }
            val bitmap = runCatching { readBitmap(context, item.uri, 1500) }.getOrNull()
            if (bitmap != null) {
                try {
                    if (hash == null) hash = visualHash(bitmap)
                    checkCharging()
                    words.add(models.classify(bitmap))
                    checkCharging()
                    faces = models.faces(bitmap)
                    checkCharging()
                    val text = models.recognize(bitmap)
                    words.add(documentTerms(text))
                    words.add(text)
                } finally {
                    bitmap.recycle()
                }
            }
        }
        checkCharging()
        if (!stillAvailable(item)) return
        val k = key(item)
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            database.insertWithOnConflict("records", null, ContentValues().apply {
                put("k", k)
                put("uri", item.uri.toString())
                put("words", words.filter { it.isNotBlank() }.joinToString(" "))
                hash?.let { put("hash", it) }
                put("exact", exact)
                put("smart", 1)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            addFaces(database, k, faces)
            if (exact.isNotEmpty()) database.delete("records", "uri=? AND k!=?", arrayOf(item.uri.toString(), k))
            deleteEmptyPeople(database)
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        IndexUpdates.changed()
    }

    private fun stillAvailable(item: MediaItem): Boolean = runCatching {
        val columns = arrayOf(MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_MODIFIED)
        context.contentResolver.query(item.uri, columns, null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) == 0 && it.getLong(1) == item.modifiedSeconds
        } == true
    }.getOrDefault(false)

    fun people(items: List<MediaItem>): List<Person> {
        val byKey = items.associateBy(::key)
        val faces = linkedMapOf<Long, Pair<String, MutableList<PersonFace>>>()
        db.readableDatabase.rawQuery("""
            SELECT p.id, p.name, f.id, f.media_key, f.left_edge, f.top_edge, f.right_edge, f.bottom_edge
            FROM people p JOIN faces f ON p.id=f.person ORDER BY f.id DESC
        """.trimIndent(), null).use { rows ->
            while (rows.moveToNext()) {
                val item = byKey[rows.getString(3)] ?: continue
                val bounds = RectF(rows.getFloat(4), rows.getFloat(5), rows.getFloat(6), rows.getFloat(7))
                faces.getOrPut(rows.getLong(0)) { rows.getString(1) to mutableListOf() }.second.add(PersonFace(rows.getLong(2), item, bounds))
            }
        }
        return faces.map { (id, value) -> Person(id, value.first, value.second) }.sortedByDescending { it.faces.size }
    }

    fun namePerson(id: Long, name: String) {
        db.writableDatabase.update("people", ContentValues().apply { put("name", name.trim().take(100)) }, "id=?", arrayOf(id.toString()))
        IndexUpdates.changed()
    }

    fun reassignPerson(from: Long, to: Long?, face: Long?) {
        if (from == to) return
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            val person = to ?: newPerson(database)
            val where = if (face == null) "person=?" else "person=? AND id=?"
            val args = if (face == null) arrayOf(from.toString()) else arrayOf(from.toString(), face.toString())
            database.update("faces", ContentValues().apply { put("person", person) }, where, args)
            deleteEmptyPeople(database)
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        IndexUpdates.changed()
    }

    fun referenceHash(uri: Uri): Long {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(9, 8)
        }
        return try { visualHash(bitmap) } finally { bitmap.recycle() }
    }

    fun forget(items: List<MediaItem>) {
        val edit = prefs.edit()
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            for (item in items) {
                database.delete("records", "uri=?", arrayOf(item.uri.toString()))
                prefs.all.keys.filter { it.startsWith("${item.uri}:") }.forEach { edit.remove(it) }
            }
            deleteEmptyPeople(database)
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        edit.apply()
        IndexUpdates.changed()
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

private val searchDateFormats = listOf(Locale.ENGLISH, Locale("ar")).flatMap { locale ->
    listOf("EEEE", "MMMM", "MMM", "yyyy-MM-dd", "d/M/yyyy", "d MMMM yyyy")
        .map { DateTimeFormatter.ofPattern(it, locale) }
}

fun matchesSearch(item: MediaItem, record: SearchRecord?, query: String, favorite: Boolean): Boolean {
    if (query.isBlank()) return true
    val date = Instant.ofEpochMilli(item.dateMs).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = LocalDate.now()
    val text = buildString {
        append("${item.name} ${item.mime} ${item.bucketName} ${item.width}x${item.height} ${if (item.isVideo) "video" else "photo image picture"} ")
        if (item.mime == "image/jpeg") append("jpg jpeg ")
        if (favorite) append("favorite favourites ")
        if (date == today) append("today ")
        if (date == today.minusDays(1)) append("yesterday ")
        for (format in searchDateFormats) append(date.format(format)).append(' ')
        append(record?.text.orEmpty())
    }
    return containsSearchTerms(text, query)
}
