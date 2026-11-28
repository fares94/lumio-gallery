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

object TrashRetention {
    private val retentionMs = TimeUnit.DAYS.toMillis(15)
    private fun key(item: MediaItem) = "${item.uri}:${item.expiresSeconds}"

    @Synchronized
    fun review(context: Context, trash: List<MediaItem>): List<MediaItem> {
        val prefs = context.getSharedPreferences("lumio_trash_seen", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val live = trash.map(::key).toSet()
        val now = System.currentTimeMillis()
        val expired = mutableListOf<MediaItem>()
        prefs.all.keys.filterNot { it in live }.forEach(editor::remove)

        for (item in trash) {
            val entry = key(item)
            val seen = prefs.getLong(entry, 0)
            if (seen == 0L) {
                editor.putLong(entry, now)
                continue
            }
            if (now - seen < retentionMs) continue
            val deleted = runCatching {
                val columns = arrayOf(MediaStore.MediaColumns.IS_TRASHED, MediaStore.MediaColumns.DATE_EXPIRES)
                val sameEntry = context.contentResolver.query(item.uri, columns, null, null, null)?.use {
                    it.moveToFirst() && it.getInt(0) == 1 && it.getLong(1) == item.expiresSeconds && item.expiresSeconds > 0
                } == true
                sameEntry && context.contentResolver.delete(
                    item.uri, "is_trashed=? AND date_expires=?", arrayOf("1", item.expiresSeconds.toString())
                ) > 0
            }.getOrDefault(false)
            if (deleted) editor.remove(entry) else expired.add(item)
        }
        editor.apply()
        return expired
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
