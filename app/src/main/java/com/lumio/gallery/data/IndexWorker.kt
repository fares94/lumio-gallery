package com.lumio.gallery.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteException
import android.os.BatteryManager
import android.os.PowerManager
import android.os.SystemClock
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.util.concurrent.TimeUnit

fun isCharging(context: Context): Boolean = (
    context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
) != 0

internal sealed interface IndexActivity {
    data object Waiting : IndexActivity
    data object Running : IndexActivity
    data object Cooling : IndexActivity
    data class Error(val reason: String) : IndexActivity
}

private class IndexPaused(val cooling: Boolean) : CancellationException()

class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val manager = WorkManager.getInstance(applicationContext)
        // Existing periodic and pre-upgrade workers only kick the current queue.
        if (!inputData.getBoolean("batch", false)) {
            enqueueBatch(manager, ExistingWorkPolicy.KEEP).await()
            return@withContext Result.success()
        }
        lock.withLock {
            val power = applicationContext.getSystemService(PowerManager::class.java)
            fun isHot() = (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE
            val started = SystemClock.elapsedRealtime()
            val deadline = started + TimeUnit.MINUTES.toMillis(7)
            val index = OfflineSearchIndex(applicationContext)
            try {
                if (isHot() || !isCharging(applicationContext)) throw IndexPaused(isHot())
                _activity.value = IndexActivity.Running
                val more = coroutineScope {
                    val batch = async(start = CoroutineStart.LAZY) {
                        val repository = MediaRepository(applicationContext)
                        val checkpoint = applicationContext.getSharedPreferences("lumio_index_generation_v3", Context.MODE_PRIVATE)
                        val generation = "camera-screenshots:" + repository.generation().toSortedMap() + ":" +
                            checkpoint.getLong("revision", 0)
                        if (checkpoint.getString("completed", null) == generation) {
                            index.repairPeople()
                            return@async false
                        }
                        val media = repository.load(false)
                        if (checkpoint.getString("pruned", null) != generation) {
                            index.pruneOutsideScope(media)
                            checkpoint.edit().putString("pruned", generation).apply()
                        }
                        index.repairPeople()
                        val pending = ArrayDeque(index.pending(media))
                        var anotherAttempt = false
                        if (pending.isNotEmpty()) SmartModels(applicationContext).use { models ->
                            runIndexBatch(pending, deadline, SystemClock::elapsedRealtime) {
                                if (!isCharging(applicationContext) || isHot()) throw IndexPaused(isHot())
                                if (indexNextItem(pending) { index.index(it, models) }) {
                                    index.clearFailure(it)
                                } else {
                                    anotherAttempt = index.recordFailure(it) < INDEX_FAILURE_LIMIT || anotherAttempt
                                    faceEdits.incrementAndGet()
                                }
                            }
                        }
                        val remaining = pending.isNotEmpty() || anotherAttempt
                        if (!remaining) checkpoint.edit().putString("completed", generation).apply()
                        remaining
                    }
                    val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
                        if (status >= PowerManager.THERMAL_STATUS_SEVERE) batch.cancel(IndexPaused(true))
                    }
                    power?.addThermalStatusListener(thermalListener)
                    try { batch.await() } finally { power?.removeThermalStatusListener(thermalListener) }
                }
                if (more) enqueueBatch(manager, ExistingWorkPolicy.APPEND_OR_REPLACE).await()
                _activity.value = IndexActivity.Waiting
                Result.success()
            } catch (pause: IndexPaused) {
                ensureActive()
                _activity.value = if (pause.cooling) IndexActivity.Cooling else IndexActivity.Waiting
                enqueueBatch(manager, ExistingWorkPolicy.APPEND_OR_REPLACE, if (pause.cooling) 60 else 0).await()
                Result.success()
            } catch (cancelled: CancellationException) {
                ensureActive()
                // The battery check may detect unplugging before WorkManager stops this worker.
                _activity.value = IndexActivity.Waiting
                enqueueBatch(manager, ExistingWorkPolicy.APPEND_OR_REPLACE).await()
                Result.success()
            } catch (_: SecurityException) {
                _activity.value = IndexActivity.Error("Photo access unavailable")
                Result.success()
            } catch (_: Exception) {
                _activity.value = IndexActivity.Error("Local index unavailable. Android will retry.")
                Result.retry()
            } finally {
                index.close()
                if (_activity.value == IndexActivity.Running) _activity.value = IndexActivity.Waiting
            }
        }
    }

    companion object {
        private val lock = Mutex()
        private val constraints = Constraints.Builder().setRequiresCharging(true).build()
        private const val BATCH_WORK = "lumio-index-batches"
        private val _activity = MutableStateFlow<IndexActivity>(IndexActivity.Waiting)
        internal val activity = _activity.asStateFlow()

        @Synchronized
        fun invalidate(context: Context) {
            val prefs = context.getSharedPreferences("lumio_index_generation_v3", Context.MODE_PRIVATE)
            prefs.edit().putLong("revision", prefs.getLong("revision", 0) + 1).apply()
        }

        private fun enqueueBatch(manager: WorkManager, policy: ExistingWorkPolicy, delaySeconds: Long = 0): Operation =
            manager.enqueueUniqueWork(BATCH_WORK, policy, OneTimeWorkRequestBuilder<IndexWorker>()
                .setConstraints(constraints).setInputData(workDataOf("batch" to true))
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS).build())

        fun schedule(context: Context) {
            val manager = WorkManager.getInstance(context)
            enqueueBatch(manager, ExistingWorkPolicy.KEEP)
            manager.enqueueUniquePeriodicWork("lumio-index-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<IndexWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build())
        }
    }
}

internal suspend fun <T> runIndexBatch(
    pending: ArrayDeque<T>,
    deadline: Long,
    now: () -> Long,
    process: suspend (T) -> Unit
) {
    while (pending.isNotEmpty() && now() < deadline) {
        process(pending.first())
        yield()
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
    } catch (e: SQLiteException) {
        throw e
    } catch (_: Exception) {
        false
    }
    pending.removeFirst()
    return completed
}
