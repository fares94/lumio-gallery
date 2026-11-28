package com.lumio.gallery.data

import android.content.Context
import android.os.BatteryManager
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

fun isCharging(context: Context): Boolean = (context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        lock.withLock {
        val index = OfflineSearchIndex(applicationContext)
        try {
        val items = try { MediaRepository(applicationContext).load(false) } catch (_: SecurityException) { return@withLock Result.success() }
        runCatching { TrashRetention.review(applicationContext,MediaRepository(applicationContext).load(true)) }
        val start = android.os.SystemClock.elapsedRealtime()
        for (item in items) {
            ensureActive()
            if (!isCharging(applicationContext)) return@withLock Result.retry()
            if (index.cached(item) == null) index.index(item)
            if (android.os.SystemClock.elapsedRealtime() - start > 7 * 60 * 1000L) return@withLock Result.retry()
        }
        Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { Result.retry() } finally { index.close() }
        }
    }
    companion object {
        private val lock = Mutex()
        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            val constraints = Constraints.Builder().setRequiresCharging(true).build()
            manager.enqueueUniqueWork("lumio-index-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<IndexWorker>().setConstraints(constraints).build())
            manager.enqueueUniquePeriodicWork("lumio-index-periodic", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build())
        }
    }
}
