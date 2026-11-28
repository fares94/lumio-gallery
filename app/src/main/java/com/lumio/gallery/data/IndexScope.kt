package com.lumio.gallery.data

internal const val INDEX_SCOPE_NOTICE = "Smart search covers Camera and Screenshots only"
internal const val INDEX_FAILURE_LIMIT = 2

internal fun MediaItem.isIndexable(): Boolean = isIndexable(bucketName, relativePath, isVideo)

internal fun isIndexable(bucketName: String, relativePath: String, isVideo: Boolean): Boolean {
    if (isVideo) return false
    if (bucketName.equals("Camera", ignoreCase = true) || bucketName.startsWith("Screenshot", ignoreCase = true)) return true
    val path = relativePath.trim('/')
    return path.equals("DCIM/Camera", ignoreCase = true) ||
        path.equals("DCIM/Screenshots", ignoreCase = true) ||
        path.equals("Pictures/Screenshots", ignoreCase = true)
}

internal data class IndexProgress(val indexed: Int = 0, val total: Int = 0, val skipped: Int = 0)
