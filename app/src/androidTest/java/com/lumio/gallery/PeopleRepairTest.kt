package com.lumio.gallery

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import com.lumio.gallery.data.IndexEncryption
import com.lumio.gallery.data.IndexedFace
import com.lumio.gallery.data.PeopleMatcher
import com.lumio.gallery.data.createPeopleTables
import com.lumio.gallery.data.newPerson
import org.junit.Assert.*
import org.junit.Test

class PeopleRepairTest {
    private val encryption = IndexEncryption(InstrumentationRegistry.getInstrumentation().targetContext)
    private val face = IndexedFace(RectF(.1f, .1f, .4f, .4f), floatArrayOf(1f, 0f, 0f))

    private fun SQLiteDatabase.record(key: String, uri: String = key, exact: String = "") {
        execSQL("INSERT INTO records VALUES (?,?,?)", arrayOf(key, uri, exact))
    }

    private fun database(test: (SQLiteDatabase) -> Unit) {
        SQLiteDatabase.create(null).use { db ->
            db.setForeignKeyConstraintsEnabled(true)
            db.execSQL("CREATE TABLE records(k TEXT PRIMARY KEY, uri TEXT NOT NULL, exact TEXT NOT NULL)")
            createPeopleTables(db)
            db.execSQL("ALTER TABLE people ADD COLUMN reviewed INTEGER NOT NULL DEFAULT 0")
            test(db)
        }
    }

    private fun SQLiteDatabase.values(sql: String): List<Long> = rawQuery(sql, null).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
    }

    @Test fun repeatedPhotoAndMetadataRevisionKeepTheOriginalFaceAssignment() = database { db ->
        val matcher = PeopleMatcher(encryption)
        db.record("old", "photo", "hash")
        matcher.addFaces(db, "old", "photo", "hash", listOf(face, face))
        matcher.addFaces(db, "old", "photo", "hash", listOf(face))
        val id = db.values("SELECT id FROM faces").single()
        val person = db.values("SELECT person FROM faces").single()
        db.execSQL("UPDATE people SET reviewed=1")
        db.record("new", "photo", "hash")
        matcher.addFaces(db, "new", "photo", "hash", listOf(face))
        db.delete("records", "k=?", arrayOf("old"))
        assertEquals(listOf(id), db.values("SELECT id FROM faces WHERE media_key='new'"))
        assertEquals(listOf(person), db.values("SELECT person FROM faces"))
        assertEquals(listOf(1L), db.values("SELECT reviewed FROM people"))
    }

    @Test fun repairDeduplicatesRowsAndMergesOnlyUnreviewedGroups() = database { db ->
        val matcher = PeopleMatcher(encryption)
        db.record("one")
        matcher.addFaces(db, "one", "one", "", listOf(face))
        val original = db.values("SELECT person FROM faces").single()
        val duplicate = newPerson(db, encryption)
        val reviewed = newPerson(db, encryption)
        db.execSQL("UPDATE people SET reviewed=1 WHERE id=?", arrayOf(reviewed))
        for ((key, person) in listOf("two" to original, "three" to duplicate, "four" to duplicate,
            "five" to reviewed, "six" to reviewed)) {
            db.record(key)
            db.execSQL("""INSERT INTO faces(media_key, person, embedding)
                SELECT ?, ?, embedding FROM faces WHERE media_key='one' LIMIT 1""", arrayOf(key, person))
        }
        db.execSQL("""INSERT INTO faces(media_key, person, embedding)
            SELECT media_key, person, embedding FROM faces WHERE media_key='one'""")
        val different = ByteBuffer.allocate(28)
        for (coordinate in listOf(.1f, .1f, .4f, .4f, 0f, 1f, 0f)) different.putFloat(coordinate)
        db.update("faces", ContentValues().apply { put("embedding", encryption.encode("face", different.array())) },
            "person=?", arrayOf(reviewed.toString()))
        assertTrue(matcher.repair(db) {})
        assertEquals(listOf(1L), db.values("SELECT COUNT(*) FROM faces WHERE media_key='one'"))
        assertTrue(db.values("SELECT id FROM people").contains(reviewed))
        assertFalse(db.values("SELECT id FROM people").contains(duplicate))
        assertFalse(matcher.repair(db) {})
    }

    @Test fun replayedFaceCannotRequestNamingAgainAndDistinctPeopleRemain() = database { db ->
        val matcher = PeopleMatcher(encryption)
        val other = IndexedFace(RectF(.55f, .1f, .85f, .4f), floatArrayOf(0f, 1f, 0f))
        db.record("portrait")
        matcher.addFaces(db, "portrait", "portrait", "", listOf(face, other))
        val named = db.values("SELECT person FROM faces ORDER BY id").first()
        db.update("people", ContentValues().apply {
            put("name", encryption.encode("person", "Existing name".toByteArray()))
            put("reviewed", 1)
        }, "id=?", arrayOf(named.toString()))
        val replay = newPerson(db, encryption)
        db.execSQL("""INSERT INTO faces(media_key, person, embedding)
            SELECT media_key, ?, embedding FROM faces WHERE person=?""", arrayOf(replay, named))
        assertEquals(3, db.values("SELECT person FROM faces").size)
        assertTrue(matcher.repair(db) {})
        matcher.addFaces(db, "portrait", "portrait", "", listOf(face, other))
        assertEquals(2, db.values("SELECT person FROM faces").distinct().size)
        assertFalse(db.values("SELECT id FROM people").contains(replay))
        assertTrue(db.values("SELECT person FROM faces").contains(named))
        db.rawQuery("SELECT name FROM people WHERE id=?", arrayOf(named.toString())).use {
            assertTrue(it.moveToFirst())
            assertEquals("Existing name", encryption.decode("person", it.getBlob(0)).decodeToString())
        }
    }
}
