package com.lumio.gallery.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.nio.ByteBuffer

internal fun migrateEncryptedIndex(db: SQLiteDatabase, encryption: IndexEncryption) {
    migrateRows(db, "records", "k, uri, hash, exact, smart") { id, row ->
        val uri = row.getString(2)
        val key = encryption.lookup("item", row.getString(1))
        db.update("records", ContentValues().apply {
            put("k", key)
            put("uri", encryption.lookup("uri", uri))
            // The old text column mixed OCR and visual terms. Rebuild only the visual terms.
            put("words", byteArrayOf())
            if (!row.isNull(3)) put("hash", encryption.encode("hash", encodeLong(row.getLong(3))))
            val exact = row.getString(4)
            put("exact", if (exact.isEmpty()) exact else encryption.lookup("exact", exact))
            put("smart", if (row.getInt(5) == 1 && !uri.contains("/video/")) 2 else row.getInt(5))
        }, "rowid=?", arrayOf(id.toString()))
    }
    migrateRows(db, "people", "name") { id, row ->
        db.update("people", ContentValues().apply {
            put("name", encryption.encode("person", row.getString(1).toByteArray()))
        }, "id=?", arrayOf(id.toString()))
    }
    migrateRows(db, "faces", "left_edge, top_edge, right_edge, bottom_edge, embedding") { id, row ->
        val bounds = ByteBuffer.allocate(16).apply { for (i in 1..4) putFloat(row.getFloat(i)) }
        db.update("faces", ContentValues().apply {
            put("embedding", encryption.encode("face", bounds.array() + row.getBlob(5)))
            put("left_edge", 0); put("top_edge", 0); put("right_edge", 0); put("bottom_edge", 0)
        }, "id=?", arrayOf(id.toString()))
    }
}

private inline fun migrateRows(db: SQLiteDatabase, table: String, columns: String, transform: (Long, Cursor) -> Unit) {
    var after = 0L
    while (true) {
        var changed = false
        db.rawQuery("SELECT rowid, $columns FROM $table WHERE rowid > ? ORDER BY rowid LIMIT 256", arrayOf(after.toString())).use {
            while (it.moveToNext()) {
                after = it.getLong(0)
                transform(after, it)
                changed = true
            }
        }
        if (!changed) return
    }
}

internal fun encodeLong(value: Long): ByteArray = ByteBuffer.allocate(Long.SIZE_BYTES).putLong(value).array()
