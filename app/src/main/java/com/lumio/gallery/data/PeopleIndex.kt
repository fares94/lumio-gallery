package com.lumio.gallery.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.nio.ByteBuffer

data class Person(val id: Long, val name: String, val faces: List<PersonFace>)
data class PersonFace(val id: Long, val item: MediaItem, val bounds: RectF)

internal fun createPeopleTables(db: SQLiteDatabase) {
    db.execSQL("CREATE TABLE people (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL DEFAULT '')")
    db.execSQL("""
        CREATE TABLE faces (
            id INTEGER PRIMARY KEY AUTOINCREMENT, media_key TEXT NOT NULL, person INTEGER NOT NULL,
            left_edge REAL NOT NULL, top_edge REAL NOT NULL, right_edge REAL NOT NULL, bottom_edge REAL NOT NULL,
            embedding BLOB NOT NULL, FOREIGN KEY (media_key) REFERENCES records(k) ON DELETE CASCADE ON UPDATE CASCADE,
            FOREIGN KEY (person) REFERENCES people(id)
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX face_media ON faces(media_key)")
    db.execSQL("CREATE INDEX face_person ON faces(person)")
}

internal fun addFaces(db: SQLiteDatabase, key: String, faces: List<IndexedFace>) {
    if (faces.isEmpty()) return
    val representatives = mutableListOf<Pair<Long, FloatArray>>()
    db.rawQuery("""
        SELECT person, embedding FROM faces
        WHERE id IN (SELECT MIN(id) FROM faces GROUP BY person)
    """.trimIndent(), null).use { rows ->
        while (rows.moveToNext()) {
            val buffer = ByteBuffer.wrap(rows.getBlob(1)).asFloatBuffer()
            representatives.add(rows.getLong(0) to FloatArray(buffer.remaining()).also { buffer.get(it) })
        }
    }
    val used = mutableSetOf<Long>()
    for (face in faces) {
        val vector = face.embedding
        var best = 0.48f
        var person: Long? = null
        for ((id, candidate) in representatives) {
            if (id in used || candidate.size != vector.size) continue
            var similarity = 0f
            for (i in vector.indices) similarity += candidate[i] * vector[i]
            if (similarity > best) {
                best = similarity
                person = id
            }
        }
        val id = person ?: newPerson(db)
        used.add(id)
        val encoded = ByteBuffer.allocate(vector.size * Float.SIZE_BYTES)
        encoded.asFloatBuffer().put(vector)
        db.insertOrThrow("faces", null, ContentValues().apply {
            put("media_key", key)
            put("person", id)
            put("left_edge", face.bounds.left)
            put("top_edge", face.bounds.top)
            put("right_edge", face.bounds.right)
            put("bottom_edge", face.bounds.bottom)
            put("embedding", encoded.array())
        })
    }
}

internal fun newPerson(db: SQLiteDatabase): Long =
    db.insertOrThrow("people", null, ContentValues().apply { put("name", "") })

internal fun deleteEmptyPeople(db: SQLiteDatabase) {
    db.execSQL("DELETE FROM people WHERE NOT EXISTS (SELECT 1 FROM faces WHERE faces.person = people.id)")
}
