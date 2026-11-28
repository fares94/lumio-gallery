package com.lumio.gallery.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import java.nio.ByteBuffer

data class PeopleSuggestion(
    val id: Long, val person: Long, val name: String, val face: PersonFace, val examples: List<PersonFace>
)

internal fun createFaceSuggestionTables(db: SQLiteDatabase) {
    db.execSQL("ALTER TABLE faces ADD COLUMN confirmed INTEGER NOT NULL DEFAULT 0")
    db.execSQL("""
        CREATE TABLE pending_faces (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            media_key TEXT NOT NULL REFERENCES records(k) ON UPDATE CASCADE ON DELETE CASCADE,
            embedding BLOB NOT NULL,
            resolved_face INTEGER REFERENCES faces(id) ON DELETE CASCADE
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX pending_face_media ON pending_faces(media_key)")
    db.execSQL("""
        CREATE TABLE face_suggestions (
            face INTEGER NOT NULL REFERENCES pending_faces(id) ON DELETE CASCADE,
            person INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            priority INTEGER NOT NULL,
            rejected INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(face, person)
        )
    """.trimIndent())
    db.execSQL("CREATE INDEX suggestion_person ON face_suggestions(person)")
    db.execSQL("CREATE TABLE people_merge_queue (person INTEGER PRIMARY KEY REFERENCES people(id) ON DELETE CASCADE)")
}

internal fun queuePersonMerge(db: SQLiteDatabase, person: Long) {
    db.execSQL("INSERT OR IGNORE INTO people_merge_queue(person) VALUES (?)", arrayOf(person))
}

internal class FaceSuggestions(private val encryption: IndexEncryption) {
    fun count(db: SQLiteDatabase, mediaKeys: Set<String>): Int = db.rawQuery("""
        SELECT DISTINCT f.id, f.media_key FROM face_suggestions s JOIN pending_faces f ON f.id=s.face
        WHERE f.resolved_face IS NULL AND s.rejected=0
    """.trimIndent(), null).use { rows ->
        var result = 0
        while (rows.moveToNext()) if (rows.getString(1) in mediaKeys) result++
        result
    }

    fun page(db: SQLiteDatabase, byKey: Map<String, MediaItem>, after: Long, limit: Int): List<PeopleSuggestion> = buildList {
        val examples = mutableMapOf<Long, List<PersonFace>>()
        db.rawQuery("""
            SELECT f.id, f.media_key, f.embedding, s.person, p.name FROM pending_faces f
            JOIN face_suggestions s ON s.face=f.id JOIN people p ON p.id=s.person
            WHERE f.resolved_face IS NULL AND f.id>? AND s.rejected=0 AND s.person=(
                SELECT person FROM face_suggestions WHERE face=f.id AND rejected=0 ORDER BY priority, person LIMIT 1
            ) ORDER BY f.id
        """.trimIndent(), arrayOf(after.toString())).use { rows ->
            while (size < limit && rows.moveToNext()) {
                val media = byKey[rows.getString(1)] ?: continue
                val person = rows.getLong(3)
                val representative = examples.getOrPut(person) {
                    buildList {
                        val seen = mutableSetOf<Long>()
                        db.rawQuery("""
                            SELECT id, media_key, embedding FROM faces WHERE person=? ORDER BY confirmed DESC, id DESC
                        """.trimIndent(), arrayOf(person.toString())).use { faces ->
                            while (size < 2 && faces.moveToNext()) {
                                val item = byKey[faces.getString(1)] ?: continue
                                if (seen.add(item.id)) add(personFace(faces.getLong(0), item, faces.getBlob(2)))
                            }
                        }
                    }
                }
                if (representative.isEmpty()) continue
                add(PeopleSuggestion(rows.getLong(0), person, encryption.decode("person", rows.getBlob(4)).decodeToString(),
                    personFace(rows.getLong(0), media, rows.getBlob(2)), representative))
            }
        }
    }

    private fun personFace(id: Long, item: MediaItem, embedding: ByteArray): PersonFace {
        val bytes = ByteBuffer.wrap(encryption.decode("face", embedding))
        return PersonFace(id, item, RectF(bytes.float, bytes.float, bytes.float, bytes.float))
    }

    fun answer(db: SQLiteDatabase, face: Long, person: Long, yes: Boolean): Boolean {
        val key = db.rawQuery("""
            SELECT f.media_key FROM pending_faces f JOIN face_suggestions s ON f.id=s.face
            WHERE f.id=? AND s.person=? AND f.resolved_face IS NULL AND s.rejected=0
        """.trimIndent(), arrayOf(face.toString(), person.toString())).use { rows ->
            if (rows.moveToFirst()) rows.getString(0) else return false
        }
        if (!yes) {
            db.execSQL("UPDATE face_suggestions SET rejected=1 WHERE face=? AND person=?", arrayOf(face, person))
            return true
        }
        val embedding = db.rawQuery("SELECT embedding FROM pending_faces WHERE id=?", arrayOf(face.toString())).use {
            check(it.moveToFirst())
            it.getBlob(0)
        }
        val assigned = db.insertOrThrow("faces", null, ContentValues().apply {
            put("media_key", key)
            put("person", person)
            put("embedding", embedding)
            put("confirmed", 1)
        })
        db.execSQL("UPDATE pending_faces SET resolved_face=? WHERE id=?", arrayOf(assigned, face))
        db.execSQL("UPDATE people SET reviewed=1 WHERE id=?", arrayOf(person))
        queuePersonMerge(db, person)
        return true
    }
}

internal fun moveFaceSuggestions(db: SQLiteDatabase, source: Long, target: Long) {
    db.execSQL("""
        INSERT INTO face_suggestions(face, person, priority, rejected)
        SELECT face, ?, priority, rejected FROM face_suggestions WHERE person=?
        ON CONFLICT(face, person) DO UPDATE SET
            rejected=MAX(face_suggestions.rejected, excluded.rejected),
            priority=MIN(face_suggestions.priority, excluded.priority)
    """.trimIndent(), arrayOf(target, source))
}
