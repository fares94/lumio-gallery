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

internal class PeopleMatcher(private val encryption: IndexEncryption) {
    private val samples = mutableMapOf<Long, MutableList<FloatArray>>()
    private var revision = -1L

    fun addFaces(db: SQLiteDatabase, key: String, faces: List<IndexedFace>) {
        if (faces.isEmpty()) return
        val edits = faceEdits.get()
        if (revision != edits) {
            samples.clear()
            db.rawQuery("""
                WITH ranked AS (
                    SELECT person, embedding, ROW_NUMBER() OVER (PARTITION BY person ORDER BY id) n,
                           COUNT(*) OVER (PARTITION BY person) total FROM faces
                )
                SELECT person, embedding FROM ranked
                WHERE n IN (1, total, (total+2)/3, (2*total+2)/3)
            """.trimIndent(), null).use { rows ->
                while (rows.moveToNext()) {
                    val buffer = ByteBuffer.wrap(encryption.decode("face", rows.getBlob(1)))
                    buffer.position(16)
                    val floats = buffer.asFloatBuffer()
                    samples.getOrPut(rows.getLong(0), ::mutableListOf).add(FloatArray(floats.remaining()).also { floats.get(it) })
                }
            }
            revision = edits
        }
        val used = mutableSetOf<Long>()
        for (face in faces) {
            val vector = face.embedding
            val person = matchPerson(vector, samples, used) ?: newPerson(db, encryption)
            val bounds = face.bounds
            val encoded = ByteBuffer.allocate(16 + vector.size * Float.SIZE_BYTES)
            encoded.putFloat(bounds.left).putFloat(bounds.top).putFloat(bounds.right).putFloat(bounds.bottom)
            encoded.asFloatBuffer().put(vector)
            db.insertOrThrow("faces", null, ContentValues().apply {
                put("media_key", key)
                put("person", person)
                put("left_edge", 0); put("top_edge", 0); put("right_edge", 0); put("bottom_edge", 0)
                put("embedding", encryption.encode("face", encoded.array()))
            })
            val examples = samples.getOrPut(person, ::mutableListOf)
            if (examples.size == 4) examples.removeAt(1)
            examples.add(vector)
            used.add(person)
        }
    }
}

internal fun newPerson(db: SQLiteDatabase, encryption: IndexEncryption): Long =
    db.insertOrThrow("people", null, ContentValues().apply { put("name", encryption.encode("person", byteArrayOf())) })

internal fun deleteEmptyPeople(db: SQLiteDatabase) {
    db.execSQL("DELETE FROM people WHERE NOT EXISTS (SELECT 1 FROM faces WHERE faces.person = people.id)")
}
