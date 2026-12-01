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
import android.util.Base64
import java.io.File
import java.nio.ByteBuffer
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

private const val NO_HISTORICAL_FACES =
    "NOT EXISTS (SELECT 1 FROM faces WHERE media_key=records.k) AND " +
        "NOT EXISTS (SELECT 1 FROM pending_faces WHERE media_key=records.k)"

private class IndexDb(private val context: Context, private val encryption: IndexEncryption) : SQLiteOpenHelper(context, context.getDatabasePath("lumio_search.db").absolutePath, null, 7) {
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { it.moveToFirst() }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (db.isReadOnly) return
        compactIfNeeded(db)
    }

    fun compactAfterPruning(db: SQLiteDatabase) = compactIfNeeded(db)

    private fun compactIfNeeded(db: SQLiteDatabase) {
        synchronized(IndexDb::class.java) {
            val prefs = context.getSharedPreferences("lumio_index_cleanup", Context.MODE_PRIVATE)
            if (prefs.getBoolean("compacted", false)) return
            try {
                // Rebuild the encrypted database to remove remnants from former plaintext pages.
                db.execSQL("VACUUM")
                val checkpointed = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                    it.moveToFirst() && it.getInt(0) == 0
                }
                if (checkpointed) prefs.edit().putBoolean("compacted", true).apply()
            } catch (_: android.database.sqlite.SQLiteException) {
                // Leave the database intact and retry when it is next opened.
            }
        }
    }

    private fun createFailures(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE index_failures (uri TEXT PRIMARY KEY, version TEXT NOT NULL, count INTEGER NOT NULL)")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE records (k TEXT PRIMARY KEY, uri TEXT NOT NULL, words TEXT NOT NULL, hash INTEGER, exact TEXT NOT NULL, smart INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX uri_idx ON records(uri)")
        createPeopleTables(db)
        trackManualFaceEdits(db)
        createFaceSuggestionTables(db)
        createFailures(db)
        createPersonPresence(db)
    }

    private fun createPersonPresence(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE person_presence (
            media_key TEXT PRIMARY KEY REFERENCES records(k) ON DELETE CASCADE ON UPDATE CASCADE
        )""".trimIndent())
    }

    private fun trackManualFaceEdits(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE people ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE records ADD COLUMN smart INTEGER NOT NULL DEFAULT 0")
            createPeopleTables(db)
        }
        if (oldVersion < 3) migrateEncryptedIndex(db, encryption)
        if (oldVersion < 4) createFailures(db)
        if (oldVersion < 5) trackManualFaceEdits(db)
        if (oldVersion < 6) createFaceSuggestionTables(db)
        if (oldVersion < 7) createPersonPresence(db)
    }
}

class OfflineSearchIndex(private val context: Context) {
    private val encryption by lazy { IndexEncryption(context) }
    private val database = lazy { IndexDb(context.applicationContext, encryption) }
    private val db by database
    private val peopleMatcher by lazy { PeopleMatcher(encryption) }
    private val suggestions by lazy { FaceSuggestions(encryption) }
    private var workerBatch = false
    private val prefs by lazy {
        val old = context.getSharedPreferences("offline_search_v1", Context.MODE_PRIVATE)
        val secured = context.getSharedPreferences("lumio_legacy_index", Context.MODE_PRIVATE)
        synchronized(IndexUpdates) {
            if (old.all.isNotEmpty()) {
                val edit = secured.edit()
                for ((key, value) in old.all) {
                    val record = runCatching { JSONObject(value as String) }.getOrNull() ?: continue
                    if (!record.has("hash")) continue
                    edit.putString(encryption.lookup("legacy", key), Base64.encodeToString(
                        encryption.encode("hash", encodeLong(record.optLong("hash"))), Base64.NO_WRAP
                    ))
                }
                if (edit.commit()) context.deleteSharedPreferences("offline_search_v1")
            }
            File(context.noBackupFilesDir, "ocr_v1").takeIf(File::exists)?.deleteRecursively()
        }
        secured
    }

    private fun key(item: MediaItem) = encryption.lookup("item", "v3:${item.uri}:${item.dateMs}:${item.size}:${item.modifiedSeconds}")
    private fun uriKey(item: MediaItem) = encryption.lookup("uri", item.uri.toString())

    private fun readRecord(c: android.database.Cursor, offset: Int): SearchRecord {
        val words = c.getBlob(offset)
        val hash = if (c.isNull(offset + 1)) null else ByteBuffer.wrap(encryption.decode("hash", c.getBlob(offset + 1))).long
        return SearchRecord(if (words.isEmpty()) "" else encryption.decode("words", words).decodeToString(), hash, c.getString(offset + 2))
    }

    fun snapshot(items: List<MediaItem>): Map<Long, SearchRecord> {
        prefs
        val byKey = items.filter { it.isIndexable() }.associateBy(::key)
        val result = HashMap<Long, SearchRecord>()
        db.readableDatabase.query("records", arrayOf("k", "words", "hash", "exact"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) byKey[c.getString(0)]?.let {
                result[it.id] = readRecord(c, 1)
            }
        }
        for (item in byKey.values) if (item.id !in result) legacy(item)?.let { result[item.id] = it }
        return result
    }

    private fun failureVersion(item: MediaItem) = encryption.lookup("failure-version", "${item.size}:${item.modifiedSeconds}")
    private fun finishedKeys(): Set<String> = buildSet {
        db.readableDatabase.rawQuery("SELECT k FROM records WHERE smart=1", null).use {
            while (it.moveToNext()) add(it.getString(0))
        }
    }

    private fun skippedVersions(): Map<String, String> = buildMap {
        db.readableDatabase.rawQuery("SELECT uri, version FROM index_failures WHERE count >= $INDEX_FAILURE_LIMIT", null).use {
            while (it.moveToNext()) put(it.getString(0), it.getString(1))
        }
    }

    internal fun pending(items: List<MediaItem>): List<MediaItem> {
        val finished = finishedKeys()
        val skipped = skippedVersions()
        return items.filter { it.isIndexable() && key(it) !in finished && skipped[uriKey(it)] != failureVersion(it) }
    }

    internal fun progress(items: List<MediaItem>): IndexProgress {
        val finished = finishedKeys()
        val skipped = skippedVersions()
        var indexed = 0
        var blocked = 0
        var total = 0
        for (item in items) {
            if (!item.isIndexable()) continue
            total++
            if (key(item) in finished) indexed++
            else if (skipped[uriKey(item)] == failureVersion(item)) blocked++
        }
        return IndexProgress(indexed, total, blocked)
    }

    internal fun recordFailure(item: MediaItem): Int {
        val database = db.writableDatabase
        val uri = uriKey(item)
        val version = failureVersion(item)
        val previous = database.rawQuery(
            "SELECT count FROM index_failures WHERE uri=? AND version=?", arrayOf(uri, version)
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        val count = (previous + 1).coerceAtMost(INDEX_FAILURE_LIMIT)
        database.insertWithOnConflict("index_failures", null, ContentValues().apply {
            put("uri", uri); put("version", version); put("count", count)
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) }
        IndexUpdates.changed()
        return count
    }

    internal fun clearFailure(item: MediaItem) {
        db.writableDatabase.delete("index_failures", "uri=?", arrayOf(uriKey(item)))
    }

    internal fun pruneOutsideScope(items: List<MediaItem>) {
        val outsideItems = items.filterNot { it.isIndexable() }
        val database = db.writableDatabase
        val indexed = buildSet {
            database.rawQuery("SELECT uri FROM records WHERE $NO_HISTORICAL_FACES UNION SELECT uri FROM index_failures", null).use {
                while (it.moveToNext()) add(it.getString(0))
            }
        }
        val outside = outsideItems.map(::uriKey).filter(indexed::contains).distinct()
        val legacyEdit = prefs.edit()
        for (item in outsideItems) {
            legacyEdit.remove(encryption.lookup("legacy", "${item.uri}:${item.dateMs}:${item.size}"))
        }
        legacyEdit.apply()
        if (outside.isEmpty()) return
        database.beginTransaction()
        try {
            for (part in outside.chunked(200)) {
                val where = part.joinToString(",", "uri IN (", ")") { "?" }
                val args = part.toTypedArray()
                database.delete("records", "$where AND $NO_HISTORICAL_FACES", args)
                database.delete("index_failures", where, args)
            }
            check(context.getSharedPreferences("lumio_index_cleanup", Context.MODE_PRIVATE)
                .edit().putBoolean("compacted", false).commit())
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        faceEdits.incrementAndGet()
        IndexUpdates.changed()
        db.compactAfterPruning(database)
    }

    private fun legacy(item: MediaItem): SearchRecord? = prefs.getString(
        encryption.lookup("legacy", "${item.uri}:${item.dateMs}:${item.size}"), null
    )?.let { SearchRecord(hash = ByteBuffer.wrap(encryption.decode("hash", Base64.decode(it, Base64.NO_WRAP))).long) }

    private fun cached(item: MediaItem): Pair<SearchRecord, Int>? = db.readableDatabase.query(
        "records", arrayOf("words", "hash", "exact", "smart"), "k=?", arrayOf(key(item)), null, null, null
    ).use { c -> if (c.moveToFirst()) readRecord(c, 0) to c.getInt(3) else null }

    internal suspend fun index(item: MediaItem, models: SmartModels): Boolean {
        if (!item.isIndexable()) return false
        val cached = cached(item)
        if (cached?.second == 1) return true
        val old = cached?.first ?: legacy(item)
        val rebuildVisualOnly = cached?.second == 2
        suspend fun checkCharging() { currentCoroutineContext().ensureActive(); if(!isCharging(context)) throw CancellationException("Charging stopped") }
        checkCharging()
        val words = mutableListOf(old?.text.orEmpty())
        var hash = old?.hash
        var exact = old?.exactHash.orEmpty()
        var personPresent = false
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
                    exact = encryption.lookup("exact", digest.digest().joinToString("") { "%02x".format(it) })
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            if (cached == null || rebuildVisualOnly) try {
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
            val previous = if (exact.isEmpty() || cached != null) null else db.readableDatabase.rawQuery(
                "SELECT k, smart FROM records WHERE uri=? AND exact=? AND smart IN (1, 2) AND k!=? LIMIT 1",
                arrayOf(uriKey(item), exact, currentKey)
            ).use { if (it.moveToFirst()) it.getString(0) to it.getInt(1) else null }
            if (previous != null) {
                checkCharging()
                val database = db.writableDatabase
                database.beginTransaction()
                try {
                    if (!stillAvailable(item)) return false
                    database.update("records", ContentValues().apply { put("k", currentKey) }, "k=?", arrayOf(previous.first))
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
                if (previous.second == 2) return index(item, models)
                IndexUpdates.changed()
                return true
            }
            val bitmap = readBitmap(context, item.uri, 1500)
            try {
                if (hash == null) hash = visualHash(bitmap)
                checkCharging()
                personPresent = models.containsPerson(bitmap)
                checkCharging()
                words.add(models.classify(bitmap))
            } finally {
                bitmap.recycle()
            }
        }
        checkCharging()
        val k = key(item)
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            // Serialize with index removal after a media file enters the private album.
            if (!stillAvailable(item)) return false
            if (database.rawQuery("SELECT 1 FROM records WHERE k=? AND smart=1", arrayOf(k)).use { it.moveToFirst() }) return true
            val uri = uriKey(item)
            val values = ContentValues().apply {
                put("k", k)
                put("uri", uri)
                put("words", encryption.encode("words", words.filter { it.isNotBlank() }.joinToString(" ").toByteArray()))
                hash?.let { put("hash", encryption.encode("hash", encodeLong(it))) }
                put("exact", exact)
                put("smart", 1)
            }
            if (database.update("records", values, "k=?", arrayOf(k)) == 0) database.insertOrThrow("records", null, values)
            if (personPresent) database.execSQL("INSERT OR IGNORE INTO person_presence(media_key) VALUES (?)", arrayOf(k))
            if (exact.isNotEmpty()) database.delete("records", "uri=? AND k!=? AND " + NO_HISTORICAL_FACES, arrayOf(uri, k))
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        IndexUpdates.changed()
        return true
    }

    private fun stillAvailable(item: MediaItem): Boolean = runCatching {
        val columns = arrayOf(MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        context.contentResolver.query(item.uri, columns, null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) == 0 && it.getLong(1) == item.modifiedSeconds &&
                isIndexable(it.getString(2).orEmpty(), it.getString(3).orEmpty(), item.isVideo)
        } == true
    }.getOrDefault(false)

    internal suspend fun repairPeople() {
        workerBatch = true
        val settings = context.getSharedPreferences("lumio_index_cleanup", Context.MODE_PRIVATE)
        if (settings.getBoolean("faces_repaired_v2", false)) return
        val database = db.writableDatabase
        val coroutine = currentCoroutineContext()
        var lastBatteryCheck = 0L
        fun checkActive() {
            coroutine.ensureActive()
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBatteryCheck > 400) {
                if (!isCharging(context)) throw CancellationException("Charging stopped")
                lastBatteryCheck = now
            }
        }
        database.beginTransactionNonExclusive()
        val changed = try {
            val repaired = peopleMatcher.repair(database, ::checkActive)
            checkActive()
            database.setTransactionSuccessful()
            repaired
        } finally {
            database.endTransaction()
        }
        settings.edit().putBoolean("faces_repaired_v2", true).apply()
        if (changed) {
            faceEdits.incrementAndGet()
            IndexUpdates.changed()
        }
    }

    fun peoplePhotos(items: List<MediaItem>): List<MediaItem> {
        val detected = buildSet {
            db.readableDatabase.rawQuery(
                """SELECT media_key FROM person_presence
                   UNION SELECT media_key FROM faces
                   UNION SELECT media_key FROM pending_faces""",
                null
            ).use { rows -> while (rows.moveToNext()) add(rows.getString(0)) }
        }
        return items.filter { it.isIndexable() && key(it) in detected }
    }

    fun people(items: List<MediaItem>): List<Person> {
        val byKey = items.filter { it.isIndexable() }.associateBy(::key)
        val faces = linkedMapOf<Long, Pair<String, MutableList<PersonFace>>>()
        db.readableDatabase.rawQuery("""
            SELECT p.id, p.name, f.id, f.media_key, f.embedding
            FROM people p JOIN faces f ON p.id=f.person ORDER BY f.id DESC
        """.trimIndent(), null).use { rows ->
            while (rows.moveToNext()) {
                val item = byKey[rows.getString(3)] ?: continue
                val data = ByteBuffer.wrap(encryption.decode("face", rows.getBlob(4)))
                val bounds = RectF(data.float, data.float, data.float, data.float)
                faces.getOrPut(rows.getLong(0)) { encryption.decode("person", rows.getBlob(1)).decodeToString() to mutableListOf() }.second.add(PersonFace(rows.getLong(2), item, bounds))
            }
        }
        return faces.map { (id, value) -> Person(id, value.first, value.second) }.sortedByDescending { it.faces.size }
    }

    fun namePerson(id: Long, name: String) {
        db.writableDatabase.update("people", ContentValues().apply {
            put("name", encryption.encode("person", name.trim().take(100).toByteArray()))
            put("reviewed", 1)
        }, "id=?", arrayOf(id.toString()))
        IndexUpdates.changed()
    }

    fun reassignPerson(from: Long, to: Long?, face: Long?) {
        if (from == to) return
        val database = db.writableDatabase
        database.beginTransaction()
        try {
            val person = to ?: newPerson(database, encryption)
            database.update("people", ContentValues().apply { put("reviewed", 1) }, "id IN (?,?)",
                arrayOf(from.toString(), person.toString()))
            val where = if (face == null) "person=?" else "person=? AND id=?"
            val args = if (face == null) arrayOf(from.toString()) else arrayOf(from.toString(), face.toString())
            database.update("faces", ContentValues().apply { put("person", person); put("confirmed", 1) }, where, args)
            if (face == null) moveFaceSuggestions(database, from, person)
            deleteEmptyPeople(database)
            faceEdits.incrementAndGet()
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
                database.delete("records", "uri=?", arrayOf(uriKey(item)))
                database.delete("index_failures", "uri=?", arrayOf(uriKey(item)))
                edit.remove(encryption.lookup("legacy", "${item.uri}:${item.dateMs}:${item.size}"))
            }
            deleteEmptyPeople(database)
            faceEdits.incrementAndGet()
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
        edit.apply()
        IndexUpdates.changed()
    }
    private fun visiblePeopleMedia(items: List<MediaItem>) = items.filter { it.isIndexable() }.associateBy(::key)

    fun suggestionCount(items: List<MediaItem>): Int = suggestions.count(db.readableDatabase, visiblePeopleMedia(items).keys)

    fun peopleSuggestions(items: List<MediaItem>, after: Long): List<PeopleSuggestion> =
        suggestions.page(db.readableDatabase, visiblePeopleMedia(items), after, 10)

    fun answerSuggestion(face: Long, person: Long, yes: Boolean) {
        val database = db.writableDatabase
        database.beginTransaction()
        val changed = try {
            val answered = suggestions.answer(database, face, person, yes)
            database.setTransactionSuccessful()
            answered
        } finally {
            database.endTransaction()
        }
        if (changed) {
            faceEdits.incrementAndGet()
            IndexUpdates.changed()
        }
    }

    private fun finishPeopleBatch() {
        val power = context.getSystemService(android.os.PowerManager::class.java)
        fun canMerge() = isCharging(context) &&
            (power?.currentThermalStatus ?: 0) < android.os.PowerManager.THERMAL_STATUS_SEVERE
        if (!canMerge()) return
        val timer = context.getSharedPreferences("lumio_index_cleanup", Context.MODE_PRIVATE)
        val now = android.os.SystemClock.elapsedRealtime()
        val last = timer.getLong("people_merge_last", 0)
        if (now >= last && now - last < 5000) return
        val database = db.writableDatabase
        val seeds = buildSet {
            database.rawQuery("SELECT person FROM people_merge_queue ORDER BY person LIMIT 12", null).use {
                while (it.moveToNext()) add(it.getLong(0))
            }
        }
        if (seeds.isEmpty()) return
        database.beginTransactionNonExclusive()
        var lastPoll = now
        val changed = try {
            val merged = peopleMatcher.merge(database, seeds) {
                val tick = android.os.SystemClock.elapsedRealtime()
                if (tick - lastPoll >= 300) {
                    if (!canMerge()) throw CancellationException()
                    lastPoll = tick
                }
            }
            if (!canMerge()) return
            for (seed in seeds) database.delete("people_merge_queue", "person=?", arrayOf(seed.toString()))
            database.setTransactionSuccessful()
            merged
        } finally {
            database.endTransaction()
        }
        timer.edit().putLong("people_merge_last", now).apply()
        if (changed) {
            faceEdits.incrementAndGet()
            IndexUpdates.changed()
        }
    }

    fun close() {
        // The existing charging worker closes its index after each batch. Drain only affected groups here.
        if (workerBatch) runCatching { finishPeopleBatch() }
        if (database.isInitialized()) db.close()
    }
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
