package com.lumio.gallery.data

import android.content.Context
import android.util.Base64

internal class IndexTags(context: Context) {
    private val encryption = IndexEncryption(context)
    private val prefs = context.getSharedPreferences("lumio_tags_encrypted", Context.MODE_PRIVATE)

    init {
        synchronized(migrationLock) {
            val legacy = context.getSharedPreferences("lumio_tags", Context.MODE_PRIVATE)
            if (legacy.all.isNotEmpty()) {
                val edit = prefs.edit()
                for ((uri, tag) in legacy.all) {
                    if (tag is String) {
                        val key = encryption.lookup("tag", uri)
                        if (!prefs.contains(key)) edit.putString(key, encode(tag))
                    }
                }
                check(edit.commit())
                check(context.deleteSharedPreferences("lumio_tags"))
            }
        }
    }

    private fun encode(tag: String) = Base64.encodeToString(
        encryption.encode("tag", tag.toByteArray()), Base64.NO_WRAP
    )

    fun snapshot(items: List<MediaItem>): Map<Long, String> = items.mapNotNull { item ->
        prefs.getString(encryption.lookup("tag", item.uri.toString()), null)?.let {
            item.id to encryption.decode("tag", Base64.decode(it, Base64.NO_WRAP)).decodeToString()
        }
    }.toMap()

    fun set(item: MediaItem, tag: String) {
        val key = encryption.lookup("tag", item.uri.toString())
        val edit = prefs.edit()
        if (tag.isBlank()) edit.remove(key) else edit.putString(key, encode(tag))
        check(edit.commit())
    }

    private companion object { val migrationLock = Any() }
}
