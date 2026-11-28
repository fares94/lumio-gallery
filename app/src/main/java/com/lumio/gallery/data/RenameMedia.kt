package com.lumio.gallery.data

import android.content.ContentResolver
import android.content.ContentValues
import android.provider.MediaStore
import java.util.Locale

private val names = MediaStore.MediaColumns.DISPLAY_NAME

fun renameMedia(resolver: ContentResolver, item: MediaItem, requestedBase: String) {
    val base = requestedBase.trim()
    require(base.isNotEmpty() && !base.startsWith('.') &&
        base.none { it in "/\\:*?\"<>|" || it.isISOControl() }) { "Enter a valid file name" }

    val columns = arrayOf(names, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME)
    val (original, path, volume) = resolver.query(item.uri, columns, null, null, null)?.use {
        check(it.moveToFirst()) { "File is no longer available" }
        Triple(it.getString(0), it.getString(1).orEmpty(), it.getString(2))
    } ?: error("File is no longer available")

    val extension = original.substringAfterLast('.', "")
    val suffix = if (extension.isEmpty()) "" else ".$extension"
    val stem = if (suffix.isNotEmpty() && base.endsWith(suffix, ignoreCase = true)) base.dropLast(suffix.length) else base
    require(stem.isNotBlank()) { "Enter a file name" }
    val name = stem + suffix
    if (name == original) return
    require(name.toByteArray().size <= 240) { "The file name is too long" }

    val folder = MediaStore.Files.getContentUri(volume)
    val conflict = resolver.query(
        folder, arrayOf(names),
        "relative_path = ? AND LOWER(display_name) = ? AND _id != ?",
        arrayOf(path, name.lowercase(Locale.ROOT), item.id.toString()), null
    )?.use { it.moveToFirst() } ?: error("Could not check the destination")
    check(!conflict) { "A file with that name already exists" }

    fun update(value: String) = resolver.update(item.uri, ContentValues().apply { put(names, value) }, null, null)
    check(update(name) == 1) { "Android could not rename this file" }
    val actual = resolver.query(item.uri, arrayOf(names), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
    if (actual != name) {
        check(update(original) == 1) { "Check the file name in the gallery" }
        error("Android could not use that name")
    }
}
