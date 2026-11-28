package com.lumio.gallery.data

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.MediaStore

internal fun storagePath(resolver: ContentResolver, item: MediaItem): String = runCatching {
    resolver.query(item.uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: item.relativePath + item.name

internal fun writeMediaDate(resolver: ContentResolver, item: MediaItem, date: Long): Boolean = runCatching {
    val column = MediaStore.MediaColumns.DATE_TAKEN
    resolver.update(item.uri, ContentValues().apply { put(column, date) }, null, null) == 1 &&
        resolver.query(item.uri, arrayOf(column), null, null, null)?.use { it.moveToFirst() && it.getLong(0) == date } == true
}.getOrDefault(false)

internal fun videoTracks(context: Context, item: MediaItem): List<String> {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(context, item.uri, null)
        buildList {
            for (index in 0 until extractor.trackCount) {
                val track = extractor.getTrackFormat(index)
                val type = track.getString(MediaFormat.KEY_MIME).orEmpty()
                if (type.startsWith("video/")) {
                    add("Video codec: $type")
                    track.getNumber(MediaFormat.KEY_FRAME_RATE)?.let { add("FPS: $it") }
                } else if (type.startsWith("audio/")) {
                    add("Audio codec: $type")
                }
            }
        }
    } catch (_: Exception) {
        emptyList()
    } finally {
        extractor.release()
    }
}
