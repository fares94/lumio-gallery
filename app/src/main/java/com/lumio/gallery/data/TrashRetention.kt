package com.lumio.gallery.data

import android.content.Context
import android.provider.MediaStore
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal data class TrashReview(
    val expired: List<MediaItem>,
    val remainingDays: Map<Long, Int>,
    val deleted: Set<Long>
)

internal const val TRASH_DAY_MS = 86_400_000L
internal fun daysRemaining(since: Long, now: Long): Int {
    val left = (since + 15 * TRASH_DAY_MS - now).coerceIn(0, 15 * TRASH_DAY_MS)
    return ((left + TRASH_DAY_MS - 1) / TRASH_DAY_MS).toInt()
}

internal fun deletionDate(expiresSeconds: Long, now: Long): Long? {
    val latest = now / 1000 + 30 * TRASH_DAY_MS / 1000
    if (expiresSeconds <= 30 * TRASH_DAY_MS / 1000 || expiresSeconds > latest) return null
    return expiresSeconds * 1000 - 30 * TRASH_DAY_MS
}

object TrashRetention {
    private fun key(item: MediaItem) = "${item.uri}:${item.expiresSeconds}"

    @Synchronized
    internal fun record(context: Context, items: List<MediaItem>, deletedAt: Long) {
        val prefs = context.getSharedPreferences("lumio_trash_seen", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        items.forEach { item ->
            if (item.expiresSeconds > 0) editor.putLong("recorded:${key(item)}", deletedAt)
        }
        editor.apply()
    }

    @Synchronized
    internal fun review(context: Context, trash: List<MediaItem>): TrashReview {
        val prefs = context.getSharedPreferences("lumio_trash_seen", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val now = System.currentTimeMillis()
        val expired = mutableListOf<MediaItem>()
        val remaining = mutableMapOf<Long, Int>()
        val deleted = mutableSetOf<Long>()
        val live = trash.flatMap { listOf(key(it), "recorded:${key(it)}") }.toHashSet()
        prefs.all.forEach { (entry, seen) ->
            if (seen is Long && now - seen > 60 * TRASH_DAY_MS && entry !in live) editor.remove(entry)
        }

        for (item in trash) {
            val entry = key(item)
            val since = prefs.getLong("recorded:$entry", 0).takeIf { it > 0 }
                ?: deletionDate(item.expiresSeconds, now)
                ?: prefs.getLong(entry, 0).takeIf { it > 0 }
                ?: now.also { editor.putLong(entry, it) }
            val days = daysRemaining(since, now)
            remaining[item.id] = days
            if (days > 0) continue
            val removed = runCatching {
                val columns = arrayOf(MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_EXPIRES)
                val sameEntry = context.contentResolver.query(item.uri, columns, null, null, null)?.use {
                    it.moveToFirst() && it.getInt(0) == 1 && it.getLong(1) == item.expiresSeconds && item.expiresSeconds > 0
                } == true
                sameEntry && context.contentResolver.delete(
                    item.uri, "is_trashed=? AND date_expires=?", arrayOf("1", item.expiresSeconds.toString())
                ) > 0
            }.getOrDefault(false)
            if (removed) { editor.remove(entry); editor.remove("recorded:$entry"); deleted.add(item.id) } else expired.add(item)
        }
        editor.apply()
        return TrashReview(expired, remaining, deleted)
    }
}

class TrashWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            TrashRetention.review(applicationContext, MediaRepository(applicationContext).load(true))
            Result.success()
        } catch (_: SecurityException) {
            Result.success()
        }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "lumio-trash-retention", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<TrashWorker>(6, TimeUnit.HOURS).build()
            )
        }
    }
}
