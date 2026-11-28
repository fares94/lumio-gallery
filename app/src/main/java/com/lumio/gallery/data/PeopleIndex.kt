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
private data class FaceSample(val uri: String, val vector: FloatArray)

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
                SELECT f.person, r.uri, MIN(f.id) id FROM faces f
                JOIN records r ON r.k = f.media_key GROUP BY f.person, r.uri
            ), ranked AS (
                SELECT *, ROW_NUMBER() OVER (PARTITION BY person ORDER BY id) n,
                    COUNT(*) OVER (PARTITION BY person) total FROM per_photo
            )
            SELECT ranked.person, ranked.uri, f.embedding FROM ranked JOIN faces f ON f.id = ranked.id
            WHERE n IN (1, total, (total+2)/3, (2*total+2)/3) ORDER BY ranked.id
        """.trimIndent(), null).use { rows ->
            while (rows.moveToNext()) {
                samples.getOrPut(rows.getLong(0), ::mutableListOf)
                    .add(FaceSample(rows.getString(1), decode(rows.getBlob(2)).embedding))
            }
        }
        vectors.clear()
        samples.forEach { (person, entries) -> vectors[person] = entries.map { it.vector }.toMutableList() }
        revision = edits
    }

    fun addFaces(db: SQLiteDatabase, key: String, uri: String, exact: String, faces: List<IndexedFace>) {
        // The record and its face rows are saved in the same transaction. Replaying it is a no-op.
        if (db.rawQuery("SELECT 1 FROM faces WHERE media_key=? LIMIT 1", arrayOf(key)).use { it.moveToFirst() }) return
        if (exact.isNotEmpty()) {
            val old = db.rawQuery("""
                SELECT r.k FROM records r WHERE r.uri=? AND r.exact=? AND r.k<>? AND
                    EXISTS (SELECT 1 FROM faces f WHERE f.media_key = r.k)
                ORDER BY r.rowid DESC LIMIT 1
            """.trimIndent(), arrayOf(uri, exact, key)).use { if (it.moveToFirst()) it.getString(0) else null }
            if (old != null) {
                db.update("faces", ContentValues().apply { put("media_key", key) }, "media_key=?", arrayOf(old))
                return
            }
        }
        if (faces.isEmpty()) return
        refreshSamples(db)
        val prior = mutableListOf<StoredFace>()
        db.rawQuery("""
            SELECT f.id, f.person, f.embedding FROM faces f JOIN records r ON r.k=f.media_key
            WHERE r.uri=? AND r.k<>? ORDER BY f.id
        """.trimIndent(), arrayOf(uri, key)).use { rows ->
            while (rows.moveToNext()) prior.add(StoredFace(rows.getLong(0), rows.getLong(1), decode(rows.getBlob(2))))
        }
        val distinct = mutableListOf<IndexedFace>()
        for (face in faces) if (distinct.none { sameDetection(it, face) }) distinct.add(face)

        val representatives = if (prior.isEmpty()) vectors else samples.mapValues { (_, entries) ->
            entries.filter { it.uri != uri }.map { it.vector }
        }
        val used = mutableSetOf<Long>()
        for (face in distinct) {
            val sameSpot = prior.filter { sameDetection(it.face, face) }
            val previous = sameSpot.firstOrNull()?.takeIf { first -> sameSpot.all { it.person == first.person } }
            val person = previous?.person
                ?: matchPerson(face.embedding, representatives, used, allowRepeatedIdentity = true)
                ?: newPerson(db, encryption)
            val values = ContentValues().apply {
                put("media_key", key)
                put("person", person)
                put("embedding", encode(face))
            }
            if (previous != null) {
                db.update("faces", values, "id=?", arrayOf(previous.id.toString()))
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
            if (examples.size > 4) examples.removeAt(1)
            vectors[person] = examples.map { it.vector }.toMutableList()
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
                WHERE f.media_key=? ORDER BY f.id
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
        refreshSamples(db)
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
        for (a in profiles.indices) {
            checkActive()
            for (b in a + 1 until profiles.size) {
                if (b % 128 == 0) checkActive()
                val left = profiles[a]
                val right = profiles[b]
                val score = if (left.size == 1 || right.size == 1) {
                    val sample = (if (left.size == 1) left else right).single()
                    val others = if (left.size == 1) right else left
                    secondStrongestMatch(sample, others).takeIf { it >= .89f } ?: continue
                } else groupMatchScore(left, right, scores = comparisons)
                if (score < .68f) continue
                rank(a, b, score)
                rank(b, a, score)
            }
        }
        for (a in rivals.indices) {
            val b = rivals[a]
            if (b <= a || rivals[b] != a || best[a] < .78f ||
                best[a] - runnerUp[a] < .07f || best[b] - runnerUp[b] < .07f) continue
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
            db.delete("people", "id=?", arrayOf(source.toString()))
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
