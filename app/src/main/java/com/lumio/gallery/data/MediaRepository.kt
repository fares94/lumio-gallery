package com.lumio.gallery.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import android.provider.MediaStore.MediaColumns

class MediaRepository(private val ctx: Context) {

    private val projection = arrayOf(
        FileColumns._ID,
        MediaColumns.DISPLAY_NAME,
        MediaColumns.DATE_TAKEN,
        MediaColumns.DATE_ADDED,
        FileColumns.MEDIA_TYPE,
        MediaColumns.MIME_TYPE,
        MediaColumns.BUCKET_ID,
        MediaColumns.BUCKET_DISPLAY_NAME,
        MediaColumns.DURATION,
        MediaColumns.SIZE,
        MediaColumns.WIDTH,
        MediaColumns.HEIGHT,
        MediaColumns.DATE_MODIFIED,
        MediaColumns.RELATIVE_PATH,
        MediaColumns.DATE_EXPIRES
    )

    fun load(trashed: Boolean): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val args = Bundle().apply {
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "${FileColumns.MEDIA_TYPE} IN (?, ?)"
            )
            putStringArray(
                ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(
                    FileColumns.MEDIA_TYPE_IMAGE.toString(),
                    FileColumns.MEDIA_TYPE_VIDEO.toString()
                )
            )
            putString(
                ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaColumns.DATE_TAKEN} DESC, ${MediaColumns.DATE_ADDED} DESC"
            )
            putInt(
                MediaStore.QUERY_ARG_MATCH_TRASHED,
                if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE
            )
        }
        ctx.contentResolver.query(
            MediaStore.Files.getContentUri("external"), projection, args, null
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(FileColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaColumns.DISPLAY_NAME)
            val iTaken = c.getColumnIndexOrThrow(MediaColumns.DATE_TAKEN)
            val iAdded = c.getColumnIndexOrThrow(MediaColumns.DATE_ADDED)
            val iType = c.getColumnIndexOrThrow(FileColumns.MEDIA_TYPE)
            val iMime = c.getColumnIndexOrThrow(MediaColumns.MIME_TYPE)
            val iBucket = c.getColumnIndexOrThrow(MediaColumns.BUCKET_ID)
            val iBucketName = c.getColumnIndexOrThrow(MediaColumns.BUCKET_DISPLAY_NAME)
            val iDur = c.getColumnIndexOrThrow(MediaColumns.DURATION)
            val iSize = c.getColumnIndexOrThrow(MediaColumns.SIZE)
            val iW = c.getColumnIndexOrThrow(MediaColumns.WIDTH)
            val iH = c.getColumnIndexOrThrow(MediaColumns.HEIGHT)
            val iModified = c.getColumnIndexOrThrow(MediaColumns.DATE_MODIFIED)
            val iPath=c.getColumnIndexOrThrow(MediaColumns.RELATIVE_PATH)
            val iExpires=c.getColumnIndexOrThrow(MediaColumns.DATE_EXPIRES)
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val video = c.getInt(iType) == FileColumns.MEDIA_TYPE_VIDEO
                val taken = c.getLong(iTaken)
                val added = c.getLong(iAdded)
                val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                out += MediaItem(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id),
                    name = c.getString(iName) ?: "",
                    dateMs = if (taken > 0) taken else added * 1000L,
                    isVideo = video,
                    mime = c.getString(iMime) ?: "",
                    bucketId = c.getLong(iBucket),
                    bucketName = c.getString(iBucketName) ?: "Other",
                    durationMs = c.getLong(iDur),
                    size = c.getLong(iSize),
                    width = c.getInt(iW),
                    height = c.getInt(iH),
                    modifiedSeconds = c.getLong(iModified), relativePath=c.getString(iPath).orEmpty(), expiresSeconds=c.getLong(iExpires)
                )
            }
        }
        return out
    }
}
