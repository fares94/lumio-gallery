package com.lumio.gallery.data

import android.net.Uri

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val dateMs: Long,
    val isVideo: Boolean,
    val mime: String,
    val bucketId: Long,
    val bucketName: String,
    val durationMs: Long,
    val size: Long,
    val width: Int,
    val height: Int,
    val modifiedSeconds: Long = 0,
    val relativePath: String = "",
    val expiresSeconds: Long = 0,
    val addedSeconds: Long = 0
)
