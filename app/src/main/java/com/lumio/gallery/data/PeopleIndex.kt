package com.lumio.gallery.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

data class Person(val id: Long, val name: String, val faces: List<PersonFace>)
data class PersonFace(val id: Long, val item: MediaItem, val bounds: RectF)

internal fun createPeopleTables(db: SQLiteDatabase) {
    db.execSQL("CREATE TABLE people (id INTEGER PRIMARY KEY AUTOINCREMENT, name BLOB NOT NULL)")
    db.execSQL("""
        CREATE TABLE faces (
            id INTEGER PRIMARY KEY AUTOINCREMENT, media_key TEXT NOT NULL, person INTEGER NOT NULL,
            left_edge REAL NOT NULL DEFAULT 0, top_edge REAL NOT NULL DEFAULT 0,
            right_edge REAL NOT NULL DEFAULT 0, bottom_edge REAL NOT NULL DEFAULT 0,
            embedding BLOB NOT NULL, FOREIGN KEY (media_key) REFERENCES records(k) ON DELETE CASCADE ON UPDATE CASCADE,
            FOREIGN KEY (person) REFERENCES people(id)
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX face_media ON faces(media_key)")
    db.execSQL("CREATE INDEX face_person ON faces(person)")
}

internal val faceEdits = AtomicLong()

private data class StoredFace(val id: Long, val person: Long, val face: IndexedFace)
private data class FaceSample(val uri: String, val vector: FloatArray, val confirmed: Boolean = false)

private fun overlap(a: RectF, b: RectF): Float {
    val area = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f) *
        (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
    return if (area == 0f) 0f else area / (a.width() * a.height() + b.width() * b.height() - area)
}

private fun sameDetection(a: IndexedFace, b: IndexedFace) =
    overlap(a.bounds, b.bounds) >= .65f && faceSimilarity(a.embedding, b.embedding) >= .85f

internal class PeopleMatcher(private val encryption: IndexEncryption) {
    private val samples = mutableMapOf<Long, MutableList<FaceSample>>()
    private val vectors = mutableMapOf<Long, MutableList<FloatArray>>()
    private var revision = -1L

    private fun decode(bytes: ByteArray): IndexedFace {
        val buffer = ByteBuffer.wrap(encryption.decode("face", bytes))
        val bounds = RectF(buffer.float, buffer.float, buffer.float, buffer.float)
        val floats = buffer.asFloatBuffer()
        return IndexedFace(bounds, FloatArray(floats.remaining()).also { floats.get(it) })
    }

    private fun encode(face: IndexedFace): ByteArray {
        val b = face.bounds
        val bytes = ByteBuffer.allocate(16 + face.embedding.size * Float.SIZE_BYTES)
        bytes.putFloat(b.left).putFloat(b.top).putFloat(b.right).putFloat(b.bottom)
        bytes.asFloatBuffer().put(face.embedding)
        return encryption.encode("face", bytes.array())
    }

    private fun refreshSamples(db: SQLiteDatabase) {
        val edits = faceEdits.get()
        if (revision == edits) return
        samples.clear()
        db.rawQuery("""
            WITH per_photo AS (
                SELECT f.person, r.uri, COALESCE(MIN(CASE WHEN f.confirmed=1 THEN f.id END), MIN(f.id)) id,
                    MAX(f.confirmed) confirmed FROM faces f
                JOIN records r ON r.k = f.media_key GROUP BY f.person, r.uri
            ), ranked AS (
                SELECT *, ROW_NUMBER() OVER (PARTITION BY person ORDER BY id) n,
                    COUNT(*) OVER (PARTITION BY person) total,
                    ROW_NUMBER() OVER (PARTITION BY person ORDER BY confirmed DESC, id DESC) preferred FROM per_photo
            )
            SELECT ranked.person, ranked.uri, f.embedding, ranked.confirmed FROM ranked JOIN faces f ON f.id = ranked.id
            WHERE n IN (1, total, (total+2)/3, (2*total+2)/3) OR (ranked.confirmed=1 AND preferred<=2)
            ORDER BY ranked.confirmed DESC, ranked.id
        """.trimIndent(), null).use { rows ->
            while (rows.moveToNext()) {
                val person = samples.getOrPut(rows.getLong(0), ::mutableListOf)
                if (person.size < 4) person.add(FaceSample(rows.getString(1), decode(rows.getBlob(2)).embedding, rows.getInt(3) != 0))
            }
        }
        vectors.clear()
        samples.forEach { (person, entries) -> vectors[person] = entries.map { it.vector }.toMutableList() }
        revision = edits
    }

    fun addFaces(db: SQLiteDatabase, key: String, uri: String, exact: String, faces: List<IndexedFace>, matchBetweenPhotos: Boolean = true) {
        // The record and its face rows are saved in the same transaction. Replaying it is a no-op.
        if (db.rawQuery("SELECT 1 FROM faces WHERE media_key=? UNION ALL SELECT 1 FROM pending_faces WHERE media_key=? LIMIT 1",
                arrayOf(key, key)).use { it.moveToFirst() }) return
        if (exact.isNotEmpty()) {
            val old = db.rawQuery("""
                SELECT r.k FROM records r WHERE r.uri=? AND r.exact=? AND r.k<>? AND
                    (EXISTS (SELECT 1 FROM faces f WHERE f.media_key = r.k) OR
                        EXISTS (SELECT 1 FROM pending_faces f WHERE f.media_key = r.k))
                ORDER BY r.rowid DESC LIMIT 1
            """.trimIndent(), arrayOf(uri, exact, key)).use { if (it.moveToFirst()) it.getString(0) else null }
            if (old != null) {
                val media = ContentValues().apply { put("media_key", key) }
                db.update("faces", media, "media_key=?", arrayOf(old))
                db.update("pending_faces", media, "media_key=?", arrayOf(old))
                return
            }
        }
        if (faces.isEmpty()) return
        if (matchBetweenPhotos) refreshSamples(db)
        val prior = mutableListOf<StoredFace>()
        db.rawQuery("""
            SELECT f.id, f.person, f.embedding FROM faces f JOIN records r ON r.k=f.media_key
            WHERE r.uri=? AND r.k<>? ORDER BY f.id
        """.trimIndent(), arrayOf(uri, key)).use { rows ->
            while (rows.moveToNext()) prior.add(StoredFace(rows.getLong(0), rows.getLong(1), decode(rows.getBlob(2))))
        }
        val pending = mutableListOf<Pair<Long, IndexedFace>>()
        db.rawQuery("""
            SELECT f.id, f.embedding FROM pending_faces f JOIN records r ON r.k=f.media_key
            WHERE r.uri=? AND r.k<>? AND f.resolved_face IS NULL ORDER BY f.id
        """.trimIndent(), arrayOf(uri, key)).use { rows ->
            while (rows.moveToNext()) pending.add(rows.getLong(0) to decode(rows.getBlob(1)))
        }
        val distinct = mutableListOf<IndexedFace>()
        for (face in faces) if (distinct.none { sameDetection(it, face) }) distinct.add(face)

        val representatives = if (!matchBetweenPhotos) emptyMap() else if (prior.isEmpty()) vectors else samples.mapValues { (_, entries) ->
            entries.filter { it.uri != uri }.map { it.vector }
        }
        val used = mutableSetOf<Long>()
        for (face in distinct) {
            val sameSpot = prior.filter { sameDetection(it.face, face) }
            val previous = sameSpot.firstOrNull()?.takeIf { first -> sameSpot.all { it.person == first.person } }
            if (previous == null) {
                val held = pending.firstOrNull { sameDetection(it.second, face) }
                if (held != null) {
                    db.execSQL("UPDATE pending_faces SET media_key=? WHERE id=?", arrayOf(key, held.first))
                    pending.remove(held)
                    continue
                }
            }
            if (previous == null && !matchBetweenPhotos) {
                db.insertOrThrow("pending_faces", null, ContentValues().apply {
                    put("media_key", key)
                    put("embedding", encode(face))
                })
                continue
            }
            val decision = if (previous != null) FaceDecision(previous.person)
                else decideFaceMatch(face.embedding, representatives, used, allowRepeatedIdentity = true)
            if (decision.suggestions.isNotEmpty()) {
                val pendingId = db.insertOrThrow("pending_faces", null, ContentValues().apply {
                    put("media_key", key); put("embedding", encode(face))
                })
                decision.suggestions.forEachIndexed { rank, candidate ->
                    db.execSQL("INSERT INTO face_suggestions(face, person, priority) VALUES (?,?,?)",
                        arrayOf(pendingId, candidate, rank))
                }
                continue
            }
            val person = decision.person ?: newPerson(db, encryption)
            val values = ContentValues().apply {
                put("media_key", key)
                put("person", person)
                put("embedding", encode(face))
            }
            if (previous != null) {
                db.update("faces", values, "id=?", arrayOf(previous.id.toString()))
                db.execSQL("UPDATE pending_faces SET media_key=? WHERE resolved_face=?", arrayOf(key, previous.id))
                prior.removeAll { it.id == previous.id }
            } else {
                db.insertOrThrow("faces", null, values)
            }
            val examples = samples.getOrPut(person, ::mutableListOf)
            used.add(person)
            if (examples.none { it.uri == uri }) examples.add(FaceSample(uri, face.embedding))
        }
        for (person in used) {
            val examples = samples.getValue(person)
            if (examples.size > 4) {
                val outdated = examples.indices.drop(1).first { !examples[it].confirmed }
                examples.removeAt(outdated)
            }
            vectors[person] = examples.map { it.vector }.toMutableList()
            queuePersonMerge(db, person)
        }
    }

    fun repair(db: SQLiteDatabase, checkActive: () -> Unit): Boolean {
        var changed = false
        val repeatedKeys = buildList {
            db.rawQuery("SELECT media_key FROM faces GROUP BY media_key HAVING COUNT(*) > 1", null).use { rows ->
                while (rows.moveToNext()) { checkActive(); add(rows.getString(0)) }
            }
        }
        for (key in repeatedKeys) {
            checkActive()
            val existing = mutableListOf<Pair<StoredFace, Boolean>>()
            db.rawQuery("""
                SELECT f.id, f.person, f.embedding, p.reviewed, p.name
                FROM faces f JOIN people p ON p.id=f.person
                WHERE f.media_key=? ORDER BY f.confirmed DESC, f.id
            """.trimIndent(), arrayOf(key)).use { rows ->
                while (rows.moveToNext()) {
                    val face = StoredFace(rows.getLong(0), rows.getLong(1), decode(rows.getBlob(2)))
                    val protected = rows.getInt(3) != 0 || encryption.decode("person", rows.getBlob(4)).isNotEmpty()
                    existing.add(face to protected)
                }
            }
            val kept = mutableListOf<Pair<StoredFace, Boolean>>()
            for ((face, protected) in existing.sortedByDescending { it.second }) {
                val duplicate = kept.any { (prior, priorProtected) ->
                    if (face.person == prior.person) sameDetection(face.face, prior.face)
                    else !(protected && priorProtected) &&
                        overlap(face.face.bounds, prior.face.bounds) >= .78f &&
                        faceSimilarity(face.face.embedding, prior.face.embedding) >= .93f
                }
                if (duplicate) {
                    changed = db.delete("faces", "id=?", arrayOf(face.id.toString())) > 0 || changed
                } else kept.add(face to protected)
            }
        }
        if (changed) deleteEmptyPeople(db)
        revision = -1
        return merge(db, null, checkActive) || changed
    }

    fun merge(db: SQLiteDatabase, seeds: Set<Long>?, checkActive: () -> Unit): Boolean {
        refreshSamples(db)
        var changed = false
        val named = mutableSetOf<Long>()
        val reviewed = mutableSetOf<Long>()
        val candidates = buildList {
            db.rawQuery("SELECT id, name, reviewed FROM people ORDER BY id", null).use { rows ->
                while (rows.moveToNext()) {
                    checkActive()
                    val id = rows.getLong(0)
                    if (samples[id].isNullOrEmpty()) continue
                    if (encryption.decode("person", rows.getBlob(1)).isNotEmpty()) named.add(id)
                    if (rows.getInt(2) != 0) reviewed.add(id)
                    add(id)
                }
            }
        }
        fun protected(person: Long) = person in named || person in reviewed
        val profiles = candidates.map { id -> samples.getValue(id).map { it.vector } }
        val rivals = IntArray(candidates.size) { -1 }
        val best = FloatArray(candidates.size) { -1f }
        val runnerUp = FloatArray(candidates.size) { -1f }
        fun rank(a: Int, b: Int, score: Float) {
            if (score > best[a]) {
                runnerUp[a] = best[a]
                best[a] = score
                rivals[a] = b
            } else {
                runnerUp[a] = maxOf(runnerUp[a], score)
            }
        }
        val comparisons = FloatArray(16)
        fun compare(a: Int, b: Int): Float {
            val left = profiles[a]
            val right = profiles[b]
            return if (left.size == 1 || right.size == 1) {
                val sample = (if (left.size == 1) left else right).single()
                secondStrongestMatch(sample, if (left.size == 1) right else left).takeIf { it >= .89f } ?: -1f
            } else groupMatchScore(left, right, scores = comparisons)
        }
        val scanned = mutableSetOf<Int>()
        fun scan(a: Int) {
            if (!scanned.add(a)) return
            for (b in profiles.indices) {
                if (b % 128 == 0) checkActive()
                if (a == b) continue
                val score = compare(a, b)
                if (score >= .68f) rank(a, b, score)
            }
        }
        if (seeds == null) {
            for (a in profiles.indices) {
                checkActive()
                for (b in a + 1 until profiles.size) {
                    if (b % 128 == 0) checkActive()
                    val score = compare(a, b)
                    if (score < .68f) continue
                    rank(a, b, score)
                    rank(b, a, score)
                }
            }
        }
        val eligible = candidates.indices.filter { seeds == null || candidates[it] in seeds }
        val merged = mutableSetOf<Int>()
        for (a in eligible) {
            if (seeds != null) scan(a)
            val b = rivals[a]
            if (b < 0 || (seeds == null && b <= a) || a in merged || b in merged ||
                best[a] < .78f || best[a] - runnerUp[a] < .07f) continue
            if (seeds != null) scan(b)
            if (rivals[b] != a || best[b] - runnerUp[b] < .07f) continue
            checkActive()
            val first = candidates[a]
            val second = candidates[b]
            if (protected(first) && protected(second)) continue
            val target = when {
                protected(first) -> first
                protected(second) -> second
                profiles[b].size > profiles[a].size -> second
                else -> first
            }
            if (target in reviewed && target !in named) continue
            val source = if (target == first) second else first
            val sharePhoto = db.rawQuery("""
                SELECT 1 FROM faces a JOIN records ra ON a.media_key=ra.k
                JOIN records rb ON rb.uri=ra.uri JOIN faces b ON b.media_key=rb.k
                WHERE a.person=? AND b.person=? LIMIT 1
            """.trimIndent(), arrayOf(target.toString(), source.toString())).use { it.moveToFirst() }
            if (sharePhoto) continue
            db.update("faces", ContentValues().apply { put("person", target) }, "person=?", arrayOf(source.toString()))
            moveFaceSuggestions(db, source, target)
            db.delete("people", "id=?", arrayOf(source.toString()))
            merged.add(a)
            merged.add(b)
            changed = true
        }
        return changed
    }
}

internal fun newPerson(db: SQLiteDatabase, encryption: IndexEncryption): Long =
    db.insertOrThrow("people", null, ContentValues().apply { put("name", encryption.encode("person", byteArrayOf())) })

internal fun deleteEmptyPeople(db: SQLiteDatabase) {
    db.execSQL("DELETE FROM people WHERE NOT EXISTS (SELECT 1 FROM faces WHERE faces.person = people.id)")
}
