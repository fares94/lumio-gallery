package com.lumio.gallery

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import com.lumio.gallery.data.MediaItem
import com.lumio.gallery.data.OfflineSearchIndex
import com.lumio.gallery.data.PrivateVault
import com.lumio.gallery.data.VaultAccess
import com.lumio.gallery.data.VaultInput
import com.lumio.gallery.data.VaultOutput
import com.lumio.gallery.data.aesKey
import com.lumio.gallery.data.encryptCipher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

class LocalStorageTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext

    private fun isolated(name: String): Context = object : ContextWrapper(target) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir(): File = File(baseContext.noBackupFilesDir, name).apply { mkdirs() }
        override fun getDatabasePath(name: String): File {
            val path = File(name)
            return if (path.isAbsolute) path else File(noBackupFilesDir, name)
        }
        override fun getSharedPreferences(name: String, mode: Int) =
            baseContext.getSharedPreferences("${noBackupFilesDir.name}_$name", mode)
        override fun deleteSharedPreferences(name: String) =
            baseContext.deleteSharedPreferences("${noBackupFilesDir.name}_$name")
    }

    @Test fun migratesThousandsOfRecordsAndRetainsPeopleAssignments() {
        val context = isolated("test-index")
        val items = (1L..4000L).map {
            MediaItem(it, Uri.parse("content://media/external/images/media/$it"), "$it.jpg", 10L, false,
                "image/jpeg", 1L, "Camera", 0, 100L, 30, 40, 20L)
        }
        val file = context.getDatabasePath("lumio_search.db")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { database ->
            database.execSQL("CREATE TABLE records(k TEXT PRIMARY KEY, uri TEXT NOT NULL, words TEXT NOT NULL, hash INTEGER, exact TEXT NOT NULL, smart INTEGER NOT NULL)")
            database.execSQL("CREATE INDEX uri_idx ON records(uri)")
            database.execSQL("CREATE TABLE people(id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
            database.execSQL("CREATE TABLE faces(id INTEGER PRIMARY KEY, media_key TEXT NOT NULL, person INTEGER NOT NULL, left_edge REAL, top_edge REAL, right_edge REAL, bottom_edge REAL, embedding BLOB NOT NULL, FOREIGN KEY(media_key) REFERENCES records(k) ON DELETE CASCADE ON UPDATE CASCADE, FOREIGN KEY(person) REFERENCES people(id))")
            database.beginTransaction()
            try {
                database.execSQL("INSERT INTO people VALUES (40, 'Fixture name')")
                for (item in items) {
                    val k = "v3:${item.uri}:${item.dateMs}:${item.size}:${item.modifiedSeconds}"
                    database.execSQL("INSERT INTO records VALUES (?, ?, 'fixture OCR text', 123, 'digest', 1)", arrayOf(k, item.uri.toString()))
                    if (item.id <= 600) database.execSQL(
                        "INSERT INTO faces VALUES (?, ?, 40, 0.1, 0.2, 0.8, 0.9, ?)",
                        arrayOf(item.id, k, ByteArray(512))
                    )
                }
                database.version = 2
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
        val previousOcr = File(context.noBackupFilesDir, "ocr_v1").apply { mkdirs() }
        File(previousOcr, "legacy-asset").writeText("fixture")
        val start = android.os.SystemClock.elapsedRealtime()
        OfflineSearchIndex(context).useIndex { index ->
            val records = index.snapshot(items)
            assertEquals(4000, records.size)
            assertTrue(records.values.all { it.text.isEmpty() && it.hash == 123L && it.exactHash == records[1L]!!.exactHash })
            val person = index.people(items).single()
            assertEquals(40L, person.id)
            assertEquals("Fixture name", person.name)
            assertEquals(600, person.faces.size)
            assertEquals(items.take(600), index.peoplePhotos(items))
            assertEquals(4000, index.pending(items).size)
        }
        val detected = items.last()
        val presenceKey = com.lumio.gallery.data.IndexEncryption(context).lookup(
            "item", "v3:${detected.uri}:${detected.dateMs}:${detected.size}:${detected.modifiedSeconds}"
        )
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { database ->
            database.execSQL("INSERT INTO person_presence(media_key) VALUES (?)", arrayOf(presenceKey))
        }
        OfflineSearchIndex(context).useIndex { index ->
            assertEquals(listOf(detected), index.peoplePhotos(listOf(detected)))
            assertTrue(index.people(listOf(detected)).isEmpty())
        }
        val moved = items.first().copy(bucketName = "Download", relativePath = "Download/")
        val updated = listOf(moved) + items.drop(1)
        OfflineSearchIndex(context).useIndex { index ->
            index.pruneOutsideScope(updated)
            assertEquals(599, index.people(updated).single().faces.size)
            assertEquals("Fixture name", index.people(updated).single().name)
            assertEquals(1, index.recordFailure(items[230]))
        }
        OfflineSearchIndex(context).useIndex { index ->
            assertEquals(2, index.recordFailure(items[230]))
            assertFalse(index.pending(updated).any { it.id == 231L || it.id == moved.id })
            assertEquals(3999, index.progress(updated).total)
            assertEquals(1, index.progress(updated).skipped)
            assertTrue(index.pending(listOf(items[230].copy(modifiedSeconds = 21L))).isNotEmpty())
        }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { database ->
            database.rawQuery("SELECT count(*) FROM records", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(4000, it.getInt(0))
            }
        }
        assertFalse(previousOcr.exists())
        val dbBytes = file.readBytes().decodeToString()
        assertFalse(dbBytes.contains("fixture OCR text"))
        assertFalse(dbBytes.contains("Fixture name"))
        assertFalse(dbBytes.contains("content://media/external"))
        println("4000-record encrypted index migration and read: ${android.os.SystemClock.elapsedRealtime() - start} ms")
    }

    @Test fun migratesLegacyVaultAndPersistsPinChange() {
        val context = isolated("test-vault")
        val dir = File(context.noBackupFilesDir, "private_vault").apply { mkdirs() }
        val meta = ByteArrayOutputStream().also {
            DataOutputStream(it).use { output -> output.writeUTF("fixture.jpg"); output.writeUTF("image/jpeg") }
        }.toByteArray()
        val key = checkNotNull(aesKey("lumio_private_v1"))
        for ((name, bytes) in listOf("test.meta" to meta, "test.data" to ByteArray(128_000) { 50 })) {
            val cipher = encryptCipher(key)
            File(dir, name).writeBytes(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(bytes))
        }
        val access = VaultAccess(context)
        access.unlock("72619483", create = true).use { vault ->
            assertEquals(0, vault.migrateLegacy())
            assertEquals("fixture.jpg", vault.list().single().name)
        }
        access.change("72619483", "51842071")
        assertTrue(runCatching { access.unlock("72619483", create = false) }.isFailure)
        assertPersistentVault()
    }

    @Test fun failedLegacyMigrationLeavesTheOriginalCiphertext() {
        val context = isolated("test-vault-failed")
        val dir = File(context.noBackupFilesDir, "private_vault").apply { mkdirs() }
        val key = checkNotNull(aesKey("lumio_private_v1"))
        val bytes = ByteArrayOutputStream().also {
            DataOutputStream(it).use { stream -> stream.writeUTF("broken.jpg"); stream.writeUTF("image/jpeg") }
        }.toByteArray()
        val cipher = encryptCipher(key)
        val meta = File(dir, "broken.meta").apply { writeBytes(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(bytes)) }
        val data = File(dir, "broken.data").apply { writeBytes(byteArrayOf(12, 1, 2)) }
        VaultAccess(context).unlock("72619483", create = true).use {
            assertEquals(1, it.migrateLegacy())
            assertTrue(it.list().isEmpty())
            assertTrue(meta.exists())
            assertArrayEquals(byteArrayOf(12, 1, 2), data.readBytes())
        }
    }

    @Test fun assertPersistentVault() {
        val context = isolated("test-vault")
        if (!PrivateVault.hasCurrentEntries(context) && InstrumentationRegistry.getArguments().getString("verifyReboot") != "yes") return
        VaultAccess(context).unlock("51842071", create = false).use { vault ->
            assertEquals("fixture.jpg", vault.list().single().name)
            assertFalse(PrivateVault.hasLegacyEntries(context))
        }
    }

    @Test fun vaultRejectsTruncatedCiphertext() {
        val secret = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        val output = ByteArrayOutputStream()
        VaultOutput(output, secret, "test.data").use { it.write(ByteArray(150_000) { 13 }) }
        val complete = output.toByteArray()
        assertEquals(150_000, VaultInput(DataInputStream(ByteArrayInputStream(complete)), secret, "test.data").use { it.readBytes().size })
        assertTrue(runCatching {
            VaultInput(DataInputStream(ByteArrayInputStream(complete.copyOf(complete.size - 5))), secret, "test.data")
                .use { it.readBytes() }
        }.isFailure)
    }

    private inline fun OfflineSearchIndex.useIndex(body: (OfflineSearchIndex) -> Unit) {
        try { body(this) } finally { close() }
    }
}
