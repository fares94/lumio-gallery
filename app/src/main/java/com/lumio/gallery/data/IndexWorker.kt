package com.lumio.gallery.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

fun isCharging(context: Context): Boolean = (
    context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
) != 0

class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!isCharging(applicationContext)) return@withLock Result.retry()
            val index = OfflineSearchIndex(applicationContext)
            try {
                val repository = MediaRepository(applicationContext)
                val checkpoint = applicationContext.getSharedPreferences("lumio_index_generation_v3", Context.MODE_PRIVATE)
                val generation = "isolated:" + repository.generation().toSortedMap().toString() + ":" + checkpoint.getLong("revision", 0)
                if (checkpoint.getString("completed", null) == generation) return@withLock Result.success()
                val pending = queue.takeIf { queuedGeneration == generation } ?: ArrayDeque(
                    index.pending(repository.load(false))
                ).also {
                    queue = it
                    queuedGeneration = generation
                    hasDeferredItems = false
                }
                val power = applicationContext.getSystemService(PowerManager::class.java)
                val start = SystemClock.elapsedRealtime()
                if (pending.isNotEmpty()) SmartModels(applicationContext).use { models ->
                    repeat(minOf(pending.size, 64)) {
                        ensureActive()
                        if (!isCharging(applicationContext) || (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE ||
                            SystemClock.elapsedRealtime() - start >= TimeUnit.MINUTES.toMillis(7)
                        ) return@withLock Result.retry()
                        if (!indexNextItem(pending) { index.index(it, models) }) {
                            hasDeferredItems = true
                            faceEdits.incrementAndGet()
                        }
                        yield()
                    }
                }
                if (pending.isNotEmpty()) return@withLock Result.retry()
                if (!hasDeferredItems) checkpoint.edit().putString("completed", generation).apply()
                // An unindexed item stays pending for the next scheduled pass, after the rest of this queue.
                queue = ArrayDeque()
                queuedGeneration = null
                Result.success()
            } catch (_: SecurityException) {
                Result.success()
            } catch (_: CancellationException) {
                ensureActive()
                Result.retry()
            } catch (_: Exception) {
                Result.retry()
            } finally {
                index.close()
            }
        }
    }

    companion object {
        private val lock = Mutex()
        private var queuedGeneration: String? = null
        private var hasDeferredItems = false
        private var queue = ArrayDeque<MediaItem>()

        @Synchronized
        fun invalidate(context: Context) {
            val prefs = context.getSharedPreferences("lumio_index_generation_v3", Context.MODE_PRIVATE)
            prefs.edit().putLong("revision", prefs.getLong("revision", 0) + 1).apply()
        }
        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            val constraints = Constraints.Builder().setRequiresCharging(true).build()
            manager.enqueueUniqueWork("lumio-index-now", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<IndexWorker>().setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS).build())
            manager.enqueueUniquePeriodicWork("lumio-index-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.HOURS).setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS).build())
        }
    }
}


internal suspend fun <T> indexNextItem(
    pending: ArrayDeque<T>,
    timeoutMillis: Long = 45_000,
    index: suspend (T) -> Boolean
): Boolean {
    val item = pending.first()
    val completed = try {
        withTimeoutOrNull(timeoutMillis) { index(item) } == true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
    pending.removeFirst()
    return completed
}
