package com.lumio.gallery

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.graphics.RectF
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import com.lumio.gallery.data.FaceSuggestions
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.createFaceSuggestionTables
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
            createFaceSuggestionTables(db)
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

    @Test fun presenceOnlyKeepsSavedAssignmentsAndDoesNotLinkNewPhotos() = database { db ->
        val matcher = PeopleMatcher(encryption)
        db.record("saved", "original", "original-hash")
        matcher.addFaces(db, "saved", "original", "original-hash", listOf(face))
        val person = db.values("SELECT person FROM faces").single()
        db.update("people", ContentValues().apply {
            put("name", encryption.encode("person", "Saved name".toByteArray()))
            put("reviewed", 1)
        }, "id=?", arrayOf(person.toString()))

        db.record("another")
        matcher.addFaces(db, "another", "another", "", listOf(face), matchBetweenPhotos = false)
        db.record("updated", "original", "original-hash")
        matcher.addFaces(db, "updated", "original", "original-hash", listOf(face), matchBetweenPhotos = false)
        db.delete("records", "k=?", arrayOf("saved"))

        assertEquals(listOf(person), db.values("SELECT person FROM faces WHERE media_key='updated'"))
        assertEquals(listOf(1L), db.values("SELECT COUNT(*) FROM pending_faces WHERE media_key='another'"))
        assertEquals(listOf(person), db.values("SELECT id FROM people WHERE reviewed=1"))
        assertTrue(db.values("SELECT person FROM face_suggestions").isEmpty())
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

    @Test fun suggestionsRejectOnceAndConfirmationSurvivesReindexWithLockedAssignment() = database { db ->
        val matcher = PeopleMatcher(encryption)
        val review = FaceSuggestions(encryption)
        val other = IndexedFace(face.bounds, floatArrayOf(0f, 1f, 0f))
        db.record("first")
        matcher.addFaces(db, "first", "first", "", listOf(face))
        db.record("second")
        matcher.addFaces(db, "second", "second", "", listOf(other))
        val (first, second) = db.values("SELECT id FROM people ORDER BY id")
        db.update("people", ContentValues().apply { put("name", encryption.encode("person", "Hamed".toByteArray())) },
            "id=?", arrayOf(first.toString()))
        val medium = IndexedFace(face.bounds, floatArrayOf(.42f, .41f, .81f))
        db.record("maybe", "maybe", "digest")
        matcher.addFaces(db, "maybe", "maybe", "digest", listOf(medium))
        matcher.addFaces(db, "maybe", "maybe", "digest", listOf(medium))
        assertEquals(2, db.values("SELECT id FROM faces").size)
        val visible = listOf("first", "second", "maybe", "updated").mapIndexed { index, key ->
            key to MediaItem(index.toLong(), Uri.parse("content://media/images/$index"), "$key.jpg", 10L,
                false, "image/jpeg", 1L, "Camera", 0, 100L, 30, 40, 20L)
        }.toMap()
        val initial = review.page(db, visible, 0, 10).single()
        assertEquals("Hamed", initial.name)
        assertEquals(1, review.count(db, visible.keys))
        assertTrue(review.answer(db, initial.id, first, false))
        assertFalse(review.answer(db, initial.id, first, false))
        val remaining = review.page(db, visible, 0, 10).single()
        assertEquals(second, remaining.person)
        assertTrue(review.answer(db, remaining.id, second, true))
        assertEquals(0, review.count(db, visible.keys))
        assertEquals(listOf(1L), db.values("SELECT rejected FROM face_suggestions WHERE person=$first"))
        val locked = db.values("SELECT id FROM faces WHERE confirmed=1").single()
        db.record("updated", "maybe", "digest")
        PeopleMatcher(encryption).addFaces(db, "updated", "maybe", "digest", listOf(medium))
        db.delete("records", "k=?", arrayOf("maybe"))
        assertEquals(listOf(locked), db.values("SELECT id FROM faces WHERE media_key='updated' AND confirmed=1"))
        assertEquals(listOf(second), db.values("SELECT person FROM faces WHERE id=$locked"))
        assertEquals(listOf(1L), db.values("SELECT rejected FROM face_suggestions WHERE person=$first"))
        assertEquals(0, review.count(db, visible.keys))
    }

    @Test fun incrementalPassMergesNewDuplicateIntoNamedGroup() = database { db ->
        val matcher = PeopleMatcher(encryption)
        db.record("named")
        matcher.addFaces(db, "named", "named", "", listOf(face))
        val named = db.values("SELECT person FROM faces").single()
        db.update("people", ContentValues().apply {
            put("name", encryption.encode("person", "Hamed".toByteArray()))
            put("reviewed", 1)
        }, "id=?", arrayOf(named.toString()))
        db.record("example")
        matcher.addFaces(db, "example", "example", "", listOf(face))
        val duplicate = newPerson(db, encryption)
        db.record("new-photo")
        db.execSQL("""INSERT INTO faces(media_key, person, embedding)
            SELECT 'new-photo', ?, embedding FROM faces WHERE media_key='named'""", arrayOf(duplicate))
        assertTrue(PeopleMatcher(encryption).merge(db, setOf(duplicate)) {})
        assertEquals(listOf(named), db.values("SELECT id FROM people"))
        assertEquals(listOf(named), db.values("SELECT person FROM faces WHERE media_key='new-photo'"))
    }

}
