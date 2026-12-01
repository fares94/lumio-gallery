package com.lumio.gallery.data

import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun findDuplicateGroups(items: List<MediaItem>, open: (MediaItem) -> InputStream?): List<List<MediaItem>> {
    val cancellation = currentCoroutineContext()
    val buffer = ByteArray(128 * 1024)
    val digest = MessageDigest.getInstance("SHA-256")
    return items.filter { it.size > 0 }.groupBy { it.size }.values.filter { it.size > 1 }.flatMap { candidates ->
        candidates.mapNotNull { item ->
            cancellation.ensureActive()
            try {
                digest.reset()
                val input = open(item) ?: return@mapNotNull null
                var length = 0L
                input.use {
                    while (true) {
                        cancellation.ensureActive()
                        val read = it.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        length += read
                    }
                }
                if (length == item.size) ByteBuffer.wrap(digest.digest()) to item else null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { null }
        }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }
    }
}

internal fun isOnThisDay(timestamp: Long, today: LocalDate, zone: ZoneId): Boolean {
    val date = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
    return date.year < today.year && date.month == today.month && date.dayOfMonth == today.dayOfMonth
}
